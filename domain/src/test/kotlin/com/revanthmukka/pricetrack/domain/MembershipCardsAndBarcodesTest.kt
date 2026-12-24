package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.barcode.Barcodes
import com.revanthmukka.pricetrack.domain.store.MembershipCards
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake card and receipt numbers only. */
class MembershipCardsAndBarcodesTest {
  @Test
  fun `detects sams club from a 17 digit number starting with 101`() {
    assertEquals(StoreIds.SAMS_CLUB, MembershipCards.detectStore("10111112222333344"))
    assertEquals(StoreIds.SAMS_CLUB, MembershipCards.detectStore("1011 1112 2223 3334 4"))
  }

  @Test
  fun `detects costco from a 12 digit member number or 13 digit card barcode`() {
    assertEquals(StoreIds.COSTCO, MembershipCards.detectStore("111122223333"))
    assertEquals(StoreIds.COSTCO, MembershipCards.detectStore("1111-2222-3333"))
    assertEquals(StoreIds.COSTCO, MembershipCards.detectStore("1111122223333"))
  }

  @Test
  fun `unsure numbers give null`() {
    assertNull(MembershipCards.detectStore(""))
    assertNull(MembershipCards.detectStore("12345"))
    assertNull(MembershipCards.detectStore("9111122223333")) // 13 digits not starting with 1
    assertNull(MembershipCards.detectStore("20211112222333344")) // 17 digits, wrong prefix
    assertNull(MembershipCards.detectStore("11112222333344445555"))
  }

  @Test
  fun `normalize and mask`() {
    assertEquals("111122223333", MembershipCards.normalize(" 1111 2222-3333 "))
    assertEquals("\u2022\u2022\u2022\u2022 3333", MembershipCards.mask("1111 2222 3333"))
    assertEquals("123", MembershipCards.mask("123"))
  }

  @Test
  fun `code 128 patterns start and end with a bar`() {
    for (text in listOf("111122223333", "21000100000002612050")) {
      val bars = Barcodes.code128(text)
      assertNotNull(bars)
      bars!!
      assertTrue(bars.isNotEmpty())
      assertTrue("starts with a bar", bars.first())
      assertTrue("ends with a bar", bars.last())
      assertArrayEquals(bars, Barcodes.code128(text))
    }
    assertTrue(Barcodes.code128("111122223333")!!.size != Barcodes.code128("21000100000002612050")!!.size)
  }

  @Test
  fun `code 128 rejects blank long and unencodable text`() {
    assertNull(Barcodes.code128(""))
    assertNull(Barcodes.code128("   "))
    assertNull(Barcodes.code128("1".repeat(81)))
    assertNull(Barcodes.code128("caf\u00e9 \u2603"))
  }
}
