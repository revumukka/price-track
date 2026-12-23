package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.match.ExistingAdjustment
import com.revanthmukka.pricetrack.domain.match.MatchDeal
import com.revanthmukka.pricetrack.domain.match.MatchItem
import com.revanthmukka.pricetrack.domain.match.Matcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MatcherTest {
  private val today = LocalDate.of(2026, 12, 10)

  private fun item(
    id: Long = 1,
    number: String = "1648210",
    desc: String = "HUGGIES PLUS SZ4",
    qty: Int = 1,
    unit: Long = 4999,
    inst: Long = 0,
    bought: LocalDate = LocalDate.of(2026, 12, 1),
  ) = MatchItem(id, number, desc, qty, unit, inst, bought, bought.plusDays(30))

  private fun deal(
    id: Long = 10,
    number: String = "1648210",
    title: String = "Huggies Diapers",
    type: PromoType = PromoType.AMOUNT_OFF,
    off: Long? = 1000,
    price: Long? = null,
    start: LocalDate = LocalDate.of(2026, 12, 5),
    end: LocalDate? = LocalDate.of(2026, 12, 20),
    limit: Int? = null,
    mode: MatchMode = MatchMode.EXACT,
    keywords: Set<String> = emptySet(),
  ) = MatchDeal(id, number, title, type, off, price, start, end, limit, mode, keywords)

  @Test
  fun `amount off savings use exact cents`() {
    val s = Matcher.computeSavings(item(qty = 2), deal())
    assertEquals(1000L, s.perUnitCents)
    assertEquals(2000L, s.totalCents)
    assertEquals(3999L, s.estimatedSaleCents)
  }

  @Test
  fun `instant savings already applied reduce the refund`() {
    val s = Matcher.computeSavings(item(inst = 300), deal(off = 500))
    assertEquals(200L, s.perUnitCents)
  }

  @Test
  fun `amount off is capped at the net unit price paid`() {
    val s = Matcher.computeSavings(item(unit = 799, inst = 100), deal(off = 1000))
    assertEquals(699L, s.perUnitCents)
    assertEquals(0L, s.estimatedSaleCents)
  }

  @Test
  fun `fixed price savings are net unit minus promo price`() {
    val s = Matcher.computeSavings(item(unit = 2499, inst = 200), deal(type = PromoType.FIXED_PRICE, off = null, price = 1999))
    assertEquals(300L, s.perUnitCents)
    assertEquals(1999L, s.estimatedSaleCents)
    assertEquals(0L, Matcher.computeSavings(item(unit = 1999), deal(type = PromoType.FIXED_PRICE, off = null, price = 2099)).totalCents)
  }

  @Test
  fun `quantity limit caps the qualifying units`() {
    val s = Matcher.computeSavings(item(qty = 5, unit = 1000), deal(off = 333, limit = 2))
    assertEquals(333L, s.perUnitCents)
    assertEquals(666L, s.totalCents)
  }

  @Test
  fun `half up division to cents`() {
    assertEquals(501L, Money.divide(1001, 2))
    assertEquals(333L, Money.divide(1000, 3))
    assertEquals(1234L, Money.parseCents("$12.335"))
    assertEquals(1234L, Money.parseCents("12.34"))
    assertEquals(123456L, Money.parseCents("$1,234.56"))
    assertEquals("$1,234.56", Money.format(123456))
  }

  @Test
  fun `no bare prefix match but corroborated prefix match is allowed`() {
    val index = Matcher.DealIndex(listOf(deal(number = "1648299", title = "Dyson V10 Vacuum")))
    assertTrue(Matcher.candidates(item(), index).isEmpty())
    val index2 = Matcher.DealIndex(listOf(deal(number = "1648299", title = "Huggies Snug & Dry")))
    assertEquals(MatchType.PREFIX, Matcher.candidates(item(), index2).single().second)
  }

  @Test
  fun `keyword matches for item numbers vary cards`() {
    val kw = deal(id = 11, number = "VAR", title = "Huggies Diapers", mode = MatchMode.KEYWORD, keywords = setOf("huggies"))
    assertTrue(Matcher.keywordMatches(item(number = "1111111", desc = "HUGGIES SZ5 DIAPERS"), kw))
    assertFalse(Matcher.keywordMatches(item(number = "1111111", desc = "PAMPERS SZ5 DIAPERS"), kw))
    // A SKU left inside the OCR title constrains the match
    val withSku = kw.copy(title = "Huggies Diapers 1648210")
    assertTrue(Matcher.keywordMatches(item(number = "1648210", desc = "HUGGIES SZ4"), withSku))
    assertFalse(Matcher.keywordMatches(item(number = "1648211", desc = "HUGGIES SZ4"), withSku))
  }

  @Test
  fun `exact beats prefix and keyword tiers`() {
    val index =
      Matcher.DealIndex(
        listOf(
          deal(id = 1),
          deal(id = 2, number = "1648299", title = "Huggies Snug"),
          deal(id = 3, number = "VAR", mode = MatchMode.KEYWORD, keywords = setOf("huggies")),
        ),
      )
    assertEquals(listOf(1L), Matcher.candidates(item(), index).map { it.first.id })
  }

  @Test
  fun `plan creates statuses and respects the adjustment window`() {
    val items = listOf(item(id = 1), item(id = 2, number = "2222222", desc = "TIDE PODS"))
    val deals =
      listOf(
        deal(id = 10),
        deal(id = 20, number = "2222222", title = "Tide Pods", start = LocalDate.of(2026, 12, 15), end = LocalDate.of(2026, 12, 25)),
        deal(id = 30, number = "1648210", start = LocalDate.of(2027, 2, 1), end = LocalDate.of(2027, 2, 20)), // after window
      )
    val plan = Matcher.plan(items, deals, emptyList(), today, minSavingsCents = 1)
    assertEquals(2, plan.upserts.size)
    assertEquals(AdjustmentStatus.ELIGIBLE, plan.upserts.first { it.dealId == 10L }.status)
    assertEquals(AdjustmentStatus.UPCOMING, plan.upserts.first { it.dealId == 20L }.status)
    assertEquals(1, plan.newlyEligible)
  }

  @Test
  fun `minimum savings threshold filters small refunds`() {
    val plan = Matcher.plan(listOf(item()), listOf(deal(off = 50)), emptyList(), today, minSavingsCents = 100)
    assertTrue(plan.upserts.isEmpty())
  }

  @Test
  fun `adjusted items never get new suggestions and resolved rows are kept`() {
    val existing =
      listOf(
        ExistingAdjustment(100, itemId = 1, dealId = 10, status = AdjustmentStatus.ADJUSTED),
        ExistingAdjustment(101, itemId = 1, dealId = 11, status = AdjustmentStatus.DISMISSED),
      )
    val deals = listOf(deal(id = 10), deal(id = 12, off = 2000))
    val plan = Matcher.plan(listOf(item()), deals, existing, today, 1)
    assertTrue(plan.upserts.isEmpty())
    assertTrue(plan.deleteIds.isEmpty())
  }

  @Test
  fun `stale open suggestions are deleted and dismissed ones are not resurrected`() {
    val existing =
      listOf(
        ExistingAdjustment(200, itemId = 1, dealId = 99, status = AdjustmentStatus.ELIGIBLE), // deal no longer matches
        ExistingAdjustment(201, itemId = 1, dealId = 10, status = AdjustmentStatus.DISMISSED),
      )
    val plan = Matcher.plan(listOf(item()), listOf(deal(id = 10)), existing, today, 1)
    assertEquals(listOf(200L), plan.deleteIds)
    assertTrue(plan.upserts.isEmpty())
  }

  @Test
  fun `expired promos are not created for new items but existing rows expire`() {
    val old = deal(id = 10, start = LocalDate.of(2026, 11, 20), end = LocalDate.of(2026, 12, 3))
    assertTrue(Matcher.plan(listOf(item()), listOf(old), emptyList(), today, 1).upserts.isEmpty())
    val existing = listOf(ExistingAdjustment(300, 1, 10, AdjustmentStatus.ELIGIBLE))
    val plan = Matcher.plan(listOf(item()), listOf(old), existing, today, 1)
    assertEquals(AdjustmentStatus.EXPIRED, plan.upserts.single().status)
    assertEquals(1, plan.newlyExpired)
  }

  @Test
  fun `best suggestion per item prefers eligible then exact then savings`() {
    data class Row(
      val item: Long,
      val status: AdjustmentStatus,
      val type: MatchType,
      val total: Long,
    )
    val rows =
      listOf(
        Row(1, AdjustmentStatus.ELIGIBLE, MatchType.KEYWORD, 900),
        Row(1, AdjustmentStatus.ELIGIBLE, MatchType.EXACT, 500),
        Row(1, AdjustmentStatus.UPCOMING, MatchType.EXACT, 2000),
        Row(2, AdjustmentStatus.ELIGIBLE, MatchType.EXACT, 100),
        Row(2, AdjustmentStatus.ELIGIBLE, MatchType.EXACT, 300),
        Row(3, AdjustmentStatus.DISMISSED, MatchType.EXACT, 300),
      )
    val best = Matcher.pickBestPerItem(rows, { it.item }, { Triple(it.status, it.type, it.total) })
    assertEquals(2, best.size)
    assertEquals(Row(1, AdjustmentStatus.ELIGIBLE, MatchType.EXACT, 500), best.first { it.item == 1L })
    assertEquals(300L, best.first { it.item == 2L }.total)
  }
}
