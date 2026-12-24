package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.ReturnCandidateRow
import com.revanthmukka.pricetrack.domain.returns.RefundClassifier
import com.revanthmukka.pricetrack.domain.returns.RefundKind
import com.revanthmukka.pricetrack.domain.returns.ReturnCandidate
import com.revanthmukka.pricetrack.domain.returns.ReturnMatcher
import com.revanthmukka.pricetrack.domain.returns.ReturnRequest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** A refund line from a Costco refund receipt or a refund email: a return or a price adjustment. */
data class RefundRequest(
  val store: String,
  val date: LocalDate,
  val itemNumber: String,
  val name: String,
  val qty: Int,
  val amountCents: Long,
  val accountId: Long? = null,
  val orderId: String = "",
  val hint: RefundKind? = null,
)

data class RefundResult(
  val returnedUnits: Int = 0,
  val unmatchedUnits: Int = 0,
  /** Price adjustments found that were already claimed (moved to History). */
  val claimed: Int = 0,
  val claimedCents: Long = 0,
  /** Refunds the user needs to classify (Return or Price adjustment). */
  val review: Int = 0,
)

data class ReturnResult(
  /** Units marked returned. */
  val returnedUnits: Int,
  /** Requested units that matched no purchase. */
  val unmatchedUnits: Int,
)

/**
 * Returned items never get suggestions, reminders or price checks: this marks them (from Costco refund
 * receipts, return emails or the user), closes their open suggestions with the reason "returned", and
 * re-runs matching so partial returns count only the units kept.
 */
@Singleton
class ReturnsRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val matching: MatchingEngine,
    private val clock: Clock,
  ) {
    suspend fun candidates(store: String): List<ReturnCandidateRow> = db.receiptDao().returnCandidates(store)

    /** Applies returns found in a refund receipt or a return email. */
    suspend fun apply(
      requests: List<ReturnRequest>,
      source: String,
      recompute: Boolean = true,
    ): ReturnResult {
      if (requests.isEmpty()) return ReturnResult(0, 0)
      val now = Instant.now(clock)
      var returned = 0
      var unmatched = 0
      db.withTransaction {
        for (request in requests) {
          val rows = db.receiptDao().returnCandidates(request.store)
          val candidates =
            rows.map {
              ReturnCandidate(it.itemId, it.store, it.accountId, it.itemNumber, it.name, it.qty, it.returnedQty, it.purchaseDate, it.orderId)
            }
          val allocations = ReturnMatcher.allocate(request, candidates)
          var covered = 0
          for (a in allocations) {
            val row = rows.first { it.itemId == a.itemId }
            mark(row.itemId, (row.returnedQty + a.qty).coerceAtMost(row.qty), row.qty, now, source)
            covered += a.qty
          }
          returned += covered
          unmatched += (request.qty - covered).coerceAtLeast(0)
        }
      }
      if (recompute && returned > 0) matching.recompute()
      return ReturnResult(returned, unmatched)
    }

    /**
     * Applies refund lines: each is classified (RefundClassifier) against the matching purchase and its
     * open suggestion. Returns are marked returned; price adjustments mark the suggestion claimed
     * ("Detected automatically") and the item claimed so it is never suggested again; unclear ones are
     * flagged for review. An item already claimed is left alone.
     */
    suspend fun applyRefunds(
      requests: List<RefundRequest>,
      source: String,
      recompute: Boolean = true,
    ): RefundResult {
      if (requests.isEmpty()) return RefundResult()
      val now = Instant.now(clock)
      var returned = 0
      var unmatched = 0
      var claimed = 0
      var claimedCents = 0L
      var review = 0
      db.withTransaction {
        for (request in requests) {
          val rows = db.receiptDao().returnCandidates(request.store)
          val candidates =
            rows.map {
              ReturnCandidate(it.itemId, it.store, it.accountId, it.itemNumber, it.name, it.qty, it.returnedQty, it.purchaseDate, it.orderId)
            }
          val asReturn =
            ReturnRequest(request.store, request.date, request.itemNumber, request.name, request.qty, request.accountId, request.orderId)
          val allocations = ReturnMatcher.allocate(asReturn, candidates)
          // For a price adjustment, the purchase with an open suggestion (not yet claimed) comes first.
          val matchedRows = allocations.mapNotNull { a -> rows.firstOrNull { it.itemId == a.itemId } }
          val withOpen =
            matchedRows
              .filter { it.claimedAt == null }
              .firstNotNullOfOrNull { r -> db.adjustmentDao().openForItem(r.itemId)?.let { r to it } }
          val first = withOpen?.first ?: matchedRows.firstOrNull()
          if (first == null) {
            unmatched += request.qty
            continue
          }
          val open = withOpen?.second
          val discount = open?.let { db.dealDao().get(it.dealId)?.discountCents }
          val kind =
            RefundClassifier.classify(
              amountCents = request.amountCents,
              qty = request.qty,
              hint = request.hint,
              paidUnitCents = first.netUnitCents.takeIf { it > 0 },
              openSavingsPerUnitCents = open?.savingsPerUnitCents,
              dealDiscountPerUnitCents = discount,
            )
          when (kind) {
            RefundKind.RETURN -> {
              var covered = 0
              for (a in allocations) {
                val row = rows.first { it.itemId == a.itemId }
                mark(row.itemId, (row.returnedQty + a.qty).coerceAtMost(row.qty), row.qty, now, source)
                covered += a.qty
              }
              returned += covered
              unmatched += (request.qty - covered).coerceAtLeast(0)
            }
            RefundKind.PRICE_ADJUSTMENT -> {
              if (first.claimedAt == null) {
                val at = request.date.atStartOfDay(ZoneId.systemDefault()).toInstant()
                claimItem(first.itemId, request.amountCents, at, now, "detected:$source")
                claimed++
                claimedCents += request.amountCents
              }
            }
            RefundKind.REVIEW -> {
              db.receiptDao().setReviewRefund(first.itemId, request.amountCents, request.qty, source)
              review++
            }
          }
        }
      }
      if (recompute && (returned > 0 || claimed > 0)) matching.recompute()
      return RefundResult(returned, unmatched, claimed, claimedCents, review)
    }

    /**
     * Records a claimed price adjustment for an item: its open suggestion becomes Adjusted (siblings
     * superseded) and the item is marked claimed. "detected:..." sources show "Detected automatically".
     */
    private suspend fun claimItem(
      itemId: Long,
      refundCents: Long,
      at: Instant,
      now: Instant,
      source: String,
    ) {
      val open = db.adjustmentDao().openForItem(itemId)
      if (open != null) {
        db.adjustmentDao().resolveClaimed(open.id, refundCents, at, now, if (source.startsWith("detected")) REASON_DETECTED else "")
        db.adjustmentDao().supersedeSiblings(itemId, open.id, now)
      }
      db.receiptDao().setClaimed(itemId, at, refundCents, source)
      db.receiptDao().setReviewRefund(itemId, null, 0, "")
    }

    /** The user says a refund was a price adjustment (review sheet). */
    suspend fun markClaimed(
      itemId: Long,
      refundCents: Long,
      source: String = SOURCE_MANUAL,
    ) {
      val now = Instant.now(clock)
      db.withTransaction { claimItem(itemId, refundCents, now, now, source) }
      matching.recompute()
    }

    /** The user says a flagged refund was a return. */
    suspend fun reviewAsReturn(itemId: Long) {
      val item = db.receiptDao().item(itemId) ?: return
      db.receiptDao().setReviewRefund(itemId, null, 0, "")
      markReturned(itemId, item.reviewRefundQty.takeIf { it > 0 }, item.reviewRefundSource.ifBlank { SOURCE_MANUAL })
    }

    /** "Mark as returned": [qty] null returns every remaining unit. */
    suspend fun markReturned(
      itemId: Long,
      qty: Int? = null,
      source: String = SOURCE_MANUAL,
    ) {
      val now = Instant.now(clock)
      db.withTransaction {
        val item = db.receiptDao().item(itemId) ?: return@withTransaction
        val newReturned = (item.returnedQty + (qty ?: item.openQty)).coerceIn(0, item.qty)
        mark(itemId, newReturned, item.qty, now, source)
      }
      matching.recompute()
    }

    /** "Undo return": the item counts again and its closed-for-return suggestions come back. */
    suspend fun undoReturn(itemId: Long) {
      val now = Instant.now(clock)
      db.withTransaction {
        db.receiptDao().setReturned(itemId, 0, null, "")
        db.adjustmentDao().reopenAfterUndoReturn(itemId, now)
      }
      matching.recompute()
    }

    private suspend fun mark(
      itemId: Long,
      returnedQty: Int,
      qty: Int,
      now: Instant,
      source: String,
    ) {
      db.receiptDao().setReturned(itemId, returnedQty, now, source)
      if (returnedQty >= qty) db.adjustmentDao().dismissForReturn(itemId, now)
    }

    companion object {
      const val SOURCE_MANUAL = "manual"
      const val SOURCE_EMAIL = "email"
      const val REASON_DETECTED = "detected"
    }
  }
