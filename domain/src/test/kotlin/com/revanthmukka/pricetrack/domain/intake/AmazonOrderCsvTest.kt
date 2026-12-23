package com.revanthmukka.pricetrack.domain.intake

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AmazonOrderCsvTest {
  private val csv =
    """
    "Website","Order ID","Order Date","Purchase Order Number","Currency","Unit Price","Unit Price Tax","Shipping Charge","Total Discounts","Total Owed","Shipment Item Subtotal","Shipment Item Subtotal Tax","ASIN","Product Condition","Quantity","Payment Instrument Type","Order Status","Shipment Status","Ship Date","Shipping Option","Shipping Address","Billing Address","Carrier Name & Tracking Number","Product Name","Gift Message","Gift Sender Name","Gift Recipient Contact Details","Item Serial Number"
    "Amazon.com","111-0000001-0000001","2026-12-03T18:22:10Z","Not Applicable","USD","49.99","4.00","0","0","53.99","49.99","4.00","B0SAMPLE01","New","1","Visa - 0000","Closed","Shipped","2026-12-04T10:00:00Z","standard","Sample Address","Sample Address","SAMPLE(000)","Sample Smart Speaker, Charcoal","Not Available","Not Available","Not Available","Not Available"
    "Amazon.com","111-0000001-0000001","2026-12-03T18:22:10Z","Not Applicable","USD","5.99","0.48","0","0","12.94","11.98","0.96","B0SAMPLE02","New","2","Visa - 0000","Closed","Shipped","2026-12-04T10:00:00Z","standard","Sample Address","Sample Address","SAMPLE(000)","Sample Notebook, ""Wide Ruled"", 3 Pack","Not Available","Not Available","Not Available","Not Available"
    "Amazon.com","111-0000002-0000002","2026-11-20T08:00:00.123Z","Not Applicable","USD","19.99","1.60","0","0","21.59","19.99","1.60","B0SAMPLE03","New","1","Visa - 0000","Cancelled","Not Available","Not Available","standard","Sample Address","Sample Address","Not Available","Sample Cancelled Item","Not Available","Not Available","Not Available","Not Available"
    "Amazon.com","111-0000003-0000003","2026-11-15T12:30:00Z","Not Applicable","USD","Not Available","0","0","0","30.00","30.00","0","B0SAMPLE04","New","3","Visa - 0000","Closed","Shipped","2026-11-16T09:00:00Z","standard","Sample Address","Sample Address","SAMPLE(000)","Sample Mug
    Set","Not Available","Not Available","Not Available","Not Available"
    """.trimIndent()

  @Test
  fun `groups lines by order and skips cancelled orders`() {
    val orders = AmazonOrderCsv.parse(csv)
    assertEquals(listOf("111-0000001-0000001", "111-0000003-0000003"), orders.map { it.orderId })
    val first = orders[0]
    assertEquals(StoreIds.AMAZON, first.store)
    assertEquals(LocalDate.of(2026, 12, 3), first.purchaseDate)
    assertEquals(6693L, first.totalCents)
    assertEquals(2, first.lines.size)
    val speaker = first.lines[0]
    assertEquals("Sample Smart Speaker, Charcoal", speaker.name)
    assertEquals("B0SAMPLE01", speaker.productId)
    assertEquals(IdTypes.ASIN, speaker.idType)
    assertEquals(4999L, speaker.unitPriceCents)
    assertEquals("https://www.amazon.com/dp/B0SAMPLE01", speaker.url)
    val notebook = first.lines[1]
    assertEquals("Sample Notebook, \"Wide Ruled\", 3 Pack", notebook.name)
    assertEquals(2, notebook.qty)
    assertEquals(599L, notebook.unitPriceCents)

    // No unit price: the line total is split across the quantity; quoted line breaks are kept.
    val mugs = orders[1].lines.single()
    assertEquals("Sample Mug\nSet", mugs.name)
    assertEquals(3, mugs.qty)
    assertEquals(1000L, mugs.unitPriceCents)
  }

  @Test
  fun `column order does not matter`() {
    val reordered =
      """
      ASIN,Product Name,Quantity,Order ID,Unit Price,Order Date,Order Status
      B0SAMPLE05,"Sample Lamp, Brass",1,111-0000005-0000005,25.00,2026-10-01T00:00:00Z,Closed
      """.trimIndent()
    val o = AmazonOrderCsv.parse(reordered).single()
    assertEquals("111-0000005-0000005", o.orderId)
    assertEquals(LocalDate.of(2026, 10, 1), o.purchaseDate)
    assertEquals("Sample Lamp, Brass", o.lines.single().name)
    assertEquals(2500L, o.lines.single().unitPriceCents)
  }

  @Test
  fun `bad input gives no orders`() {
    assertTrue(AmazonOrderCsv.parse("").isEmpty())
    assertTrue(AmazonOrderCsv.parse("just,some,columns\n1,2,3").isEmpty())
    assertTrue(AmazonOrderCsv.parse("\"unterminated").isEmpty())
  }
}
