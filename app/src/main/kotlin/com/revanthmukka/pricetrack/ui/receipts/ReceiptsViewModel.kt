package com.revanthmukka.pricetrack.ui.receipts

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.ReceiptSources
import com.revanthmukka.pricetrack.data.db.ReceiptSummary
import com.revanthmukka.pricetrack.data.db.ReceiptWithItems
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.ImportRepository
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.data.repo.ReturnsRepository
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.intake.AmazonOrderCsv
import com.revanthmukka.pricetrack.domain.purchase.PurchaseDraft
import com.revanthmukka.pricetrack.domain.purchase.PurchaseItemDraft
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

data class ReceiptListState(
  val loading: Boolean = true,
  val receipts: List<ReceiptSummary> = emptyList(),
  val accounts: List<AccountEntity> = emptyList(),
  /** null = all accounts. */
  val accountFilter: Long? = null,
  /** Receipts exist, but none for the selected account. */
  val filteredOut: Boolean = false,
) {
  val accountsById: Map<Long, AccountEntity> get() = accounts.associateBy { it.id }
  val multipleAccounts: Boolean get() = accounts.size > 1
}

@HiltViewModel
class ReceiptsViewModel
  @Inject
  constructor(
    private val repo: ReceiptRepository,
    private val importer: ImportRepository,
    accountRepo: AccountRepository,
    private val reader: DocumentReader,
    private val returns: ReturnsRepository,
    private val savedState: SavedStateHandle,
    private val clock: Clock,
    itemInfo: com.revanthmukka.pricetrack.data.repo.ItemInfoRepository,
    samsLookups: com.revanthmukka.pricetrack.ui.prices.SamsLookupStore,
  ) : ViewModel() {
    /** Sam's trips whose prices could not be read after 3 syncs (barcodes). */
    val pricesUnavailable: StateFlow<Set<String>> = samsLookups.unavailable

    /** Sam's trips priced from a receipt photo: barcode to "check prices". */
    val ocrPriced: StateFlow<Map<String, Boolean>> = samsLookups.ocrPriced

    /** Readable names by item number ("Kirkland Signature Ultra Filtered Milk" for "KS ULF MLK"). */
    val readableNames: StateFlow<Map<String, String>> =
      itemInfo
        .observeInfo()
        .map { m -> m.mapValues { it.value.readableName }.filterValues { it.isNotBlank() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow: Flow<String> = messages.receiveAsFlow()

    val today: LocalDate get() = LocalDate.now(clock)

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing

    private val accountFilter = savedState.getStateFlow(KEY_ACCOUNT, ALL)

    fun setAccountFilter(id: Long?) {
      savedState[KEY_ACCOUNT] = id ?: ALL
    }

    val accounts: StateFlow<List<AccountEntity>> =
      accountRepo.observeAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val list: StateFlow<ReceiptListState> =
      combine(repo.observeSummaries(), accounts, accountFilter) { all, accountList, raw ->
        val filter = raw.takeIf { it != ALL && accountList.size > 1 && accountList.any { a -> a.id == it } }
        val shown = if (filter == null) all else all.filter { it.accountId == filter }
        ReceiptListState(false, shown, accountList, filter, filteredOut = shown.isEmpty() && all.isNotEmpty())
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReceiptListState())

    /** Receipts JSON waiting for the user to pick which account it belongs to (only with 2+ accounts). */
    private val _pendingImport = MutableStateFlow(false)

    /**
     * Pending JSON survives configuration changes with the ViewModel. It is kept out of the saved-state
     * bundle on purpose (a receipts file can exceed the binder transaction limit), so process death just
     * drops the pending import.
     */
    private var pendingText: String? = null
    val pendingImport: StateFlow<Boolean> = _pendingImport

    val selectedId: StateFlow<Long?> = savedState.getStateFlow(KEY_SELECTED, null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val detail: StateFlow<ReceiptWithItems?> =
      selectedId
        .flatMapLatest { id -> if (id == null) flowOf(null) else repo.observeReceipt(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun select(id: Long?) {
      savedState[KEY_SELECTED] = id
    }

    fun importFile(
      uri: Uri,
      onRead: () -> Unit = {},
    ) {
      viewModelScope.launch {
        val text =
          try {
            reader.readText(uri)
          } catch (e: CancellationException) {
            throw e
          } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
          ) {
            messages.send("Import failed: ${e.message ?: e.javaClass.simpleName}")
            return@launch
          } finally {
            onRead()
          }
        importText(text)
      }
    }

    /**
     * Imports receipts JSON text (picked file, dropped file or dropped text). With more than one account
     * the user first picks which member's receipts these are.
     */
    fun importText(text: String) {
      val list = accounts.value
      if (list.size > 1) {
        pendingText = text
        _pendingImport.value = true
      } else {
        runImport(text, list.firstOrNull()?.id ?: AccountEntity.DEFAULT_ID)
      }
    }

    fun confirmImport(accountId: Long) {
      val text = pendingText
      cancelImport()
      if (text != null) runImport(text, accountId)
    }

    fun cancelImport() {
      pendingText = null
      _pendingImport.value = false
    }

    private fun runImport(
      text: String,
      accountId: Long,
    ) {
      viewModelScope.launch {
        _importing.value = true
        try {
          val head = text.take(4096)
          when {
            // A Price Track export file.
            head.contains("\"price-track-export\"") -> messages.send(importer.importJson(text).message)
            // Amazon "Request Your Data" order history (Retail.OrderHistory CSV).
            head.contains("Order ID") && head.contains("ASIN") -> {
              var items = 0
              var orders = 0
              for (order in AmazonOrderCsv.parse(text)) {
                val date = order.purchaseDate ?: continue
                val (_, added) =
                  repo.addPurchase(
                    PurchaseDraft(
                      store = StoreIds.AMAZON,
                      purchaseDate = date,
                      items = order.lines.map { PurchaseItemDraft(it.name, it.productId, it.idType, it.qty, it.unitPriceCents, it.upc, it.url) },
                      orderId = order.orderId,
                      source = "amazon_csv",
                      online = true,
                    ),
                  )
                if (added > 0) orders++
                items += added
              }
              messages.send("Imported $orders Amazon order${if (orders == 1) "" else "s"} ($items items).")
            }
            else -> {
              val summary = repo.importJson(text, ReceiptSources.JSON_IMPORT, accountId)
              val warning = summary.warnings.firstOrNull()?.let { " $it" }.orEmpty()
              messages.send(summary.message + warning)
            }
          }
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          messages.send("Import failed: ${e.message ?: e.javaClass.simpleName}")
        } finally {
          _importing.value = false
        }
      }
    }

    fun say(message: String) {
      viewModelScope.launch { messages.send(message) }
    }

    fun deleteReceipt(id: Long) {
      viewModelScope.launch {
        repo.deleteReceipt(id)
        if (selectedId.value == id) select(null)
        messages.send("Receipt deleted")
      }
    }

    fun markReturned(itemId: Long) {
      viewModelScope.launch {
        returns.markReturned(itemId)
        messages.send("Marked as returned. No more suggestions for it.")
      }
    }

    fun resolveRefund(
      itemId: Long,
      asReturn: Boolean,
    ) {
      viewModelScope.launch {
        if (asReturn) {
          returns.reviewAsReturn(itemId)
        } else {
          val cents = repo.item(itemId)?.reviewRefundCents ?: 0
          returns.markClaimed(itemId, cents)
        }
        messages.send(if (asReturn) "Marked as returned" else "Moved to History")
      }
    }

    fun undoReturn(itemId: Long) {
      viewModelScope.launch {
        returns.undoReturn(itemId)
        messages.send("Return undone")
      }
    }

    fun deleteItem(id: Long) {
      viewModelScope.launch { repo.deleteItem(id) }
    }

    fun addItem(
      receipt: ReceiptWithItems,
      item: ParsedReceiptItem,
    ) {
      viewModelScope.launch {
        repo.addItem(receipt.receipt.id, receipt.receipt.purchaseDate, item)
        messages.send("Item added")
      }
    }

    private companion object {
      const val KEY_SELECTED = "selected_receipt"
      const val KEY_ACCOUNT = "account_filter"
      const val ALL = -1L
    }
  }
