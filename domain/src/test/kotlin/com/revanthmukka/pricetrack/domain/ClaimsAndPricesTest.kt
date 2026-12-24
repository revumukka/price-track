package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.coupon.CouponPrices
import com.revanthmukka.pricetrack.domain.coupon.DealPrice
import com.revanthmukka.pricetrack.domain.coupon.DealPricing
import com.revanthmukka.pricetrack.domain.intake.PurchaseTextParser
import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import com.revanthmukka.pricetrack.domain.returns.RefundClassifier
import com.revanthmukka.pricetrack.domain.returns.RefundKind
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 2.3.1: price adjustments already claimed vs returns, and forgiving coupon prices (synthetic data). */
class ClaimsAndPricesTest {
  private val fallback = LocalDate.of(2026, 12, 23)

  @Test
  fun `refund words decide first`() {
    assertEquals(RefundKind.PRICE_ADJUSTMENT, RefundClassifier.hintFrom("PRICE ADJ"))
    assertEquals(RefundKind.PRICE_ADJUSTMENT, RefundClassifier.hintFrom("P/A KS TOWELS"))
    assertEquals(RefundKind.PRICE_ADJUSTMENT, RefundClassifier.hintFrom("PRICE ADJUSTMENT 1234567"))
    assertEquals(RefundKind.RETURN, RefundClassifier.hintFrom("RETURN SAMPLE AIR FRYER"))
    assertNull(RefundClassifier.hintFrom("ADJUSTABLE BED FRAME"))
    assertNull(RefundClassifier.hintFrom("SAMPLE AIR FRYER"))
  }

  @Test
  fun `amounts tell a price adjustment from a return`() {
    // Paid $89.99; $89.99 back is a return.
    assertEquals(RefundKind.RETURN, RefundClassifier.classify(8999, 1, null, 8999, 1000, 1000))
    // With tax it can be a bit more: still a return.
    assertEquals(RefundKind.RETURN, RefundClassifier.classify(9584, 1, null, 8999, null, null))
    // $10.00 back on an open $10 suggestion: the suggestion was claimed.
    assertEquals(RefundKind.PRICE_ADJUSTMENT, RefundClassifier.classify(1000, 1, null, 8999, 1000, 1000))
    // Two units at $4 each matches the $4 coupon discount per unit.
    assertEquals(RefundKind.PRICE_ADJUSTMENT, RefundClassifier.classify(800, 2, null, 2399, null, 400))
    // Within a nickel of the saving.
    assertEquals(RefundKind.PRICE_ADJUSTMENT, RefundClassifier.classify(996, 1, null, 8999, 1000, null))
    // Partial money back while a suggestion is open: prefer price adjustment.
    assertEquals(RefundKind.PRICE_ADJUSTMENT, RefundClassifier.classify(700, 1, null, 8999, 1000, null))
    // Partial money back with nothing open: ask.
    assertEquals(RefundKind.REVIEW, RefundClassifier.classify(700, 1, null, 8999, null, null))
    // A line that says RETURN is a return even if small; one that says PRICE ADJ is an adjustment even if large.
    assertEquals(RefundKind.RETURN, RefundClassifier.classify(500, 1, RefundKind.RETURN, 8999, 1000, null))
    assertEquals(RefundKind.PRICE_ADJUSTMENT, RefundClassifier.classify(8999, 1, RefundKind.PRICE_ADJUSTMENT, 8999, null, null))
  }

  @Test
  fun `costco refund receipt with a price adjustment line is not a return`() {
    val raw =
      """
      {"data": {"receiptsWithCounts": {"receipts": [{
        "warehouseName": "SAMPLE TOWN", "warehouseNumber": 1001, "documentType": "Refund",
        "transactionDateTime": "2026-12-20T15:05:00", "transactionBarcode": "21000100000002612200007",
        "total": -10.00,
        "itemArray": [
          {"itemNumber": "345678", "itemDescription01": "/1234567", "frenchItemDescription1": "/1234567", "unit": 1, "amount": -10.00}
        ]
      }]}}}
      """.trimIndent()
    val receipt = ReceiptJsonParser.parse(raw, fallback).receipts.single()
    assertTrue(receipt.isRefund)
    val line = receipt.returns.single()
    assertEquals("1234567", line.itemNumber)
    assertEquals(1000L, line.amountCents)
    assertEquals(RefundKind.PRICE_ADJUSTMENT, line.hint)
  }

  @Test
  fun `costco refund lines keep their words as hints`() {
    val raw =
      """
      [{"warehouseNumber": "1001", "transactionDate": "2026-12-20", "transactionBarcode": "21000100000002612200008",
        "documentType": "Refund", "total": -101.99,
        "itemArray": [
          {"itemNumber": "1234567", "itemDescription01": "PRICE ADJ SAMPLE TOWELS", "unit": -1, "amount": -12.00},
          {"itemNumber": "7654321", "itemDescription01": "SAMPLE AIR FRYER", "unit": -1, "amount": -89.99}
        ]}]
      """.trimIndent()
    val returns = ReceiptJsonParser.parse(raw, fallback).receipts.single().returns
    assertEquals(RefundKind.PRICE_ADJUSTMENT, returns.single { it.itemNumber == "1234567" }.hint)
    // No words: decided later from the amounts.
    assertNull(returns.single { it.itemNumber == "7654321" }.hint)
  }

  @Test
  fun `positive lines on a refund document are refunds, and refunds without lines are counted`() {
    val raw =
      """
      [{"warehouseNumber": "1227", "transactionDate": "2026-12-22", "transactionBarcode": "21000100000002612220302",
        "receiptType": "In-Warehouse", "documentType": "WarehouseReceiptDetail", "transactionType": "Refund", "total": 4.00,
        "itemArray": [{"itemNumber": "2039306", "itemDescription01": "JS JEAN", "unit": 1, "amount": 4.00}]},
       {"warehouseNumber": "1227", "transactionDate": "2026-12-21", "transactionBarcode": "21000100000002612210303",
        "receiptType": "In-Warehouse", "documentType": "WarehouseReceiptDetail", "transactionType": "Refund", "total": -7.99}]
      """.trimIndent()
    val result = ReceiptJsonParser.parse(raw, fallback)
    val receipt = result.receipts.single()
    assertTrue(receipt.isRefund)
    assertTrue(receipt.items.isEmpty())
    assertEquals(400L, receipt.returns.single().amountCents)
    assertEquals("2039306", receipt.returns.single().itemNumber)
    assertEquals("In-Warehouse/WarehouseReceiptDetail//Refund", receipt.documentType)
    // The second refund came without lines (its details failed): counted, not silently dropped.
    assertEquals(1, result.unreadRefunds)
  }

  @Test
  fun `price adjustment emails are told apart from returns`() {
    val text =
      """
      From: Best Buy <BestBuyInfo@emailinfo.bestbuy.com>
      Subject: Your price match is complete
      Good news, we refunded you the difference.
      Order number: BBY01-806512345678

      Sample Wireless Earbuds - White
      SKU: 6447382
      Qty: 1
      $20.00

      Refund total: $21.65
      """.trimIndent()
    val o = PurchaseTextParser.parse(text, fallback)
    assertTrue(o.isPriceAdjustment)
    assertFalse(o.isReturn)
    assertEquals(StoreIds.BEST_BUY, o.store)
    assertEquals("BBY01-806512345678", o.orderId)
    assertEquals("6447382", o.lines.single().productId)
    assertEquals(2165L, o.totalCents)
  }

  @Test
  fun `forgiving YOUR COST reading on noisy OCR`() {
    assertEquals(1099L, CouponPrices.extract("Chobani Greek Yogurt Variety 14.99 YOUR C0ST $10.99*", 400).finalCents)
    assertEquals(1099L, CouponPrices.extract("Y0UR COST S10.99 Item 1930151", 400).finalCents)
    assertEquals(1299L, CouponPrices.extract("Limit 8 Your Cost \$12.99* Item 1920008", 600).finalCents)
    assertEquals(1899L, CouponPrices.extract("Limit 8 Your Cost \$12.99* Item 1920008", 600).regularCents)
    assertEquals(1099L, CouponPrices.extract("Cooper Farms Turkey \$10.99 After \$4 OFF Item 1930151", 400).finalCents)
    assertEquals(1099L, CouponPrices.extract("Cooper Farms Turkey S10.99* after S4.00 off", 400).finalCents)
    // A "$4 OFF" badge alone never becomes the final price.
    assertNull(CouponPrices.extract("SAVE \$4 OFF Clorox Disinfecting Wipes Item 2189436 Limit 5", 400).finalCents)
  }

  @Test
  fun `shelf price typed by the user and paid fallbacks never invent a price`() {
    assertEquals(DealPrice.FromShelf(1599, 1999, 400), DealPricing.describe(PromoType.AMOUNT_OFF, 400, null, null, null, null, 1999))
    assertEquals(DealPrice.FromPaid(1999, 2399, 400), DealPricing.describe(PromoType.AMOUNT_OFF, 400, null, null, null, 2399, null))
    // The book's own price wins over both.
    assertEquals(DealPrice.Final(1299, 1899, 600), DealPricing.describe(PromoType.AMOUNT_OFF, 600, null, 1899, 1299, 2399, 1999))
    assertEquals(DealPrice.OffOnly(200), DealPricing.describe(PromoType.AMOUNT_OFF, 200, null, null, null, null, null))
  }
}
