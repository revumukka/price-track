package com.revanthmukka.pricetrack.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** When the app looks up costco.com prices on its own (synthetic item numbers). */
class AutoPricePolicyTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun c(
    id: Long,
    checkedDaysAgo: Long? = null,
    hasPrice: Boolean = false,
  ) = PriceCandidate(id, "${1000000 + id}", checkedDaysAgo?.let { now.minus(Duration.ofDays(it)) }, hasPrice, 200)

  private fun plan(
    candidates: List<PriceCandidate>,
    trigger: PriceTrigger = PriceTrigger.APP_FOREGROUND,
    foreground: Boolean = true,
    pausedUntil: Instant? = null,
    used: Int = 0,
    busy: Boolean = false,
  ) = AutoPricePolicy.plan(candidates, trigger, now, foreground, pausedUntil, used, busy)

  @Test
  fun `only in the foreground`() {
    val p = plan(listOf(c(1)), foreground = false)
    assertEquals(PricePlan.Outcome.BACKGROUND, p.outcome)
    assertTrue(p.items.isEmpty())
    assertFalse(p.runs)
    assertEquals(PricePlan.Outcome.BACKGROUND, plan(listOf(c(1)), trigger = PriceTrigger.MANUAL_REFRESH, foreground = false).outcome)
    assertEquals(PricePlan.Outcome.BACKGROUND, plan(listOf(c(1)), trigger = PriceTrigger.SYNC_FINISHED, foreground = false).outcome)
  }

  @Test
  fun `every foreground trigger runs when something is due`() {
    for (t in PriceTrigger.entries) assertTrue(t.name, plan(listOf(c(1)), trigger = t).runs)
  }

  @Test
  fun `at most 10 items per foreground session`() {
    val many = (1L..25L).map { c(it) }
    assertEquals(10, plan(many).items.size)
    assertEquals(AutoPricePolicy.MAX_PER_SESSION, 10)
    // Later triggers in the same session only use what is left of the batch.
    assertEquals(4, plan(many, trigger = PriceTrigger.DEALS_SHOWN, used = 6).items.size)
    val used = plan(many, trigger = PriceTrigger.SYNC_FINISHED, used = 10)
    assertEquals(PricePlan.Outcome.BATCH_USED, used.outcome)
    assertTrue(used.items.isEmpty())
  }

  @Test
  fun `items are spaced 2_5 s apart`() {
    assertEquals(Duration.ZERO, AutoPricePolicy.delayBefore(0))
    assertEquals(Duration.ofMillis(2_500), AutoPricePolicy.delayBefore(1))
    assertEquals(Duration.ofMillis(2_500), AutoPricePolicy.delayBefore(9))
    assertEquals(Duration.ofMillis(2_500), AutoPricePolicy.SPACING)
  }

  @Test
  fun `weekly cache for found and not found`() {
    val found3 = c(1, checkedDaysAgo = 3, hasPrice = true)
    val notFound3 = c(2, checkedDaysAgo = 3, hasPrice = false)
    val found8 = c(3, checkedDaysAgo = 8, hasPrice = true)
    val notFound7 = c(4, checkedDaysAgo = 7, hasPrice = false)
    val never = c(5)
    val p = plan(listOf(found3, notFound3, found8, notFound7, never))
    assertEquals(listOf(5L, 4L, 3L), p.items.map { it.dealId })
    assertEquals(PricePlan.Outcome.NOTHING_DUE, plan(listOf(found3, notFound3)).outcome)
  }

  @Test
  fun `never looked up first, then without a price, then oldest`() {
    val p = plan(listOf(c(1, checkedDaysAgo = 30, hasPrice = true), c(2, checkedDaysAgo = 9), c(3), c(4, checkedDaysAgo = 40, hasPrice = true)))
    assertEquals(listOf(3L, 2L, 4L, 1L), p.items.map { it.dealId })
  }

  @Test
  fun `challenge pauses for 24 h, and the pause blocks every trigger`() {
    val until = AutoPricePolicy.pausedUntilAfterChallenge(now)
    assertEquals(now.plus(Duration.ofHours(24)), until)
    for (t in PriceTrigger.entries) assertEquals(t.name, PricePlan.Outcome.PAUSED, plan(listOf(c(1)), trigger = t, pausedUntil = until).outcome)
    assertTrue(AutoPricePolicy.isPaused(until, now.plus(Duration.ofHours(23))))
    assertFalse(AutoPricePolicy.isPaused(until, now.plus(Duration.ofHours(24))))
    // Expired pause: runs again.
    assertTrue(plan(listOf(c(1)), pausedUntil = now.minusSeconds(1)).runs)
  }

  @Test
  fun `a visible lookup that gets through clears the pause`() {
    val until = AutoPricePolicy.pausedUntilAfterChallenge(now)
    assertNull(AutoPricePolicy.pausedUntilAfterVisibleLookup(until, challenge = false))
    assertEquals(until, AutoPricePolicy.pausedUntilAfterVisibleLookup(until, challenge = true))
    assertTrue(plan(listOf(c(1)), pausedUntil = AutoPricePolicy.pausedUntilAfterVisibleLookup(until, challenge = false)).runs)
  }

  @Test
  fun `manual refresh retries items without a price, keeps fresh prices, new batch`() {
    val found3 = c(1, checkedDaysAgo = 3, hasPrice = true)
    val notFound3 = c(2, checkedDaysAgo = 3, hasPrice = false)
    val found8 = c(3, checkedDaysAgo = 8, hasPrice = true)
    val manual = plan(listOf(found3, notFound3, found8), trigger = PriceTrigger.MANUAL_REFRESH, used = 10)
    assertTrue(manual.runs)
    assertEquals(setOf(2L, 3L), manual.items.map { it.dealId }.toSet())
    assertEquals(10, plan((1L..30L).map { c(it, checkedDaysAgo = 1) }, trigger = PriceTrigger.MANUAL_REFRESH).items.size)
    assertTrue(AutoPricePolicy.isDue(notFound3, now, manual = true))
    assertFalse(AutoPricePolicy.isDue(notFound3, now, manual = false))
    assertFalse(AutoPricePolicy.isDue(found3, now, manual = true))
  }

  @Test
  fun `busy while another lookup runs`() {
    assertEquals(PricePlan.Outcome.BUSY, plan(listOf(c(1)), busy = true).outcome)
  }
}
