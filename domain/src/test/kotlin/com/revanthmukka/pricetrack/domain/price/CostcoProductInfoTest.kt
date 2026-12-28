package com.revanthmukka.pricetrack.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CostcoProductInfoTest {
  @Test
  fun `product page json-ld gives the name and the breadcrumb`() {
    val scan =
      CostcoPageScan(
        url = "https://www.costco.com/sample-milk.product.100000001.html",
        pageText = "Kirkland Signature Ultra-Filtered Milk\nItem 1234567",
        jsonLd =
          listOf(
            """{"@type":"Product","sku":"1234567","name":"Kirkland Signature Ultra-Filtered Milk, 2 x 52 fl oz"}""",
            """{"@type":"BreadcrumbList","itemListElement":[{"position":2,"name":"Grocery"},{"position":1,"name":"Home"},{"position":3,"item":{"name":"Dairy & Eggs"}}]}""",
          ),
      )
    val info = CostcoProductInfo.parse(scan, "1234567")!!
    assertEquals("Kirkland Signature Ultra-Filtered Milk, 2 x 52 fl oz", info.name)
    assertEquals(listOf("Grocery", "Dairy & Eggs"), info.breadcrumb)
  }

  @Test
  fun `search api names the matching item and its category path`() {
    val api =
      """{"response":{"docs":[{"item_number":"1111111","item_product_name":"Other"},
        {"item_number":"1234567","item_product_name":"Sample Paper Towels, 12 Rolls","categoryPath":"Household|Paper & Plastic|Paper Towels"}]}}"""
    val info = CostcoProductInfo.parse(CostcoPageScan(url = "https://www.costco.com/s?keyword=1234567", apiTexts = listOf(api)), "1234567")!!
    assertEquals("Sample Paper Towels, 12 Rolls", info.name)
    assertEquals(listOf("Household", "Paper & Plastic", "Paper Towels"), info.breadcrumb)
  }

  @Test
  fun `rendered breadcrumb and heading count only on the item's own page`() {
    val page = CostcoPageScan(url = "u", pageText = "Sample Dog Food 40 lb\nItem 7654321", breadcrumb = listOf("Home", "Pet Supplies", "Dog Food"), heading = "Sample Dog Food 40 lb")
    assertEquals(ProductInfo("Sample Dog Food 40 lb", listOf("Pet Supplies", "Dog Food")), CostcoProductInfo.parse(page, "7654321"))
    // Another item's page, or a challenge: nothing.
    assertNull(CostcoProductInfo.parse(page.copy(pageText = "Item 1111111"), "7654321"))
    assertNull(CostcoProductInfo.parse(page.copy(challenge = true), "7654321"))
  }
}
