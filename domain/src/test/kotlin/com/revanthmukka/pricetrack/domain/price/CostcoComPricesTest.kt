package com.revanthmukka.pricetrack.domain.price

import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.coupon.DealPrice
import com.revanthmukka.pricetrack.domain.coupon.DealPricing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** costco.com prices read in the app's WebView (all fixtures synthetic). */
class CostcoComPricesTest {
  private val searchJson =
    """
    {"response": {"numFound": 2, "docs": [
      {"item_number": "1111111", "item_product_name": "Other Swabs 500 ct", "item_location_pricing_salePrice": 9.99},
      {"item_number": "1896208", "item_product_name": "Sample Cotton Swabs 3 x 625 ct",
       "item_location_pricing_listPrice": 14.99, "item_location_pricing_salePrice": 12.99}
    ]}}
    """.trimIndent()

  @Test
  fun `search API json with a matching item number`() {
    val r = CostcoComPrices.parse(CostcoPageScan("https://www.costco.com/s?keyword=1896208", apiTexts = listOf(searchJson)), listOf("1896208"))
    r as CostcoLookup.Found
    assertEquals("1896208", r.itemNumber)
    assertEquals(1499L, r.onlineCents)
    // costco.com already shows $2 off: that is the final price.
    assertEquals(1299L, r.siteFinalCents)
    assertEquals(1299L, r.finalCents(bookDiscountCents = 200))
    assertTrue(r.name.contains("Cotton Swabs"))
  }

  @Test
  fun `card with several item numbers tries each one`() {
    val r = CostcoComPrices.parse(CostcoPageScan("u", apiTexts = listOf(searchJson)), listOf("3610583", "1896208"))
    assertEquals("1896208", (r as CostcoLookup.Found).itemNumber)
  }

  @Test
  fun `other items on the page never count`() {
    val r = CostcoComPrices.parse(CostcoPageScan("u", apiTexts = listOf(searchJson), pageText = "Item 2222222 $9.99"), listOf("3610583"))
    assertEquals(CostcoLookup.NotFound, r)
  }

  @Test
  fun `online price without a shown discount uses the book discount`() {
    val api = """{"products":[{"itemNumber":"3610583","name":"Sample Swabs","price":"${'$'}16.49"}]}"""
    val r = CostcoComPrices.parse(CostcoPageScan("u", apiTexts = listOf(api)), listOf("3610583")) as CostcoLookup.Found
    assertEquals(1649L, r.onlineCents)
    assertNull(r.siteFinalCents)
    assertEquals(1449L, r.finalCents(bookDiscountCents = 200))
  }

  @Test
  fun `json-ld offer on a product page`() {
    val ld =
      """{"@context":"https://schema.org","@type":"Product","name":"Sample Swabs","sku":"1896208","offers":{"@type":"Offer","price":"14.99","priceCurrency":"USD"}}"""
    val r = CostcoComPrices.parse(CostcoPageScan("u", jsonLd = listOf(ld)), listOf("1896208")) as CostcoLookup.Found
    assertEquals(1499L, r.onlineCents)
  }

  @Test
  fun `rendered product page text`() {
    val text = "Sample Cotton Swabs, 3 x 625 ct\nItem 1896208\n\$14.99\n\$2 OFF\n\$12.99\nAdd to Cart"
    val r = CostcoComPrices.parse(CostcoPageScan("u", pageText = text), listOf("1896208")) as CostcoLookup.Found
    assertEquals(1499L, r.onlineCents)
    assertEquals(1299L, r.siteFinalCents)
    val after = "Item 1896208 Sample Swabs \$12.99 After \$2 OFF"
    val r2 = CostcoComPrices.parse(CostcoPageScan("u", pageText = after), listOf("1896208")) as CostcoLookup.Found
    assertEquals(1499L, r2.onlineCents)
    assertEquals(1299L, r2.siteFinalCents)
    val plain = "Item 1896208 Sample Swabs \$14.99 Add to Cart"
    assertNull((CostcoComPrices.parse(CostcoPageScan("u", pageText = plain), listOf("1896208")) as CostcoLookup.Found).siteFinalCents)
  }

  @Test
  fun `not found and challenge pages`() {
    val none = "We were not able to find a match for 1896209. Try another search."
    assertEquals(CostcoLookup.NotFound, CostcoComPrices.parse(CostcoPageScan("u", pageText = none), listOf("1896208")))
    assertEquals(CostcoLookup.Challenge, CostcoComPrices.parse(CostcoPageScan("u", title = "Access Denied"), listOf("1896208")))
    assertEquals(CostcoLookup.Challenge, CostcoComPrices.parse(CostcoPageScan("https://www.costco.com/LogonForm"), listOf("1896208")))
    assertEquals(CostcoLookup.Challenge, CostcoComPrices.parse(CostcoPageScan("u", pageText = "You are now in line. Thank you for your patience."), listOf("1896208")))
    assertEquals(CostcoLookup.Challenge, CostcoComPrices.parse(CostcoPageScan("u", challenge = true), listOf("1896208")))
  }

  /** The site's own `products` response (synthetic): costco.com online entry plus one warehouse entry. */
  private val productsJson =
    """
    {"data":{"products":{
      "catalogData":[{"itemNumber":"1896208","itemId":"100000001","published":true,"locale":"en-us",
        "priceData":{"price":"14.99","listPrice":"14.99"},"description":{"shortDescription":"Sample Cotton Swabs"}}],
      "fulfillmentData":[
        {"itemNumber":"1896208","warehouseNumber":"847_0-wm","channel":"online","price":14.99,"listPrice":14.99},
        {"itemNumber":"1111111","warehouseNumber":"115","channel":"warehouse","price":3.49,"listPrice":3.49},
        {"itemNumber":"1896208","warehouseNumber":"115","channel":"warehouse","price":12.49,"listPrice":12.49}
      ]}}}
    """.trimIndent()

  @Test
  fun `warehouse price from the site's products response wins over costco dot com`() {
    val r = CostcoComPrices.parse(CostcoPageScan("u", apiTexts = listOf(searchJson, productsJson)), listOf("1896208")) as CostcoLookup.Found
    assertTrue(r.warehouse)
    assertEquals(1249L, r.onlineCents)
    assertNull(r.siteFinalCents)
    assertEquals(1049L, r.finalCents(bookDiscountCents = 200))
  }

  @Test
  fun `warehouse price objects and fields on the item`() {
    val nested = """{"items":[{"itemNumber":"1896208","price":"14.99","warehouse":{"warehouseNumber":"115","price":"11.99"}}]}"""
    val r = CostcoComPrices.parse(CostcoPageScan("u", apiTexts = listOf(nested)), listOf("1896208")) as CostcoLookup.Found
    assertTrue(r.warehouse)
    assertEquals(1199L, r.onlineCents)
    val field = """{"itemNumber":"1896208","price":"14.99","warehousePrice":"13.49"}"""
    assertEquals(1349L, (CostcoComPrices.parse(CostcoPageScan("u", apiTexts = listOf(field)), listOf("1896208")) as CostcoLookup.Found).onlineCents)
  }

  @Test
  fun `online-only, other items and costco dot com locations are never a warehouse price`() {
    val online =
      """{"fulfillmentData":[{"itemNumber":"1896208","warehouseNumber":"847_0-wm","price":14.99},""" +
        """{"itemNumber":"1111111","warehouseNumber":"115","channel":"warehouse","price":3.49}]}"""
    val r = CostcoComPrices.parse(CostcoPageScan("u", apiTexts = listOf(online)), listOf("1896208")) as CostcoLookup.Found
    assertEquals(false, r.warehouse)
    assertEquals(1499L, r.onlineCents)
    assertNull(CostcoComPrices.warehousePrice(searchJson, setOf("1896208")))
  }

  @Test
  fun `warehouse label in the price ranking`() {
    assertEquals(
      DealPrice.FromCostcoCom(1049, 1249, 200, warehouse = true),
      DealPricing.describe(PromoType.AMOUNT_OFF, 200, null, null, null, null, null, 1249, null, onlineIsWarehouse = true),
    )
  }

  @Test
  fun `ranking book, shelf, costco dot com, then paid`() {
    assertEquals(DealPrice.FromCostcoCom(1299, 1499, 200), DealPricing.describe(PromoType.AMOUNT_OFF, 200, null, null, null, 1599, null, 1499, 1299))
    assertEquals(DealPrice.FromShelf(1399, 1599, 200), DealPricing.describe(PromoType.AMOUNT_OFF, 200, null, null, null, 1599, 1599, 1499, 1299))
    assertEquals(DealPrice.Final(999, 1199, 200), DealPricing.describe(PromoType.AMOUNT_OFF, 200, null, 1199, 999, 1599, 1599, 1499, 1299))
    assertEquals(DealPrice.FromPaid(1399, 1599, 200), DealPricing.describe(PromoType.AMOUNT_OFF, 200, null, null, null, 1599, null, null, null))
  }
}
