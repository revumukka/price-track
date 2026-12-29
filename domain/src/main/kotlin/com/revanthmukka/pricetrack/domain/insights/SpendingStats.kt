package com.revanthmukka.pricetrack.domain.insights

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.savings.ClaimRecord
import com.revanthmukka.pricetrack.domain.savings.MonthTotal
import java.time.LocalDate
import java.time.YearMonth

/**
 * One kept receipt line (returned units already taken out of [qty]), joined with its receipt.
 * Room reads it straight from the insights query, so the parameter names match the column names.
 */
data class PurchaseLine(
  val lineId: Long,
  val receiptId: Long,
  val date: LocalDate,
  val store: String,
  /** warehouse, online, gas or a store channel (refund receipts are left out). */
  val channel: String,
  val warehouseName: String,
  val warehouseNumber: String,
  val accountId: Long,
  val itemNumber: String,
  val description: String,
  val qty: Int,
  val unitPriceCents: Long,
  /** Per-unit instant savings taken off at the register. */
  val instantSavingsCents: Long,
  /** Per-unit price paid after instant savings. */
  val netUnitCents: Long,
  val department: Int? = null,
  val fuelQuantity: Double? = null,
  /** Fuel price per gallon in thousandths of a dollar. */
  val fuelPriceMilli: Long? = null,
  /** The receipt's own total (Sam's orders list $0 "price pending" lines but a real total); null when unknown. */
  val receiptTotalCents: Long? = null,
) {
  val totalCents: Long get() = netUnitCents * qty
  val online: Boolean get() = channel == CHANNEL_ONLINE

  /** A gas station line (the receipt channel says so, or it carries a fuel quantity). */
  val fuelLine: Boolean get() = channel == CHANNEL_GAS || fuelQuantity != null

  /** A $0 placeholder whose price isn't known yet (not a fuel line; refunds and returns never get here). */
  val awaitingPrice: Boolean get() = unitPriceCents == 0L && netUnitCents == 0L && !fuelLine
  val key: ItemKey get() = ItemKey(store, itemNumber.ifBlank { description.trim().uppercase() })

  companion object {
    const val CHANNEL_ONLINE = "online"
    const val CHANNEL_GAS = "gas"
  }
}

/** An item across purchases: the same item number at the same store (description when there is no number). */
data class ItemKey(
  val store: String,
  val id: String,
)

enum class PeriodKind { THIS_MONTH, THREE_MONTHS, THIS_YEAR, ALL_TIME, CUSTOM }

/** The Insights period. Three months is this calendar month and the two before it. */
data class Period(
  val kind: PeriodKind = PeriodKind.THREE_MONTHS,
  val from: LocalDate? = null,
  val to: LocalDate? = null,
) {
  /** Inclusive date range, or null for all time (and for a custom period without dates). */
  fun range(today: LocalDate): ClosedRange<LocalDate>? =
    when (kind) {
      PeriodKind.THIS_MONTH -> today.withDayOfMonth(1)..today
      PeriodKind.THREE_MONTHS -> today.withDayOfMonth(1).minusMonths(2)..today
      PeriodKind.THIS_YEAR -> today.withDayOfYear(1)..today
      PeriodKind.ALL_TIME -> null
      PeriodKind.CUSTOM -> if (from != null && to != null) minOf(from, to)..maxOf(from, to) else null
    }
}

/** Member, store and period filters. Null member or store means all of them. */
data class InsightsFilter(
  val accountId: Long? = null,
  val store: String? = null,
  val period: Period = Period(),
) {
  private fun owner(
    store: String,
    accountId: Long,
  ) = (this.accountId == null || this.accountId == accountId) && (this.store == null || this.store == store)

  /** Lines for the member and store, any date (for trends, price changes and buying rhythm). */
  fun allTime(lines: List<PurchaseLine>): List<PurchaseLine> =
    if (accountId == null && store == null) lines else lines.filter { owner(it.store, it.accountId) }

  fun apply(
    lines: List<PurchaseLine>,
    today: LocalDate,
  ): List<PurchaseLine> {
    val range = period.range(today)
    return allTime(lines).let { list -> if (range == null) list else list.filter { it.date in range } }
  }

  fun claims(
    claims: List<ClaimRecord>,
    today: LocalDate,
  ): List<ClaimRecord> {
    val range = period.range(today)
    return claims.filter { owner(it.store, it.accountId) && (range == null || it.date in range) }
  }
}

/** A breakdown line: money spent and a count (trips for members and warehouses, units for categories). */
data class Slice<K>(
  val key: K,
  val cents: Long,
  val count: Int,
)

/** Where the money went: an in-store warehouse (by name) or the store's website. */
data class WarehouseKey(
  val store: String,
  val name: String,
  val online: Boolean,
)

data class GasSummary(
  val cents: Long = 0,
  val fillUps: Int = 0,
  val gallons: Double = 0.0,
  /** Average price per gallon in thousandths of a dollar, weighted by gallons; null without fuel data. */
  val avgPriceMilli: Long? = null,
)

/** Money spent on one item: total, units, trips (distinct receipts) and the average price per unit. */
data class ItemTotal(
  val key: ItemKey,
  val itemNumber: String,
  val description: String,
  val cents: Long,
  val qty: Int,
  val trips: Int,
) {
  val avgUnitCents: Long get() = if (qty <= 0) 0 else Money.divide(cents, qty)
}

/**
 * Spending for the filtered lines. Gas is kept apart: it is only in [gas], never in the totals,
 * trips, categories, breakdowns, items or the monthly trend.
 */
data class SpendingStats(
  val totalCents: Long,
  val trips: Int,
  val avgBasketCents: Long,
  /** Largest first. */
  val byMember: List<Slice<Long>>,
  /** Largest first. */
  val byWarehouse: List<Slice<WarehouseKey>>,
  val inStore: Slice<Boolean>,
  val online: Slice<Boolean>,
  val gas: GasSummary,
  /** Largest first; count is units bought. */
  val categories: List<Slice<String>>,
  /** Most money first. */
  val topItems: List<ItemTotal>,
  /** Bought on two or more trips, most trips first. */
  val frequent: List<ItemTotal>,
  /** The last 12 calendar months ending with this month, oldest first (zeros included). */
  val months: List<MonthTotal>,
  /** Instant savings taken off at the register (per-unit savings times units kept). */
  val instantSavingsCents: Long,
  /** Price adjustments refunded (adjusted claims). */
  val recoveredCents: Long,
  /** Distinct items on trips in the period still waiting for a price (left out of item lists). */
  val unpricedItems: Int = 0,
) {
  val isEmpty: Boolean get() = trips == 0 && gas.fillUps == 0
  val savingsCents: Long get() = instantSavingsCents + recoveredCents
  val last12MonthsCents: Long get() = months.sumOf { it.cents }
  val bestMonth: MonthTotal? get() = months.filter { it.cents > 0 }.maxWithOrNull(compareBy<MonthTotal> { it.cents }.thenBy { it.month })

  companion object {
    const val MONTHS = 12

    /**
     * [lines] are the purchases in the period; [trendLines] the same member and store for any date
     * (the monthly trend always covers the last 12 months). [categoryOf] is usually a [Categorizer].
     */
    fun of(
      lines: List<PurchaseLine>,
      trendLines: List<PurchaseLine>,
      categoryOf: (PurchaseLine) -> String,
      claims: List<ClaimRecord>,
      today: LocalDate,
    ): SpendingStats {
      val categories = HashMap<Long, String>(lines.size)

      fun category(l: PurchaseLine) = categories.getOrPut(l.lineId) { categoryOf(l) }
      val (gasLines, shop) = lines.partition { category(it) == Categories.GAS }
      val shopTrips = trips(shop)
      val total = shopTrips.sumOf { it.spend }
      val trips = shopTrips.size
      val (onlineTrips, storeTrips) = shopTrips.partition { it.first.online }
      val current = YearMonth.from(today)
      val perMonth =
        trips(trendLines.filter { categoryOf(it) != Categories.GAS })
          .groupBy { YearMonth.from(it.first.date) }
          .mapValues { (_, t) -> t.sumOf { it.spend } }
      // Item-level numbers only trust priced lines; the rest of each trip's spend is "Unpriced".
      val (waiting, priced) = shop.partition { it.awaitingPrice }
      val items = priced.groupBy { it.key }.map { (key, l) -> itemTotal(key, l) }
      val unpriced = shopTrips.sumOf { (it.spend - it.pricedCents).coerceAtLeast(0) }
      val categorySlices =
        (slices(priced, ::category) { l -> l.sumOf { it.qty } } + listOfNotNull(Slice(Categories.UNPRICED, unpriced, waiting.sumOf { it.qty }).takeIf { unpriced > 0 }))
          .sortedWith(compareByDescending<Slice<String>> { it.cents }.thenBy { it.key })
      return SpendingStats(
        totalCents = total,
        trips = trips,
        avgBasketCents = if (trips == 0) 0 else Money.divide(total, trips),
        byMember = tripSlices(shopTrips) { it.accountId },
        byWarehouse = tripSlices(shopTrips) { WarehouseKey(it.store, if (it.online) "" else it.warehouseName.trim(), it.online) },
        inStore = Slice(false, storeTrips.sumOf { it.spend }, storeTrips.size),
        online = Slice(true, onlineTrips.sumOf { it.spend }, onlineTrips.size),
        gas = gas(gasLines),
        categories = categorySlices,
        topItems = items.sortedWith(compareByDescending<ItemTotal> { it.cents }.thenBy { it.description }),
        frequent =
          items
            .filter { it.trips >= 2 }
            .sortedWith(compareByDescending<ItemTotal> { it.trips }.thenByDescending { it.qty }.thenByDescending { it.cents }.thenBy { it.description }),
        months = (MONTHS - 1 downTo 0).map { back -> current.minusMonths(back.toLong()).let { MonthTotal(it, perMonth[it] ?: 0) } },
        instantSavingsCents = lines.sumOf { it.instantSavingsCents * it.qty },
        recoveredCents = claims.sumOf { it.refundCents },
        unpricedItems = waiting.mapTo(HashSet()) { it.key }.size,
      )
    }

    /** One receipt: its first line (for date, store, member, channel), what it cost, and its priced lines' sum. */
    private class Trip(
      val first: PurchaseLine,
      val spend: Long,
      val pricedCents: Long,
    )

    /**
     * A trip costs the sum of its lines, or the receipt total when some line is still waiting for a
     * price (and the receipt has a total).
     */
    fun tripSpend(lines: List<PurchaseLine>): Long {
      val priced = lines.filter { !it.awaitingPrice }.sumOf { it.totalCents }
      val receiptTotal = lines.firstNotNullOfOrNull { it.receiptTotalCents }
      return if (receiptTotal != null && lines.any { it.awaitingPrice }) receiptTotal else priced
    }

    private fun trips(lines: List<PurchaseLine>): List<Trip> =
      lines.groupBy { it.receiptId }.map { (_, l) -> Trip(l.first(), tripSpend(l), l.filter { !it.awaitingPrice }.sumOf { it.totalCents }) }

    private fun <K> tripSlices(
      trips: List<Trip>,
      key: (PurchaseLine) -> K,
    ): List<Slice<K>> =
      trips
        .groupBy { key(it.first) }
        .map { (k, t) -> Slice(k, t.sumOf { it.spend }, t.size) }
        .sortedWith(compareByDescending<Slice<K>> { it.cents }.thenBy { it.key.toString() })

    private fun List<PurchaseLine>.distinctTrips(): Int = mapTo(HashSet()) { it.receiptId }.size

    /** Latest description wins (receipts sometimes reword an item). */
    fun itemTotal(
      key: ItemKey,
      lines: List<PurchaseLine>,
    ): ItemTotal {
      val latest = lines.maxWith(compareBy<PurchaseLine> { it.date }.thenBy { it.lineId })
      return ItemTotal(key, latest.itemNumber, latest.description, lines.sumOf { it.totalCents }, lines.sumOf { it.qty }, lines.distinctTrips())
    }

    private fun <K> slices(
      lines: List<PurchaseLine>,
      key: (PurchaseLine) -> K,
      count: (List<PurchaseLine>) -> Int,
    ): List<Slice<K>> =
      lines
        .groupBy(key)
        .map { (k, l) -> Slice(k, l.sumOf { it.totalCents }, count(l)) }
        .sortedWith(compareByDescending<Slice<K>> { it.cents }.thenBy { it.key.toString() })

    fun gas(lines: List<PurchaseLine>): GasSummary {
      if (lines.isEmpty()) return GasSummary()
      val fuel = lines.filter { (it.fuelQuantity ?: 0.0) > 0.0 }
      val gallons = fuel.sumOf { it.fuelQuantity ?: 0.0 }
      val priced = fuel.filter { it.fuelPriceMilli != null }
      val pricedGallons = priced.sumOf { it.fuelQuantity!! }
      val avg =
        when {
          pricedGallons > 0 -> Math.round(priced.sumOf { it.fuelQuantity!! * it.fuelPriceMilli!! } / pricedGallons)
          // No price per gallon on the receipt: money spent / gallons, in thousandths.
          gallons > 0 -> Math.round(fuel.sumOf { it.totalCents } * 10.0 / gallons)
          else -> null
        }
      return GasSummary(lines.sumOf { it.totalCents }, lines.distinctTrips(), gallons, avg)
    }
  }
}
