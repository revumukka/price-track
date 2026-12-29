package com.revanthmukka.pricetrack.domain.receipt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The text of a synthetic samsclub.com in-club order page, and tiles for a long page. */
class SamsOrderPageTextTest {
  private val page =
    """
    Order details
    Order #2000-1234-0001
    Purchased at SAMPLE CLUB
    Dec 13, 2026
    Items (3)
    Member's Mark Paper Towels, 12 ct
    Item # 980012346
    Qty 2
    $17.96
    Each $9.98
    Instant Savings -$2.00
    Sample Rotisserie Chicken
    Qty 1
    $4.99
    Sample Bananas, 3 lb $1.48
    Payment
    Visa ending 0000
    Subtotal
    $24.43
    Tax $0.52
    Total $24.95
    """.trimIndent()

  @Test
  fun `in-club order page text gives priced lines`() {
    val scan = SamsOrderPageText.parse(page)
    assertEquals(3, scan.items.size)
    val towels = scan.items.first { it.itemNumber == "980012346" }
    assertEquals("Member's Mark Paper Towels, 12 ct", towels.description)
    assertEquals(2, towels.qty)
    assertEquals(998L, towels.unitPriceCents)
    assertEquals(100L, towels.instantSavingsCents)
    val chicken = scan.items.first { it.description == "Sample Rotisserie Chicken" }
    assertEquals(499L, chicken.unitPriceCents)
    assertEquals(SamsPurchaseParser.nameKey("Sample Rotisserie Chicken"), chicken.itemNumber)
    assertEquals(148L, scan.items.first { it.description == "Sample Bananas, 3 lb" }.unitPriceCents)
    assertEquals(2443L, scan.subtotalCents)
    assertEquals(52L, scan.taxCents)
    assertEquals(2495L, scan.totalCents)
    // 17.96 + 4.99 + 1.48 = 24.43
    assertTrue(scan.sumMatches)
  }

  @Test
  fun `tile tops cover the page and stop at the cap`() {
    assertEquals(listOf(0, 2000, 4000, 4500), OcrTiles.tops(6500, 2000, 8))
    assertEquals(listOf(0), OcrTiles.tops(1200, 2000, 8))
    assertEquals(listOf(0, 2000, 4000), OcrTiles.tops(50000, 2000, 3))
    assertTrue(OcrTiles.tops(0, 2000, 8).isEmpty())
  }

  @Test
  fun `tile text merges without repeating lines at the edges`() {
    val merged = OcrTiles.merge(listOf("Order details\nSample Chicken\nQty 1", "Qty 1\n$4.99\nSubtotal", "Subtotal\n$4.99"))
    assertEquals("Order details\nSample Chicken\nQty 1\n$4.99\nSubtotal\n$4.99", merged)
  }
}
