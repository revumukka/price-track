package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReceiptJsonParserTest {
  private val fallback = LocalDate.of(2026, 12, 21)

  @Test
  fun `python extension payload - amount is a line total split per unit`() {
    val raw =
      """
      {
        "warehouseNumber": "1001",
        "transactionDate": "2026-12-01",
        "itemArray": [
          {"itemNumber": "1648210", "itemDescription01": "HUGGIES PLUS 4", "unit": 2, "amount": 99.98}
        ]
      }
      """.trimIndent()
    val result = ReceiptJsonParser.parse(raw, fallback)
    val receipt = result.receipts.single()
    assertEquals(LocalDate.of(2026, 12, 1), receipt.purchaseDate)
    assertEquals("1001", receipt.warehouseNumber)
    val item = receipt.items.single()
    assertEquals(2, item.qty)
    assertEquals(4999L, item.unitPriceCents)
    assertEquals(0L, item.instantSavingsCents)
  }

  @Test
  fun `graphql receiptsWithCounts wrapper imports every receipt and applies discount lines`() {
    val raw =
      """
      {"data": {"receiptsWithCounts": {"inWarehouse": 2, "receipts": [
        {
          "warehouseName": "MAIN STREET", "warehouseNumber": 1001,
          "transactionDateTime": "2026-12-05T18:42:00", "transactionBarcode": "21000100000002612050001",
          "total": 79.97, "subTotal": 75.97,
          "itemArray": [
            {"itemNumber": "1648210", "itemDescription01": "HUGGIES SZ5", "unit": 2, "amount": "99.98"},
            {"itemNumber": "345678", "itemDescription01": "/1648210", "frenchItemDescription1": "/1648210", "unit": -1, "amount": -10.00},
            {"itemNumber": "782796", "itemDescription01": "KS WATER 40PK", "unit": 1, "amount": 3.99},
            {"itemNumber": "999111", "itemDescription01": "RETURNED TV", "unit": -1, "amount": -499.99}
          ]
        },
        {
          "warehouseName": "WEST", "warehouseNumber": "1002",
          "transactionDate": "12/10/2026", "transactionBarcode": "21000200000002612100002",
          "itemArray": [{"itemNumber": "9876543", "itemDescription01": "ROTISSERIE CHICKEN", "unit": 1, "amount": 4.99}]
        },
        {
          "receiptType": "Gas Station", "transactionDate": "2026-12-11", "transactionBarcode": "31000300000002612110003",
          "itemArray": [{"itemNumber": "500001", "itemDescription01": "REGULAR", "unit": 12, "amount": 45.10}]
        }
      ]}}}
      """.trimIndent()
    val result = ReceiptJsonParser.parse(raw, fallback)
    // Gas receipts are kept now (channel "gas") for spending insights.
    assertEquals(3, result.receipts.size)
    assertEquals(0, result.skippedNonMerchandise)
    assertEquals("gas", result.receipts[2].channel)

    val first = result.receipts[0]
    assertEquals(LocalDate.of(2026, 12, 5), first.purchaseDate)
    assertEquals("MAIN STREET", first.warehouseName)
    assertEquals("1001", first.warehouseNumber)
    assertEquals(7997L, first.totalCents)
    assertEquals(7597L, first.subtotalCents)
    assertEquals("bc:21000100000002612050001", first.dedupKey)
    assertEquals(2, first.items.size) // discount + return lines are not items
    val huggies = first.items.first { it.itemNumber == "1648210" }
    assertEquals(4999L, huggies.unitPriceCents)
    assertEquals(500L, huggies.instantSavingsCents) // $10 off across 2 units
    assertEquals(4499L, huggies.netUnitCents)
    // The negative TV line is kept as a return, not an item and not a warning.
    assertEquals(listOf(ParsedReturnLine("999111", "RETURNED TV", 1, 49999L, com.revanthmukka.pricetrack.domain.returns.RefundKind.RETURN)), first.returns)
    assertFalse(first.isRefund)
    assertTrue(first.warnings.none { it.contains("999111") })

    assertEquals(LocalDate.of(2026, 12, 10), result.receipts[1].purchaseDate)
  }

  @Test
  fun `legacy data receipts wrapper and bare arrays are accepted`() {
    val legacy = """{"data":{"receipts":[{"transactionDate":"2026-11-30","itemArray":[{"itemNumber":"1234567","amount":5}]}]}}"""
    assertEquals(1, ReceiptJsonParser.parse(legacy, fallback).receipts.size)
    val array = """[{"transactionDate":"2026-11-30","itemArray":[{"itemNumber":"1234567","amount":5}]},
      {"transactionDate":"2026-12-01","itemArray":[{"itemNumber":"7654321","amount":6}]}]"""
    assertEquals(2, ReceiptJsonParser.parse(array, fallback).receipts.size)
  }

  @Test
  fun `normalized export shape uses unit_price_paid as is`() {
    val raw =
      """{"purchase_date":"2026-12-02","warehouse_code":"#1001","items":[
        {"item_number":"1648210","raw_description":"HUGGIES","qty":2,"unit_price_paid":49.99,"instant_savings_applied":3.00}]}"""
    val item = ReceiptJsonParser.parse(raw, fallback).receipts.single().items.single()
    assertEquals(4999L, item.unitPriceCents)
    assertEquals(300L, item.instantSavingsCents)
    assertEquals(2, item.qty)
  }

  @Test
  fun `dedup key falls back to date warehouse and total without a barcode`() {
    val raw = """{"transactionDate":"2026-12-02","warehouseNumber":"01001","total":12.34,"itemArray":[{"itemNumber":"1234567","amount":12.34}]}"""
    assertEquals("dw:2026-12-02|1001|1234", ReceiptJsonParser.parse(raw, fallback).receipts.single().dedupKey)
  }

  @Test
  fun `date coercion handles iso us and two digit years`() {
    assertEquals(LocalDate.of(2026, 12, 1), ReceiptJsonParser.coerceDate("2026-12-01T10:22:00"))
    assertEquals(LocalDate.of(2026, 12, 1), ReceiptJsonParser.coerceDate("12/01/2026 10:22"))
    assertEquals(LocalDate.of(2026, 12, 1), ReceiptJsonParser.coerceDate("12/1/26"))
    assertNull(ReceiptJsonParser.coerceDate("yesterday"))
  }

  @Test
  fun `unreadable date falls back with a warning`() {
    val raw = """{"transactionDate":"soon","itemArray":[{"itemNumber":"1234567","amount":1}]}"""
    val receipt = ReceiptJsonParser.parse(raw, fallback).receipts.single()
    assertEquals(fallback, receipt.purchaseDate)
    assertTrue(receipt.warnings.single().contains("Could not read purchase date"))
  }

  @Test(expected = IllegalArgumentException::class)
  fun `invalid json throws a readable error`() {
    ReceiptJsonParser.parse("not json", fallback)
  }

  @Test
  fun `refund receipt keeps returned lines and is flagged as a refund`() {
    val raw =
      """
      {"data": {"receiptsWithCounts": {"receipts": [
        {
          "warehouseName": "SAMPLE TOWN", "warehouseNumber": 1001, "documentType": "Refund", "receiptType": "In-Warehouse",
          "transactionDateTime": "2026-12-15T11:05:00", "transactionBarcode": "21000100000002612150009",
          "membershipNumber": "111122223333", "total": -112.98, "subTotal": -105.98,
          "itemArray": [
            {"itemNumber": "1234567", "itemDescription01": "SAMPLE AIR FRYER", "unit": -1, "amount": -89.99},
            {"itemNumber": "345678", "itemDescription01": "/1234567", "frenchItemDescription1": "/1234567", "unit": 1, "amount": 10.00},
            {"itemNumber": "7654321", "itemDescription01": "SAMPLE TOWELS", "unit": -2, "amount": -25.98}
          ]
        }
      ]}}}
      """.trimIndent()
    val result = ReceiptJsonParser.parse(raw, fallback)
    val receipt = result.receipts.single()
    assertTrue(receipt.isRefund)
    assertTrue(receipt.items.isEmpty())
    assertEquals(-11298L, receipt.totalCents)
    assertEquals("111122223333", receipt.membershipNumber)
    assertEquals(
      listOf(
        // The $10 instant saving is given back, so the refund is $79.99.
        ParsedReturnLine("1234567", "SAMPLE AIR FRYER", 1, 7999L),
        ParsedReturnLine("7654321", "SAMPLE TOWELS", 2, 2598L),
      ),
      receipt.returns,
    )
    assertTrue(result.warnings.isEmpty())
  }

  @Test
  fun `refund flag from the total or from returns only`() {
    val negativeTotal =
      """{"transactionDate":"2026-12-15","total":-5.00,"itemArray":[{"itemNumber":"1234567","itemDescription01":"SAMPLE CUPS","unit":-1,"amount":-5.00}]}"""
    assertTrue(ReceiptJsonParser.parse(negativeTotal, fallback).receipts.single().isRefund)
    val onlyReturns = """{"transactionDate":"2026-12-15","itemArray":[{"itemNumber":"1234567","itemDescription01":"SAMPLE CUPS","unit":-1.4,"amount":-5.00}]}"""
    val receipt = ReceiptJsonParser.parse(onlyReturns, fallback).receipts.single()
    assertTrue(receipt.isRefund)
    assertEquals(1, receipt.returns.single().qty)
    val typed = """{"transactionDate":"2026-12-15","transactionType":"RETURN","total":0,"itemArray":[{"itemNumber":"1234567","amount":5}]}"""
    assertTrue(ReceiptJsonParser.parse(typed, fallback).receipts.single().isRefund)
  }

  @Test
  fun `mixed receipt has one purchase and one return`() {
    val raw =
      """
      [{
        "warehouseNumber": "1002", "transactionDate": "2026-12-16", "transactionBarcode": "21000200000002612160004",
        "documentType": "WarehouseReceiptDetail", "total": 4.01,
        "itemArray": [
          {"itemNumber": "1111111", "itemDescription01": "SAMPLE COFFEE BEANS", "unit": 1, "amount": 17.99},
          {"itemNumber": "2222222", "itemDescription01": "SAMPLE MUG SET", "unit": -1, "amount": -13.98}
        ]
      }]
      """.trimIndent()
    val receipt = ReceiptJsonParser.parse(raw, fallback).receipts.single()
    assertFalse(receipt.isRefund)
    assertEquals("1111111", receipt.items.single().itemNumber)
    assertEquals(1799L, receipt.items.single().unitPriceCents)
    assertEquals(listOf(ParsedReturnLine("2222222", "SAMPLE MUG SET", 1, 1398L)), receipt.returns)
  }

  @Test
  fun `discount modifier is instant savings, not a return`() {
    val raw =
      """
      {"transactionDate": "2026-12-17", "total": 15.99, "itemArray": [
        {"itemNumber": "3333333", "itemDescription01": "SAMPLE OLIVE OIL", "unit": 1, "amount": 19.99},
        {"itemNumber": "345679", "itemDescription01": "/3333333", "unit": -1, "amount": -4.00}
      ]}
      """.trimIndent()
    val receipt = ReceiptJsonParser.parse(raw, fallback).receipts.single()
    assertTrue(receipt.returns.isEmpty())
    assertFalse(receipt.isRefund)
    assertEquals(400L, receipt.items.single().instantSavingsCents)
    assertEquals(1599L, receipt.items.single().netUnitCents)
  }

  @Test
  fun `receipts with neither items nor returns are still skipped`() {
    val raw = """{"transactionDate":"2026-12-17","documentType":"Refund","itemArray":[]}"""
    val result = ReceiptJsonParser.parse(raw, fallback)
    assertTrue(result.receipts.isEmpty())
    // An empty refund document means its details couldn't be read; it is counted, not warned.
    assertEquals(1, result.unreadRefunds)
    val sale = """{"transactionDate":"2026-12-17","itemArray":[]}"""
    val saleResult = ReceiptJsonParser.parse(sale, fallback)
    assertTrue(saleResult.receipts.isEmpty())
    assertTrue(saleResult.warnings.any { it.contains("no purchasable items") })
  }

  @Test
  fun `gas receipts keep fuel quantity and price, lines keep their department`() {
    val raw =
      """
      [{"receiptType": "Gas Station", "transactionDate": "2026-12-11", "transactionBarcode": "31000300000002612110009", "warehouseNumber": "1001",
        "itemArray": [{"itemNumber": "300", "itemDescription01": "REGULAR", "unit": 1, "amount": 41.25, "fuelUnitQuantity": 12.5, "itemUnitPriceAmount": 3.299}]},
       {"transactionDate": "2026-12-12", "transactionBarcode": "21000100000002612120010", "warehouseNumber": "1001",
        "itemArray": [{"itemNumber": "1234567", "itemDescription01": "KS PAPER TWL", "unit": 1, "amount": 22.99, "itemDepartmentNumber": 14}]}]
      """.trimIndent()
    val result = ReceiptJsonParser.parse(raw, fallback)
    val gas = result.receipts.single { it.channel == "gas" }
    val fuel = gas.items.single()
    assertEquals("300", fuel.itemNumber)
    assertEquals(4125L, fuel.unitPriceCents)
    assertEquals(1, fuel.qty)
    assertEquals(12.5, fuel.fuelQuantity!!, 0.0001)
    assertEquals(3299L, fuel.fuelPriceMilli)
    val towels = result.receipts.single { it.channel == "warehouse" }.items.single()
    assertEquals(14, towels.department)
    assertEquals(null, towels.fuelQuantity)
  }

  @Test
  fun `costco dot com orders from getOnlineOrders are online receipts`() {
    val raw =
      """
      [{"transactionBarcode": "online-7001001", "transactionDate": "2026-12-20", "channel": "online", "warehouseName": "Costco.com (Online)",
        "total": 59.98, "itemArray": [{"itemNumber": "1500001", "itemDescription01": "SAMPLE BLENDER", "unit": 2, "amount": 59.98}]}]
      """.trimIndent()
    val r = ReceiptJsonParser.parse(raw, fallback).receipts.single()
    assertEquals("online", r.channel)
    assertEquals("Costco.com (Online)", r.warehouseName)
    assertEquals(2, r.items.single().qty)
    assertEquals(2999L, r.items.single().unitPriceCents)
  }
}
