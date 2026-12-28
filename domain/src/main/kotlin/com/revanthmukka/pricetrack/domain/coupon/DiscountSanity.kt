package com.revanthmukka.pricetrack.domain.coupon

/** A deal's discount after the plausibility check, and whether the user should look at the scan. */
data class SaneDiscount(
  val discountCents: Long,
  val checkAmount: Boolean,
)

/**
 * One check for every deal amount: at OCR time, whenever a price for the deal or its item becomes
 * known (book regular price, a typed shelf price, the Costco.com or warehouse price, what was paid),
 * in the startup sweep over stored deals, and before showing a price.
 *
 * The coupon book prints cents as superscript ("SAVE $4⁵⁰"), which OCR can read as "$450":
 *  - a whole-dollar amount of 3+ digits not ending in "00" (450, 330, 1250) is ambiguous: it stays
 *    whole dollars only when a known price is above it, or (with no price) on a big-ticket card;
 *    otherwise it is read as cents;
 *  - a discount at or above the lowest known price is impossible: a whole-dollar amount is read as
 *    cents instead, and if that still doesn't fit, it is flagged "Check amount";
 *  - with no known price and no big-ticket words, the cents reading is kept and flagged;
 *  - an ambiguous amount above a printed final price (YOUR COST) is read as cents.
 * Nothing is ever invented: the result is always the amount as read, or the same digits as cents.
 */
object DiscountSanity {
  fun check(
    discountCents: Long,
    knownPricesCents: List<Long?>,
    context: String = "",
    flagged: Boolean = false,
    finalCents: Long? = null,
  ): SaneDiscount {
    if (discountCents <= 0) return SaneDiscount(discountCents, true)
    val cap = knownPricesCents.filterNotNull().filter { it > 0 }.minOrNull()
    val wholeDollars = discountCents % 100 == 0L
    val dollars = discountCents / 100
    val ambiguous = wholeDollars && dollars >= 100 && dollars % 100 != 0L
    val asCents = dollars
    return when {
      // "$450 off" with a printed YOUR COST of $15.49: the cents reading.
      ambiguous && finalCents != null && finalCents > 0 && discountCents > finalCents && !AmountReader.bigTicket(context) ->
        SaneDiscount(asCents, cap != null && asCents >= cap)
      ambiguous && cap != null && cap > discountCents -> SaneDiscount(discountCents, false)
      ambiguous && cap == null && AmountReader.bigTicket(context) -> SaneDiscount(discountCents, flagged)
      ambiguous && cap == null -> SaneDiscount(asCents, true)
      ambiguous -> SaneDiscount(asCents, asCents >= cap!!)
      cap != null && discountCents >= cap ->
        // Only 3+ digit readings can be superscript cents ($5 off a $3.99 item is just wrong).
        if (wholeDollars && dollars >= 100 && asCents in 1 until cap) SaneDiscount(asCents, false) else SaneDiscount(discountCents, true)
      // A price is known and the amount fits under it: nothing left to check.
      cap != null -> SaneDiscount(discountCents, false)
      else -> SaneDiscount(discountCents, flagged)
    }
  }

  /** A final price worth showing: positive and below the price it came from. */
  fun finalOrNull(
    priceCents: Long?,
    discountCents: Long?,
  ): Long? {
    if (priceCents == null || priceCents <= 0) return null
    val final = priceCents - (discountCents ?: 0)
    return final.takeIf { it > 0 }
  }
}
