package com.revanthmukka.pricetrack.domain.savings

import com.revanthmukka.pricetrack.domain.Money
import java.time.LocalDate
import java.time.YearMonth

/** One adjusted claim: money actually refunded, the day it was resolved and where. */
data class ClaimRecord(
  val refundCents: Long,
  val date: LocalDate,
  val store: String,
  val accountId: Long,
  val warehouse: String,
  val itemName: String,
)

data class MonthTotal(
  val month: YearMonth,
  val cents: Long,
)

/** A breakdown line (one store or one member): money recovered and how many claims. */
data class GroupTotal<K>(
  val key: K,
  val cents: Long,
  val claims: Int,
)

data class SavingsStats(
  val lifetimeCents: Long,
  val thisYearCents: Long,
  val claimCount: Int,
  /** Largest first. */
  val byStore: List<GroupTotal<String>>,
  /** Largest first. */
  val byMember: List<GroupTotal<Long>>,
  /** The last [months] calendar months, oldest first, ending with the current month (zeros included). */
  val months: List<MonthTotal>,
  /** Biggest refunds first. */
  val bestClaims: List<ClaimRecord>,
  /** Distinct (store, warehouse, resolved day) groups: one visit to the counter or one online claim day. */
  val trips: Int,
  val valuePerTripCents: Long,
) {
  val isEmpty: Boolean get() = claimCount == 0
  val last12MonthsCents: Long get() = months.sumOf { it.cents }
  val bestMonth: MonthTotal? get() = months.filter { it.cents > 0 }.maxWithOrNull(compareBy<MonthTotal> { it.cents }.thenBy { it.month })

  companion object {
    const val MONTHS = 12
    const val BEST_CLAIMS = 5

    /**
     * Aggregates adjusted claims into lifetime and calendar-year totals, store and member breakdowns,
     * a monthly series ending at [today]'s month, the top refunds and the value of each claim trip.
     */
    fun of(
      claims: List<ClaimRecord>,
      today: LocalDate,
      months: Int = MONTHS,
      best: Int = BEST_CLAIMS,
    ): SavingsStats {
      val lifetime = claims.sumOf { it.refundCents }
      val thisYear = claims.filter { it.date.year == today.year }.sumOf { it.refundCents }
      val current = YearMonth.from(today)
      val perMonth = claims.groupBy { YearMonth.from(it.date) }.mapValues { (_, list) -> list.sumOf { it.refundCents } }
      val series = (months - 1 downTo 0).map { back -> current.minusMonths(back.toLong()).let { MonthTotal(it, perMonth[it] ?: 0) } }
      val trips = claims.map { TripKey(it.store, it.warehouse.trim().uppercase(), it.date) }.distinct().size
      return SavingsStats(
        lifetimeCents = lifetime,
        thisYearCents = thisYear,
        claimCount = claims.size,
        byStore = groups(claims) { it.store },
        byMember = groups(claims) { it.accountId },
        months = series,
        bestClaims =
          claims
            .filter { it.refundCents > 0 }
            .sortedWith(compareByDescending<ClaimRecord> { it.refundCents }.thenByDescending { it.date }.thenBy { it.itemName })
            .take(best),
        trips = trips,
        valuePerTripCents = if (trips == 0) 0 else Money.divide(lifetime, trips),
      )
    }

    private fun <K : Comparable<K>> groups(
      claims: List<ClaimRecord>,
      key: (ClaimRecord) -> K,
    ): List<GroupTotal<K>> =
      claims
        .groupBy(key)
        .map { (k, list) -> GroupTotal(k, list.sumOf { it.refundCents }, list.size) }
        .sortedWith(compareByDescending<GroupTotal<K>> { it.cents }.thenBy { it.key })

    private data class TripKey(
      val store: String,
      val warehouse: String,
      val date: LocalDate,
    )
  }
}
