package com.revanthmukka.pricetrack.domain.intake

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** All emails below are synthetic: made-up names, order numbers, products and addresses. */
class ReturnEmailTest {
  private val today = LocalDate.of(2026, 12, 23)

  private fun parse(text: String) = PurchaseTextParser.parse(text, today)

  private fun ParsedOrder.names() = lines.map { it.name }

  @Test
  fun `best buy return received`() {
    val text =
      """
      From: Best Buy <BestBuyInfo@emailinfo.bestbuy.com>
      Subject: We've received your return
      Hi Alex,
      Return received
      We've received your return and your refund is on its way.
      Original order number: BBY01-806511112222
      Return date: Dec 18, 2026

      Returned items
      Insignia - 6' HDMI Cable - Black
      SKU: 6505727
      Qty: 1
      $19.99

      Refund total: $21.64
      Refund method: Visa ending in 0000
      """.trimIndent()
    val o = parse(text)
    assertTrue(o.isReturn)
    assertEquals(StoreIds.BEST_BUY, o.store)
    assertEquals("BBY01-806511112222", o.orderId)
    assertEquals(listOf("Insignia - 6' HDMI Cable - Black"), o.names())
    val line = o.lines.single()
    assertEquals("6505727", line.productId)
    assertEquals(IdTypes.SKU, line.idType)
    assertEquals(1, line.qty)
    assertEquals(1999L, line.unitPriceCents)
    assertEquals(2164L, o.totalCents)
  }

  @Test
  fun `target refund issued`() {
    val text =
      """
      From: Target <orders@oe.target.com>
      Subject: Your refund has been issued
      Refund issued
      We've processed the return for Target order #102000111122223.

      Threshold Ceramic Vase, Medium
      Qty: 2
      $24.00
      TCIN: 54191097

      Refund of $25.92 issued to your original payment method.
      """.trimIndent()
    val o = parse(text)
    assertTrue(o.isReturn)
    assertEquals(StoreIds.TARGET, o.store)
    assertEquals("102000111122223", o.orderId)
    val vase = o.lines.single()
    assertEquals("Threshold Ceramic Vase, Medium", vase.name)
    assertEquals("54191097", vase.productId)
    assertEquals(2, vase.qty)
    assertEquals(1200L, vase.unitPriceCents)
    assertEquals(2592L, o.totalCents)
  }

  @Test
  fun `walmart return complete`() {
    val text =
      """
      Walmart.com
      Your return is complete
      Hi Jordan, your refund has been processed.
      Order# 2000111122223

      Items returned
      Great Value Paper Towels, 6 Mega Rolls
      Item # 123456789
      Qty 1
      $7.97

      Total refund $8.45
      """.trimIndent()
    val o = parse(text)
    assertTrue(o.isReturn)
    assertEquals(StoreIds.WALMART, o.store)
    assertEquals("2000111122223", o.orderId)
    val towels = o.lines.single()
    assertEquals("Great Value Paper Towels, 6 Mega Rolls", towels.name)
    assertEquals("123456789", towels.productId)
    assertEquals(797L, towels.unitPriceCents)
    assertEquals(845L, o.totalCents)
  }

  @Test
  fun `amazon refund confirmation`() {
    val text =
      """
      Amazon.com
      Your refund for Sample USB-C Cable 6ft, 2-Pack
      Hello Jordan,
      We have processed your refund. Your return for order #112-1111222-3333444 is complete.

      Sample USB-C Cable 6ft, 2-Pack
      Quantity: 1
      $11.99

      Refund subtotal: $11.99
      Refund total: $12.95
      """.trimIndent()
    val o = parse(text)
    assertTrue(o.isReturn)
    assertEquals(StoreIds.AMAZON, o.store)
    assertEquals("112-1111222-3333444", o.orderId)
    val cable = o.lines.single()
    assertEquals("Sample USB-C Cable 6ft, 2-Pack", cable.name)
    assertEquals(1, cable.qty)
    assertEquals(1199L, cable.unitPriceCents)
    assertEquals(1295L, o.totalCents)
  }

  @Test
  fun `generic store return confirmation`() {
    val text =
      """
      Sample Outdoor Supply Co.
      Return Confirmation
      Your return has been processed and a credit was issued.
      Order number: SO12345678

      Sample Trail Running Shoes, Size 10
      Item #: TRS-1001
      Qty: 1
      Price: $89.00

      Refunded: $89.00
      """.trimIndent()
    val o = parse(text)
    assertTrue(o.isReturn)
    assertEquals("SO12345678", o.orderId)
    val shoes = o.lines.single()
    assertTrue(shoes.name.startsWith("Sample Trail Running Shoes"))
    assertEquals("TRS-1001", shoes.productId)
    assertEquals(8900L, shoes.unitPriceCents)
    assertEquals(8900L, o.totalCents)
  }

  @Test
  fun `order confirmation with a returns footer is not a return`() {
    val text =
      """
      From: Best Buy <BestBuyInfo@emailinfo.bestbuy.com>
      Subject: Thanks for your order
      Your order number is BBY01-806533334444.

      Apple - AirPods Pro 2 (USB-C) - White
      SKU: 6447382
      Qty: 1
      $189.99

      Order Total $205.66

      Returns
      Need to make a return? Most items can be returned within 15 days. See our return policy.
      Free returns on most items. Your return window closes Jan 17, 2027.
      Start a return | Returns & Exchanges | Help
      Items will be refunded to your original payment method if canceled.
      """.trimIndent()
    val o = parse(text)
    assertFalse(o.isReturn)
    assertEquals("BBY01-806533334444", o.orderId)
    assertEquals(1, o.lines.size)
    assertEquals(20566L, o.totalCents)
  }
}
