package com.revanthmukka.pricetrack.domain.coupon

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.PartialRange
import com.revanthmukka.pricetrack.domain.text.Keywords
import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.max

/** One recognized word with its bounding box (ML Kit element or Tesseract TSV word). */
data class OcrWord(
  val text: String,
  val left: Int,
  val top: Int,
  val width: Int,
  val height: Int,
  /** Character boxes when the OCR engine gives them (superscript cents show up as smaller digits). */
  val symbols: List<OcrSymbol> = emptyList(),
) {
  val cx: Int get() = left + width / 2
  val cy: Int get() = top + height / 2
}

data class RawCouponCard(
  val discountCents: Long,
  /** Cleaned, display-ready title (see [CouponTitleCleaner]). */
  val title: String,
  /** The OCR text the title came from, kept for the "View coupon" sheet. */
  val rawTitle: String,
  val itemNumbers: List<String>,
  val variableItems: Boolean,
  val keywords: List<String>,
  val quantityLimit: Int?,
  /** Card-level "Valid ..." override, resolved later against page/post ranges. */
  val dateOverride: PartialRange?,
  /** Regular price and final ("YOUR COST") price printed on the card, when readable. */
  val regularPriceCents: Long? = null,
  val finalPriceCents: Long? = null,
  /** The SAVE amount could be dollars or superscript cents with nothing to decide: show "Check amount". */
  val amountUncertain: Boolean = false,
)

/**
 * Port of `parse_coupon_page_cards`: spatially groups each `SAVE $XX` badge with the product
 * title, `Item 1234567` numbers, "Item numbers vary" flag and `LIMIT N` text beneath it.
 *
 * Pixel constants match the Python version, which was calibrated on pages upscaled to about
 * 2550 px wide; the Android OCR step scales images to that width before recognition.
 */
object CouponCardParser {
  /** How far past an estimated card box the YOUR COST line may sit (pixels of the scan). */
  private const val EDGE_SLACK_X = 60
  private const val EDGE_SLACK_Y = 90

  const val TARGET_WIDTH = 2550

  private val itemNumRe = Regex("""\b(\d{6,7})\b""")
  private val saveAmountRe = Regex("""^\$?(\d{1,4}(?:\.\d{2})?)[*?]?\s*$""")
  private val glued = Regex("""^SAVE[:\s]*([S$]?\d{1,4}(?:\.\d{2})?)[*?.,]*$""", RegexOption.IGNORE_CASE)
  private val cutoffRe = Regex("""\b(?:Item|Items|LIMIT|Warehouse|Sizes|Selection)\b""", RegexOption.IGNORE_CASE)
  private val leadInRe =
    Regex("""^(?:SAVE|OFF|Online|\+Online|Business|Center|\+Business|[S$]\d{1,4}(?:\.\d{2})?[*?]?|\d{1,4}(?:\.\d{2})?[*?])\s+""", RegexOption.IGNORE_CASE)
  private val itemsAttachedRe = Regex("""\bItem(?:s|\s*#)?\s*:?\s*([\d,\s/]{6,40})""", RegexOption.IGNORE_CASE)
  private val variableRe = Regex("""item\s+numbers?\s+vary""", RegexOption.IGNORE_CASE)
  private val limitRe = Regex("""\bLIMIT\s+(\d{1,2})\b""", RegexOption.IGNORE_CASE)
  private val startsWithAmount = Regex("""^[S$]?\d""")
  private val minDiscount = BigDecimal("0.50")
  private val maxDiscount = BigDecimal("2500")

  /** Port of `_extract_amount`: "$10*", "S10", "10.00" -> cents, within $0.50..$2,500. */
  fun extractAmountCents(token: String): Long? {
    var cleaned = token.trim().trimStart('S', 's').trimEnd('*', '?', '.', ',', ';', ':', ')')
    if (cleaned.startsWith("$")) cleaned = cleaned.substring(1)
    val m = saveAmountRe.matchEntire(cleaned) ?: return null
    val value = m.groupValues[1].toBigDecimalOrNull() ?: return null
    if (value < minDiscount || value > maxDiscount) return null
    return Money.toCents(value)
  }

  private data class Badge(
    val x: Int,
    val y: Int,
    val cents: Long,
    /** Plain digits (no decimal point, 3+ digits, not ending in 00) that may hide superscript cents. */
    val ambiguousDigits: String? = null,
  )

  private val plainDigits = Regex("""^[S$]?(\d{3,4})[*?.,]*$""")

  /** The amount a SAVE badge shows: superscript geometry first, then the digits (maybe ambiguous). */
  private fun badgeAmount(
    word: OcrWord,
    next: OcrWord?,
    x: Int,
    y: Int,
  ): Badge? {
    val token = glued.matchEntire(word.text.trim())?.groupValues?.get(1) ?: word.text.trim()
    AmountReader.superscriptCents(word)?.let { return Badge(x, y, it) }
    if (next != null) AmountReader.splitCents(word.copy(text = token), next)?.let { return Badge(x, y, it) }
    val cents = extractAmountCents(token) ?: return null
    val digits = plainDigits.matchEntire(token)?.groupValues?.get(1)?.takeIf { !it.endsWith("00") }
    return Badge(x, y, cents, digits)
  }

  fun parse(
    words: List<OcrWord>,
    width: Int,
    height: Int,
    referenceYear: Int?,
  ): List<RawCouponCard> {
    if (words.isEmpty() || width <= 0 || height <= 0) return emptyList()
    val badges = findBadges(words, width, height)
    if (badges.isEmpty()) return emptyList()

    val colWidth = max((width * 0.34).toInt(), 300)
    val cardHeight = max((height * 0.28).toInt(), 320)
    val cards = mutableListOf<RawCouponCard>()

    for (badge in badges) {
      var b = badge
      var boxRight = b.x + colWidth
      var boxBottom = b.y + cardHeight
      // Clamp when another badge sits cleanly below / beside this one.
      for (o in badges) {
        if (o.x == b.x && o.y == b.y) continue
        if (abs(o.x - b.x) < (width * 0.16).toInt() && o.y > b.y + 40 && o.y < boxBottom) boxBottom = o.y - 10
        if (abs(o.y - b.y) < (height * 0.08).toInt() && o.x > b.x + 40 && o.x < boxRight) boxRight = o.x - 10
      }
      val zone =
        words
          .filter { it.left in (b.x - 30)..boxRight && it.top in (b.y + 20)..boxBottom }
          .sortedWith(compareBy<OcrWord>({ it.top / 28 }, { it.left }))
      if (zone.isEmpty()) continue
      val zoneText = zone.joinToString(" ") { it.text }

      val cutoff = cutoffRe.split(zoneText, limit = 2).first()
      var title = cutoff.replace(Regex("\\s+"), " ").trim(' ', '-', '*', '.', ',', ':', '|', '®', '™')
      // Strip badge leftovers such as "$2*", "SAVE", "OFF" that OCR places at the start of the title.
      repeat(3) { title = leadInRe.replace(title, "").trim() }
      if (title.length > 90) title = title.take(90).substringBeforeLast(' ')

      val itemNums = LinkedHashSet<String>()
      for (m in itemsAttachedRe.findAll(zoneText)) {
        itemNumRe.findAll(m.groupValues[1]).forEach { itemNums += it.groupValues[1] }
      }
      val variable = variableRe.containsMatchIn(zoneText)
      val keywords = Keywords.extractBrandKeywords(title.ifEmpty { zoneText })
      val rawTitle = title
      val cleanTitle = CouponTitleCleaner.clean(title)
      val limit = limitRe.find(zoneText)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..50 }

      if (itemNums.isEmpty() && !variable && keywords.isEmpty()) continue
      val nums = itemNums.toList()
      // "SAVE $3³⁰" read as "$330": decide between dollars and cents from the card's printed prices and words.
      var uncertain = false
      b.ambiguousDigits?.let { digits ->
        val printed = CouponPrices.extract(zoneText, null)
        val known = listOfNotNull(printed.regularCents, printed.finalCents).maxOrNull()
        AmountReader.resolveDiscount(digits, known, zoneText)?.let { r ->
          b = b.copy(cents = r.cents)
          uncertain = r.uncertain
        }
      }
      var prices = CouponPrices.extract(zoneText, b.cents)
      if (prices.finalCents == null && !CouponPrices.hasFinalLabel(zoneText)) {
        // The YOUR COST line often sits just below or right of the estimated card box.
        val wider =
          words
            .filter { it.left in (b.x - 30)..(boxRight + EDGE_SLACK_X) && it.top in (b.y + 20)..(boxBottom + EDGE_SLACK_Y) }
            .filterNot { w -> badges.any { o -> (o.x != b.x || o.y != b.y) && w.left >= o.x - 30 && w.top >= o.y + 20 && w.left < o.x + colWidth && w.top < o.y + cardHeight } }
            .sortedWith(compareBy<OcrWord>({ it.top / 28 }, { it.left }))
        val widerPrices = CouponPrices.extract(wider.joinToString(" ") { it.text }, b.cents)
        if (widerPrices.finalCents != null) prices = widerPrices
      }
      cards +=
        RawCouponCard(
          discountCents = b.cents,
          title = cleanTitle.ifEmpty { if (nums.isNotEmpty()) "Item ${nums.first()}" else "Coupon Book Deal" },
          rawTitle = rawTitle,
          itemNumbers = nums,
          variableItems = variable || nums.isEmpty(),
          keywords = keywords,
          quantityLimit = limit,
          dateOverride = CouponDates.findCardOverride(zoneText, referenceYear),
          regularPriceCents = prices.regularCents,
          finalPriceCents = prices.finalCents,
          amountUncertain = uncertain,
        )
    }
    return cards
  }

  private fun findBadges(
    words: List<OcrWord>,
    width: Int,
    height: Int,
  ): List<Badge> {
    val badges = mutableListOf<Badge>()
    val rowTolerance = max(40, (height * 0.03).toInt())
    val maxGap = (width * 0.14).toInt()
    for ((i, w) in words.withIndex()) {
      if (glued.matchEntire(w.text.trim()) != null) {
        badgeAmount(w, words.getOrNull(i + 1), w.left, w.top)?.let { badges += it }
        continue
      }
      if (w.text.uppercase().trimEnd(':') != "SAVE") continue
      // Prefer the next few words (reading order), then any word on the same row to the right.
      val following = words.subList(i + 1, minOf(words.size, i + 4))
      val rest = words.filterIndexed { idx, _ -> idx != i } - following.toSet()
      val candidates =
        following +
          rest.filter { abs(it.cy - w.cy) <= rowTolerance }.sortedBy { it.left }
      var found: Badge? = null
      for (nxt in candidates) {
        if (abs(nxt.cy - w.cy) > rowTolerance) continue
        if (nxt.left < w.left - 10 || nxt.left - (w.left + w.width) > maxGap) continue
        if (nxt.text.startsWith("$") || startsWithAmount.containsMatchIn(nxt.text)) {
          val after = words.getOrNull(words.indexOf(nxt) + 1)
          found = badgeAmount(nxt, after, w.left, w.top)
          if (found != null) break
        }
      }
      found?.let { badges += it }
    }
    return badges.distinct()
  }
}
