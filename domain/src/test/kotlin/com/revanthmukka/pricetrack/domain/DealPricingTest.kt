package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.coupon.CardPrices
import com.revanthmukka.pricetrack.domain.coupon.CouponPrices
import com.revanthmukka.pricetrack.domain.coupon.DealPrice
import com.revanthmukka.pricetrack.domain.coupon.DealPricing
import org.junit.Assert.assertEquals
import org.junit.Test

/** Card texts are synthetic except for the two quoted Costco OCR snippets, which carry no personal data. */
class DealPricingTest {
  @Test
  fun `costco card with glued YOURCOST and the price after the label`() {
    val text =
      """
      SAVE
      $200
      Sample Brand 15" Laptop
      16GB RAM, 512GB SSD
      Item 1111111
      LIMIT 2
      9.99 YOURCOST $999.99
      """.trimIndent()
    assertEquals(CardPrices(regularCents = 119999, finalCents = 99999), CouponPrices.extract(text, 20000))
  }

  @Test
  fun `costco card with the price before the label`() {
    val text =
      """
      $4 OFF
      Sample Paper Towels
      12 Rolls
      Item 2222222
      $13.99* YOUR COST
      LIMIT 5
      *Valid while supplies last.
      """.trimIndent()
    assertEquals(CardPrices(regularCents = 1799, finalCents = 1399), CouponPrices.extract(text, 400))
  }

  @Test
  fun `regular price unknown without a discount or a printed regular price`() {
    assertEquals(CardPrices(null, 1399), CouponPrices.extract("Sample Soap\n$13.99* your cost", null))
  }

  @Test
  fun `printed regular price is used only when consistent`() {
    val text = "Sample Blender\nReg $89.99\nYOUR COST $69.99"
    assertEquals(CardPrices(8999, 6999), CouponPrices.extract(text, 2000))
    // Discount does not agree with the printed price: fall back to final + discount.
    assertEquals(CardPrices(7999, 6999), CouponPrices.extract(text, 1000))
    // Unknown discount: a printed regular above the final price is taken.
    assertEquals(CardPrices(8999, 6999), CouponPrices.extract(text, null))
  }

  @Test
  fun `sams club instant savings style`() {
    val text =
      """
      Member's Mark Sample Trail Mix, 3 lbs.
      Instant Savings $3.00
      Your Cost $10.98
      Reg $13.98
      Item 333333
      """.trimIndent()
    assertEquals(CardPrices(1398, 1098), CouponPrices.extract(text, null))
    assertEquals(CardPrices(1398, 1098), CouponPrices.extract(text, 300))
  }

  @Test
  fun `no price on the card`() {
    val text = "SAVE \$5\nSample Vitamins 300 Count\nItem 4444444\nLIMIT 2"
    assertEquals(CardPrices(null, null), CouponPrices.extract(text, 500))
    assertEquals(CardPrices(null, null), CouponPrices.extract("", null))
  }

  @Test
  fun `absurd prices are rejected and off amounts are not final prices`() {
    assertEquals(CardPrices(null, null), CouponPrices.extract("YOUR COST $0.00", 500))
    assertEquals(CardPrices(null, null), CouponPrices.extract("YOUR COST $250,000.00", 500))
    assertEquals(CardPrices(null, null), CouponPrices.extract("YOUR COST \$5 OFF", 500))
  }

  @Test
  fun `describe fixed price promo`() {
    assertEquals(
      DealPrice.Final(1999, 2999, 1000),
      DealPricing.describe(PromoType.FIXED_PRICE, null, 1999, 2999, null, null),
    )
    assertEquals(
      DealPrice.Final(1999, null, null),
      DealPricing.describe(PromoType.FIXED_PRICE, null, 1999, null, null, 2500),
    )
  }

  @Test
  fun `describe printed final price`() {
    assertEquals(DealPrice.Final(1399, 1799, 400), DealPricing.describe(PromoType.AMOUNT_OFF, 400, null, null, 1399, 1700))
    assertEquals(DealPrice.Final(1399, 1899, 400), DealPricing.describe(PromoType.AMOUNT_OFF, 400, null, 1899, 1399, null))
    assertEquals(DealPrice.Final(1399, null, null), DealPricing.describe(PromoType.AMOUNT_OFF, null, null, null, 1399, null))
  }

  @Test
  fun `describe from the paid price`() {
    assertEquals(DealPrice.FromPaid(1300, 1700, 400), DealPricing.describe(PromoType.AMOUNT_OFF, 400, null, null, null, 1700))
    // A final at or below $0 is never shown.
    assertEquals(DealPrice.OffOnly(400, checkAmount = true), DealPricing.describe(PromoType.AMOUNT_OFF, 400, null, null, null, 300))
    // FIXED_PRICE without a promo price falls through to the same rules.
    assertEquals(DealPrice.FromPaid(1300, 1700, 400), DealPricing.describe(PromoType.FIXED_PRICE, 400, null, null, null, 1700))
  }

  @Test
  fun `describe discount only`() {
    assertEquals(DealPrice.OffOnly(400), DealPricing.describe(PromoType.AMOUNT_OFF, 400, null, null, null, null))
    assertEquals(DealPrice.OffOnly(0), DealPricing.describe(PromoType.AMOUNT_OFF, null, null, null, null, 1700))
  }
}
