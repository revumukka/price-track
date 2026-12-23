package com.revanthmukka.pricetrack.domain.intake

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Shared text that is just a product link (with words around it) goes to the link flow, not the item list. */
class SharedContentTest {
  private val today = LocalDate.of(2026, 12, 23)

  @Test
  fun `a target link surrounded by text is a link share`() {
    val order = PurchaseTextParser.parse("Check this out https://www.target.com/p/kitchenaid-stand-mixer/-/A-54191097?clkid=abc123 so nice", today)
    assertTrue(order.isLinkShare())
    val link = order.links.single()
    assertEquals(StoreIds.TARGET, link.store)
    assertEquals("54191097", link.productId)
    assertEquals(IdTypes.TCIN, link.idType)
    assertFalse("tracking parameters are dropped", link.url.contains("clkid"))
  }

  @Test
  fun `a bare link from a store app is a link share`() {
    assertTrue(PurchaseTextParser.parse("https://www.bestbuy.com/site/apple-airpods/6447382.p?skuId=6447382", today).isLinkShare())
  }

  @Test
  fun `an order email with prices and product links is not a link share`() {
    val text =
      """
      Thanks for your order! Order #102000000000001
      Placed on December 3, 2026
      Stand Mixer 5 Qt
      Qty: 1
      ${'$'}299.99
      https://www.target.com/p/stand-mixer/-/A-54191097
      Subtotal ${'$'}299.99
      """.trimIndent()
    assertFalse(PurchaseTextParser.parse(text, today).isLinkShare())
  }

  @Test
  fun `text without links is not a link share`() {
    assertFalse(PurchaseTextParser.parse("Remember to buy milk", today).isLinkShare())
  }
}
