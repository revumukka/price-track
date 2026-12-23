package com.revanthmukka.pricetrack.domain.coupon

import com.revanthmukka.pricetrack.domain.DateRange
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.time.LocalDate

data class FeedPost(
  val title: String,
  val link: String,
  val range: DateRange?,
  val source: String,
  val textDeals: List<TextDeal>,
  /**
   * Full-resolution coupon page scans found in the feed item's content:encoded HTML. When this is
   * non-empty the post page itself never needs to be downloaded.
   */
  val imageUrls: List<String> = emptyList(),
  val published: LocalDate? = null,
) {
  val isCouponBook: Boolean get() = title.lowercase().contains("coupon book")
}

/** A deal line written in post text, e.g. "1234567 Huggies Plus Diapers - $10 off". */
data class TextDeal(
  val itemNumber: String,
  val itemName: String,
  val promoType: PromoType,
  val amountCents: Long,
)

/** Port of `_parse_rss_xml`, `discover_coupon_page_images` and `_select_posts_to_scan`. */
object CostcoInsiderFeed {
  const val FEED_URL = "https://www.costcoinsider.com/feed/"

  private val wpSizeSuffix = Regex("""-\d+x\d+(?=\.(?:jpe?g|png|webp)$)""", RegexOption.IGNORE_CASE)
  private val imageExt = Regex("""\.(?:jpe?g|png|webp)$""", RegexOption.IGNORE_CASE)
  private val titleKeywords = listOf("coupon", "hot buy", "instant savings", "member-only", "savings")
  private val slugStop = setOf("costco", "coupon", "book", "coupons", "the", "a")

  /** Site chrome and coupon book covers (a cover has no coupons, so OCR would be wasted). */
  private val skipWords = listOf("logo", "banner", "avatar", "icon", "-cover")

  private val dealOffRe =
    Regex(
      """^\s*#?(\d{5,8})\b[\s,:\-–|]+([^$\n]*?)\s*(?:[-–:|,]|\s)+\$?(\d{1,5}(?:\.\d{1,2})?)\s*OFF\b""",
      RegexOption.IGNORE_CASE,
    )
  private val dealPriceRe =
    Regex("""^\s*#?(\d{5,8})\b[\s,:\-–|]+([^$\n]*?)\s*(?:[-–:|,]|\s)+\$(\d{1,5}\.\d{2})\b""", RegexOption.IGNORE_CASE)

  fun parseFeed(xml: String): List<FeedPost> {
    val doc = Jsoup.parse(xml, "", Parser.xmlParser())
    return doc.select("item").take(15).mapNotNull { item ->
      val title = item.selectFirst("title")?.text()?.trim().orEmpty()
      val link = item.selectFirst("link")?.text()?.trim().orEmpty()
      val titleL = title.lowercase()
      if (link.isEmpty() || titleKeywords.none { titleL.contains(it) }) return@mapNotNull null
      val desc = item.selectFirst("description")?.text().orEmpty()
      val encoded = item.getElementsByTag("content:encoded").firstOrNull()?.text().orEmpty()
      val plain = htmlToText("$title\n$desc\n$encoded")
      val published = item.selectFirst("pubDate")?.text()?.let(::parsePubDate)
      val source =
        when {
          titleL.contains("hot buy") -> DealSources.HOT_BUYS
          titleL.contains("coupon book") -> DealSources.COUPON_BOOK
          else -> DealSources.WEEKLY
        }
      FeedPost(
        title = title,
        link = link,
        range = postRange(plain, title, published),
        source = source,
        textDeals = parseTextDeals(plain),
        imageUrls = if (encoded.isBlank()) emptyList() else discoverCouponPageImages(encoded, link),
        published = published,
      )
    }
  }

  private val ordinal = Regex("""(\d)(?:st|nd|rd|th)\b""", RegexOption.IGNORE_CASE)
  private val titleYear = Regex("""\b(20\d{2})\b""")

  /** RSS pubDate, e.g. "Wed, 16 Dec 2026 07:42:05 +0000". */
  internal fun parsePubDate(raw: String): LocalDate? =
    runCatching { java.time.ZonedDateTime.parse(raw.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toLocalDate() }
      .getOrNull()

  /**
   * Post-level date range. Uses a fully dated range when the text has one; otherwise reads prose like
   * "This months coupons run from December 21st through January 18th" and picks the year that puts
   * the start closest to when the post was published (or the year in the title).
   */
  internal fun postRange(
    plain: String,
    title: String,
    published: LocalDate?,
  ): DateRange? {
    CouponDates.findRange(plain)?.let { return it }
    val text = ordinal.replace(plain, "$1")
    val anchor = published ?: titleYear.find(title)?.groupValues?.get(1)?.toInt()?.let { LocalDate.of(it, 1, 1) } ?: return null
    return (anchor.year - 1..anchor.year + 1)
      .mapNotNull { CouponDates.findRangeWithoutYear(text, it) }
      .minByOrNull { kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(anchor, it.start)) }
  }

  fun htmlToText(html: String): String {
    val doc = Jsoup.parse(html)
    doc.select("br").before("\\n")
    doc.select("p, li, div, tr, h1, h2, h3, h4, h5, h6").before("\\n")
    return doc.wholeText().replace("\\n", "\n")
  }

  fun parseTextDeals(text: String): List<TextDeal> =
    text.lines().mapNotNull { raw ->
      val line = raw.trim()
      if (line.isEmpty() || line.startsWith("# ") || line.startsWith("//")) return@mapNotNull null
      dealOffRe.find(line)?.let { m ->
        val cents = Money.parseCents(m.groupValues[3]) ?: return@let null
        if (cents <= 0) return@let null
        TextDeal(normalizeItemNumber(m.groupValues[1]), m.groupValues[2].trim(' ', '-', '–', ':', '|', ','), PromoType.AMOUNT_OFF, cents)
      } ?: dealPriceRe.find(line)?.let { m ->
        val cents = Money.parseCents(m.groupValues[3]) ?: return@let null
        TextDeal(normalizeItemNumber(m.groupValues[1]), m.groupValues[2].trim(' ', '-', '–', ':', '|', ','), PromoType.FIXED_PRICE, cents)
      }
    }

  /**
   * Newest coupon-book posts (max 2) whose range is current/upcoming (or unknown), plus the newest
   * weekly/other coupon post. Old archives are never scraped.
   */
  fun selectPostsToScan(
    posts: List<FeedPost>,
    today: LocalDate,
  ): List<FeedPost> {
    val books = posts.filter { it.isCouponBook }.take(2).filter { it.range == null || !it.range.end.isBefore(today) }
    val weekly =
      posts
        .filter { !it.isCouponBook }
        .take(1)
        .filter { it.range == null || !it.range.end.isBefore(today) }
    return books + weekly
  }

  /**
   * Extract unique full-resolution coupon page scan URLs from post HTML: either the feed item's
   * content:encoded (preferred, no extra request) or, as a fallback, the post page.
   */
  fun discoverCouponPageImages(
    postHtml: String,
    postUrl: String,
  ): List<String> {
    val doc = Jsoup.parse(postHtml, postUrl)
    val slug = postUrl.trimEnd('/').substringAfterLast('/').lowercase()
    val tokens = slug.split('-').filter { it.isNotEmpty() && it !in slugStop }
    val needed = minOf(2, tokens.size)
    val urls = LinkedHashSet<String>()
    for (img in doc.select("img")) {
      val src =
        listOf("src", "data-src", "data-lazy-src")
          .map { img.absUrl(it).ifEmpty { img.attr(it) }.trim() }
          .firstOrNull { it.isNotEmpty() && !it.startsWith("data:") }
          ?: continue
      val path = src.substringBefore('?')
      if (!path.contains("/wp-content/uploads/") || !imageExt.containsMatchIn(path)) continue
      val fname = path.substringAfterLast('/').lowercase()
      if (tokens.isNotEmpty() && tokens.count { fname.contains(it) } < needed) continue
      if (skipWords.any { fname.contains(it) }) continue
      urls += wpSizeSuffix.replace(path, "")
    }
    return urls.toList()
  }
}
