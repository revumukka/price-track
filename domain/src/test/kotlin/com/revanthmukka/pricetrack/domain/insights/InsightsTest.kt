package com.revanthmukka.pricetrack.domain.insights

import com.revanthmukka.pricetrack.domain.savings.ClaimRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Insights math on synthetic receipts (no real purchases). */
class InsightsTest {
  private val today = LocalDate.of(2026, 12, 23)
  private var nextId = 1L

  private fun line(
    item: String,
    desc: String,
    date: LocalDate,
    net: Long,
    qty: Int = 1,
    receipt: Long = nextId,
    account: Long = 1,
    store: String = "costco",
    channel: String = "warehouse",
    warehouse: String = "SAMPLE TOWN",
    instant: Long = 0,
    dept: Int? = null,
    gallons: Double? = null,
    priceMilli: Long? = null,
  ) = PurchaseLine(
    lineId = nextId++,
    receiptId = receipt,
    date = date,
    store = store,
    channel = channel,
    warehouseName = warehouse,
    warehouseNumber = "1",
    accountId = account,
    itemNumber = item,
    description = desc,
    qty = qty,
    unitPriceCents = net + instant,
    instantSavingsCents = instant,
    netUnitCents = net,
    department = dept,
    fuelQuantity = gallons,
    fuelPriceMilli = priceMilli,
  )

  // Categorizer

  @Test
  fun keyword_rules_read_costco_abbreviations() {
    val c = Categorizer(departments = emptyMap())
    mapOf(
      "KS PAPER TWL" to Categories.PAPER,
      "ORG BANANAS" to Categories.PRODUCE,
      "KS 2% MILK" to Categories.DAIRY,
      "ROTISSERIE CHKN" to Categories.MEAT,
      "KS BATH TISSUE" to Categories.PAPER,
      "KS PEANUT BUTTER" to Categories.PANTRY,
      "KS ORG CHKN BROTH" to Categories.PANTRY,
      "FRZN CHKN BRST" to Categories.FROZEN,
      "KIRKLAND DOG FOOD" to Categories.PET,
      "HOT DOG COMBO" to Categories.MEAT,
      "KS BABY WIPES" to Categories.BABY,
      "KS SPRING WATER 40PK" to Categories.BEVERAGES,
      "KS CAB SAUV" to Categories.ALCOHOL,
      "TIDE PODS" to Categories.HOUSEHOLD,
      "KS FISH OIL" to Categories.HEALTH,
      "KS TRAIL MIX" to Categories.SNACKS,
      "55IN 4K TV" to Categories.ELECTRONICS,
      "UNLEADED" to Categories.GAS,
      "XYZ 123" to Categories.NEEDS_REVIEW,
    ).forEach { (desc, want) -> assertEquals(desc, want, c.categorize("1", desc)) }
  }

  @Test
  fun overrides_beat_departments_which_beat_keywords() {
    val c =
      Categorizer(
        overrides = mapOf("111" to Categories.SNACKS, Categories.departmentKey(17) to Categories.HOME),
        departments = mapOf(65 to Categories.PRODUCE),
      )
    // Item override wins over everything.
    assertEquals(Categories.SNACKS, c.categorize("111", "ORG BANANAS", 65))
    // Department named by the user beats the bundled map and keywords.
    assertEquals(Categories.HOME, c.categorize("222", "ORG BANANAS", 17))
    // Bundled department map beats keywords.
    assertEquals(Categories.PRODUCE, c.categorize("333", "KS PAPER TWL", 65))
    // Unknown department: keywords first, then Needs review (never a silent Other or "Dept 99").
    assertEquals(Categories.DAIRY, c.categorize("444", "KS 2% MILK", 99))
    assertEquals(Categories.NEEDS_REVIEW, c.categorize("555", "XYZ 123", 99))
    // The user's own Other stays Other.
    assertEquals(Categories.OTHER, Categorizer(overrides = mapOf("556" to Categories.OTHER), departments = emptyMap()).categorize("556", "XYZ 123"))
    // Gas lines are Gas unless the user said otherwise.
    assertEquals(Categories.GAS, c.categorize("666", "REGULAR", null, gas = true))
    assertTrue(c.isOverridden("111", null))
    assertTrue(c.isOverridden("999", 17))
    assertFalse(c.isOverridden("999", 18))
  }

  @Test
  fun department_map_parses_json_and_skips_bad_keys() {
    val map = DepartmentMap.parse("""{"note":"x","departments":{"65":"Produce","abc":"Pet","12":" "}}""")
    assertEquals(mapOf(65 to "Produce"), map)
    // The bundled file loads (and ships no guesses).
    assertTrue(DepartmentMap.builtIn().values.all { it in Categories.ALL })
  }

  // Periods

  @Test
  fun periods_cover_the_expected_days() {
    assertEquals(LocalDate.of(2026, 12, 1)..today, Period(PeriodKind.THIS_MONTH).range(today))
    assertEquals(LocalDate.of(2026, 10, 1)..today, Period(PeriodKind.THREE_MONTHS).range(today))
    assertEquals(LocalDate.of(2026, 1, 1)..today, Period(PeriodKind.THIS_YEAR).range(today))
    assertNull(Period(PeriodKind.ALL_TIME).range(today))
    val a = LocalDate.of(2026, 3, 1)
    val b = LocalDate.of(2026, 2, 1)
    assertEquals(b..a, Period(PeriodKind.CUSTOM, a, b).range(today))
    assertNull(Period(PeriodKind.CUSTOM).range(today))
  }

  @Test
  fun filter_applies_member_store_and_period() {
    val lines =
      listOf(
        line("1", "A", LocalDate.of(2026, 12, 2), 100, account = 1),
        line("2", "B", LocalDate.of(2026, 9, 30), 100, account = 1),
        line("3", "C", LocalDate.of(2026, 12, 3), 100, account = 2),
        line("4", "D", LocalDate.of(2026, 12, 4), 100, store = "target", account = 1),
      )
    val f = InsightsFilter(accountId = 1, store = "costco", period = Period(PeriodKind.THREE_MONTHS))
    assertEquals(listOf("1"), f.apply(lines, today).map { it.itemNumber })
    assertEquals(listOf("1", "2"), f.allTime(lines).map { it.itemNumber })
    assertEquals(4, InsightsFilter(period = Period(PeriodKind.ALL_TIME)).apply(lines, today).size)
    val claims = listOf(ClaimRecord(500, LocalDate.of(2026, 12, 5), "costco", 1, "1", "A"), ClaimRecord(700, LocalDate.of(2026, 12, 5), "costco", 2, "1", "C"))
    assertEquals(listOf(500L), f.claims(claims, today).map { it.refundCents })
  }

  // SpendingStats

  @Test
  fun spending_totals_breakdowns_and_gas_stay_separate() {
    val d1 = LocalDate.of(2026, 12, 2)
    val d2 = LocalDate.of(2026, 11, 20)
    val lines =
      listOf(
        line("10", "KS PAPER TWL", d1, 2000, receipt = 1, instant = 300),
        line("11", "ORG BANANAS", d1, 199, qty = 2, receipt = 1),
        line("10", "KS PAPER TWL", d2, 2100, receipt = 2, account = 2, warehouse = "OTHER TOWN"),
        line("12", "SAMPLE TV", d2, 30000, receipt = 3, channel = "online"),
        line("", "UNLEADED", d1, 4500, receipt = 4, channel = "gas", gallons = 10.0, priceMilli = 3_459),
        line("", "PREMIUM", d2, 2000, receipt = 5, channel = "gas", gallons = 5.0, priceMilli = 3_999),
      )
    val claims = listOf(ClaimRecord(250, d1, "costco", 1, "1", "KS PAPER TWL"))
    val s = SpendingStats.of(lines, lines, Categorizer(departments = emptyMap())::categorize, claims, today)
    // Gas is not in the totals.
    assertEquals(2000L + 398 + 2100 + 30000, s.totalCents)
    assertEquals(3, s.trips)
    assertEquals(11499L, s.avgBasketCents) // 34498 / 3 = 11499.33
    assertEquals(GasSummary(6500, 2, 15.0, 3_639), s.gas) // (10*3459 + 5*3999) / 15 = 3639
    assertEquals(listOf(Categories.ELECTRONICS, Categories.PAPER, Categories.PRODUCE), s.categories.map { it.key })
    assertEquals(2, s.categories.first { it.key == Categories.PRODUCE }.count)
    assertFalse(s.categories.any { it.key == Categories.GAS })
    assertEquals(Slice(true, 30000L, 1), s.online)
    assertEquals(Slice(false, 4498L, 2), s.inStore)
    assertEquals(listOf(1L, 2L), s.byMember.map { it.key })
    assertEquals(WarehouseKey("costco", "", true), s.byWarehouse.first().key)
    assertEquals("SAMPLE TV", s.topItems.first().description)
    assertEquals(listOf("KS PAPER TWL"), s.frequent.map { it.description })
    assertEquals(2050L, s.frequent.first().avgUnitCents)
    assertEquals(300L, s.instantSavingsCents)
    assertEquals(250L, s.recoveredCents)
    assertEquals(550L, s.savingsCents)
    assertEquals(12, s.months.size)
    assertEquals(YearMonth.of(2026, 12), s.months.last().month)
    assertEquals(2398L, s.months.last().cents)
    assertEquals(YearMonth.of(2026, 11), s.bestMonth?.month)
  }

  @Test
  fun gas_without_price_per_gallon_uses_spend_over_gallons() {
    val g = SpendingStats.gas(listOf(line("", "GAS", today, 4000, receipt = 9, channel = "gas", gallons = 12.5)))
    assertEquals(3_200L, g.avgPriceMilli) // $40.00 / 12.5 gal = $3.200
    assertNull(SpendingStats.gas(listOf(line("", "GAS", today, 4000, channel = "gas"))).avgPriceMilli)
  }

  @Test
  fun empty_input_is_empty() {
    val s = SpendingStats.of(emptyList(), emptyList(), { Categories.OTHER }, emptyList(), today)
    assertTrue(s.isEmpty)
    assertEquals(0L, s.avgBasketCents)
    assertNull(s.bestMonth)
  }

  // RepeatPurchases

  @Test
  fun percent_change_rounds_half_up_to_one_decimal() {
    assertEquals(10.0, RepeatPurchases.percentChange(499, 549)!!, 0.0) // 10.02
    assertEquals(0.1, RepeatPurchases.percentChange(2000, 2001)!!, 0.0) // 0.05 -> 0.1
    assertEquals(33.3, RepeatPurchases.percentChange(3, 4)!!, 0.0)
    assertEquals(-16.7, RepeatPurchases.percentChange(1200, 1000)!!, 0.0) // -16.67
    assertNull(RepeatPurchases.percentChange(0, 100))
  }

  @Test
  fun price_history_uses_net_unit_per_day_and_ranks_changes() {
    val lines =
      listOf(
        line("10", "KS PAPER TWL", LocalDate.of(2026, 1, 5), 1999),
        line("10", "KS PAPER TWL", LocalDate.of(2026, 6, 5), 1799, instant = 400),
        line("10", "KS PAPER TWL", LocalDate.of(2026, 12, 5), 2199),
        // Same day, two lines: averaged per unit (3 x 500 + 1 x 700) / 4 = 550.
        line("20", "ORG BANANAS", LocalDate.of(2026, 2, 1), 500, qty = 3),
        line("20", "ORG BANANAS", LocalDate.of(2026, 2, 1), 700),
        line("20", "ORG BANANAS", LocalDate.of(2026, 3, 1), 499),
        line("30", "ONE TIME", LocalDate.of(2026, 3, 1), 100),
        line("", "GAS", LocalDate.of(2026, 3, 1), 4000, channel = "gas"),
        line("", "GAS", LocalDate.of(2026, 4, 1), 4200, channel = "gas"),
      )
    val h = RepeatPurchases.priceHistories(lines).associateBy { it.itemNumber }
    assertEquals(setOf("10", "20"), h.keys)
    val towels = h.getValue("10")
    assertEquals(listOf(1999L, 1799L, 2199L), towels.points.map { it.unitCents })
    assertEquals(10.0, towels.changePct!!, 0.0) // 1999 -> 2199 = 10.005
    assertEquals(LocalDate.of(2026, 6, 5), towels.lowest.date)
    assertEquals(18.2, towels.belowLatestPct!!, 0.0) // 1799 vs 2199 = 18.19
    val bananas = h.getValue("20")
    assertEquals(550L, bananas.first.unitCents)
    assertEquals(-9.3, bananas.changePct!!, 0.0)
    assertEquals(listOf("10"), RepeatPurchases.biggestIncreases(h.values.toList()).map { it.itemNumber })
    assertEquals(listOf("10"), RepeatPurchases.bestPrices(h.values.toList()).map { it.itemNumber })
  }

  @Test
  fun buying_rhythm_needs_three_days_and_uses_the_median_gap() {
    val d = LocalDate.of(2026, 10, 1)
    val lines =
      listOf(
        line("10", "KS PAPER TWL", d, 1999),
        line("10", "KS PAPER TWL", d.plusDays(30), 1999),
        line("10", "KS PAPER TWL", d.plusDays(30), 1999), // same day twice counts once
        line("10", "KS PAPER TWL", d.plusDays(64), 1999),
        line("10", "KS PAPER TWL", d.plusDays(100), 1999),
        line("20", "ORG BANANAS", d, 199),
        line("20", "ORG BANANAS", d.plusDays(7), 199),
      )
    val r = RepeatPurchases.rhythms(lines)
    assertEquals(1, r.size)
    // Gaps 30, 34, 36: median 34.
    assertEquals(34, r[0].everyDays)
    assertEquals(4, r[0].purchases)
    assertEquals(d.plusDays(134), r[0].next)
  }

  @Test
  fun median_of_an_even_count_rounds_half_up() {
    val d = LocalDate.of(2026, 1, 1)
    // Gaps 10 and 15: 12.5 -> 13.
    assertEquals(13, RepeatPurchases.medianIntervalDays(listOf(d, d.plusDays(10), d.plusDays(25))))
    assertNull(RepeatPurchases.medianIntervalDays(listOf(d, d)))
  }

  // CSV

  @Test
  fun csv_quotes_and_defuses_formulas() {
    val lines =
      listOf(
        line("10", "=HYPERLINK(\"x\")", LocalDate.of(2026, 12, 2), 1999, qty = 2, warehouse = "TOWN, NORTH"),
        line("11", "ITEM", LocalDate.of(2026, 12, 1), 500, channel = "online"),
      )
    val csv = InsightsCsv.build(lines, { Categories.OTHER }, { if (it == 1L) "Me" else "?" }, { "Costco" })
    val rows = csv.trimEnd().split("\r\n")
    assertEquals(InsightsCsv.HEADER, rows[0])
    assertEquals("2026-12-01,Costco,online,Me,11,ITEM,Other,1,5.00,5.00", rows[1])
    assertEquals("2026-12-02,Costco,\"TOWN, NORTH\",Me,10,\"'=HYPERLINK(\"\"x\"\")\",Other,2,19.99,39.98", rows[2])
  }
}
