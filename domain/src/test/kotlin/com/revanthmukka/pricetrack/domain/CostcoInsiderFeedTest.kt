package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.coupon.CostcoInsiderFeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Feed-first discovery: the coupon page scans are read from each RSS item's content:encoded HTML,
 * so the post pages (which a CDN may block for apps) never need to be fetched. The fixture is a
 * trimmed, synthetic copy of the real feed structure: featured image, large inline images with
 * srcset size variants, a cover image, and prose dates without years.
 */
class CostcoInsiderFeedTest {
  private val up = "https://www.costcoinsider.com/wp-content/uploads/2026/12"

  private fun img(
    name: String,
    size: String,
    featured: Boolean = false,
  ): String {
    val cls = if (featured) "attachment-medium size-medium wp-post-image" else "attachment-large size-large"
    return "<img decoding=\"async\" width=\"635\" height=\"953\" src=\"$up/$name-$size.jpg\" class=\"$cls\" alt=\"$name\" " +
      "srcset=\"$up/$name-$size.jpg 635w, $up/$name-200x300.jpg 200w, $up/$name-768x1152.jpg 768w, $up/$name.jpg 1000w\" " +
      "sizes=\"(max-width: 635px) 100vw, 635px\" />"
  }

  private val bookHtml =
    buildString {
      append(img("Costco-January-2027-Coupon-Book-Cover", "200x300", featured = true))
      append("<p>We&#8217;ve just released the upcoming <a href=\"https://www.costcoinsider.com/costco-january-2027-coupon-book/\">")
      append("Costco January 2027 Coupon Book</a>. This months coupons run from December 21st through January 18th.</p>")
      append("<p><a href=\"https://www.costcoinsider.com/costco-january-2027-coupon-book/\">Click to reveal</a></p>")
      append(img("Costco-January-2027-Coupon-Book-Cover", "635x953"))
      for (n in 1..3) append(img("Costco-January-2027-Coupon-Book-Page-$n", "635x953"))
      append("<img src=\"https://www.costcoinsider.com/wp-content/uploads/2026/01/costco-insider-logo.png\" />")
    }

  private val weeklyHtml =
    buildString {
      append(img("Costco-December-7th-2026-Coupons-Page-1", "300x249", featured = true))
      append("<p>This weeks Costco coupons run from December 7th through December 13th.</p>")
      append(img("Costco-December-7th-2026-Coupons-Page-1", "635x526"))
      append(img("Costco-December-7th-2026-Coupons-Page-2", "635x552"))
    }

  private val xml =
    """
    <?xml version="1.0" encoding="UTF-8"?>
    <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/"><channel>
      <item><title>Costco January 2027 Coupon Book</title>
        <link>https://www.costcoinsider.com/costco-january-2027-coupon-book/</link>
        <pubDate>Wed, 16 Dec 2026 07:42:05 +0000</pubDate>
        <description><![CDATA[We've just released the upcoming Costco January 2027 Coupon Book.]]></description>
        <content:encoded><![CDATA[$bookHtml]]></content:encoded></item>
      <item><title>Costco December 7th 2026 Coupons</title>
        <link>https://www.costcoinsider.com/costco-december-7th-2026-coupons/</link>
        <pubDate>Mon, 07 Dec 2026 08:00:00 +0000</pubDate>
        <content:encoded><![CDATA[$weeklyHtml]]></content:encoded></item>
      <item><title>Costco December 28th 2026 Coupons</title>
        <link>https://www.costcoinsider.com/costco-december-28th-2026-coupons/</link>
        <pubDate>Mon, 28 Dec 2026 08:00:00 +0000</pubDate>
        <content:encoded><![CDATA[<p>This weeks coupons run from December 28th through January 3rd.</p>]]></content:encoded></item>
    </channel></rss>
    """.trimIndent()

  @Test
  fun `coupon page scans come from content encoded at full resolution without covers or logos`() {
    val posts = CostcoInsiderFeed.parseFeed(xml)
    assertEquals(
      (1..3).map { "$up/Costco-January-2027-Coupon-Book-Page-$it.jpg" },
      posts[0].imageUrls,
    )
    // The featured image is a small copy of page 1; size variants collapse into one full-size URL.
    assertEquals(
      listOf("$up/Costco-December-7th-2026-Coupons-Page-1.jpg", "$up/Costco-December-7th-2026-Coupons-Page-2.jpg"),
      posts[1].imageUrls,
    )
    assertTrue(posts[2].imageUrls.isEmpty())
  }

  @Test
  fun `prose ranges without years resolve against the publish date`() {
    val posts = CostcoInsiderFeed.parseFeed(xml)
    assertEquals(DateRange(LocalDate.of(2026, 12, 21), LocalDate.of(2027, 1, 18)), posts[0].range)
    assertEquals(DateRange(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13)), posts[1].range)
    // A weekly post that crosses New Year keeps its start in December 2026.
    assertEquals(DateRange(LocalDate.of(2026, 12, 28), LocalDate.of(2027, 1, 3)), posts[2].range)
    assertEquals(LocalDate.of(2026, 12, 16), posts[0].published)
  }
}
