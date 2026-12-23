package com.revanthmukka.pricetrack.domain.intake

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** All emails below are synthetic: made-up names, order numbers, products and addresses. */
class PurchaseTextParserTest {
  private val today = LocalDate.of(2026, 12, 23)

  private fun parse(
    text: String,
    hint: String? = null,
  ) = PurchaseTextParser.parse(text, today, hint)

  private fun ParsedOrder.line(namePart: String): ParsedLine =
    lines.firstOrNull { it.name.contains(namePart, ignoreCase = true) }
      ?: throw AssertionError("no line containing '$namePart' in ${lines.map { it.name }}")

  @Test
  fun `best buy confirmation email`() {
    val text =
      """
      From: Best Buy <BestBuyInfo@emailinfo.bestbuy.com>
      Subject: Thanks for your order
      Hi Alex,
      Thanks for shopping with us.
      Your order number is BBY01-806512345678.
      Order Date: Dec 3, 2026

      Items in this order
      Apple - AirPods Pro 2 (USB-C) - White
      Model: MTJV3AM/A
      SKU: 6447382
      Qty: 1
      $189.99

      Insignia - 6' HDMI Cable - Black
      Model: NS-HG06501
      SKU: 6505727
      Qty: 2
      $39.98

      Subtotal $229.97
      Estimated Tax $18.97
      Order Total $248.94
      Shipping to: 100 Sample Street, Springfield, ZZ 00000
      """.trimIndent()
    assertEquals(StoreIds.BEST_BUY, PurchaseTextParser.detectStore(text))
    val o = parse(text)
    assertEquals(StoreIds.BEST_BUY, o.store)
    assertEquals("BBY01-806512345678", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 3), o.purchaseDate)
    assertEquals(24894L, o.totalCents)
    assertEquals(2, o.lines.size)
    val pods = o.line("AirPods")
    assertEquals("Apple - AirPods Pro 2 (USB-C) - White", pods.name)
    assertEquals("6447382", pods.productId)
    assertEquals(IdTypes.SKU, pods.idType)
    assertEquals(1, pods.qty)
    assertEquals(18999L, pods.unitPriceCents)
    val cable = o.line("HDMI")
    assertEquals("6505727", cable.productId)
    assertEquals(2, cable.qty)
    assertEquals(1999L, cable.unitPriceCents)
  }

  @Test
  fun `target confirmation email with tcin dpci and unit price`() {
    val text =
      """
      From: Target <orders@oe.target.com>
      Thanks for your order!
      Target order #102000123456789
      Placed on December 3, 2026

      Threshold Ceramic Vase, Medium
      Qty: 2
      $24.00
      $12.00 / ea
      TCIN: 54191097
      DPCI 249-01-2345

      up&up Paper Plates 100ct
      Qty 1
      $ 5.49
      TCIN 81234567

      Sample Kids Hoodie
      DPCI 012-34-5678
      $15.00

      Subtotal $44.49
      Estimated tax $3.56
      Total $48.05
      Visa ending in 0000
      """.trimIndent()
    val o = parse(text)
    assertEquals(StoreIds.TARGET, o.store)
    assertEquals("102000123456789", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 3), o.purchaseDate)
    assertEquals(4805L, o.totalCents)
    assertEquals(3, o.lines.size)
    val vase = o.line("Vase")
    assertEquals("54191097", vase.productId)
    assertEquals(IdTypes.TCIN, vase.idType)
    assertEquals(2, vase.qty)
    assertEquals(1200L, vase.unitPriceCents)
    val plates = o.line("Paper Plates")
    assertEquals("up&up Paper Plates 100ct", plates.name)
    assertEquals("81234567", plates.productId)
    assertEquals(549L, plates.unitPriceCents)
    val hoodie = o.line("Hoodie")
    assertEquals("012-34-5678", hoodie.productId)
    assertEquals(IdTypes.OTHER, hoodie.idType)
    assertEquals(1500L, hoodie.unitPriceCents)
  }

  @Test
  fun `home depot email uses internet number and unit price after at sign`() {
    val text =
      """
      The Home Depot
      Order Confirmation
      Order Number: W123456789
      Order Date: 12/03/2026

      DEWALT 20V MAX Cordless Drill/Driver Kit
      Model # DCD771C2
      Internet #312345678
      Store SKU #1001234567
      Qty 1
      $99.00

      Husky 25 ft. Tape Measure
      Internet #300123456
      Model # HSK25TM
      Qty 3 @ $8.97
      $26.91

      Sample Paint Roller Kit
      Store SKU #1009876543
      Qty 1
      $12.47

      Subtotal $138.38
      Sales Tax $11.07
      Order Total $149.45
      """.trimIndent()
    val o = parse(text)
    assertEquals(StoreIds.HOME_DEPOT, o.store)
    assertEquals("W123456789", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 3), o.purchaseDate)
    assertEquals(14945L, o.totalCents)
    assertEquals(3, o.lines.size)
    val drill = o.line("Drill")
    assertEquals("312345678", drill.productId)
    assertEquals(IdTypes.HOME_DEPOT, drill.idType)
    assertEquals(9900L, drill.unitPriceCents)
    val tape = o.line("Tape Measure")
    assertEquals("300123456", tape.productId)
    assertEquals(3, tape.qty)
    assertEquals(897L, tape.unitPriceCents)
    val roller = o.line("Roller")
    assertEquals("1009876543", roller.productId)
    assertEquals(IdTypes.OTHER, roller.idType)
  }

  @Test
  fun `walmart email divides line totals by quantity`() {
    val text =
      """
      Walmart.com
      Thanks for your order, Jordan!
      Order# 2000123456789
      Order date: Tue, Dec 01, 2026

      Great Value Paper Towels, 6 Mega Rolls
      Item # 123456789
      Qty 2
      $15.94

      Equate Ibuprofen Tablets 200 mg, 100 Count
      Item # 555123456
      Qty 1
      $4.97

      Subtotal $20.91
      Tax $1.25
      Total $22.16
      """.trimIndent()
    val o = parse(text)
    assertEquals(StoreIds.WALMART, o.store)
    assertEquals("2000123456789", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 1), o.purchaseDate)
    assertEquals(2216L, o.totalCents)
    val towels = o.line("Paper Towels")
    assertEquals("123456789", towels.productId)
    assertEquals(IdTypes.WALMART_ITEM, towels.idType)
    assertEquals(2, towels.qty)
    assertEquals(797L, towels.unitPriceCents)
    val ibu = o.line("Ibuprofen")
    assertEquals("555123456", ibu.productId)
    assertEquals(497L, ibu.unitPriceCents)
  }

  @Test
  fun `amazon plain text email`() {
    val text =
      """
      Amazon.com Order Confirmation
      Hello Jordan,
      Thank you for shopping with us.
      Order #112-1234567-1234567
      Order Placed: December 3, 2026

      Sample Smart Speaker (5th Gen), Charcoal
      Sold by: Amazon.com Services LLC
      $49.99
      Quantity: 1

      Sample USB-C Cable 6ft, 2-Pack
      Sold by: Sample Seller
      $11.99
      Quantity: 2

      Item(s) Subtotal: $73.97
      Shipping & Handling: $0.00
      Total before tax: $73.97
      Estimated tax: $5.92
      Grand Total: $79.89
      """.trimIndent()
    val o = parse(text)
    assertEquals(StoreIds.AMAZON, o.store)
    assertEquals("112-1234567-1234567", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 3), o.purchaseDate)
    assertEquals(7989L, o.totalCents)
    assertEquals(2, o.lines.size)
    assertEquals(4999L, o.line("Speaker").unitPriceCents)
    val cable = o.line("Cable")
    assertEquals(2, cable.qty)
    assertEquals(1199L, cable.unitPriceCents)
  }

  @Test
  fun `amazon html email takes asins from product links`() {
    val html =
      """
      <html><body><table>
      <tr><td>Order #<b>113-7654321-7654321</b></td></tr>
      <tr><td>Ordered on December 1, 2026</td></tr>
      <tr>
        <td><a href="https://www.amazon.com/dp/B0SAMPLE01?ref_=pe_123&amp;th=1"><img src="https://example.com/a.jpg"></a></td>
        <td><a href="https://www.amazon.com/dp/B0SAMPLE01?ref_=pe_123">Sample Desk Lamp with USB Port</a><br>Qty: 1</td>
        <td>$29.99</td>
      </tr>
      <tr>
        <td><a href="https://www.amazon.com/gp/product/B0SAMPLE02/ref=x"><img src="https://example.com/b.jpg"></a></td>
        <td><a href="https://www.amazon.com/gp/product/B0SAMPLE02/ref=x">Sample Spiral Notebook, 3 Pack</a><br>Qty: 3</td>
        <td>$5.99</td>
      </tr>
      <tr><td>Order Total:</td><td>$47.96</td></tr>
      </table></body></html>
      """.trimIndent()
    val o = parse(html)
    assertEquals(StoreIds.AMAZON, o.store)
    assertEquals("113-7654321-7654321", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 1), o.purchaseDate)
    assertEquals(4796L, o.totalCents)
    assertEquals(listOf("B0SAMPLE01", "B0SAMPLE02"), o.links.map { it.productId })
    val lamp = o.line("Lamp")
    assertEquals("Sample Desk Lamp with USB Port", lamp.name)
    assertEquals("B0SAMPLE01", lamp.productId)
    assertEquals(IdTypes.ASIN, lamp.idType)
    assertEquals("https://www.amazon.com/dp/B0SAMPLE01", lamp.url)
    assertEquals(2999L, lamp.unitPriceCents)
    val notebook = o.line("Notebook")
    assertEquals("B0SAMPLE02", notebook.productId)
    assertEquals(3, notebook.qty)
    assertEquals(599L, notebook.unitPriceCents)
  }

  @Test
  fun `best buy html email matches links to lines by slug`() {
    val html =
      """
      <div>Order Number: BBY01-800000000001</div>
      <div>Order Date: November 28, 2026</div>
      <table>
      <tr><td>Sample - 27" 4K Monitor - Black</td><td>Qty: 1</td><td>$299.99</td></tr>
      <tr><td>Apple - AirPods Pro 2 (USB-C) - White</td><td>Qty: 1</td><td>$189.99</td></tr>
      </table>
      <p><a href="https://www.bestbuy.com/site/apple-airpods-pro-2-usb-c-white/6447382.p?skuId=6447382&amp;cmp=EMAIL">View item</a>
      <a href="https://www.bestbuy.com/site/sample-27-4k-monitor-black/6500001.p?skuId=6500001&amp;cmp=EMAIL">View item</a></p>
      <p>Order Total $489.98</p>
      """.trimIndent()
    val o = parse(html)
    assertEquals(StoreIds.BEST_BUY, o.store)
    assertEquals(LocalDate.of(2026, 11, 28), o.purchaseDate)
    val monitor = o.line("Monitor")
    assertEquals("6500001", monitor.productId)
    assertEquals(IdTypes.SKU, monitor.idType)
    assertEquals("https://www.bestbuy.com/site/sample-27-4k-monitor-black/6500001.p?skuId=6500001", monitor.url)
    assertEquals(29999L, monitor.unitPriceCents)
    val pods = o.line("AirPods")
    assertEquals("6447382", pods.productId)
    assertEquals(18999L, pods.unitPriceCents)
  }

  @Test
  fun `target email copied from gmail keeps inline links on their lines`() {
    val text =
      """
      Target
      Thanks for your order, Jordan!
      Order #102000555444333
      Ordered Dec 2, 2026

      Sample Throw Pillow 18"x18" <https://www.target.com/p/sample-throw-pillow/-/A-87654321?ref=tgt_email&cpng=x>
      Qty 2
      $30.00
      Sample Picture Frame 8x10 <https://www.target.com/p/sample-frame/-/A-11223344>
      Qty 1
      $9.99
      Total $42.39
      """.trimIndent()
    val o = parse(text)
    assertEquals(StoreIds.TARGET, o.store)
    assertEquals("102000555444333", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 2), o.purchaseDate)
    val pillow = o.line("Pillow")
    assertEquals("Sample Throw Pillow 18\"x18\"", pillow.name)
    assertEquals("87654321", pillow.productId)
    assertEquals(IdTypes.TCIN, pillow.idType)
    assertEquals("https://www.target.com/p/sample-throw-pillow/-/A-87654321", pillow.url)
    assertEquals(2, pillow.qty)
    assertEquals(1500L, pillow.unitPriceCents)
    val frame = o.line("Frame")
    assertEquals("Sample Picture Frame 8x10", frame.name)
    assertEquals("11223344", frame.productId)
    assertEquals(1, frame.qty)
    assertEquals(999L, frame.unitPriceCents)
  }

  @Test
  fun `sams club email`() {
    val text =
      """
      Sam's Club
      Thank you for your order
      Order number: 1234567890
      Order date: 12/03/2026

      Member's Mark Paper Towels, 12 Rolls
      Item # 980012345
      Qty: 1
      $22.98

      Member's Mark Bottled Water, 40 pk./16.9 oz.
      Item # 980054321
      Qty: 3
      $14.94

      Subtotal $37.92
      Total $37.92
      """.trimIndent()
    val o = parse(text)
    assertEquals(StoreIds.SAMS_CLUB, o.store)
    assertEquals("1234567890", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 3), o.purchaseDate)
    assertEquals(2, o.lines.size)
    val towels = o.line("Paper Towels")
    assertEquals("980012345", towels.productId)
    assertEquals(IdTypes.SAMS_ITEM, towels.idType)
    assertEquals(2298L, towels.unitPriceCents)
    val water = o.line("Water")
    assertEquals(3, water.qty)
    assertEquals(498L, water.unitPriceCents)
  }

  @Test
  fun `costco online email with instant savings`() {
    val text =
      """
      Costco Wholesale
      Thank you for your order!
      Order Number: 1122334455
      Order Date: 12/03/2026

      Kirkland Signature Organic Almond Butter, 27 oz
      Item # 1234567
      Qty 2
      $27.98

      Sample 65" 4K UHD Smart TV
      Item 7654321
      Qty 1
      $499.99
      Instant Savings -$50.00

      Subtotal $477.97
      Tax $38.24
      Order Total $516.21
      """.trimIndent()
    val o = parse(text)
    assertEquals(StoreIds.COSTCO, o.store)
    assertEquals("1122334455", o.orderId)
    assertEquals(51621L, o.totalCents)
    val butter = o.line("Almond Butter")
    assertEquals("1234567", butter.productId)
    assertEquals(IdTypes.COSTCO_ITEM, butter.idType)
    assertEquals(2, butter.qty)
    assertEquals(1399L, butter.unitPriceCents)
    val tv = o.line("Smart TV")
    assertEquals("7654321", tv.productId)
    assertEquals(44999L, tv.unitPriceCents)
  }

  @Test
  fun `ocr screenshot text with noisy lines`() {
    val text =
      """
      9:41 ▾ 5G
      < Order details
      Walmart
      Dec 3, 2026 purchase
      Order# 2000987-65432109
      | Great Value Large White Eggs,
      18 Count
      Qty 2  S 7.96
      • Mainstays 2-Slice Toaster, Black
      $ 14.88
      x1
      Subtotal $22.84
      Tax $1.83
      Total $24.67
      """.trimIndent()
    val o = parse(text)
    assertEquals(StoreIds.WALMART, o.store)
    assertEquals("2000987-65432109", o.orderId)
    assertEquals(LocalDate.of(2026, 12, 3), o.purchaseDate)
    assertEquals(2467L, o.totalCents)
    assertEquals(2, o.lines.size)
    val eggs = o.line("Eggs")
    assertEquals("Great Value Large White Eggs, 18 Count", eggs.name)
    assertEquals(2, eggs.qty)
    assertEquals(398L, eggs.unitPriceCents)
    val toaster = o.line("Toaster")
    assertEquals("Mainstays 2-Slice Toaster, Black", toaster.name)
    assertEquals(1, toaster.qty)
    assertEquals(1488L, toaster.unitPriceCents)
  }

  @Test
  fun `generic layout reads quantity forms`() {
    val text =
      """
      Your receipt from Sample Shop
      2 x Sample AA Batteries 24 Pack   $31.98
      Sample Desk Organizer  $12.50  3  $37.50
      Sample Mug x4 $20.00
      Sample Gel Pen 3 @ $1.25
      Sample Notebook
      Quantity: 2
      $9.00
      Subtotal $102.23
      """.trimIndent()
    val o = parse(text)
    assertNull(o.store)
    val byName = o.lines.associateBy { it.name }
    assertEquals(listOf("Sample AA Batteries 24 Pack", "Sample Desk Organizer", "Sample Mug", "Sample Gel Pen", "Sample Notebook"), o.lines.map { it.name })
    assertEquals(2 to 1599L, byName.getValue("Sample AA Batteries 24 Pack").let { it.qty to it.unitPriceCents })
    assertEquals(3 to 1250L, byName.getValue("Sample Desk Organizer").let { it.qty to it.unitPriceCents })
    assertEquals(4 to 500L, byName.getValue("Sample Mug").let { it.qty to it.unitPriceCents })
    assertEquals(3 to 125L, byName.getValue("Sample Gel Pen").let { it.qty to it.unitPriceCents })
    assertEquals(2 to 450L, byName.getValue("Sample Notebook").let { it.qty to it.unitPriceCents })
  }

  @Test
  fun `hint store wins and dates in several formats`() {
    val o = parse("Sample Lamp\n$10.00\nPurchase date: 2026-11-30", hint = StoreIds.TARGET)
    assertEquals(StoreIds.TARGET, o.store)
    assertEquals(LocalDate.of(2026, 11, 30), o.purchaseDate)
    assertEquals(1000L, o.line("Lamp").unitPriceCents)

    assertEquals(LocalDate.of(2026, 12, 3), parse("Ordered on Dec 3").purchaseDate)
    assertEquals(LocalDate.of(2025, 12, 30), parse("Ordered on Dec 30").purchaseDate)
    assertEquals(LocalDate.of(2026, 12, 3), parse("Order date: 3 December 2026").purchaseDate)
    assertEquals(LocalDate.of(2026, 12, 3), parse("Thanks! 12/03/26").purchaseDate)
    // A delivery estimate in the future is not a purchase date.
    assertNull(parse("Arriving January 5, 2027").purchaseDate)
    assertNull(parse("No dates here").purchaseDate)
  }

  @Test
  fun `store detection`() {
    assertEquals(StoreIds.AMAZON, PurchaseTextParser.detectStore("Your order 112-1234567-1234567 has shipped"))
    assertEquals(StoreIds.HOME_DEPOT, PurchaseTextParser.detectStore("Order Number: W987654321"))
    assertEquals(StoreIds.TARGET, PurchaseTextParser.detectStore("Order #102000999888777"))
    assertEquals(StoreIds.WALMART, PurchaseTextParser.detectStore("Order# 2000123456789"))
    assertEquals(StoreIds.BEST_BUY, PurchaseTextParser.detectStore("BBY01-806512345678"))
    assertEquals(StoreIds.SAMS_CLUB, PurchaseTextParser.detectStore("Thanks for shopping at Sam's Club"))
    assertEquals(StoreIds.COSTCO, PurchaseTextParser.detectStore("Costco Wholesale order"))
    assertNull(PurchaseTextParser.detectStore("Hello there, see you tomorrow."))
    assertNull(PurchaseTextParser.detectStore(""))
  }

  @Test
  fun `garbage input never throws and yields no lines`() {
    val inputs =
      listOf(
        "",
        "   \n\n\t  ",
        "!!!! ??? ### ^^^\n\n 12345 \t ~~~ <<<>>>",
        "\u0000\u0001\u0002 ÿþ ☃☃☃ \uD83D\uDE00",
        "<html><body><table><tr><td></td></tr></table>",
        "Subtotal $10.00\nTax $1.00\nTotal $11.00",
        "$".repeat(5000),
        "(".repeat(3000) + "[".repeat(3000),
        "Qty: 99999 x999 @@@ \$\$\$ -$-$-$",
      )
    for (input in inputs) {
      val o = parse(input)
      assertTrue("lines for: ${input.take(30)}", o.lines.isEmpty())
    }
  }
}
