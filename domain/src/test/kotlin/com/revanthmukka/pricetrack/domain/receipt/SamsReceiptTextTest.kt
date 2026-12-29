package com.revanthmukka.pricetrack.domain.receipt

import com.revanthmukka.pricetrack.domain.store.IdTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OCR text of a synthetic Sam's Club receipt. */
class SamsReceiptTextTest {
  private val receipt =
    """
    Sam's Club
    Club 9999  SAMPLE CITY
    980012345 MM ALMONDS 3LB    14.98 N
    INST SV MM ALMONDS           3.00-
    990012346 PAPER TOWELS      19.96 T
      2 @ 9.98
    SAMPLE BANANAS               1⁴⁸ N
    SUBTOTAL                    33.42
    TAX                          1.20
    TOTAL                       34.62
    VISA TEND                   34.62
    CHANGE DUE                   0.00
    """.trimIndent()

  @Test
  fun `items, quantity, instant savings, superscript cents and totals`() {
    val scan = SamsReceiptText.parse(receipt)
    assertEquals(3, scan.items.size)
    assertEquals(3, scan.linesParsed)
    val almonds = scan.items.first { it.itemNumber == "980012345" }
    assertEquals("MM ALMONDS 3LB", almonds.description)
    assertEquals(1498L, almonds.unitPriceCents)
    assertEquals(300L, almonds.instantSavingsCents)
    val towels = scan.items.first { it.itemNumber == "990012346" }
    assertEquals(2, towels.qty)
    assertEquals(998L, towels.unitPriceCents)
    val bananas = scan.items.first { it.description == "SAMPLE BANANAS" }
    assertEquals(148L, bananas.unitPriceCents)
    assertEquals(IdTypes.OTHER, bananas.idType)
    assertEquals(3342L, scan.subtotalCents)
    assertEquals(120L, scan.taxCents)
    assertEquals(3462L, scan.totalCents)
    // 11.98 + 19.96 + 1.48 = 33.42, plus 1.20 tax = 34.62
    assertTrue(scan.sumMatches)
  }

  @Test
  fun `a misread price is kept but does not add up`() {
    val scan = SamsReceiptText.parse(receipt.replace("1⁴⁸ N", "7⁴⁸ N"))
    assertEquals(748L, scan.items.first { it.description == "SAMPLE BANANAS" }.unitPriceCents)
    assertFalse(scan.sumMatches)
  }
}
