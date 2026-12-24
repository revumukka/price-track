package com.revanthmukka.pricetrack.domain.savings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Savings screen numbers: totals, the monthly series, breakdowns, best claims and trips. */
class SavingsStatsTest {
  private val today = LocalDate.of(2026, 3, 15)

  private fun claim(
    cents: Long,
    date: LocalDate,
    store: String = "costco",
    account: Long = 1,
    warehouse: String = "1001",
    name: String = "ITEM $cents",
  ) = ClaimRecord(cents, date, store, account, warehouse, name)

  @Test
  fun `empty input gives an empty screen with twelve zero months`() {
    val stats = SavingsStats.of(emptyList(), today)
    assertTrue(stats.isEmpty)
    assertEquals(0, stats.lifetimeCents)
    assertEquals(0, stats.thisYearCents)
    assertEquals(0, stats.trips)
    assertEquals(0, stats.valuePerTripCents)
    assertEquals(12, stats.months.size)
    assertTrue(stats.months.all { it.cents == 0L })
    assertTrue(stats.byStore.isEmpty() && stats.byMember.isEmpty() && stats.bestClaims.isEmpty())
    assertNull(stats.bestMonth)
  }

  @Test
  fun `this year stops at the calendar year boundary`() {
    val stats =
      SavingsStats.of(
        listOf(claim(500, LocalDate.of(2025, 12, 31)), claim(700, LocalDate.of(2026, 1, 1)), claim(300, LocalDate.of(2026, 3, 15))),
        today,
      )
    assertEquals(1500, stats.lifetimeCents)
    assertEquals(1000, stats.thisYearCents)
    assertEquals(3, stats.claimCount)
  }

  @Test
  fun `monthly series is the last twelve months oldest first with zero months kept`() {
    val stats =
      SavingsStats.of(
        listOf(
          claim(400, LocalDate.of(2025, 3, 31)), // 13 months back: outside the chart, still lifetime
          claim(200, LocalDate.of(2025, 4, 1)),
          claim(100, LocalDate.of(2026, 1, 5)),
          claim(250, LocalDate.of(2026, 1, 20)),
          claim(50, LocalDate.of(2026, 3, 2)),
        ),
        today,
      )
    assertEquals(YearMonth.of(2025, 4), stats.months.first().month)
    assertEquals(YearMonth.of(2026, 3), stats.months.last().month)
    assertEquals(12, stats.months.size)
    assertEquals(listOf(200L, 0, 0, 0, 0, 0, 0, 0, 0, 350, 0, 50), stats.months.map { it.cents })
    assertEquals(600, stats.last12MonthsCents)
    assertEquals(1000, stats.lifetimeCents)
    assertEquals(YearMonth.of(2026, 1), stats.bestMonth?.month)
  }

  @Test
  fun `trips group by store, warehouse and resolved day`() {
    val day = LocalDate.of(2026, 2, 10)
    val stats =
      SavingsStats.of(
        listOf(
          claim(1000, day, warehouse = "1001"),
          claim(500, day, warehouse = " 1001 "), // same counter visit
          claim(300, day, warehouse = "2002"), // another warehouse the same day
          claim(200, day.plusDays(1), warehouse = "1001"), // same warehouse, next day
          claim(100, day, store = "target", warehouse = ""), // online claim the same day
          claim(150, day, store = "target", warehouse = "", account = 2), // same online claim day, other member
        ),
        today,
      )
    assertEquals(4, stats.trips)
    // 2250 / 4 = 562.5 cents, rounded half up.
    assertEquals(2250, stats.lifetimeCents)
    assertEquals(563, stats.valuePerTripCents)
  }

  @Test
  fun `store and member breakdowns sum per group largest first`() {
    val d = LocalDate.of(2026, 2, 1)
    val stats =
      SavingsStats.of(
        listOf(
          claim(300, d, store = "costco", account = 1),
          claim(900, d, store = "bestbuy", account = 2, warehouse = ""),
          claim(400, d, store = "costco", account = 2),
          claim(100, d, store = "target", account = 1, warehouse = ""),
        ),
        today,
      )
    assertEquals(listOf(GroupTotal("bestbuy", 900, 1), GroupTotal("costco", 700, 2), GroupTotal("target", 100, 1)), stats.byStore)
    assertEquals(listOf(GroupTotal(2L, 1300, 2), GroupTotal(1L, 400, 2)), stats.byMember)
    assertEquals(stats.lifetimeCents, stats.byStore.sumOf { it.cents })
    assertEquals(stats.lifetimeCents, stats.byMember.sumOf { it.cents })
  }

  @Test
  fun `best claims are the five biggest refunds, newest first on ties, zero refunds left out`() {
    val d = LocalDate.of(2026, 1, 1)
    val claims =
      listOf(
        claim(100, d, name = "A"),
        claim(900, d, name = "B"),
        claim(500, d, name = "OLD TIE"),
        claim(500, d.plusDays(3), name = "NEW TIE"),
        claim(700, d, name = "C"),
        claim(50, d, name = "D"),
        claim(0, d, name = "ZERO"),
      )
    val best = SavingsStats.of(claims, today).bestClaims
    assertEquals(listOf("B", "C", "NEW TIE", "OLD TIE", "A"), best.map { it.itemName })
    assertEquals(3, SavingsStats.of(claims.take(3), today, best = 5).bestClaims.size)
  }
}
