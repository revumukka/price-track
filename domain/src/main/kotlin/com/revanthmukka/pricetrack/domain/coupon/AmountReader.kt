package com.revanthmukka.pricetrack.domain.coupon

import kotlin.math.max

/** One recognized character with its box (ML Kit Text Recognition symbols), scaled like [OcrWord]. */
data class OcrSymbol(
  val text: String,
  val left: Int,
  val top: Int,
  val width: Int,
  val height: Int,
) {
  val bottom: Int get() = top + height
}

/** A dollar amount read from a coupon, and whether it still needs a human look ("Check amount"). */
data class AmountReading(
  val cents: Long,
  val uncertain: Boolean = false,
)

/**
 * Reads coupon amounts whose cents are printed as superscript ("SAVE $3³⁰" means $3.30, and OCR
 * often reads it as "$330"): first from glyph geometry (small or raised trailing digits), then by
 * plausibility rules when only the digits are known.
 */
object AmountReader {
  /** Trailing digits shorter than this share of the leading digit are superscript cents. */
  private const val SMALL = 0.75

  /** Or raised: their bottom sits this share of the leading digit's height above its baseline. */
  private const val RAISED = 0.2

  private val BIG_TICKET =
    Regex(
      """(?i)\b(tvs?|television|oled|qled|mattress(es)?|sofas?|sectionals?|couch|recliners?|laptops?|notebook computer|computers?|desktop|""" +
        """appliances?|refrigerators?|fridge|freezers?|washers?|dryers?|dishwashers?|ranges?|ovens?|tires?|furniture|grills?|hot\s*tubs?|""" +
        """spas?|treadmills?|ellipticals?|generators?|patio\s*set|dining\s*set|bed\s*frame|bedroom\s*set|playsets?|e-?bikes?|kayaks?)\b""",
    )

  /** The card is about a big-ticket item, where a 3-digit discount in whole dollars is plausible. */
  fun bigTicket(context: String): Boolean = BIG_TICKET.containsMatchIn(context)

  /**
   * "$3" followed by smaller or raised "30" inside one word's symbols: 330 cents. Null when there
   * are no symbol boxes, fewer than 3 digits, or the trailing digits look like the leading ones.
   */
  fun superscriptCents(word: OcrWord): Long? {
    val digits = word.symbols.filter { it.text.length == 1 && it.text[0].isDigit() }
    if (digits.size < 3) return null
    val lead = digits.first()
    val tail = digits.takeLast(2)
    if (lead.height <= 0) return null
    val small = tail.all { it.height < lead.height * SMALL }
    val raised = tail.all { it.bottom < lead.bottom - lead.height * RAISED }
    if (!small && !raised) return null
    val dollars = digits.dropLast(2).joinToString("") { it.text }.toLongOrNull() ?: return null
    return dollars * 100 + tail.joinToString("") { it.text }.toLong()
  }

  /**
   * ML Kit sometimes splits the superscript cents into their own word: "$3" then a small "30"
   * right after it, top-aligned. Returns the combined cents, or null when [next] isn't that.
   */
  fun splitCents(
    amount: OcrWord,
    next: OcrWord,
  ): Long? {
    val dollars = Regex("""^[S$]?(\d{1,4})[*?]?$""").matchEntire(amount.text.trim())?.groupValues?.get(1)?.toLongOrNull() ?: return null
    val cents = Regex("""^(\d{2})[*?]?$""").matchEntire(next.text.trim())?.groupValues?.get(1)?.toLongOrNull() ?: return null
    val gap = next.left - (amount.left + amount.width)
    val close = gap in -amount.height / 4..max(amount.height / 2, 1)
    val smaller = next.height < amount.height * SMALL
    val topAligned = next.top <= amount.top + amount.height * 0.3
    return if (close && smaller && topAligned) dollars * 100 + cents else null
  }

  /**
   * A discount read as plain digits with no decimal point. One or two digits, or three or more
   * ending in "00" ($10, $100, $500), are whole dollars. Otherwise (330, 450, 299, 1250) it's either
   * D dollars or D cents: whole dollars only with evidence (a known price above D, or a big-ticket
   * card) and never when D is at least the known regular price; else cents. Without any evidence
   * either way, the cents reading is kept and flagged for a look.
   */
  fun resolveDiscount(
    digits: String,
    knownPriceCents: Long?,
    context: String,
  ): AmountReading? {
    val d = digits.toLongOrNull() ?: return null
    if (digits.length < 3 || digits.endsWith("00")) return AmountReading(d * 100)
    val asDollars = d * 100
    val dollarsImpossible = knownPriceCents != null && asDollars >= knownPriceCents
    val dollarsLikely = (knownPriceCents != null && knownPriceCents > asDollars) || bigTicket(context)
    return when {
      dollarsLikely && !dollarsImpossible -> AmountReading(asDollars)
      knownPriceCents != null -> AmountReading(d)
      else -> AmountReading(d, uncertain = true)
    }
  }

  /** A printed price with no decimal point ("$1399" for "$13⁹⁹"): cents unless the card is big-ticket. */
  fun resolvePrice(
    digits: String,
    context: String,
  ): Long? {
    val d = digits.toLongOrNull() ?: return null
    if (digits.length < 3 || digits.endsWith("00") || bigTicket(context)) return d * 100
    return d
  }
}
