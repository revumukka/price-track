package com.revanthmukka.pricetrack.domain.receipt

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class HistoryPlannerTest {
  private val today = LocalDate.of(2026, 12, 28)

  @Test
  fun `first sync and re-import read the whole history`() {
    assertEquals(HistoryPlan(HistoryPlanner.FULL, ""), HistoryPlanner.plan(historyComplete = false, latestReceipt = null, today = today))
    // A full import that stopped early (cancelled, app closed) continues as a full import.
    assertEquals(HistoryPlanner.FULL, HistoryPlanner.plan(false, LocalDate.of(2026, 12, 20), today).mode)
    // Complete but nothing saved (all receipts deleted): read everything again.
    assertEquals(HistoryPlanner.FULL, HistoryPlanner.plan(true, null, today).mode)
  }

  @Test
  fun `later syncs start at the last receipt minus 35 days`() {
    val plan = HistoryPlanner.plan(true, LocalDate.of(2026, 12, 20), today)
    assertEquals(HistoryPlan(HistoryPlanner.INCREMENTAL, "2026-11-15"), plan)
    // A receipt dated in the future never pushes the start past today minus the overlap.
    assertEquals("2026-11-23", HistoryPlanner.plan(true, LocalDate.of(2027, 1, 5), today).since)
  }
}
