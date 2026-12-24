package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.ReturnCandidateRow
import com.revanthmukka.pricetrack.domain.returns.ReturnCandidate
import com.revanthmukka.pricetrack.domain.returns.ReturnMatcher
import com.revanthmukka.pricetrack.domain.returns.ReturnRequest
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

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
    }
  }
