package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import org.junit.Assert.assertEquals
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
    assertEquals(2, result.receipts.size)
    assertEquals(1, result.skippedNonMerchandise)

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
    assertTrue(first.warnings.any { it.contains("999111") })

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
}
