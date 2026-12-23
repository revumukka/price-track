package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.store.AdjustmentKind
import com.revanthmukka.pricetrack.domain.store.ClaimWindows
import com.revanthmukka.pricetrack.domain.store.PolicyOverride
import com.revanthmukka.pricetrack.domain.store.PolicyTable
import com.revanthmukka.pricetrack.domain.store.PriceSource
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.Stores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StorePolicyTest {
  private val table = PolicyTable.builtIn()

  private fun d(
    y: Int,
    m: Int,
    day: Int,
  ) = LocalDate.of(y, m, day)

  @Test
  fun `every store has a policy with a source and a verified date`() {
    for (id in StoreIds.ALL) {
      val p = table[id]
      assertEquals(id, p.storeId)
      assertTrue("$id source", p.sourceUrl.startsWith("https://"))
      assertTrue("$id verified", p.lastVerified.isNotBlank())
      assertTrue("$id claim help", p.claimInstructions.isNotBlank())
      assertEquals(Stores.displayName(id), p.displayName)
    }
  }

  @Test
  fun `costco is 30 days with coupon books`() {
    val p = table[StoreIds.COSTCO]
    assertEquals(AdjustmentKind.OWN_PRICE_DROP, p.kind)
    assertEquals(PriceSource.COUPON_BOOK, p.priceSource)
    assertEquals(d(2027, 1, 11), ClaimWindows.deadline(p, d(2026, 12, 12)))
  }

  @Test
  fun `best buy tiers give 15 or 60 days`() {
    val p = table[StoreIds.BEST_BUY]
    assertEquals(d(2026, 12, 16), ClaimWindows.deadline(p, d(2026, 12, 1)))
    assertEquals(d(2026, 12, 16), ClaimWindows.deadline(p, d(2026, 12, 1), PolicyOverride(tierId = "standard")))
    assertEquals(d(2027, 1, 30), ClaimWindows.deadline(p, d(2026, 12, 1), PolicyOverride(tierId = "plus")))
    assertEquals(d(2027, 1, 30), ClaimWindows.deadline(p, d(2026, 12, 1), PolicyOverride(tierId = "total")))
    assertTrue(p.competitorMatching)
    assertEquals(PriceSource.BEST_BUY_API, p.priceSource)
  }

  @Test
  fun `target holiday rule extends to December 24 and never shortens`() {
    val p = table[StoreIds.TARGET]
    // Regular 14 days outside the holiday window.
    assertEquals(d(2026, 10, 15), ClaimWindows.deadline(p, d(2026, 10, 1)))
    // Bought November 2: 14 days would end November 16; the holiday rule allows until December 24.
    assertEquals(d(2026, 12, 24), ClaimWindows.deadline(p, d(2026, 11, 2)))
    // Bought December 20: 14 days (January 3) is already later than December 24.
    assertEquals(d(2027, 1, 3), ClaimWindows.deadline(p, d(2026, 12, 20)))
    // Bought December 26: outside the holiday purchase range.
    assertEquals(d(2027, 1, 9), ClaimWindows.deadline(p, d(2026, 12, 26)))
    // The rule is configured per year: 2027 is in the table, 2028 is not covered until it is added.
    assertEquals(d(2027, 12, 24), ClaimWindows.deadline(p, d(2027, 11, 2)))
    assertEquals(d(2028, 11, 16), ClaimWindows.deadline(p, d(2028, 11, 2)))
    assertFalse(p.competitorMatching)
  }

  @Test
  fun `home depot 30 days and sams club manager discretion`() {
    assertEquals(d(2026, 12, 31), ClaimWindows.deadline(table[StoreIds.HOME_DEPOT], d(2026, 12, 1)))
    val sams = table[StoreIds.SAMS_CLUB]
    assertEquals(14, sams.windowDays)
    assertTrue(sams.windowNote.contains("manager"))
  }

  @Test
  fun `walmart and amazon are return and rebuy`() {
    val walmart = table[StoreIds.WALMART]
    val amazon = table[StoreIds.AMAZON]
    assertEquals(AdjustmentKind.RETURN_AND_REBUY, walmart.kind)
    assertEquals(AdjustmentKind.RETURN_AND_REBUY, amazon.kind)
    assertFalse(walmart.ownPriceDrops)
    assertEquals(d(2027, 3, 1), ClaimWindows.deadline(walmart, d(2026, 12, 1)))
    assertEquals(d(2026, 12, 31), ClaimWindows.deadline(walmart, d(2026, 12, 1), PolicyOverride(tierId = "electronics")))
    assertEquals(d(2026, 12, 31), ClaimWindows.deadline(amazon, d(2026, 12, 1)))
  }

  @Test
  fun `user window override wins over tiers and seasonal rules`() {
    val target = table[StoreIds.TARGET]
    assertEquals(d(2026, 11, 9), ClaimWindows.deadline(target, d(2026, 11, 2), PolicyOverride(windowDays = 7)))
    assertEquals(21, ClaimWindows.windowDays(table[StoreIds.SAMS_CLUB], PolicyOverride(windowDays = 21)))
    // Zero or negative overrides are ignored.
    assertEquals(14, ClaimWindows.windowDays(table[StoreIds.SAMS_CLUB], PolicyOverride(windowDays = 0)))
  }

  @Test
  fun `countdown and reminders at 3 days and 1 day`() {
    val today = d(2026, 12, 20)
    assertEquals(4L, ClaimWindows.daysLeft(d(2026, 12, 24), today))
    assertEquals(-1L, ClaimWindows.daysLeft(d(2026, 12, 19), today))
    assertNull(ClaimWindows.reminderDue(4, null))
    assertEquals(3, ClaimWindows.reminderDue(3, null))
    assertEquals(3, ClaimWindows.reminderDue(2, null))
    assertNull(ClaimWindows.reminderDue(2, 3))
    assertEquals(1, ClaimWindows.reminderDue(1, 3))
    assertEquals(1, ClaimWindows.reminderDue(0, 3))
    assertNull(ClaimWindows.reminderDue(0, 1))
    assertNull(ClaimWindows.reminderDue(-1, null))
  }

  @Test
  fun `store hosts and product urls`() {
    assertEquals(StoreIds.TARGET, Stores.forHost("www.target.com")?.id)
    assertEquals(StoreIds.AMAZON, Stores.forHost("smile.amazon.com")?.id)
    assertEquals(StoreIds.AMAZON, Stores.forHost("a.co")?.id)
    assertNull(Stores.forHost("example.com"))
    assertNull(Stores.forHost("notbestbuy.com"))
    assertEquals("https://www.target.com/p/-/A-54191097", Stores[StoreIds.TARGET]!!.productUrl("54191097", "tcin"))
    assertNull(Stores[StoreIds.TARGET]!!.productUrl("012345678905", "upc"))
  }
}
