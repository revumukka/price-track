package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.coupon.CostcoInsiderFeed
import com.revanthmukka.pricetrack.domain.coupon.CouponCardParser
import com.revanthmukka.pricetrack.domain.coupon.CouponTitleCleaner
import com.revanthmukka.pricetrack.domain.coupon.OcrWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CouponCardParserTest {
  private fun w(
    text: String,
    left: Int,
    top: Int,
    width: Int = 150,
    height: Int = 50,
  ) = OcrWord(text, left, top, width, height)

  private val words =
    listOf(
      // Card 1 (left column)
      w("SAVE", 100, 200),
      w("$10", 270, 200, 120),
      w("Huggies", 100, 300),
      w("Diapers", 300, 300),
      w("Item", 100, 400, 80),
      w("1648210,", 200, 400),
      w("1648211", 400, 400),
      w("LIMIT", 100, 500),
      w("2", 260, 500, 30),
      // Card 2 (right column)
      w("SAVE", 1300, 200),
      w("$4.50*", 1470, 200),
      w("Bounty", 1300, 300),
      w("Paper", 1500, 300),
      w("Towels", 1700, 300),
      w("Item", 1300, 400, 80),
      w("numbers", 1420, 400),
      w("vary", 1650, 400, 80),
      w("Valid", 1300, 500, 100),
      w("12/7/26", 1420, 500),
      w("-", 1600, 500, 20),
      w("12/13/26", 1650, 500),
      // Card 3 (glued badge, lower left)
      w("SAVE$5", 100, 1500),
      w("Tide", 100, 1600, 80),
      w("Pods", 200, 1600, 80),
      w("Item", 100, 1700, 80),
      w("1234567", 200, 1700),
    )

  @Test
  fun `cards are grouped with titles item numbers limits and overrides`() {
    val cards = CouponCardParser.parse(words, 2550, 3300, referenceYear = 2026)
    assertEquals(3, cards.size)

    val huggies = cards[0]
    assertEquals(1000L, huggies.discountCents)
    assertEquals("Huggies Diapers", huggies.title)
    assertEquals(listOf("1648210", "1648211"), huggies.itemNumbers)
    assertFalse(huggies.variableItems)
    assertEquals(2, huggies.quantityLimit)
    assertNull(huggies.dateOverride)

    val bounty = cards[1]
    assertEquals(450L, bounty.discountCents)
    assertEquals("Bounty Paper Towels", bounty.title)
    assertTrue(bounty.variableItems)
    assertTrue(bounty.itemNumbers.isEmpty())
    assertEquals(listOf("bounty"), bounty.keywords)
    assertEquals(PartialRange(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13)), bounty.dateOverride)

    val tide = cards[2]
    assertEquals(500L, tide.discountCents)
    assertEquals(listOf("1234567"), tide.itemNumbers)
  }

  @Test
  fun `amount extraction mirrors python rules`() {
    assertEquals(1000L, CouponCardParser.extractAmountCents("$10*"))
    assertEquals(1000L, CouponCardParser.extractAmountCents("S10"))
    assertEquals(1000L, CouponCardParser.extractAmountCents("10.00"))
    assertEquals(450L, CouponCardParser.extractAmountCents("$4.50?"))
    assertNull(CouponCardParser.extractAmountCents("$0.25"))
    assertNull(CouponCardParser.extractAmountCents("OFF"))
  }

  @Test
  fun `badge leftovers are stripped from titles`() {
    val words =
      listOf(
        w("SAVE", 100, 200),
        w("$2*", 270, 205, 80),
        w("$2*", 100, 230, 80),
        w("3", 200, 230, 30),
        w("PACK", 250, 230),
        w("Oral-B", 420, 230),
        w("Item", 100, 400, 80),
        w("1896208", 200, 400),
      )
    val card = CouponCardParser.parse(words, 2550, 3300, 2026).single()
    assertEquals("3 PACK Oral-B", card.title)
    assertEquals(200L, card.discountCents)
  }

  @Test
  fun `noisy ocr titles are cleaned for display`() {
    assertEquals(
      "Dawn Platinum Advanced Power Dishwashing Liquid Fresh Rain",
      CouponTitleCleaner.clean("$2 Dawn Platinum Advanced Power 90 ani sza Dishwashing Liquid DAWN. Fresh Rain Scent, 90"),
    )
    val oralB = CouponTitleCleaner.clean("$2* 3 PACK Oral-B 3x625 CT1875 Swabs Deep Q-tips 9t Cotton CrossAction Swabs Replacement")
    assertTrue(oralB.startsWith("3 PACK Oral-B"))
    assertTrue(oralB.length <= CouponTitleCleaner.MAX_LENGTH)
    assertEquals(1, Regex("Swabs").findAll(oralB).count())
    assertEquals("Huggies Diapers", CouponTitleCleaner.clean("SAVE $10* Huggies Diapers"))
    assertEquals("", CouponTitleCleaner.clean("$5 | ® ab"))
    assertEquals(
      "Tropical Fields Organic Crispy Coconut Rolls 11 ct",
      CouponTitleCleaner.clean("${'$'}A70 Tropical Fields Organic Crispy Coconut Rolls 11 ct"),
    )
  }

  @Test
  fun `no badges means no cards`() {
    assertTrue(CouponCardParser.parse(listOf(w("Huggies", 0, 0)), 2550, 3300, 2026).isEmpty())
  }

  @Test
  fun `coupon page discovery strips wordpress size suffixes and skips logos`() {
    val html =
      """
      <html><body>
        <img src="https://www.costcoinsider.com/wp-content/uploads/2026/12/Costco-January-2027-Coupon-Book-1-768x994.jpg">
        <img data-src="https://www.costcoinsider.com/wp-content/uploads/2026/12/Costco-January-2027-Coupon-Book-2.jpg">
        <img src="https://www.costcoinsider.com/wp-content/uploads/2026/12/Costco-January-2027-Coupon-Book-1.jpg">
        <img src="https://www.costcoinsider.com/wp-content/uploads/2026/01/january-2027-logo.png">
        <img src="https://www.costcoinsider.com/wp-content/uploads/2026/01/some-ad.png">
      </body></html>
      """.trimIndent()
    val urls = CostcoInsiderFeed.discoverCouponPageImages(html, "https://www.costcoinsider.com/costco-january-2027-coupon-book/")
    assertEquals(
      listOf(
        "https://www.costcoinsider.com/wp-content/uploads/2026/12/Costco-January-2027-Coupon-Book-1.jpg",
        "https://www.costcoinsider.com/wp-content/uploads/2026/12/Costco-January-2027-Coupon-Book-2.jpg",
      ),
      urls,
    )
  }

  @Test
  fun `rss parsing detects ranges sources and selects current posts`() {
    val xml =
      """
      <?xml version="1.0"?>
      <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/"><channel>
        <item><title>Costco January 2027 Coupon Book</title><link>https://www.costcoinsider.com/costco-january-2027-coupon-book/</link>
          <description><![CDATA[<p>Valid Dec. 31, 2026 - Jan. 25, 2027</p>]]></description></item>
        <item><title>Costco December 2026 Coupon Book</title><link>https://www.costcoinsider.com/costco-december-2026-coupon-book/</link>
          <description><![CDATA[<p>Savings valid Nov. 16 - Dec. 20, 2026</p>]]></description></item>
        <item><title>Costco Weekly Coupons December 22nd 2026</title><link>https://www.costcoinsider.com/weekly-dec-22/</link>
          <content:encoded><![CDATA[<p>Valid 12/22/26 - 12/28/26</p><p>1234567 Tide Pods - ${'$'}5 off</p>]]></content:encoded></item>
        <item><title>Costco Hot Dog Review</title><link>https://www.costcoinsider.com/hot-dog/</link></item>
      </channel></rss>
      """.trimIndent()
    val posts = CostcoInsiderFeed.parseFeed(xml)
    assertEquals(3, posts.size)
    assertEquals(DateRange(LocalDate.of(2026, 12, 31), LocalDate.of(2027, 1, 25)), posts[0].range)
    assertEquals(DealSources.WEEKLY, posts[2].source)
    assertEquals("1234567", posts[2].textDeals.single().itemNumber)
    assertEquals(500L, posts[2].textDeals.single().amountCents)

    val selected = CostcoInsiderFeed.selectPostsToScan(posts, LocalDate.of(2026, 12, 23))
    assertEquals(listOf(posts[0].link, posts[2].link), selected.map { it.link })
  }
}
