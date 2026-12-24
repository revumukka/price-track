package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.ReceiptEntity
import com.revanthmukka.pricetrack.data.db.ReceiptItemEntity
import com.revanthmukka.pricetrack.data.db.ReceiptSummary
import com.revanthmukka.pricetrack.data.db.ReceiptWithItems
import com.revanthmukka.pricetrack.domain.ParsedReceipt
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.ReceiptParseResult
import com.revanthmukka.pricetrack.domain.account.AccountIdentity
import com.revanthmukka.pricetrack.domain.account.OwnershipDecision
import com.revanthmukka.pricetrack.domain.account.ReceiptOwnership
import com.revanthmukka.pricetrack.domain.account.StoredReceiptOwner
import com.revanthmukka.pricetrack.domain.purchase.PurchaseDraft
import com.revanthmukka.pricetrack.domain.purchase.PurchaseKeys
import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.Stores
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

data class ImportSummary(
  val imported: Int,
  val duplicates: Int,
  val items: Int,
  val warnings: List<String>,
  /** Receipts that another account had already imported (kept as one row, "also seen in" recorded). */
  val shared: Int = 0,
  /** Shared receipts whose owner changed because the membership card matched this account. */
  val reassigned: Int = 0,
  /** Units marked returned from refund receipts or returned lines. */
  val returned: Int = 0,
  /** Price adjustments found in refund receipts that were already claimed (moved to History). */
  val claimed: Int = 0,
  /** Refunds the user needs to classify. */
  val review: Int = 0,
  /** Receipts in this sync that carry refunds (refund receipts or negative lines). */
  val refundReceipts: Int = 0,
  /** Privacy-safe refund details for Copy diagnostics. */
  val refundDiagnostics: RefundDiagnostics = RefundDiagnostics(),
  /** Refund receipts whose lines couldn't be read (details failed). */
  val unreadRefunds: Int = 0,
) {
  val message: String
    get() =
      buildString {
        append(if (imported == 1) "Imported 1 receipt" else "Imported $imported receipts")
        append(" ($refundReceipts refund${if (refundReceipts == 1) "" else "s"}).")
        if (duplicates > 0) append(" $duplicates already saved.")
        if (claimed > 0) {
          append(" Moved $claimed claimed item${if (claimed == 1) "" else "s"} to History.")
        } else if (refundReceipts == 0 && unreadRefunds == 0) {
          append(" No refunds found.")
        }
        if (unreadRefunds > 0) append(" Couldn't read $unreadRefunds refund receipt${if (unreadRefunds == 1) "" else "s"}.")
        if (returned > 0) append(" $returned returned.")
        if (review > 0) append(" $review to review.")
        if (shared > 0) append(" $shared also under another member.")
      }
}

/** What Copy diagnostics shows about refunds after a sync. No names, barcodes or full item lists. */
data class RefundDiagnostics(
  /** "receiptType/documentType/documentSubType/transactionType" -> count. */
  val documentTypes: Map<String, Int> = emptyMap(),
  val negativeLines: Int = 0,
  val lines: List<RefundLineDiag> = emptyList(),
)

@Singleton
class ReceiptRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val stores: StoreRepository,
    private val returns: ReturnsRepository,
    private val matching: MatchingEngine,
    private val clock: Clock,
  ) {
    private val dao get() = db.receiptDao()

    fun observeSummaries(): Flow<List<ReceiptSummary>> = dao.observeSummaries()

    fun observeReceipt(id: Long): Flow<ReceiptWithItems?> = dao.observeWithItems(id)

    fun observeCount(): Flow<Int> = dao.observeCount()

    suspend fun item(id: Long) = dao.item(id)

    /** Parses Costco GraphQL / exported JSON and imports it with de-duplication. */
    suspend fun importJson(
      raw: String,
      source: String,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): ImportSummary {
      val parsed = withContext(Dispatchers.Default) { ReceiptJsonParser.parse(raw, LocalDate.now(clock)) }
      return importParsed(parsed, source, accountId)
    }

    /**
     * Imports receipts for [accountId]. The same receipt (same barcode / transaction) is kept as one
     * row across accounts: see [ReceiptOwnership] for who owns it and how "also seen in" is recorded.
     */
    suspend fun importParsed(
      result: ReceiptParseResult,
      source: String,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): ImportSummary {
      val now = Instant.now(clock)
      var imported = 0
      var duplicates = 0
      var shared = 0
      var reassigned = 0
      var items = 0
      // Returned lines are applied after every receipt in the file is saved, so a refund listed
      // before its original purchase still finds it.
      val pendingReturns = mutableListOf<Pair<String, List<RefundRequest>>>()
      db.withTransaction {
        val accounts = db.accountDao().all().associate { it.id to AccountIdentity(it.id, it.membershipNumber) }
        val incoming = accounts[accountId] ?: AccountIdentity(accountId, "")
        for (receipt in result.receipts) {
          val stored =
            dao.findOwner(receipt.dedupKey)?.let {
              StoredReceiptOwner(it.id, it.accountId, ReceiptOwnership.decodeSeen(it.alsoSeenIn))
            }
          when (val decision = ReceiptOwnership.decide(stored, incoming, receipt.membershipNumber, accounts)) {
            is OwnershipDecision.Insert -> {
              insert(receipt, source, now, decision.accountId)
              imported++
              items += receipt.items.size
              if (receipt.returns.isNotEmpty()) {
                pendingReturns +=
                  "costco:${receipt.barcode.ifBlank { receipt.dedupKey }}" to
                  receipt.returns.map { r ->
                    RefundRequest(
                      store = StoreIds.COSTCO,
                      date = receipt.purchaseDate,
                      itemNumber = r.itemNumber,
                      name = r.description,
                      qty = r.qty,
                      amountCents = r.amountCents,
                      accountId = decision.accountId,
                      hint = r.hint,
                    )
                  }
              }
            }
            OwnershipDecision.Duplicate -> duplicates++
            is OwnershipDecision.Merge -> {
              dao.updateOwner(decision.receiptId, decision.ownerAccountId, ReceiptOwnership.encodeSeen(decision.alsoSeenIn))
              shared++
              if (decision.ownerAccountId != stored?.accountId) reassigned++
            }
          }
        }
      }
      var returned = 0
      var claimed = 0
      var review = 0
      val lineDiags = mutableListOf<RefundLineDiag>()
      // Suggestions for newly imported purchases exist before their refunds are classified.
      if (pendingReturns.isNotEmpty() && imported > 0) matching.recompute()
      for ((origin, requests) in pendingReturns) {
        val r = returns.applyRefunds(requests, origin, recompute = false)
        returned += r.returnedUnits
        claimed += r.claimed
        review += r.review
        lineDiags += r.lines
      }
      val diagnostics =
        RefundDiagnostics(
          documentTypes = result.receipts.groupingBy { it.documentType.ifBlank { "(none)" } }.eachCount(),
          negativeLines = result.receipts.sumOf { it.returns.size },
          lines = lineDiags.take(MAX_DIAG_LINES),
        )
      val refundReceipts = result.receipts.count { it.isRefund || it.returns.isNotEmpty() }
      if (imported > 0 || claimed > 0) matching.recompute()
      val warnings = result.warnings + result.receipts.flatMap { it.warnings }
      return ImportSummary(
        imported,
        duplicates,
        items,
        warnings.distinct(),
        shared,
        reassigned,
        returned,
        claimed,
        review,
        refundReceipts,
        diagnostics,
        result.unreadRefunds,
      )
    }

    private suspend fun insert(
      receipt: ParsedReceipt,
      source: String,
      now: Instant,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): Long {
      val id =
        dao.insertReceipt(
          ReceiptEntity(
            barcode = receipt.barcode,
            purchaseDate = receipt.purchaseDate,
            warehouseName = receipt.warehouseName,
            warehouseNumber = receipt.warehouseNumber,
            channel = if (receipt.isRefund) "refund" else receipt.channel,
            source = source,
            subtotalCents = receipt.subtotalCents,
            totalCents = receipt.totalCents,
            dedupKey = receipt.dedupKey,
            createdAt = now,
            accountId = accountId,
            membershipNumber = receipt.membershipNumber.take(20),
          ),
        )
      val expires = stores.deadline(StoreIds.COSTCO, receipt.purchaseDate)
      dao.insertItems(receipt.items.map { it.toEntity(id, expires) })
      return id
    }

    /** Manual receipt entry. Returns the new receipt id, or null if an identical receipt exists. */
    suspend fun addManual(
      purchaseDate: LocalDate,
      warehouseName: String,
      warehouseNumber: String,
      barcode: String,
      items: List<ParsedReceiptItem>,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): Long? {
      val receipt =
        ParsedReceipt(
          barcode = barcode.trim(),
          purchaseDate = purchaseDate,
          warehouseName = warehouseName.trim(),
          warehouseNumber = warehouseNumber.trim().trimStart('#'),
          channel = "warehouse",
          subtotalCents = null,
          totalCents = items.sumOf { it.netUnitCents * it.qty },
          items = items,
          warnings = emptyList(),
        )
      val id =
        db.withTransaction {
          if (dao.findIdByDedupKey(receipt.dedupKey) != null) null else insert(receipt, "manual", Instant.now(clock), accountId)
        }
      if (id != null) matching.recompute()
      return id
    }

    suspend fun addItem(
      receiptId: Long,
      purchaseDate: LocalDate,
      item: ParsedReceiptItem,
    ) {
      val store = db.receiptDao().storeOf(receiptId) ?: StoreIds.COSTCO
      dao.insertItem(item.toEntity(receiptId, stores.deadline(store, purchaseDate)).copy(idType = Stores[store]?.primaryIdType ?: IdTypes.OTHER))
      matching.recompute()
    }

    /**
     * Saves a purchase from any store (shared email, link, barcode or manual entry). Purchases are
     * de-duplicated by store + order id + product id: an order that is already saved only gains the
     * items it did not have. Returns the receipt id and how many items were added.
     */
    suspend fun addPurchase(draft: PurchaseDraft): Pair<Long, Int> {
      val now = Instant.now(clock)
      val deadline = stores.deadline(draft.store, draft.purchaseDate)
      val key = PurchaseKeys.dedupKey(draft)
      val result =
        db.withTransaction {
          val existing = dao.findIdByDedupKey(key)
          val receiptId =
            existing ?: dao.insertReceipt(
              ReceiptEntity(
                store = draft.store,
                barcode = draft.orderId.trim(),
                purchaseDate = draft.purchaseDate,
                warehouseName = draft.location.trim(),
                warehouseNumber = "",
                channel = if (draft.online) "online" else "store",
                source = draft.source,
                subtotalCents = null,
                totalCents = draft.totalCents ?: draft.items.sumOf { it.unitPriceCents * it.qty },
                dedupKey = key,
                createdAt = now,
                accountId = draft.accountId,
              ),
            )
          val have = if (existing != null) dao.itemsFor(receiptId).map { PurchaseKeys.itemKey(it.itemNumber, it.description) }.toSet() else emptySet()
          val fresh = draft.items.filter { PurchaseKeys.itemKey(it.productId, it.name) !in have }
          dao.insertItems(
            fresh.map { i ->
              ReceiptItemEntity(
                receiptId = receiptId,
                itemNumber = i.productId.ifBlank { i.upc },
                description = i.name.ifBlank { "Item ${i.productId}" }.take(200),
                qty = i.qty.coerceAtLeast(1),
                unitPriceCents = i.unitPriceCents,
                instantSavingsCents = 0,
                netUnitCents = i.unitPriceCents,
                expiresOn = deadline,
                idType = if (i.productId.isBlank() && i.upc.isNotBlank()) IdTypes.UPC else i.idType,
                upc = i.upc,
                productUrl = i.url.ifBlank { Stores[draft.store]?.productUrl?.invoke(i.productId, i.idType).orEmpty() },
              )
            },
          )
          receiptId to fresh.size
        }
      if (result.second > 0) matching.recompute()
      return result
    }

    suspend fun deleteReceipt(id: Long) {
      dao.deleteReceipt(id)
      matching.recompute()
    }

    suspend fun deleteItem(id: Long) {
      dao.deleteItem(id)
      matching.recompute()
    }

    private fun ParsedReceiptItem.toEntity(
      receiptId: Long,
      expires: LocalDate,
    ) = ReceiptItemEntity(
      receiptId = receiptId,
      itemNumber = itemNumber,
      description = description.ifBlank { "Item $itemNumber" },
      qty = qty,
      unitPriceCents = unitPriceCents,
      instantSavingsCents = instantSavingsCents,
      netUnitCents = netUnitCents,
      expiresOn = expires,
    )
  }

private const val MAX_DIAG_LINES = 40
