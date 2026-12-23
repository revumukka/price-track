package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.coupon.SamsInstantSavings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Sam's Club Instant Savings from shared screenshots (OCR text) or a pasted list. All synthetic. */
class SamsInstantSavingsTest {
  private val today = LocalDate.of(2026, 12, 23)

  private val ocrPage =
    """
    Sam's Club
    Instant Savings
    Valid Dec. 3 - Dec. 28, 2026
    ${'$'}5 OFF
    Member's Mark Paper Towels
    12 rolls
    Item 980123456
    Limit 2
    ${'$'}3.50 OFF
    Member's Mark Organic Maple Syrup, 32 oz
    Item # 990654321
    Save ${'$'}20
    Dyson Cordless Vacuum
    Item numbers vary
    ${'$'}4 OFF
    Tide Pods Laundry Detergent
    Item 980777888
    Valid 12/10/26 - 12/20/26
    Page 3
    """.trimIndent()

  @Test
  fun `book pages from a screenshot become offers with items limits and dates`() {
    assertTrue(SamsInstantSavings.looksLikeBook(ocrPage))
    val book = SamsInstantSavings.parse(ocrPage, today)
    assertEquals(DateRange(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 28)), book.range)
    assertEquals(4, book.deals.size)

    val towels = book.deals[0]
    assertTrue(towels.title.startsWith("Member's Mark Paper Towels"))
    assertEquals(listOf("980123456"), towels.itemNumbers)
    assertEquals(500L, towels.discountCents)
    assertEquals(2, towels.quantityLimit)

    assertEquals(350L, book.deals[1].discountCents)
    assertEquals(listOf("990654321"), book.deals[1].itemNumbers)

    val vacuum = book.deals[2]
    assertEquals(2000L, vacuum.discountCents)
    assertTrue("items vary: matched by name", vacuum.itemNumbers.isEmpty())
    assertTrue(vacuum.keywords.contains("dyson"))

    val tide = book.deals[3]
    assertEquals(DateRange(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 20)), tide.range)
    assertNull(towels.range)
  }

  @Test
  fun `a pasted one-line-per-offer list works too`() {
    val pasted =
      """
      Sam's Club Instant Savings December 3 through December 28
      Kirkland-style Almonds 3 lb ${'$'}4 off Item 980111222
      Bounty Paper Towels ${'$'}6.00 off Item 980333444 Limit 3
      """.trimIndent()
    val book = SamsInstantSavings.parse(pasted, today)
    assertEquals(DateRange(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 28)), book.range)
    assertEquals(2, book.deals.size)
    assertEquals("Kirkland-style Almonds 3 lb Item 980111222".substringBefore(" Item"), book.deals[0].title.substringBefore(" Item"))
    assertEquals(listOf("980333444"), book.deals[1].itemNumbers)
    assertEquals(3, book.deals[1].quantityLimit)
  }

  @Test
  fun `an order receipt is not a savings book`() {
    val receipt =
      """
      Sam's Club order confirmation
      Order # 1234567890
      Member's Mark Paper Towels Qty 1 ${'$'}21.98
      Subtotal ${'$'}21.98
      """.trimIndent()
    assertFalse(SamsInstantSavings.looksLikeBook(receipt))
    assertTrue(SamsInstantSavings.parse("nothing useful here", today).deals.isEmpty())
  }
}
