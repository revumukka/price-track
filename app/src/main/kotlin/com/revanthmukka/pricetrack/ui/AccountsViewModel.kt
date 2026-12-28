package com.revanthmukka.pricetrack.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AccountSessions
import com.revanthmukka.pricetrack.data.repo.RemoveReceipts
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What the member wizard collects. */
data class MemberDraft(
  val label: String,
  val role: MembershipRole?,
  val colorIndex: Int,
  val membershipNumber: String,
  val store: String,
)

/** A removal waiting for its undo snackbar. */
data class PendingRemoval(
  val id: Long,
  val label: String,
)

/** Members (people who shop, each with their own card and optional Costco sign-in), shared by onboarding, Home and Settings. */
@HiltViewModel
class AccountsViewModel
  @Inject
  constructor(
    private val repo: AccountRepository,
    private val sessions: AccountSessions,
    settings: SettingsRepository,
    receipts: com.revanthmukka.pricetrack.data.repo.ReceiptRepository,
  ) : ViewModel() {
    /** Receipts per store account and the oldest date ("312 receipts"). */
    val receiptCounts: StateFlow<Map<Long, com.revanthmukka.pricetrack.data.db.MemberReceiptCount>> =
      receipts
        .observeAccountCounts()
        .map { list -> list.associateBy { it.accountId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** "Re-import full history": the next sync of this member reads the whole account again. */
    fun reimportHistory(id: Long) {
      viewModelScope.launch { repo.resetHistory(id) }
    }

    val accounts: StateFlow<List<AccountEntity>> =
      repo.observeAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val people: StateFlow<List<com.revanthmukka.pricetrack.data.db.PersonEntity>> =
      repo.observePeople().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val syncing: StateFlow<Set<Long>> = repo.syncing

    /** Card numbers found in Costco receipts, waiting for the user to say yes. */
    val cardSuggestions: StateFlow<Map<Long, String>> =
      settings.cardSuggestions.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val isolatedSessions: Boolean get() = sessions.isolated

    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow = messages.receiveAsFlow()

    private val removals = Channel<PendingRemoval>(Channel.BUFFERED)
    val removalFlow = removals.receiveAsFlow()

    init {
      viewModelScope.launch { repo.ensureDefault() }
    }

    fun isCostcoConnected(account: AccountEntity): Boolean = repo.isCostcoConnected(account)

    /** Adds a member, or updates [existingId]; returns the member's id. */
    suspend fun saveMember(
      existingId: Long?,
      draft: MemberDraft,
    ): Long {
      val current = existingId?.let { repo.get(it) }
      return if (current != null) {
        // "Who shops with this card?" is the card's owner: the person with that name (added if new).
        val owner = draft.label.takeIf { it.isNotBlank() }?.let { repo.addPerson(it) } ?: current.ownerPersonId
        repo.update(
          current.copy(
            label = draft.label,
            role = draft.role,
            colorIndex = draft.colorIndex,
            membershipNumber = draft.membershipNumber,
            store = draft.store,
            ownerPersonId = owner,
          ),
        )
        current.id
      } else {
        repo.add(
          draft.label,
          draft.role,
          draft.colorIndex,
          draft.membershipNumber,
          draft.store,
          ownerPersonId = draft.label.takeIf { it.isNotBlank() }?.let { repo.addPerson(it) },
        )
      }
    }

    fun move(
      id: Long,
      direction: Int,
    ) {
      viewModelScope.launch { repo.move(id, direction) }
    }

    fun signOut(account: AccountEntity) {
      viewModelScope.launch {
        repo.signOut(account.id)
        messages.send("Signed ${account.label} out")
      }
    }

    fun acceptCardSuggestion(
      id: Long,
      number: String,
    ) {
      viewModelScope.launch { repo.acceptCardSuggestion(id, number) }
    }

    fun dismissCardSuggestion(id: Long) {
      viewModelScope.launch { repo.dismissCardSuggestion(id) }
    }

    suspend fun receiptCount(id: Long): Int = repo.receiptCount(id)

    /** Hides the member right away; it is removed for good unless [undoRemove] runs within a few seconds. */
    fun remove(
      account: AccountEntity,
      receipts: RemoveReceipts,
    ) {
      repo.removeWithUndo(account.id, receipts)
      viewModelScope.launch { removals.send(PendingRemoval(account.id, account.label)) }
    }

    fun undoRemove(id: Long) = repo.undoRemove(id)
  }
