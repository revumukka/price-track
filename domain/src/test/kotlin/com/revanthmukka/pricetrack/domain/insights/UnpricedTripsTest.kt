package com.revanthmukka.pricetrack.domain.insights

import com.revanthmukka.pricetrack.domain.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Trips whose lines are still $0 "price pending" (synthetic Sam's-style orders): spend comes from the receipt total. */
class UnpricedTripsTest {
  private val today = LocalDate.of(2026, 12, 23)
  private var nextId = 1L

  private fun line(
    item: String,
    desc: String,
    net: Long,
    receipt: Long,
    total: Long? = null,
    qty: Int = 1,
    store: String = "samsclub",
    channel: String = "warehouse",
    account: Long = 1,
  ) = PurchaseLine(
    lineId = nextId++,
    receiptId = receipt,
    date = today.minusDays(receipt),
    store = store,
    channel = channel,
    warehouseName = "SAMPLE TOWN",
    warehouseNumber = "1",
    accountId = account,
    itemNumber = item,
    description = desc,
    qty = qty,
    unitPriceCents = net,
    instantSavingsCents = 0,
    netUnitCents = net,
    receiptTotalCents = total,
  )

  private val categorize = Categorizer(departments = emptyMap())

  private fun stats(lines: List<PurchaseLine>) = SpendingStats.of(lines, lines, categorize::categorize, emptyList(), today)

  @Test
  fun unpriced_trip_counts_its_receipt_total() {
    val lines =
      listOf(
        // Trip 1: $123.45 order, three lines waiting for prices.
        line("name:KS WATER", "KS WTR 40PK", 0, receipt = 1, total = 12_345),
        line("name:BANANAS", "ORG BANANAS", 0, receipt = 1, total = 12_345, qty = 2),
        line("name:PAPER TOWELS", "KS PPR TWL", 0, receipt = 1, total = 12_345),
        // Trip 2: priced lines; its receipt total (with tax) is ignored because every line has a price.
        line("1001", "KS ULF MLK", 1_099, receipt = 2, total = 2_500, store = "costco"),
        line("1002", "KS SHRD CHS", 1_299, receipt = 2, total = 2_500, store = "costco"),
      )
    val s = stats(lines)
    assertEquals(12_345L + 2_398L, s.totalCents)
    assertEquals(2, s.trips)
    assertEquals(Money.divide(12_345L + 2_398L, 2), s.avgBasketCents)
    val unpriced = s.categories.single { it.key == Categories.UNPRICED }
    assertEquals(12_345L, unpriced.cents)
    assertEquals(4, unpriced.count)
    assertEquals(s.totalCents, s.categories.sumOf { it.cents })
    // Trip-level breakdowns use trip spend too.
    assertEquals(s.totalCents, s.byMember.sumOf { it.cents })
    assertEquals(12_345L, s.byWarehouse.filter { it.key.store == "samsclub" }.sumOf { it.cents })
    assertEquals(s.totalCents, s.inStore.cents + s.online.cents)
    assertEquals(s.totalCents, s.months.last().cents)
    // Item lists only show priced items; the rest is counted as waiting.
    assertEquals(listOf("1002", "1001"), s.topItems.map { it.itemNumber })
    assertEquals(3, s.unpricedItems)
  }

  @Test
  fun partly_priced_trip_puts_the_remainder_in_unpriced() {
    val lines =
      listOf(
        line("1001", "KS ULF MLK", 1_000, receipt = 1, total = 5_000),
        line("1002", "KS SHRD CHS", 1_500, receipt = 1, total = 5_000),
        line("name:MYSTERY", "MYSTERY ITEM", 0, receipt = 1, total = 5_000),
      )
    val s = stats(lines)
    assertEquals(5_000L, s.totalCents)
    assertEquals(5_000L - 2_500L, s.categories.single { it.key == Categories.UNPRICED }.cents)
    assertEquals(s.totalCents, s.categories.sumOf { it.cents })
    assertEquals(1, s.unpricedItems)
  }

  @Test
  fun without_a_total_the_priced_lines_count() {
    val lines =
      listOf(
        line("1001", "KS ULF MLK", 1_000, receipt = 1),
        line("name:MYSTERY", "MYSTERY ITEM", 0, receipt = 1),
      )
    val s = stats(lines)
    assertEquals(1_000L, s.totalCents)
    assertTrue(s.categories.none { it.key == Categories.UNPRICED })
    assertEquals(SpendingStats.tripSpend(lines), 1_000L)
    // Fuel lines are never "waiting for a price".
    assertTrue(!line("", "UNLEADED", 0, receipt = 9, channel = "gas").awaitingPrice)
  }
}
