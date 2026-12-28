package com.revanthmukka.pricetrack.domain.coupon

import com.revanthmukka.pricetrack.domain.PromoType

/** What a deal row shows as the price after the discount. */
sealed interface DealPrice {
  /** The book (or the store) shows the final price: "Final $Y" with "Reg $Z, $X off". */
  data class Final(
    val finalCents: Long,
    val regularCents: Long?,
    val offCents: Long?,
  ) : DealPrice

  /** Not printed, but the user bought the item: "Final about $Y (you paid $P)". */
  data class FromPaid(
    val finalCents: Long,
    val paidCents: Long,
    val offCents: Long,
  ) : DealPrice

  /** The user typed the shelf price: "Final $Y" with "Shelf $Z (you entered), $X off". */
  data class FromShelf(
    val finalCents: Long,
    val shelfCents: Long,
    val offCents: Long,
  ) : DealPrice

  /**
   * From costco.com: "Final $Y" with "Costco.com $Z, $X off", or "Warehouse $Z, $X off" when the
   * site's own product data had a warehouse price ([warehouse]).
   */
  data class FromCostcoCom(
    val finalCents: Long,
    val onlineCents: Long,
    val offCents: Long?,
    val warehouse: Boolean = false,
  ) : DealPrice

  /** Only the discount is known: "$X off". [checkAmount]: the amount can't be right for the known price. */
  data class OffOnly(
    val offCents: Long,
    val checkAmount: Boolean = false,
  ) : DealPrice
}

/** Picks the most precise price description for a deal. */
object DealPricing {
  /**
   * In order of precision:
   *  1. a fixed-price deal with its promo price: Final(promo, regular, regular - promo);
   *  2. a printed final price: Final(final, regular or final + discount, discount);
   *  3. a shelf price the user typed in: FromShelf(shelf - discount, shelf, discount);
   *  4. the costco.com (or warehouse) price: FromCostcoCom(final, online, discount, warehouse);
   *  5. the unit price the user paid and the discount: FromPaid(paid - discount, paid, discount);
   *  6. otherwise just the discount. Nothing is ever made up.
   * A final at or below $0 is never shown: the row falls back to "$X off" with Check amount.
   */
  fun describe(
    promoType: PromoType,
    discountCents: Long?,
    promoPriceCents: Long?,
    regularPriceCents: Long?,
    finalPriceCents: Long?,
    paidUnitCents: Long?,
    shelfPriceCents: Long? = null,
    onlinePriceCents: Long? = null,
    onlineFinalCents: Long? = null,
    onlineIsWarehouse: Boolean = false,
  ): DealPrice {
    if (promoType == PromoType.FIXED_PRICE && promoPriceCents != null) {
      val off = regularPriceCents?.let { (it - promoPriceCents).coerceAtLeast(0) }
      return DealPrice.Final(promoPriceCents, regularPriceCents, off)
    }
    val implausible = DealPrice.OffOnly(discountCents ?: 0, checkAmount = true)
    if (finalPriceCents != null) {
      if (finalPriceCents <= 0) return implausible
      val regular = regularPriceCents ?: discountCents?.let { finalPriceCents + it }
      return DealPrice.Final(finalPriceCents, regular, discountCents)
    }
    if (shelfPriceCents != null && shelfPriceCents > 0 && discountCents != null) {
      val final = DiscountSanity.finalOrNull(shelfPriceCents, discountCents) ?: return implausible
      return DealPrice.FromShelf(final, shelfPriceCents, discountCents)
    }
    if (onlinePriceCents != null && onlinePriceCents > 0) {
      val final = onlineFinalCents?.takeIf { it > 0 } ?: DiscountSanity.finalOrNull(onlinePriceCents, discountCents) ?: return implausible
      if (final >= onlinePriceCents && discountCents != null && discountCents > 0) return implausible
      return DealPrice.FromCostcoCom(final, onlinePriceCents, discountCents ?: (onlinePriceCents - final).takeIf { it > 0 }, onlineIsWarehouse)
    }
    if (paidUnitCents != null && discountCents != null) {
      val final = DiscountSanity.finalOrNull(paidUnitCents, discountCents) ?: return implausible
      return DealPrice.FromPaid(final, paidUnitCents, discountCents)
    }
    return DealPrice.OffOnly(discountCents ?: 0)
  }
}

/** Regular and final prices read from a coupon card's text. */
data class CardPrices(
  val regularCents: Long?,
  val finalCents: Long?,
)

/**
 * Reads "YOUR COST $X" / "$X* YOUR COST" / regular price lines from coupon OCR text (Costco and
 * Sam's Club books).
 *
 * The final price is the $-price right after a "YOUR COST" label (any case, with or without the
 * space), or else the price right before it ("$13.99* YOUR COST", "9.99 YOURCOST"). The regular
 * price is a printed "Reg"/"Regular"/"Was" price that agrees with the discount (within a cent),
 * or final + discount. The discount is [discountCents] when known, else an "Instant Savings $X" or
 * "SAVE $X" amount on the card. Unknown or absurd values (<= $0 or > $100,000) come back null.
 */
object CouponPrices {
  private const val MAX_CENTS = 10_000_000L

  /** Group 1: "$" (or an OCR "S" read for it), 2: dollars, 3: cents. */
  private const val PRICE = """(?:(\$|S(?=\d))\s?)?(\d{1,3}(?:,\d{3})+|\d{1,6})(?:\.(\d{2}))?(?![\d,])"""

  /** "YOUR COST" and its OCR variants: "YOURCOST", "YOUR C0ST", "Y0UR COST", "Your Cost". */
  private val LABEL = Regex("""(?i)\bY[O0]UR\s*C[O0]ST\b""")

  /** "$10.99 After $4 OFF": the price right before an "after $X off" note is the price after the discount. */
  private val AFTER_OFF = Regex("""(?i)$PRICE[*+]?\s*(?:after|w/|with)\s*(?:\$|S(?=\d))?\s?\d{1,4}(?:\.\d{2})?\s*(?:off|instant\s*savings|savings)\b""")
  private val AFTER_LABEL = Regex("""^[\s*+:.\-]*$PRICE[*+]?""")
  private val BEFORE_LABEL = Regex("""(?<![\d.,/$])$PRICE[*+]?[\s*+:\-]*$""")
  private val OFF_AFTER = Regex("""(?i)^\s*[*+]?\s*off\b""")
  private val SAVE_BEFORE = Regex("""(?i)\b(?:save|savings)\s*:?\s*$""")
  private val REGULAR = Regex("""(?i)\b(?:reg(?:ular)?\.?(?:\s*price)?|was)\s*:?\s*$PRICE""")
  private val SAVINGS = Regex("""(?i)\b(?:instant\s*savings|save)\s*:?\s*$PRICE""")

  fun extract(
    text: String,
    discountCents: Long?,
  ): CardPrices {
    val big = AmountReader.bigTicket(text)
    val finalCents = finalPrice(text, big) ?: return CardPrices(null, null)
    val discount = discountCents?.takeIf { it > 0 } ?: printedSavings(text, big)
    val printedRegular =
      REGULAR
        .findAll(text)
        .mapNotNull { cents(it, requireDollarOrCents = true, big = big) }
        .firstOrNull { reg ->
          if (discount != null) kotlin.math.abs(reg - discount - finalCents) <= 1 else reg > finalCents
        }
    val regular = printedRegular ?: discount?.let { finalCents + it }?.takeIf { valid(it) }
    return CardPrices(regular, finalCents)
  }

  private fun finalPrice(
    text: String,
    big: Boolean,
  ): Long? = labeledFinal(text, big) ?: afterOff(text, big)

  private fun afterOff(
    text: String,
    big: Boolean,
  ): Long? = AFTER_OFF.findAll(text).firstNotNullOfOrNull { m -> cents(m, requireDollarOrCents = true, big = big) }

  /** True when the text has a YOUR COST label at all (used to decide whether to look past a card's edges). */
  fun hasFinalLabel(text: String): Boolean = LABEL.containsMatchIn(text) || AFTER_OFF.containsMatchIn(text)

  private fun labeledFinal(
    text: String,
    big: Boolean,
  ): Long? {
    for (label in LABEL.findAll(text)) {
      val after = text.substring(label.range.last + 1)
      val a = AFTER_LABEL.find(after)
      if (a != null && a.groupValues[1].isNotEmpty() && !OFF_AFTER.containsMatchIn(after.substring(a.range.last + 1))) {
        cents(a, requireDollarOrCents = true, big = big)?.let { return it }
      }
      val before = text.substring(0, label.range.first)
      val b = BEFORE_LABEL.find(before)
      if (b != null && !SAVE_BEFORE.containsMatchIn(before.substring(0, b.range.first))) {
        cents(b, requireDollarOrCents = true, big = big)?.let { return it }
      }
    }
    return null
  }

  private fun printedSavings(
    text: String,
    big: Boolean,
  ): Long? =
    SAVINGS
      .findAll(text)
      .mapNotNull { m -> cents(m, requireDollarOrCents = true, big = big) }
      .firstOrNull()

  private fun cents(
    m: MatchResult,
    requireDollarOrCents: Boolean,
    big: Boolean = false,
  ): Long? {
    val hasDollar = m.groupValues[1].isNotEmpty()
    val frac = m.groupValues[3]
    if (requireDollarOrCents && !hasDollar && frac.isEmpty()) return null
    val raw = m.groupValues[2]
    // "$1399" with no decimal point is "$13⁹⁹" (superscript cents), unless the card is big-ticket.
    if (frac.isEmpty() && !raw.contains(',')) {
      return AmountReader.resolvePrice(raw, if (big) "tv" else "")?.takeIf { valid(it) }
    }
    val dollars = raw.replace(",", "").toLongOrNull() ?: return null
    val value = dollars * 100 + (frac.toLongOrNull() ?: 0L)
    return value.takeIf { valid(it) }
  }

  private fun valid(cents: Long) = cents in 1..MAX_CENTS
}
