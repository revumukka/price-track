package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.match.Matcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

data class DashboardSummary(
  val readyCents: Long,
  val readyCount: Int,
  val expiringSoonCount: Int,
  val upcomingCount: Int,
  val soonestExpiry: LocalDate?,
  /** Excluded from the total until the user answers "Possibly claimed?". */
  val possiblyClaimedCount: Int = 0,
)

/** Counts toward "Ready to claim": eligible and not waiting on "Possibly claimed?". */
val AdjustmentRow.isReady: Boolean get() = status == AdjustmentStatus.ELIGIBLE && !possiblyClaimed

fun AdjustmentRow.daysLeft(today: LocalDate): Long = ChronoUnit.DAYS.between(today, expiresOn)

@Singleton
class AdjustmentRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val matching: MatchingEngine,
    private val clock: Clock,
  ) {
    private val dao get() = db.adjustmentDao()

    /** One best open suggestion per receipt item, soonest-expiring first. */
    fun observeBestOpen(): Flow<List<AdjustmentRow>> =
      dao.observeOpen().map { rows ->
        Matcher
          .pickBestPerItem(rows, { it.receiptItemId }, { Triple(it.status, it.matchType, it.totalSavingsCents) })
          .sortedWith(compareBy<AdjustmentRow>({ it.status != AdjustmentStatus.ELIGIBLE }, { it.expiresOn }, { -it.totalSavingsCents }))
      }

    fun observeHistory(): Flow<List<AdjustmentRow>> = dao.observeHistory()

    fun observeLifetimeSaved(): Flow<Long> = dao.observeLifetimeSaved()

    suspend fun currentBestOpen(): List<AdjustmentRow> = observeBestOpen().first()

    suspend fun markAdjusted(
      id: Long,
      refundCents: Long,
    ) = resolve(id, AdjustmentStatus.ADJUSTED, refundCents)

    suspend fun dismiss(id: Long) = resolve(id, AdjustmentStatus.DISMISSED, null)

    /** "Not yet" on "Possibly claimed?": stop asking until a newer unread refund shows up. */
    suspend fun notYetClaimed(row: AdjustmentRow) {
      val latest = db.receiptDao().latestUnreadRefund(row.accountId) ?: return
      dao.ackClaimCheck(row.receiptItemId, latest)
    }

    private suspend fun resolve(
      id: Long,
      status: AdjustmentStatus,
      refundCents: Long?,
    ) {
      val now = Instant.now(clock)
      db.withTransaction {
        val row = dao.get(id) ?: return@withTransaction
        dao.resolve(id, status, refundCents, now)
        dao.supersedeSiblings(row.receiptItemId, id, now)
        // A claimed adjustment is recorded on the item too, so it is never suggested again.
        if (status == AdjustmentStatus.ADJUSTED) {
          db.receiptDao().setClaimed(row.receiptItemId, now, refundCents, ReturnsRepository.SOURCE_MANUAL)
        }
      }
    }

    /** Restores the suggestion and every sibling it superseded, then refreshes statuses. */
    suspend fun reopen(id: Long) {
      db.withTransaction {
        // The item's claim goes too, so it can be suggested again.
        dao.get(id)?.let { db.receiptDao().setClaimed(it.receiptItemId, null, null, "") }
        dao.reopen(id, Instant.now(clock))
      }
      matching.recompute()
    }

    companion object {
      fun summarize(
        rows: List<AdjustmentRow>,
        today: LocalDate,
        expiringSoonDays: Int,
      ): DashboardSummary {
        val eligible = rows.filter { it.isReady }
        return DashboardSummary(
          readyCents = eligible.sumOf { it.totalSavingsCents },
          readyCount = eligible.size,
          expiringSoonCount = eligible.count { it.daysLeft(today) <= expiringSoonDays },
          upcomingCount = rows.count { it.status == AdjustmentStatus.UPCOMING },
          soonestExpiry = eligible.minOfOrNull { it.expiresOn },
          possiblyClaimedCount = rows.count { it.status == AdjustmentStatus.ELIGIBLE && it.possiblyClaimed },
        )
      }
    }
  }
