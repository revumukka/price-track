package com.revanthmukka.pricetrack.ui.intake

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.ReturnCandidateRow
import com.revanthmukka.pricetrack.data.intake.IntakeInbox
import com.revanthmukka.pricetrack.data.intake.TextExtractor
import com.revanthmukka.pricetrack.data.net.Expect
import com.revanthmukka.pricetrack.data.net.HttpFetcher
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.data.repo.RefundRequest
import com.revanthmukka.pricetrack.data.repo.ReturnsRepository
import com.revanthmukka.pricetrack.data.repo.StoreRepository
import com.revanthmukka.pricetrack.data.repo.StoreSetup
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.coupon.SamsInstantSavings
import com.revanthmukka.pricetrack.domain.intake.ParsedOrder
import com.revanthmukka.pricetrack.domain.intake.ProductLinks
import com.revanthmukka.pricetrack.domain.intake.PurchaseTextParser
import com.revanthmukka.pricetrack.domain.intake.isLinkShare
import com.revanthmukka.pricetrack.domain.price.BestBuyApi
import com.revanthmukka.pricetrack.domain.price.PriceExtractor
import com.revanthmukka.pricetrack.domain.purchase.PurchaseDraft
import com.revanthmukka.pricetrack.domain.purchase.PurchaseItemDraft
import com.revanthmukka.pricetrack.domain.returns.RefundKind
import com.revanthmukka.pricetrack.domain.returns.ReturnRequest
import com.revanthmukka.pricetrack.domain.store.ClaimWindows
import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.PurchaseEditorRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

/** One editable line in the purchase editor. Prices are kept in cents. */
@Serializable
data class EditItem(
  val name: String = "",
  val productId: String = "",
  val idType: String = IdTypes.OTHER,
  val qty: Int = 1,
  val unitPriceCents: Long = 0,
  val upc: String = "",
  val url: String = "",
  /** Price seen on the store page when the item was added from a link, for reference. */
  val currentPriceCents: Long? = null,
)

@Serializable
data class EditorDraft(
  val store: String? = null,
  val date: String,
  val orderId: String = "",
  val location: String = "",
  val accountId: Long? = null,
  val items: List<EditItem> = emptyList(),
  /** A return or refund confirmation: saving marks the matching purchases as returned. */
  val isReturn: Boolean = false,
  /** The return didn't match on its own: the user picks the returned items. */
  val pickingReturn: Boolean = false,
  /** With [isReturn]: the refund is a price adjustment (item kept), not a return. */
  val isPriceAdjustment: Boolean = false,
)

data class PurchaseEditorState(
  val draft: EditorDraft,
  val working: Boolean = false,
  /** Where the details came from ("Read from your screenshot", ...) or a hint when nothing was found. */
  val note: String? = null,
  val saving: Boolean = false,
  /** Purchases a return could apply to, when the user has to pick. */
  val returnCandidates: List<ReturnCandidateRow> = emptyList(),
) {
  val date: LocalDate get() = LocalDate.parse(draft.date)
  val canSave: Boolean
    get() =
      !saving &&
        !working &&
        draft.store != null &&
        if (draft.isReturn) {
          !draft.pickingReturn && draft.items.any { it.name.isNotBlank() || it.productId.isNotBlank() }
        } else {
          draft.items.any { it.name.isNotBlank() && it.unitPriceCents > 0 }
        }
}

sealed interface EditorEvent {
  data class Saved(
    val message: String,
  ) : EditorEvent

  data class Error(
    val message: String,
  ) : EditorEvent

  /** What was shared is a Sam's Club Instant Savings book, not a purchase. */
  data object OpenSavingsBook : EditorEvent
}

/**
 * Review and edit a purchase before saving it: from a shared email/PDF/screenshot/link, a scanned
 * barcode, or typed in by hand. Nothing is saved until the user taps Save.
 */
@HiltViewModel
class PurchaseEditorViewModel
  @Inject
  constructor(
    private val inbox: IntakeInbox,
    private val extractor: TextExtractor,
    private val receipts: ReceiptRepository,
    private val stores: StoreRepository,
    accounts: AccountRepository,
    private val settings: SettingsRepository,
    private val http: HttpFetcher,
    private val returns: ReturnsRepository,
    private val savedState: SavedStateHandle,
    private val clock: Clock,
  ) : ViewModel() {
    private val route = savedState.toRoute<PurchaseEditorRoute>()
    private val json = Json { ignoreUnknownKeys = true }

    private val _state =
      MutableStateFlow(
        PurchaseEditorState(
          draft =
            savedState.get<String>(KEY_DRAFT)?.let { runCatching { json.decodeFromString<EditorDraft>(it) }.getOrNull() }
              ?: EditorDraft(store = route.store.ifBlank { null }, date = LocalDate.now(clock).toString()),
          note = savedState[KEY_NOTE],
        ),
      )
    val state: StateFlow<PurchaseEditorState> = _state

    val accounts: StateFlow<List<AccountEntity>> =
      accounts.observeAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val setups: StateFlow<List<StoreSetup>> =
      stores.observeSetups().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val events = Channel<EditorEvent>(Channel.BUFFERED)
    val eventFlow = events.receiveAsFlow()

    init {
      // Process the shared content or scanned barcode once (not again after rotation or folding).
      if (savedState.get<Boolean>(KEY_STARTED) != true) {
        savedState[KEY_STARTED] = true
        when (route.mode) {
          PurchaseEditorRoute.MODE_SHARED -> inbox.take()?.let { payload -> fromShared { extractor.extract(payload) } }
          PurchaseEditorRoute.MODE_BARCODE -> if (route.upc.isNotBlank()) fromBarcode(route.upc)
          PurchaseEditorRoute.MODE_LINK -> if (route.url.isNotBlank()) fromText(route.url, "link")
          else -> if (_state.value.draft.items.isEmpty()) edit { it.copy(items = listOf(EditItem())) }
        }
      }
      // Back after rotation or folding while picking returned items.
      if (_state.value.draft.pickingReturn) loadReturnCandidates()
    }

    fun edit(transform: (EditorDraft) -> EditorDraft) {
      _state.update { s -> s.copy(draft = transform(s.draft)).also { savedState[KEY_DRAFT] = json.encodeToString(EditorDraft.serializer(), it.draft) } }
    }

    fun setStore(store: String) =
      edit { d ->
        d.copy(
          store = store,
          items = d.items.map { if (it.idType == IdTypes.OTHER && it.productId.isNotBlank()) it.copy(idType = Stores[store]?.primaryIdType ?: IdTypes.OTHER) else it },
        )
      }

    fun updateItem(
      index: Int,
      item: EditItem,
    ) = edit { d -> d.copy(items = d.items.mapIndexed { i, it -> if (i == index) item else it }) }

    fun addItem(item: EditItem) = edit { d -> d.copy(items = d.items + item) }

    fun removeItem(index: Int) = edit { d -> d.copy(items = d.items.filterIndexed { i, _ -> i != index }) }

    /** Claim deadline preview for the chosen store and date. */
    fun deadline(
      s: PurchaseEditorState,
      setups: List<StoreSetup>,
    ): LocalDate? {
      val setup = setups.firstOrNull { it.id == s.draft.store } ?: return null
      return ClaimWindows.deadline(setup.policy, s.date, setup.override)
    }

    private fun setNote(note: String?) {
      savedState[KEY_NOTE] = note
      _state.update { it.copy(note = note) }
    }

    private fun fromShared(read: suspend () -> TextExtractor.Extracted) {
      viewModelScope.launch {
        _state.update { it.copy(working = true) }
        try {
          val extracted = read()
          if (SamsInstantSavings.looksLikeBook(extracted.text)) {
            inbox.offerBook(extracted.text)
            events.send(EditorEvent.OpenSavingsBook)
            return@launch
          }
          fromParsed(PurchaseTextParser.parse(extracted.text + "\n" + extracted.html, LocalDate.now(clock)), extracted.kind)
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          setNote("Couldn't read that: ${e.message ?: e.javaClass.simpleName}. Add the items below.")
          if (_state.value.draft.items.isEmpty()) edit { it.copy(items = listOf(EditItem())) }
        } finally {
          _state.update { it.copy(working = false) }
        }
      }
    }

    private fun fromText(
      text: String,
      kind: String,
    ) = fromShared { TextExtractor.Extracted(text, kind = kind) }

    private suspend fun fromParsed(
      order: ParsedOrder,
      kind: String,
    ) {
      val items =
        order.lines.map { l ->
          EditItem(name = l.name, productId = l.productId, idType = l.idType, qty = l.qty, unitPriceCents = l.unitPriceCents, upc = l.upc, url = l.url)
        }
      edit { d ->
        d.copy(
          store = order.store ?: d.store,
          date = (order.purchaseDate ?: LocalDate.parse(d.date)).toString(),
          orderId = order.orderId.ifBlank { d.orderId },
          items = items.ifEmpty { d.items },
          isReturn = order.isReturn || order.isPriceAdjustment,
          isPriceAdjustment = order.isPriceAdjustment,
        )
      }
      if (order.isPriceAdjustment) {
        setNote("A price adjustment refund. Save to move it to History.")
        if (items.isEmpty()) edit { it.copy(items = listOf(EditItem(unitPriceCents = order.totalCents ?: 0))) }
        return
      }
      if (order.isReturn) {
        setNote("A return or refund. Save to mark it returned.")
        if (items.isEmpty()) edit { it.copy(items = listOf(EditItem())) }
        return
      }
      // Shared text that is really just a product link (with a few words around it) goes to the link flow.
      val onlyLink = order.isLinkShare()
      when {
        items.isNotEmpty() && !onlyLink -> setNote(noteFor(kind, items.size))
        order.links.isNotEmpty() -> {
          // A shared product link: ask what was paid, prefilled with today's price when the page allows it.
          val link = order.links.first()
          edit { d ->
            d.copy(
              store = link.store,
              items = listOf(EditItem(productId = link.productId, idType = link.idType, url = link.url)),
            )
          }
          setNote("Added from a ${Stores.displayName(link.store)} link. Enter what you paid.")
          lookUpLink(link.store, link.productId, link.idType, link.url)
        }
        else -> {
          setNote("No items were found in what you shared. Add them below.")
          if (_state.value.draft.items.isEmpty()) edit { it.copy(items = listOf(EditItem())) }
        }
      }
    }

    private fun noteFor(
      kind: String,
      count: Int,
    ): String {
      val from =
        when (kind) {
          "screenshot" -> "your screenshot"
          "pdf" -> "the PDF"
          "email" -> "the email"
          else -> "what you shared"
        }
      return "Found $count item${if (count == 1) "" else "s"} in $from. Check them before saving."
    }

    /** Fills in the name and today's price of a linked product (one polite request; skipped if blocked). */
    private suspend fun lookUpLink(
      store: String,
      productId: String,
      idType: String,
      url: String,
    ) {
      val key = settings.current().bestBuyApiKey
      val found: Pair<String?, Long?>? =
        runCatching {
          if (store == StoreIds.BEST_BUY && key.isNotBlank() && idType == IdTypes.SKU) {
            BestBuyApi.parse(http.text(BestBuyApi.skuUrl(productId, key))).firstOrNull()?.let { it.name to (it.salePriceCents ?: it.regularPriceCents) }
          } else {
            PriceExtractor.extract(http.bytes(url, expect = Expect.TEXT).decodeToString())?.let { it.name to it.cents }
          }
        }.getOrNull()
      if (found != null) {
        edit { d ->
          d.copy(
            items =
              d.items.map {
                if (it.url == url) {
                  it.copy(
                    name = it.name.ifBlank { found.first.orEmpty() },
                    unitPriceCents = if (it.unitPriceCents == 0L) found.second ?: 0 else it.unitPriceCents,
                    currentPriceCents = found.second,
                  )
                } else {
                  it
                }
              },
          )
        }
        found.second?.let { setNote("Today's price at ${Stores.displayName(store)} is ${Money.format(it)}. Change it to what you paid if different.") }
      }
    }

    /** A scanned UPC: Best Buy can look it up with the user's key; otherwise the user picks the store. */
    private fun fromBarcode(upc: String) {
      edit { d -> d.copy(items = listOf(EditItem(upc = upc, productId = upc, idType = IdTypes.UPC))) }
      setNote("Scanned $upc. Pick the store and enter the name and price.")
      viewModelScope.launch {
        val key = settings.current().bestBuyApiKey
        if (key.isBlank()) return@launch
        val product = runCatching { BestBuyApi.parse(http.text(BestBuyApi.upcUrl(upc, key))).firstOrNull() }.getOrNull() ?: return@launch
        edit { d ->
          d.copy(
            store = d.store ?: StoreIds.BEST_BUY,
            items =
              listOf(
                EditItem(
                  name = product.name,
                  productId = product.sku,
                  idType = IdTypes.SKU,
                  upc = upc,
                  url = product.url,
                  unitPriceCents = product.salePriceCents ?: product.regularPriceCents ?: 0,
                  currentPriceCents = product.salePriceCents,
                ),
              ),
          )
        }
        setNote("Found at Best Buy. Data provided by Best Buy. Check the price you paid.")
      }
    }

    fun setReturn(isReturn: Boolean) = edit { it.copy(isReturn = isReturn, pickingReturn = false, isPriceAdjustment = isReturn && it.isPriceAdjustment) }

    private fun loadReturnCandidates() {
      val store = _state.value.draft.store ?: return
      viewModelScope.launch { _state.update { it.copy(returnCandidates = returns.candidates(store)) } }
    }

    /** Marks a return: matched by order number and item number or name; otherwise the user picks. */
    private fun saveReturn(
      s: PurchaseEditorState,
      store: String,
    ) {
      _state.update { it.copy(saving = true) }
      viewModelScope.launch {
        try {
          val requests =
            s.draft.items.filter { it.name.isNotBlank() || it.productId.isNotBlank() }.map {
              ReturnRequest(
                store = store,
                returnDate = s.date,
                itemNumber = it.productId.trim(),
                name = it.name.trim(),
                qty = it.qty.coerceAtLeast(1),
                accountId = s.draft.accountId,
                orderId = s.draft.orderId.trim(),
              )
            }
          if (s.draft.isPriceAdjustment) {
            val lines = s.draft.items.filter { it.name.isNotBlank() || it.productId.isNotBlank() }
            val single = lines.size == 1
            val refunds =
              lines.map {
                RefundRequest(
                  store = store,
                  date = s.date,
                  itemNumber = it.productId.trim(),
                  name = it.name.trim(),
                  qty = it.qty.coerceAtLeast(1),
                  amountCents = if (single && it.unitPriceCents == 0L) 0 else it.unitPriceCents * it.qty.coerceAtLeast(1),
                  accountId = s.draft.accountId,
                  orderId = s.draft.orderId.trim(),
                  hint = RefundKind.PRICE_ADJUSTMENT,
                )
              }
            val r = returns.applyRefunds(refunds, ReturnsRepository.SOURCE_EMAIL)
            if (r.claimed > 0 && r.unmatchedUnits == 0) {
              events.send(EditorEvent.Saved("Moved ${r.claimed} price adjustment${if (r.claimed == 1) "" else "s"} to History."))
            } else {
              edit { it.copy(pickingReturn = true) }
              setNote("No matching purchase. Pick the item.")
              loadReturnCandidates()
            }
            return@launch
          }
          val result = returns.apply(requests, ReturnsRepository.SOURCE_EMAIL)
          if (result.unmatchedUnits == 0 && result.returnedUnits > 0) {
            events.send(EditorEvent.Saved("Marked ${result.returnedUnits} item${if (result.returnedUnits == 1) "" else "s"} as returned."))
          } else {
            edit { it.copy(pickingReturn = true) }
            setNote(
              if (result.returnedUnits > 0) {
                "Marked ${result.returnedUnits} as returned. Pick any other items that went back."
              } else {
                "Price Track couldn't match this return to a purchase. Pick the items that went back."
              },
            )
            loadReturnCandidates()
          }
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          events.send(EditorEvent.Error("Couldn't mark the return: ${e.message ?: e.javaClass.simpleName}"))
        } finally {
          _state.update { it.copy(saving = false) }
        }
      }
    }

    /** The user picked the returned purchases from the list. */
    fun markPickedReturned(itemIds: Set<Long>) {
      if (itemIds.isEmpty()) return
      viewModelScope.launch {
        val draft = _state.value.draft
        if (draft.isPriceAdjustment) {
          val total = draft.items.sumOf { it.unitPriceCents * it.qty.coerceAtLeast(1) }
          val share = if (itemIds.isEmpty()) 0 else total / itemIds.size
          itemIds.forEach { returns.markClaimed(it, share, ReturnsRepository.SOURCE_EMAIL) }
          events.send(EditorEvent.Saved("Moved ${itemIds.size} to History."))
          return@launch
        }
        itemIds.forEach { returns.markReturned(it, source = ReturnsRepository.SOURCE_EMAIL) }
        events.send(EditorEvent.Saved("Marked ${itemIds.size} item${if (itemIds.size == 1) "" else "s"} as returned."))
      }
    }

    fun save() {
      val s = _state.value
      val store = s.draft.store ?: return
      if (!s.canSave) return
      if (s.draft.isReturn) return saveReturn(s, store)
      _state.update { it.copy(saving = true) }
      viewModelScope.launch {
        try {
          val items =
            s.draft.items.filter { it.name.isNotBlank() && it.unitPriceCents > 0 }.map {
              PurchaseItemDraft(it.name.trim(), it.productId.trim(), it.idType, it.qty.coerceAtLeast(1), it.unitPriceCents, it.upc.trim(), it.url.trim())
            }
          val draft =
            PurchaseDraft(
              store = store,
              purchaseDate = s.date,
              items = items,
              orderId = s.draft.orderId.trim(),
              location = s.draft.location.trim(),
              accountId = s.draft.accountId ?: accounts.value.firstOrNull()?.id ?: AccountEntity.DEFAULT_ID,
              source = if (route.mode == PurchaseEditorRoute.MODE_MANUAL) "manual" else route.mode,
              online = s.draft.orderId.isNotBlank() && store != StoreIds.COSTCO,
            )
          val (_, added) = receipts.addPurchase(draft)
          val deadline = stores.deadline(store, s.date)
          val days = ClaimWindows.daysLeft(deadline, LocalDate.now(clock))
          events.send(
            if (added == 0) {
              EditorEvent.Saved("That purchase was already saved.")
            } else {
              EditorEvent.Saved("Saved $added item${if (added == 1) "" else "s"} from ${Stores.displayName(store)}. ${if (days >= 0) "$days days left to claim." else "The claim window has closed."}")
            },
          )
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          events.send(EditorEvent.Error("Couldn't save: ${e.message ?: e.javaClass.simpleName}"))
        } finally {
          _state.update { it.copy(saving = false) }
        }
      }
    }

    fun linkFromText(text: String) {
      val link = ProductLinks.findAll(text).firstOrNull() ?: return
      viewModelScope.launch { fromParsed(ParsedOrder(store = link.store, links = listOf(link)), "link") }
    }

    private companion object {
      const val KEY_DRAFT = "draft"
      const val KEY_NOTE = "note"
      const val KEY_STARTED = "started"
    }
  }
