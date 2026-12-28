package com.revanthmukka.pricetrack.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class SamsSavingsPolicyTest {
  private val now = Instant.parse("2026-12-20T15:00:00Z")

  @Test
  fun `weekly cache, session budget, foreground and pause`() {
    val items = (1..15).map { "98000000$it" }
    val checked = mapOf(items[0] to now.minus(Duration.ofDays(2)), items[1] to now.minus(Duration.ofDays(8)))
    val plan = SamsSavingsPolicy.plan(items, { checked[it] }, now, null, foreground = true, doneThisSession = 0)
    assertEquals(SamsSavingsPolicy.PER_SESSION, plan.size)
    assertTrue(items[0] !in plan) // checked two days ago
    assertEquals(items[1], plan.first()) // checked over a week ago: due again
    assertEquals(3, SamsSavingsPolicy.plan(items, { null }, now, null, true, doneThisSession = 7).size)
    assertTrue(SamsSavingsPolicy.plan(items, { null }, now, null, foreground = false, doneThisSession = 0).isEmpty())
    val paused = SamsSavingsPolicy.pausedUntilAfterChallenge(now)
    assertTrue(SamsSavingsPolicy.plan(items, { null }, now.plus(Duration.ofHours(23)), paused, true, 0).isEmpty())
    assertEquals(10, SamsSavingsPolicy.plan(items, { null }, now.plus(Duration.ofHours(25)), paused, true, 0).size)
  }
}
