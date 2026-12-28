package com.revanthmukka.pricetrack.domain.coupon

import com.revanthmukka.pricetrack.domain.PromoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscountSanityTest {
  @Test fun advil_450_dollars_becomes_4_50_once_the_warehouse_price_is_known() {
    assertEquals(SaneDiscount(450, false), DiscountSanity.check(45_000, listOf(1999)))
    assertEquals(SaneDiscount(450, false), DiscountSanity.check(45_000, listOf(null, 2299, null)))
  }

  @Test fun ambiguous_without_any_price_reads_cents_and_flags() {
    assertEquals(SaneDiscount(330, true), DiscountSanity.check(33_000, emptyList()))
    assertEquals(SaneDiscount(1250, true), DiscountSanity.check(125_000, emptyList(), "Organic shumai"))
  }

  @Test fun big_ticket_or_a_higher_price_keeps_whole_dollars() {
    assertEquals(SaneDiscount(45_000, false), DiscountSanity.check(45_000, emptyList(), "Sealy queen mattress"))
    assertEquals(SaneDiscount(45_000, false), DiscountSanity.check(45_000, listOf(199_999)))
  }

  @Test fun whole_hundreds_stay_dollars_unless_a_price_rules_them_out() {
    assertEquals(SaneDiscount(10_000, false), DiscountSanity.check(10_000, emptyList()))
    assertEquals(SaneDiscount(50_000, false), DiscountSanity.check(50_000, listOf(129_999)))
    assertEquals(SaneDiscount(100, false), DiscountSanity.check(10_000, listOf(1999)))
  }

  @Test fun impossible_small_amounts_are_flagged_not_rescaled() {
    // $5 off a $3.99 item: flagged, never turned into $0.05.
    assertEquals(SaneDiscount(500, true), DiscountSanity.check(500, listOf(399)))
    // Cents still at or above the price: flagged.
    assertEquals(SaneDiscount(450, true), DiscountSanity.check(45_000, listOf(399)))
  }

  @Test fun a_known_price_clears_an_old_flag() {
    assertEquals(SaneDiscount(450, false), DiscountSanity.check(450, listOf(1999), flagged = true))
    assertEquals(SaneDiscount(450, true), DiscountSanity.check(450, emptyList(), flagged = true))
  }

  @Test fun printed_final_price_rules_out_a_huge_discount() {
    assertEquals(SaneDiscount(450, false), DiscountSanity.check(45_000, emptyList(), finalCents = 1549).copy(checkAmount = false))
    assertTrue(DiscountSanity.check(45_000, emptyList(), finalCents = 1549).discountCents == 450L)
  }

  @Test fun final_is_never_zero_or_negative() {
    assertEquals(null, DiscountSanity.finalOrNull(1999, 45_000))
    assertEquals(null, DiscountSanity.finalOrNull(450, 450))
    assertEquals(1549L, DiscountSanity.finalOrNull(1999, 450))
    val shown = DealPricing.describe(PromoType.AMOUNT_OFF, 45_000, null, null, null, null, onlinePriceCents = 1999, onlineIsWarehouse = true)
    assertEquals(DealPrice.OffOnly(45_000, checkAmount = true), shown)
    val fixed = DealPricing.describe(PromoType.AMOUNT_OFF, 450, null, null, null, null, onlinePriceCents = 1999, onlineIsWarehouse = true)
    assertEquals(DealPrice.FromCostcoCom(1549, 1999, 450, warehouse = true), fixed)
    assertFalse(DealPricing.describe(PromoType.AMOUNT_OFF, 400, null, null, 0, null) is DealPrice.Final)
  }
}
