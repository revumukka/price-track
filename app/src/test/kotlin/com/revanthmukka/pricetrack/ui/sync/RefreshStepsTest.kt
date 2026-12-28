package com.revanthmukka.pricetrack.ui.sync

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** A refresh step that never finishes is cut off at its limit and logged; the next step still runs. */
class RefreshStepsTest {
  private val clock = Clock.fixed(Instant.parse("2026-12-28T12:00:00Z"), ZoneOffset.UTC)

  @Test
  fun `a step that never completes times out and the rest still run`() =
    runTest {
      val steps = RefreshSteps(clock)
      var after = false
      val stuck = steps.step("stuck", 20_000) { awaitCancellation() }
      val next = steps.step("recompute", 20_000) { after = true }
      assertFalse(stuck)
      assertTrue(next)
      assertTrue(after)
      assertTrue(steps.lines().first().startsWith("stuck") && steps.lines().first().endsWith("timeout"))
      assertTrue(steps.lines().last().endsWith("ok"))
    }

  @Test
  fun `an error is logged and does not throw`() =
    runTest {
      val steps = RefreshSteps(clock)
      assertFalse(steps.step("update", 1_000) { error("offline") })
      assertTrue(steps.lines().single().contains("error: IllegalStateException"))
    }

  @Test
  fun `the log keeps the newest entries`() =
    runTest {
      val steps = RefreshSteps(clock, keep = 3)
      repeat(5) { i -> steps.step("s$i", 1_000) {} }
      assertEquals(listOf("s2", "s3", "s4"), steps.lines().map { it.substringBefore(' ') })
    }
}
