package com.revanthmukka.pricetrack.domain.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MembershipCardsTest {
  @Test fun costco_numbers() {
    assertEquals(StoreIds.COSTCO, MembershipCards.detectStore("1112 2223 3334"))
    assertEquals(StoreIds.COSTCO, MembershipCards.detectStore("1999888777666"))
  }

  @Test fun sams_numbers() {
    assertEquals(StoreIds.SAMS_CLUB, MembershipCards.detectStore("10100000000000001"))
    assertEquals(StoreIds.SAMS_CLUB, MembershipCards.detectStore("1010000000001"))
    assertEquals(StoreIds.SAMS_CLUB, MembershipCards.detectStore("71234567890123"))
    assertEquals(StoreIds.SAMS_CLUB, MembershipCards.detectStore("101-2345-6789-0123"))
  }

  @Test fun unknown_numbers() {
    assertNull(MembershipCards.detectStore("12345"))
    assertNull(MembershipCards.detectStore("123456789012345678"))
    assertNull(MembershipCards.detectStore("2999888777666"))
  }

  @Test fun status_attention() {
    assertEquals(
      listOf(StoreAccountStatus.NEEDS_SIGN_IN, StoreAccountStatus.NEEDS_YOU, StoreAccountStatus.SITE_CHANGED),
      StoreAccountStatus.entries.filter { it.needsAttention },
    )
    assertEquals(StoreAccountStatus.CARD_ONLY, StoreAccountStatus.of("CARD_ONLY"))
    assertNull(StoreAccountStatus.of("nope"))
  }
}
