package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.coupon.CouponDates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class CouponDatesTest {
  private fun d(
    y: Int,
    m: Int,
    day: Int,
  ) = LocalDate.of(y, m, day)

  @Test
  fun `footer without start year takes the end year`() {
    assertEquals(
      DateRange(d(2026, 11, 16), d(2026, 12, 20)),
      CouponDates.findRange("Savings valid Nov. 16 - Dec. 20, 2026"),
    )
  }

  @Test
  fun `footer crossing new year with tight comma`() {
    assertEquals(
      DateRange(d(2026, 12, 21), d(2027, 1, 18)),
      CouponDates.findRange("Dec. 21, 2026 - Jan. 18,2027"),
    )
  }

  @Test
  fun `start without year crossing new year subtracts one year`() {
    assertEquals(DateRange(d(2026, 12, 28), d(2027, 1, 3)), CouponDates.findRange("Valid Dec 28 - Jan 3, 2027"))
  }

  @Test
  fun `separators and full month names`() {
    val expected = DateRange(d(2026, 11, 16), d(2026, 12, 20))
    assertEquals(expected, CouponDates.findRange("November 16 – December 20, 2026"))
    assertEquals(expected, CouponDates.findRange("Nov 16 — Dec 20, 2026"))
    assertEquals(expected, CouponDates.findRange("Nov 16 to Dec 20, 2026"))
    assertEquals(expected, CouponDates.findRange("Nov. 16 through Dec. 20, 2026"))
    assertEquals(expected, CouponDates.findRange("Sept-free text Nov.16-Dec.20,2026 more"))
    assertEquals(DateRange(d(2026, 9, 2), d(2026, 9, 28)), CouponDates.findRange("Sept. 2 - Sept. 28, 2026"))
  }

  @Test
  fun `numeric ranges`() {
    assertEquals(DateRange(d(2026, 12, 7), d(2026, 12, 13)), CouponDates.findRange("Valid 12/7/26 - 12/13/26"))
    assertEquals(DateRange(d(2026, 12, 7), d(2026, 12, 13)), CouponDates.findRange("12/07/2026 – 12/13/2026"))
  }

  @Test
  fun `unreadable or implausible text returns null instead of inventing dates`() {
    assertNull(CouponDates.findRange("While supplies last. Limit 2."))
    assertNull(CouponDates.findRange("Dec. 20, 2026 - Nov. 16, 2026")) // reversed
    assertNull(CouponDates.findRange("Jan 1, 2026 - Dec 31, 2026")) // longer than any promo
  }

  @Test
  fun `card overrides`() {
    assertEquals(
      PartialRange(d(2026, 12, 7), d(2026, 12, 13)),
      CouponDates.findCardOverride("Bounty Item 123456 Valid 12/7/26 - 12/13/26", 2026),
    )
    assertEquals(
      PartialRange(null, d(2026, 12, 16)),
      CouponDates.findCardOverride("Tide Pods Valid through 12/16/26", 2026),
    )
    assertEquals(
      PartialRange(d(2026, 12, 7), d(2026, 12, 13)),
      CouponDates.findCardOverride("Valid Dec. 7 - Dec. 13", 2026),
    )
    assertNull(CouponDates.findCardOverride("Huggies Item 1648210 LIMIT 2", 2026))
  }

  @Test
  fun `resolution order card then page then common then post`() {
    val page = DateRange(d(2026, 11, 16), d(2026, 12, 20))
    val common = DateRange(d(2026, 11, 10), d(2026, 12, 14))
    val post = DateRange(d(2026, 11, 1), d(2026, 11, 30))
    val card = PartialRange(d(2026, 12, 7), d(2026, 12, 13))
    assertEquals(DateRange(card.start!!, card.end), CouponDates.resolve(card, page, common, post))
    assertEquals(page, CouponDates.resolve(null, page, common, post))
    assertEquals(common, CouponDates.resolve(null, null, common, post))
    assertEquals(post, CouponDates.resolve(null, null, null, post))
    assertNull(CouponDates.resolve(null, null, null, null))
    // "Valid through" borrows the start from the page range
    assertEquals(
      DateRange(page.start, d(2026, 12, 16)),
      CouponDates.resolve(PartialRange(null, d(2026, 12, 16)), page, null, null),
    )
    // ...and is dropped when no start is known at all
    assertNull(CouponDates.resolve(PartialRange(null, d(2026, 12, 16)), null, null, null))
  }

  @Test
  fun `most common range across pages`() {
    val a = DateRange(d(2026, 11, 16), d(2026, 12, 20))
    val b = DateRange(d(2026, 12, 7), d(2026, 12, 13))
    assertEquals(a, CouponDates.mostCommon(listOf(a, b, a)))
    assertNull(CouponDates.mostCommon(emptyList()))
  }
}
