package com.revanthmukka.pricetrack.ui.stores

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.db.PersonEntity
import com.revanthmukka.pricetrack.data.db.ReviewReceiptRow
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.domain.store.AddStep
import com.revanthmukka.pricetrack.domain.store.AddStoreState
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.StorePicker
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.AddStoreRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.Clock
import java.time.Instant
import javax.inject.Inject

/**
 * The one "Add a store" flow. The step machine is pure ([AddStoreState], unit tested); this keeps it
 * in SavedStateHandle (rotation, fold/unfold, process death) and does the saving: the store account is
 * created on the trust step (or reused: Fix, the untouched default Costco row), so a store is never
 * added twice.
 */
@HiltViewModel
class AddStoreViewModel
  @Inject
  constructor(
    private val handle: SavedStateHandle,
    private val accounts: AccountRepository,
    private val clock: Clock,
  ) : ViewModel() {
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(restore())
    val state: StateFlow<AddStoreState> = _state.asStateFlow()

    val people: StateFlow<List<PersonEntity>> =
      accounts.observePeople().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Trips found by this run (review step) and which ones stay checked. */
    private val _review = MutableStateFlow<List<ReviewReceiptRow>>(emptyList())
    val review: StateFlow<List<ReviewReceiptRow>> = _review.asStateFlow()

    private val _unchecked = MutableStateFlow(handle.get<LongArray>(KEY_UNCHECKED)?.toSet().orEmpty())
    val unchecked: StateFlow<Set<Long>> = _unchecked.asStateFlow()

    /** The website was opened for [AddStep.SIGN_IN]; coming back checks what it imported. */
    private var signInOpened: Boolean
      get() = handle[KEY_OPENED] ?: false
      set(value) {
        handle[KEY_OPENED] = value
      }

    /** Name shown on the done step. */
    private val _doneName = MutableStateFlow(handle[KEY_DONE_NAME] ?: "")
    val doneName: StateFlow<String> = _doneName.asStateFlow()

    init {
      if (_state.value.step == AddStep.REVIEW) loadReview()
    }

    private fun restore(): AddStoreState {
      handle.get<String>(KEY_STATE)?.let { saved -> runCatching { return json.decodeFromString<AddStoreState>(saved) } }
      val route = runCatching { handle.toRoute<AddStoreRoute>() }.getOrNull() ?: AddStoreRoute()
      val now = clock.millis()
      return when {
        route.accountId > 0 -> AddStoreState.fix(route.accountId, route.store.ifBlank { StoreIds.COSTCO }, now)
        route.cardOnly -> AddStoreState.cardOnly(now).let { if (route.store.isNotBlank()) it.pick(route.store) else it }
        else -> AddStoreState.start(route.store.ifBlank { null }, now)
      }
    }

    private fun set(next: AddStoreState) {
      _state.value = next
      handle[KEY_STATE] = json.encodeToString(AddStoreState.serializer(), next)
    }

    fun pick(store: String) = set(_state.value.pick(store))

    fun scanned(
      raw: String,
      format: String,
    ) = set(_state.value.scanned(raw, format))

    fun confirmScan(yes: Boolean) = set(_state.value.confirmScan(yes))

    fun chooseImport() = set(_state.value.chooseImport())

    fun chooseCard() = set(_state.value.chooseCard())

    fun enterNumber() = set(_state.value.enterNumber())

    fun typed(number: String) = set(_state.value.typed(number))

    fun previewNext() = set(_state.value.previewNext())

    /** Back; false when the flow should close. */
    fun back(): Boolean {
      val previous = _state.value.back() ?: return false
      set(previous)
      return true
    }

    /** The trust step's Continue: the store account to sign in for (created now, or reused). */
    fun continueToSignIn(onOpen: (store: String, accountId: Long) -> Unit) {
      val s = _state.value
      val store = s.store ?: return
      viewModelScope.launch {
        val id = s.accountId ?: accounts.reusableDefault(store)?.id ?: newAccount(store, s.number, s.barcodeFormat, null, "")
        set(_state.value.signIn(id))
        signInOpened = true
        onOpen(store, id)
      }
    }

    /** Fix starts on the website step: open it right away (once). */
    fun openIfNeeded(onOpen: (store: String, accountId: Long) -> Unit) {
      val s = _state.value
      if (s.step != AddStep.SIGN_IN || signInOpened) return
      val id = s.accountId ?: return
      signInOpened = true
      onOpen(s.store ?: StoreIds.COSTCO, id)
    }

    /** Back on this screen after the website: review what it imported, or the trust step again. */
    fun onResumed() {
      val s = _state.value
      if (s.step != AddStep.SIGN_IN || !signInOpened) return
      val id = s.accountId ?: return
      viewModelScope.launch {
        val found = accounts.receiptsSince(id, Instant.ofEpochMilli(s.startedAt))
        val account = accounts.get(id)
        val synced = account?.lastSyncAt?.let { it.toEpochMilli() >= s.startedAt && account.lastSyncOk } == true
        signInOpened = false
        _doneName.value = displayName(account)
        handle[KEY_DONE_NAME] = _doneName.value
        set(_state.value.signInResult(finished = found.isNotEmpty() || synced))
        if (_state.value.step == AddStep.REVIEW) _review.value = found
      }
    }

    private fun loadReview() {
      val s = _state.value
      val id = s.accountId ?: return
      viewModelScope.launch { _review.value = accounts.receiptsSince(id, Instant.ofEpochMilli(s.startedAt)) }
    }

    fun toggle(id: Long) {
      _unchecked.value = if (id in _unchecked.value) _unchecked.value - id else _unchecked.value + id
      handle[KEY_UNCHECKED] = _unchecked.value.toLongArray()
    }

    /** Import: the unchecked trips are removed and skipped from now on. */
    fun importReviewed() {
      val skip = _unchecked.value.intersect(_review.value.map { it.id }.toSet())
      viewModelScope.launch {
        accounts.skipReceipts(skip)
        set(_state.value.reviewed())
      }
    }

    /**
     * Saves the card: on the account this flow already made (import, then "Add card"), else a new
     * store account. [personId] or a new [personName] is "Whose card?"; [cardName] names an "Other card".
     */
    fun saveCard(
      personId: Long?,
      personName: String,
      cardName: String,
    ) {
      val s = _state.value
      val store = s.store ?: return
      viewModelScope.launch {
        val owner = personId ?: personName.trim().takeIf { it.isNotEmpty() }?.let { accounts.addPerson(it) }
        val ownerName = owner?.let { o -> accounts.people().firstOrNull { it.id == o }?.name }.orEmpty()
        val existing = (s.accountId ?: accounts.reusableDefault(store)?.id)?.let { accounts.get(it) }
        val id =
          if (existing != null) {
            accounts.update(
              existing.copy(
                membershipNumber = s.number,
                barcodeFormat = s.barcodeFormat,
                ownerPersonId = owner ?: existing.ownerPersonId,
                label = if (existing.isPlaceholderLabel() && ownerName.isNotEmpty()) ownerName else existing.label,
              ),
            )
            existing.id
          } else {
            newAccount(store, s.number, s.barcodeFormat, owner, if (store == StorePicker.OTHER) cardName else ownerName)
          }
        _doneName.value = displayName(accounts.get(id))
        handle[KEY_DONE_NAME] = _doneName.value
        set(_state.value.saved(id, owner))
      }
    }

    /** Done's "Add card": scan the card for the account just connected. */
    fun addCardForThisAccount() = set(_state.value.copy(step = AddStep.CARD_SCAN, importing = false, number = ""))

    fun addAnother() {
      signInOpened = false
      _unchecked.value = emptySet()
      handle[KEY_UNCHECKED] = LongArray(0)
      set(_state.value.addAnother(clock.millis()))
    }

    private suspend fun newAccount(
      store: String,
      number: String,
      format: String,
      owner: Long?,
      label: String,
    ): Long {
      val sameStore = accounts.all().count { it.store == store }
      val name = label.ifBlank { if (sameStore == 0) ME else "" }
      val person = owner ?: if (name == ME) accounts.addPerson(ME) else null
      return accounts.add(
        label = name,
        role = if (store == StoreIds.COSTCO || store == StoreIds.SAMS_CLUB) (if (sameStore == 0) MembershipRole.PRIMARY else MembershipRole.HOUSEHOLD) else null,
        membershipNumber = number,
        store = store,
        ownerPersonId = person,
        barcodeFormat = format,
      )
    }

    private fun AccountEntity.isPlaceholderLabel(): Boolean = label == "Primary" || label == ME || label.startsWith("Member ")

    private fun displayName(account: AccountEntity?): String =
      when {
        account == null -> ""
        account.store == StorePicker.OTHER -> account.label
        else -> Stores.displayName(account.store)
      }

    fun hasCard(): Boolean = _state.value.number.isNotEmpty()

    /** Does the account this flow connected already have a card number? */
    suspend fun accountHasCard(): Boolean = _state.value.accountId?.let { accounts.get(it) }?.membershipNumber?.isNotBlank() == true

    private companion object {
      const val KEY_STATE = "add_store_state"
      const val KEY_UNCHECKED = "add_store_unchecked"
      const val KEY_OPENED = "add_store_opened"
      const val KEY_DONE_NAME = "add_store_done_name"
      const val ME = "Me"
    }
  }
