package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.AppliedRefundEntity
import com.revanthmukka.pricetrack.data.db.ReceiptEntity
import com.revanthmukka.pricetrack.data.db.ReceiptItemEntity
import com.revanthmukka.pricetrack.data.db.ReceiptSources
import com.revanthmukka.pricetrack.data.db.ReceiptSummary
import com.revanthmukka.pricetrack.data.db.ReceiptWithItems
import com.revanthmukka.pricetrack.data.db.UnreadRefundEntity
import com.revanthmukka.pricetrack.domain.ParsedReceipt
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.ReceiptParseResult
import com.revanthmukka.pricetrack.domain.account.AccountIdentity
import com.revanthmukka.pricetrack.domain.account.OwnershipDecision
import com.revanthmukka.pricetrack.domain.account.ReceiptOwnership
import com.revanthmukka.pricetrack.domain.account.StoredReceiptOwner
import com.revanthmukka.pricetrack.domain.purchase.PurchaseDraft
import com.revanthmukka.pricetrack.domain.purchase.PurchaseKeys
import com.revanthmukka.pricetrack.domain.receipt.HistoryPlan
import com.revanthmukka.pricetrack.domain.receipt.HistoryPlanner
import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import com.revanthmukka.pricetrack.domain.returns.RefundClassifier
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
  /** Receipts saved earlier that got lines they were missing. */
  val updated: Int = 0,
  /** Which refund receipts couldn't be read (kept for "Possibly claimed?" when batches are combined). */
  val unreadRefundList: List<com.revanthmukka.pricetrack.domain.UnreadRefund> = emptyList(),
) {
  companion object {
    /** One summary for an import saved in several batches. */
    fun combine(parts: List<ImportSummary>): ImportSummary =
      ImportSummary(
        imported = parts.sumOf { it.imported },
        duplicates = parts.sumOf { it.duplicates },
        items = parts.sumOf { it.items },
        warnings = parts.flatMap { it.warnings }.distinct().take(MAX_WARNINGS),
        shared = parts.sumOf { it.shared },
        reassigned = parts.sumOf { it.reassigned },
        returned = parts.sumOf { it.returned },
        claimed = parts.sumOf { it.claimed },
        review = parts.sumOf { it.review },
        refundReceipts = parts.sumOf { it.refundReceipts },
        refundDiagnostics =
          RefundDiagnostics(
            documentTypes = parts.flatMap { it.refundDiagnostics.documentTypes.entries }.groupBy({ it.key }, { it.value }).mapValues { e -> e.value.sum() },
            negativeLines = parts.sumOf { it.refundDiagnostics.negativeLines },
            lines = parts.flatMap { it.refundDiagnostics.lines }.take(MAX_DIAG_LINES),
          ),
        unreadRefunds = parts.flatMap { it.unreadRefundList }.distinctBy { it.barcode }.size,
        updated = parts.sumOf { it.updated },
        unreadRefundList = parts.flatMap { it.unreadRefundList }.distinctBy { it.barcode },
      )

    private const val MAX_WARNINGS = 20
  }

  val message: String
    get() =
      buildString {
        if (updated > 0) {
          append(if (imported == 1) "Imported 1 new receipt" else "Imported $imported new receipts")
          append(", updated $updated")
        } else {
          append(if (imported == 1) "Imported 1 receipt" else "Imported $imported receipts")
        }
        append(" ($refundReceipts refund${if (refundReceipts == 1) "" else "s"}).")
        if (duplicates - updated > 0) append(" ${duplicates - updated} already saved.")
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
      partial: Boolean = false,
    ): ImportSummary {
      val parsed = withContext(Dispatchers.Default) { ReceiptJsonParser.parse(raw, LocalDate.now(clock)) }
      return importParsed(parsed, source, accountId, partial)
    }

    /** How the next sync of [accountId] at [store] pages back, and which receipts it can skip. */
    suspend fun syncPlan(
      accountId: Long,
      store: String = StoreIds.COSTCO,
    ): SyncPlan {
      val account = db.accountDao().get(accountId)
      val latest = if (store == StoreIds.COSTCO) dao.latestCostcoDate(accountId) else dao.latestDate(accountId, store)
      val plan = HistoryPlanner.plan(account?.historyComplete == true, latest, LocalDate.now(clock))
      return SyncPlan(plan, dao.pricedBarcodes(accountId))
    }

    /** Item numbers of [store] purchases still inside their adjustment window, newest first. */
    suspend fun openItemNumbers(store: String): List<String> = dao.openItemNumbers(store, LocalDate.now(clock))

    /** Receipts of [accountId] at [store] whose lines still wait for prices. */
    suspend fun pendingPriceBarcodes(
      accountId: Long,
      store: String,
    ): List<String> = dao.pendingPriceBarcodes(accountId, store)

    fun observeCostcoCounts() = dao.observeCostcoCounts()

    fun observeAccountCounts() = dao.observeAccountCounts()

    suspend fun yearStats(accountId: Long) = dao.yearStats(accountId)

    /** After a batched sync: the refund receipts it couldn't read, for "Possibly claimed?". */
    suspend fun rememberUnread(
      accountId: Long,
      list: List<com.revanthmukka.pricetrack.domain.UnreadRefund>,
    ) = rememberUnreadRefunds(ReceiptParseResult(emptyList(), emptyList(), unreadRefundList = list), accountId, Instant.now(clock))

    /**
     * Imports receipts for [accountId]. The same receipt (same barcode / transaction) is kept as one
     * row across accounts: see [ReceiptOwnership] for who owns it and how "also seen in" is recorded.
     */
    suspend fun importParsed(
      result: ReceiptParseResult,
      source: String,
      accountId: Long = AccountEntity.DEFAULT_ID,
      partial: Boolean = false,
    ): ImportSummary {
      val now = Instant.now(clock)
      var imported = 0
      var duplicates = 0
      var shared = 0
      var reassigned = 0
      val updatedReceipts = mutableSetOf<String>()
      var items = 0
      // Returned lines are applied after every receipt in the file is saved, so a refund listed
      // before its original purchase still finds it.
      val pendingReturns = mutableListOf<PendingRefunds>()
      db.withTransaction {
        val accounts = db.accountDao().all().associate { it.id to AccountIdentity(it.id, it.membershipNumber) }
        val incoming = accounts[accountId] ?: AccountIdentity(accountId, "")
        // Trips the user unchecked on a review step stay out.
        val skipped = db.personDao().skippedReceiptKeys().toSet()
        for (receipt in result.receipts) {
          if (receipt.dedupKey in skipped) continue
          val stored =
            dao.findOwner(receipt.dedupKey)?.let {
              StoredReceiptOwner(it.id, it.accountId, ReceiptOwnership.decodeSeen(it.alsoSeenIn))
            }
          when (val decision = ReceiptOwnership.decide(stored, incoming, receipt.membershipNumber, accounts)) {
            is OwnershipDecision.Insert -> {
              insert(receipt, source, now, decision.accountId)
              imported++
              items += receipt.items.size
              pendingRefunds(receipt, decision.accountId, isNew = true)?.let { pendingReturns += it }
            }
            OwnershipDecision.Duplicate -> {
              duplicates++
              // Saved earlier, maybe without lines: add what was missing, then classify its refunds once.
              if (stored != null) {
                if (mergeLines(stored.receiptId, receipt)) updatedReceipts += receipt.dedupKey
                pendingRefunds(receipt, stored.accountId, isNew = false)?.let { pendingReturns += it }
              }
            }
            is OwnershipDecision.Merge -> {
              dao.updateOwner(decision.receiptId, decision.ownerAccountId, ReceiptOwnership.encodeSeen(decision.alsoSeenIn))
              shared++
              if (decision.ownerAccountId != stored?.accountId) reassigned++
              if (mergeLines(decision.receiptId, receipt)) updatedReceipts += receipt.dedupKey
              pendingRefunds(receipt, decision.ownerAccountId, isNew = false)?.let { pendingReturns += it }
            }
          }
        }
      }
      var returned = 0
      var claimed = 0
      var review = 0
      val lineDiags = mutableListOf<RefundLineDiag>()
      // Suggestions for newly imported purchases exist before their refunds are classified.
      if (pendingReturns.isNotEmpty() && (imported > 0 || updatedReceipts.isNotEmpty())) matching.recompute()
      for (pending in pendingReturns) {
        // Idempotent: a line classified in an earlier sync is listed but never applied again.
        val appliedKeys = if (pending.alreadyApplied) pending.keys.toSet() else dao.appliedRefundKeys(pending.keys).toSet()
        val todo = pending.requests.indices.filter { pending.keys[it] !in appliedKeys }
        pending.requests.indices.filter { it !in todo }.forEach { i ->
          val q = pending.requests[i]
          lineDiags +=
            RefundLineDiag(q.itemNumber.takeLast(3), q.amountCents, q.qty, RefundClassifier.keywordsOf(q.name), "already applied", "classified in an earlier sync", false)
        }
        if (pending.alreadyApplied) dao.insertAppliedRefunds(pending.keys.map { AppliedRefundEntity(it, now) })
        if (todo.isEmpty()) continue
        val r = returns.applyRefunds(todo.map { pending.requests[it] }, pending.origin, recompute = false)
        returned += r.returnedUnits
        claimed += r.claimed
        review += r.review
        lineDiags += r.lines
        // Unmatched lines are tried again next sync (their purchase may not be saved yet).
        val done = todo.filterIndexed { n, _ -> r.lines.getOrNull(n)?.result != "unmatched" }.map { pending.keys[it] }
        dao.insertAppliedRefunds(done.map { AppliedRefundEntity(it, now) })
        if (!pending.isNew && done.isNotEmpty()) updatedReceipts += pending.dedupKey
      }
      val diagnostics =
        RefundDiagnostics(
          documentTypes = result.receipts.groupingBy { it.documentType.ifBlank { "(none)" } }.eachCount(),
          negativeLines = result.receipts.sumOf { it.returns.size },
          lines = lineDiags.take(MAX_DIAG_LINES),
        )
      val refundReceipts = result.receipts.count { it.isRefund || it.returns.isNotEmpty() }
      // A batch of a longer sync leaves this to the end (see rememberUnread).
      if (source == ReceiptSources.COSTCO_SYNC && !partial) rememberUnreadRefunds(result, accountId, now)
      val updated = updatedReceipts.size
      if (imported > 0 || updated > 0 || claimed > 0) matching.recompute()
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
        updated,
        result.unreadRefundList,
      )
    }

    /** One receipt's refund lines, keyed per line for the applied-refunds ledger. */
    private class PendingRefunds(
      val origin: String,
      val requests: List<RefundRequest>,
      val keys: List<String>,
      /** Older versions already classified this receipt's lines (they left their mark on items). */
      val alreadyApplied: Boolean,
      val isNew: Boolean,
      val dedupKey: String,
    )

    private suspend fun pendingRefunds(
      receipt: ParsedReceipt,
      accountId: Long,
      isNew: Boolean,
    ): PendingRefunds? {
      if (receipt.returns.isEmpty()) return null
      val origin = "${receipt.store}:${receipt.barcode.ifBlank { receipt.dedupKey }}"
      val requests =
        receipt.returns.map { r ->
          RefundRequest(
            store = receipt.store,
            date = receipt.purchaseDate,
            itemNumber = r.itemNumber,
            name = r.description,
            qty = r.qty,
            amountCents = r.amountCents,
            accountId = accountId,
            hint = r.hint,
          )
        }
      val keys = receipt.returns.mapIndexed { i, r -> "$origin#$i:${r.itemNumber}:${r.amountCents}:${r.qty}" }
      val marked = !isNew && dao.refundOriginUses(origin, "detected:$origin") > 0 && dao.appliedRefundKeys(keys).isEmpty()
      return PendingRefunds(origin, requests, keys, marked, isNew, receipt.dedupKey)
    }

    /**
     * Adds lines a saved receipt was missing. A receipt saved without amounts (list data only) gets its
     * $0 lines priced and missing lines added; on a refund receipt those $0 lines were never purchases
     * and are removed. Receipts with real prices keep the user's edits. True when anything changed.
     */
    private suspend fun mergeLines(
      receiptId: Long,
      receipt: ParsedReceipt,
    ): Boolean {
      val existing = dao.itemsFor(receiptId)
      var changed = false
      val placeholder = existing.filter { it.unitPriceCents == 0L && it.claimedAt == null && it.returnedQty == 0 }
      if (receipt.isRefund) {
        placeholder.forEach { dao.deleteItem(it.id) }
        return placeholder.isNotEmpty()
      }
      if (receipt.items.isEmpty()) return false
      val incomplete = existing.none { it.unitPriceCents > 0 }
      val pool = placeholder.toMutableList()
      val expires = expiresFor(receipt)
      val added = mutableListOf<ReceiptItemEntity>()
      for (item in receipt.items) {
        val match =
          pool.firstOrNull { it.itemNumber == item.itemNumber }
            // Sam's list lines are keyed by catalog id or name until the detail gives the item number.
            ?: pool.firstOrNull { receipt.store != StoreIds.COSTCO && sameName(it.description, item.description) }
            // Then the words of the names: Jaccard similarity of at least 0.6.
            ?: pool.firstOrNull { receipt.store != StoreIds.COSTCO && similarName(it.description, item.description) }
        if (match != null) {
          pool.remove(match)
          if (item.unitPriceCents > 0) {
            dao.updateItem(
              match.copy(
                // A line read only by name (rendered rows) keeps the id it already had.
                itemNumber = if (item.itemNumber.startsWith("name:")) match.itemNumber else item.itemNumber,
                idType = if (item.itemNumber.startsWith("name:")) match.idType else item.idType ?: Stores[receipt.store]?.primaryIdType ?: match.idType,
                description = item.description.ifBlank { match.description },
                qty = item.qty,
                unitPriceCents = item.unitPriceCents,
                instantSavingsCents = item.instantSavingsCents,
                netUnitCents = item.netUnitCents,
              ),
            )
            changed = true
          }
        } else if (incomplete && existing.none { it.itemNumber == item.itemNumber || (receipt.store != StoreIds.COSTCO && sameName(it.description, item.description)) }) {
          added += item.toEntity(receiptId, expires, receipt.store)
        }
      }
      if (added.isNotEmpty()) {
        dao.insertItems(added)
        changed = true
      }
      return changed
    }

    /** Refund receipts this sync couldn't read; ones already saved with their lines don't count. */
    private suspend fun rememberUnreadRefunds(
      result: ReceiptParseResult,
      accountId: Long,
      now: Instant,
    ) {
      val list = result.unreadRefundList.filter { it.barcode.isNotBlank() }.distinctBy { it.barcode }
      val known = if (list.isEmpty()) emptySet() else dao.existingBarcodes(list.map { it.barcode }).toSet()
      db.withTransaction {
        dao.clearUnreadRefunds(accountId)
        dao.insertUnreadRefunds(
          list.filter { it.barcode !in known }.map { UnreadRefundEntity(accountId, it.barcode, it.date, now) },
        )
      }
    }

    /** Gas has no price adjustments: its window closes on the purchase day (no suggestions or reminders). */
    private suspend fun expiresFor(receipt: ParsedReceipt): LocalDate =
      if (receipt.channel == "gas") receipt.purchaseDate else stores.deadline(receipt.store, receipt.purchaseDate)

    private suspend fun insert(
      receipt: ParsedReceipt,
      source: String,
      now: Instant,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): Long {
      val id =
        dao.insertReceipt(
          ReceiptEntity(
            store = receipt.store,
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
      dao.insertItems(receipt.items.map { it.toEntity(id, expiresFor(receipt), receipt.store) })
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
      store: String = StoreIds.COSTCO,
    ) = ReceiptItemEntity(
      receiptId = receiptId,
      itemNumber = itemNumber,
      description = description.ifBlank { "Item $itemNumber" },
      qty = qty,
      unitPriceCents = unitPriceCents,
      instantSavingsCents = instantSavingsCents,
      netUnitCents = netUnitCents,
      expiresOn = expires,
      department = department,
      fuelQuantity = fuelQuantity,
      fuelPriceMilli = fuelPriceMilli,
      idType = idType ?: Stores[store]?.primaryIdType ?: IdTypes.COSTCO_ITEM,
    )
  }

private const val MAX_DIAG_LINES = 40

private fun similarName(
  a: String,
  b: String,
): Boolean {
  fun words(s: String) = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }.toSet()
  val x = words(a)
  val y = words(b)
  if (x.isEmpty() || y.isEmpty()) return false
  // Jaccard similarity of the words: shared / all distinct >= 0.6.
  return x.intersect(y).size * SIMILAR_DEN >= x.union(y).size * SIMILAR_NUM
}

private const val SIMILAR_NUM = 3
private const val SIMILAR_DEN = 5

private fun sameName(
  a: String,
  b: String,
): Boolean {
  val x = a.lowercase().filter(Char::isLetterOrDigit)
  return x.length >= 3 && x == b.lowercase().filter(Char::isLetterOrDigit)
}

/** A member's next Costco sync: full history or incremental, plus receipts it can skip. */
data class SyncPlan(
  val plan: HistoryPlan,
  val known: List<String>,
)
