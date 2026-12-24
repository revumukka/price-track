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

  /** Only the discount is known: "$X off". */
  data class OffOnly(
    val offCents: Long,
  ) : DealPrice
}

/** Picks the most precise price description for a deal. STUB: replaced by the full implementation. */
object DealPricing {
  fun describe(
    promoType: PromoType,
    discountCents: Long?,
    promoPriceCents: Long?,
    regularPriceCents: Long?,
    finalPriceCents: Long?,
    paidUnitCents: Long?,
  ): DealPrice = DealPrice.OffOnly(discountCents ?: 0)
}

/** Regular and final prices read from a coupon card's text. */
data class CardPrices(
  val regularCents: Long?,
  val finalCents: Long?,
)

/**
 * Reads "YOUR COST $X" / "$X* YOUR COST" / regular price lines from coupon OCR text (Costco and
 * Sam's Club books). STUB: replaced by the full implementation.
 */
object CouponPrices {
  fun extract(
    text: String,
    discountCents: Long?,
  ): CardPrices = CardPrices(null, null)
}
