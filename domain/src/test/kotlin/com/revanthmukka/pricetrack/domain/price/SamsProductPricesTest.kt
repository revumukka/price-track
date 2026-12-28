package com.revanthmukka.pricetrack.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Sam's Club Instant Savings read from what the page loaded (all fixtures synthetic). */
class SamsProductPricesTest {
  private val today = LocalDate.of(2026, 12, 20)

  @Test
  fun `site json with a nested Instant Savings object`() {
    val api =
      """
      {"payload": {"products": [
        {"itemNumber": "980500009", "productName": "Other Item", "price": {"finalPrice": {"amount": 3.00}}},
        {"itemNumber": "980500001", "productName": "Sample Coffee",
         "price": {"finalPrice": {"amount": 17.98}, "startPrice": {"amount": 21.98}},
         "promotions": {"instantSavings": {"amount": 4.00, "endDate": "2026-12-28"}}}
      ]}}
      """.trimIndent()
    val r = SamsProductPrices.parse(CostcoPageScan("https://www.samsclub.com/s/980500001", apiTexts = listOf(api)), "980500001", today)
    r as SamsLookup.Found
    assertEquals("Sample Coffee", r.name)
    assertEquals(1798L, r.priceCents)
    assertEquals(2198L, r.regularCents)
    assertEquals(400L, r.savingsCents)
    assertEquals(LocalDate.of(2026, 12, 28), r.savingsEnd)
    assertTrue(r.hasSavings)
  }

  @Test
  fun `rendered badge text`() {
    val text = "Sample Paper Towels\nItem # 980500002\n$22.98\nInstant Savings $5.00 off\nEnds 12/28"
    val r = SamsProductPrices.parse(CostcoPageScan("u", pageText = text), "980500002", today) as SamsLookup.Found
    assertEquals(500L, r.savingsCents)
    assertEquals(2298L, r.priceCents)
    assertEquals(LocalDate.of(2026, 12, 28), r.savingsEnd)
  }

  @Test
  fun `no savings is still found with its price`() {
    val api = """{"items": [{"itemNo": "980500003", "name": "Sample Rice", "currentPrice": "$9.98"}]}"""
    val r = SamsProductPrices.parse(CostcoPageScan("u", apiTexts = listOf(api)), "980500003", today) as SamsLookup.Found
    assertEquals(998L, r.priceCents)
    assertEquals(false, r.hasSavings)
  }

  @Test
  fun `challenge and not found`() {
    assertEquals(SamsLookup.Challenge, SamsProductPrices.parse(CostcoPageScan("u", challenge = true), "980500001", today))
    assertEquals(SamsLookup.NotFound, SamsProductPrices.parse(CostcoPageScan("u", pageText = "No results for 980500001. Item # 111111 $4.00"), "980500001", today))
  }
}
