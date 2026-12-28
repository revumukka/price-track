package com.revanthmukka.pricetrack.domain.receipt

import java.time.LocalDate

/** How a Costco receipt sync for one member pages back. */
data class HistoryPlan(
  /** "full" pages back through the whole account; "incremental" starts at [since]. */
  val mode: String,
  /** First day an incremental sync asks for (ISO date), blank for a full import. */
  val since: String,
)

object HistoryPlanner {
  const val FULL = "full"
  const val INCREMENTAL = "incremental"

  /** Refunds for recent purchases can arrive weeks later, so incremental syncs overlap by this much. */
  const val OVERLAP_DAYS = 35L

  /**
   * A member's first sync (or "Re-import full history") reads the whole account; later syncs read from
   * the last receipt minus [OVERLAP_DAYS]. A full import that stopped early continues as a full import.
   */
  fun plan(
    historyComplete: Boolean,
    latestReceipt: LocalDate?,
    today: LocalDate,
  ): HistoryPlan {
    if (!historyComplete || latestReceipt == null) return HistoryPlan(FULL, "")
    val since = minOf(latestReceipt, today).minusDays(OVERLAP_DAYS)
    return HistoryPlan(INCREMENTAL, since.toString())
  }
}
