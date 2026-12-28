package com.revanthmukka.pricetrack.domain.insights

import com.revanthmukka.pricetrack.domain.Money
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The price paid per unit on one day (after instant savings; averaged over that day's lines). */
data class PricePoint(
  val date: LocalDate,
  val unitCents: Long,
)

/** An item bought on two or more days: its prices, oldest first. */
data class PriceHistory(
  val key: ItemKey,
  val itemNumber: String,
  val description: String,
  val points: List<PricePoint>,
) {
  val first: PricePoint get() = points.first()
  val latest: PricePoint get() = points.last()

  /** Lowest price paid (the earliest day when it repeats). */
  val lowest: PricePoint get() = points.minWith(compareBy<PricePoint> { it.unitCents }.thenBy { it.date })

  /** First to latest price, in percent (one decimal); null when the first price is zero. */
  val changePct: Double? get() = RepeatPurchases.percentChange(first.unitCents, latest.unitCents)

  /** How far the lowest price sits under the latest one, in percent (one decimal, positive). */
  val belowLatestPct: Double? get() = RepeatPurchases.percentChange(latest.unitCents, lowest.unitCents)?.let { -it }
}

/** "You buy it about every [everyDays] days, next around [next]." */
data class Rhythm(
  val key: ItemKey,
  val itemNumber: String,
  val description: String,
  /** Distinct purchase days. */
  val purchases: Int,
  val everyDays: Int,
  val last: LocalDate,
  val next: LocalDate,
)

object RepeatPurchases {
  /** Buying rhythm needs this many distinct purchase days. */
  const val MIN_RHYTHM_PURCHASES = 3

  /** Price history for every item bought on two or more distinct days (gas excluded). */
  fun priceHistories(lines: List<PurchaseLine>): List<PriceHistory> =
    lines
      .filter { !it.fuelLine && it.qty > 0 }
      .groupBy { it.key }
      .mapNotNull { (key, l) ->
        val points =
          l
            .groupBy { it.date }
            .map { (date, day) -> PricePoint(date, Money.divide(day.sumOf { it.totalCents }, day.sumOf { it.qty })) }
            .sortedBy { it.date }
        if (points.size < 2) return@mapNotNull null
        val latest = l.maxWith(compareBy<PurchaseLine> { it.date }.thenBy { it.lineId })
        PriceHistory(key, latest.itemNumber, latest.description, points)
      }

  /** Items whose latest price is above the first one, biggest percent first. */
  fun biggestIncreases(histories: List<PriceHistory>): List<PriceHistory> =
    histories
      .filter { (it.changePct ?: 0.0) > 0.0 }
      .sortedWith(compareByDescending<PriceHistory> { it.changePct }.thenByDescending { it.latest.unitCents - it.first.unitCents }.thenBy { it.description })

  /** Items you once got for less than the latest price, biggest saving (percent) first. */
  fun bestPrices(histories: List<PriceHistory>): List<PriceHistory> =
    histories
      .filter { it.lowest.unitCents < it.latest.unitCents && (it.belowLatestPct ?: 0.0) > 0.0 }
      .sortedWith(compareByDescending<PriceHistory> { it.belowLatestPct }.thenBy { it.description })

  /** Items bought on [MIN_RHYTHM_PURCHASES]+ distinct days, the soonest next purchase first. */
  fun rhythms(lines: List<PurchaseLine>): List<Rhythm> =
    lines
      .filter { !it.fuelLine && it.qty > 0 }
      .groupBy { it.key }
      .mapNotNull { (key, l) ->
        val dates = l.map { it.date }.distinct().sorted()
        if (dates.size < MIN_RHYTHM_PURCHASES) return@mapNotNull null
        val every = medianIntervalDays(dates) ?: return@mapNotNull null
        val latest = l.maxWith(compareBy<PurchaseLine> { it.date }.thenBy { it.lineId })
        Rhythm(key, latest.itemNumber, latest.description, dates.size, every, dates.last(), dates.last().plusDays(every.toLong()))
      }.sortedWith(compareBy<Rhythm> { it.next }.thenBy { it.description })

  /** Median days between consecutive distinct dates (an even count averages the middle two, rounded half up). */
  fun medianIntervalDays(dates: List<LocalDate>): Int? {
    val days = dates.distinct().sorted()
    if (days.size < 2) return null
    val gaps = days.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }.sorted()
    val mid = gaps.size / 2
    val median = if (gaps.size % 2 == 1) BigDecimal(gaps[mid]) else BigDecimal(gaps[mid - 1] + gaps[mid]).divide(BigDecimal(2), 0, RoundingMode.HALF_UP)
    return median.toInt()
  }

  /** (to - from) / from in percent, one decimal, rounded half up; null when [from] isn't positive. */
  fun percentChange(
    from: Long,
    to: Long,
  ): Double? {
    if (from <= 0) return null
    return BigDecimal(to - from).multiply(BigDecimal(100)).divide(BigDecimal(from), 1, RoundingMode.HALF_UP).toDouble()
  }
}
