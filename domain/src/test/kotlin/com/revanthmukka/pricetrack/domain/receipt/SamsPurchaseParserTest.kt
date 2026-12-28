package com.revanthmukka.pricetrack.domain.receipt

import com.revanthmukka.pricetrack.domain.returns.RefundKind
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Sam's Club purchase history JSON (all fixtures synthetic; the real shape is unknown). */
class SamsPurchaseParserTest {
  private val fallback = LocalDate.of(2026, 12, 21)
  private val utc = ZoneId.of("UTC")

  private val list =
    """
    {"data": {"purchaseHistory": {"orders": [
      {"orderId": "S1000001", "orderDate": "2026-12-01T15:04:00Z", "orderType": "IN_CLUB",
       "club": {"clubNumber": "4701", "name": "SAMPLE CLUB"}, "total": {"amount": 37.46}},
      {"orderNumber": "OL-2000002", "orderPlacedDate": "12/03/2026", "channel": "ONLINE", "orderTotal": "${'$'}19.98", "status": "Delivered"}
    ]}}}
    """.trimIndent()
  private val clubDetail =
    """
    {"order": {"orderId": "S1000001", "items": [
      {"itemNumber": "980100001", "description": "SAMPLE ALMONDS", "quantity": 1, "unitPrice": 14.98},
      {"itemNumber": "980100001", "description": "INSTANT SAVINGS", "amount": "3.00-"},
      {"itemNumber": "980100002", "description": "SAMPLE TOWELS", "quantity": 2, "lineTotal": 25.96}
    ]}}
    """.trimIndent()
  private val onlineDetail =
    """
    {"orderNumber": "OL-2000002", "lineItems": [
      {"itemNbr": "980200003", "productName": "SAMPLE LAMP", "qty": 1, "price": {"amount": 19.98}, "discounts": [{"amount": 2.00}]}
    ]}
    """.trimIndent()

  @Test
  fun `list and detail responses merge into in-club and online purchases`() {
    val result = SamsPurchaseParser.parse("[$list, $clubDetail, $onlineDetail]", fallback, utc)
    assertEquals(2, result.receipts.size)
    val club = result.receipts.first { it.barcode == "S1000001" }
    assertEquals(StoreIds.SAMS_CLUB, club.store)
    assertEquals("samsclub:bc:S1000001", club.dedupKey)
    assertEquals(LocalDate.of(2026, 12, 1), club.purchaseDate)
    assertEquals("warehouse", club.channel)
    assertEquals("4701", club.warehouseNumber)
    assertEquals("SAMPLE CLUB", club.warehouseName)
    assertEquals(3746L, club.totalCents)
    val almonds = club.items.first { it.itemNumber == "980100001" }
    assertEquals(1498L, almonds.unitPriceCents)
    assertEquals(300L, almonds.instantSavingsCents)
    val towels = club.items.first { it.itemNumber == "980100002" }
    assertEquals(2, towels.qty)
    assertEquals(1298L, towels.unitPriceCents)
    assertTrue(club.returns.isEmpty())
    assertFalse(club.isRefund)

    val online = result.receipts.first { it.barcode == "OL-2000002" }
    assertEquals("online", online.channel)
    assertEquals(SamsPurchaseParser.ONLINE_LABEL, online.warehouseName)
    assertEquals("", online.warehouseNumber)
    assertEquals(LocalDate.of(2026, 12, 3), online.purchaseDate)
    assertEquals(1998L, online.totalCents)
    val lamp = online.items.single()
    assertEquals("980200003", lamp.itemNumber)
    assertEquals(1998L, lamp.unitPriceCents)
    assertEquals(200L, lamp.instantSavingsCents)
  }

  @Test
  fun `returns, refunds and price adjustments follow the Costco conventions`() {
    val raw =
      """
      {"orders": [
        {"tripId": "T3000003", "transactionDate": "2026-12-10", "purchaseType": "Return", "clubNbr": "4701",
         "items": [{"itemNumber": "980100002", "description": "SAMPLE TOWELS", "quantity": 1, "amount": 12.98}]},
        {"tripId": "T3000004", "transactionDate": "2026-12-12", "purchaseType": "In-Club", "items": [
          {"itemNumber": "980100005", "description": "SAMPLE CHIPS", "quantity": 1, "amount": 5.00},
          {"itemNumber": "980100001", "description": "PRICE ADJ ALMONDS", "amount": -3.00},
          {"itemNumber": "980100006", "description": "SAMPLE MUG", "quantity": -1, "amount": -8.00},
          {"itemNumber": "980100009", "description": "INSTANT SAVINGS", "amount": -1.50}
        ]},
        {"orderNumber": "OL-5000005", "orderDate": "2026-12-02", "channel": "Delivery", "items": [
          {"itemNumber": "980300001", "name": "SAMPLE CHAIR", "quantity": 1, "price": 49.99, "status": "Returned"},
          {"itemNumber": "980300002", "name": "SAMPLE DESK", "quantity": 1, "price": 99.99, "status": "Cancelled"}
        ]}
      ]}
      """.trimIndent()
    val result = SamsPurchaseParser.parse(raw, fallback, utc)
    val refund = result.receipts.first { it.barcode == "T3000003" }
    assertTrue(refund.isRefund)
    assertTrue(refund.items.isEmpty())
    assertEquals(1298L, refund.returns.single().amountCents)
    assertEquals("980100002", refund.returns.single().itemNumber)

    val trip = result.receipts.first { it.barcode == "T3000004" }
    assertEquals(listOf("980100005"), trip.items.map { it.itemNumber })
    val adj = trip.returns.first { it.itemNumber == "980100001" }
    assertEquals(300L, adj.amountCents)
    assertEquals(RefundKind.PRICE_ADJUSTMENT, adj.hint)
    val mug = trip.returns.first { it.itemNumber == "980100006" }
    assertEquals(800L, mug.amountCents)
    assertEquals(1, mug.qty)
    assertNull(mug.hint)
    // Instant Savings for an item not on this trip: money back on an earlier purchase.
    val credit = trip.returns.first { it.itemNumber == "980100009" }
    assertEquals(150L, credit.amountCents)
    assertEquals(RefundKind.PRICE_ADJUSTMENT, credit.hint)

    val online = result.receipts.first { it.barcode == "OL-5000005" }
    assertEquals("online", online.channel)
    assertEquals(listOf("980300001"), online.items.map { it.itemNumber })
    val returned = online.returns.single()
    assertEquals(RefundKind.RETURN, returned.hint)
    assertEquals(4999L, returned.amountCents)
  }

  @Test
  fun `unknown keys and wrappers are tolerated`() {
    val raw =
      """
      {"payload": {"result": [
        {"meta": {"x": 1}, "visitId": "V77777777", "visitDate": 1765000000000,
         "storeDetails": {"id": "6600", "displayName": "TEST CLUB"},
         "tripItems": [{"sku": "000980400001", "title": "SAMPLE SOAP", "units": "3", "extendedPrice": "${'$'}11.97", "foo": {"bar": [1, 2]}}],
         "unknownArray": [{"a": 1}], "grandTotal": "11.97"}
      ]}, "other": {"orders": [], "banner": {"title": "Hello"}}}
      """.trimIndent()
    val result = SamsPurchaseParser.parse(raw, fallback, utc)
    val r = result.receipts.single()
    assertEquals("V77777777", r.barcode)
    assertEquals(LocalDate.of(2025, 12, 6), r.purchaseDate)
    assertEquals("6600", r.warehouseNumber)
    assertEquals("TEST CLUB", r.warehouseName)
    assertEquals(1197L, r.totalCents)
    val soap = r.items.single()
    assertEquals("980400001", soap.itemNumber)
    assertEquals(3, soap.qty)
    assertEquals(399L, soap.unitPriceCents)
  }

  @Test
  fun `the importer hint sets id, date and channel`() {
    val raw = """{"_pt": {"id": "X1234567", "date": "2026-12-05", "channel": "online"}, "rows": [], "items": [{"itemNumber": "980600001", "name": "SAMPLE TENT", "price": "(1.00)"}]}"""
    val r = SamsPurchaseParser.parse(raw, fallback, utc).receipts.single()
    assertEquals("X1234567", r.barcode)
    assertEquals("online", r.channel)
    assertEquals(LocalDate.of(2026, 12, 5), r.purchaseDate)
    // "(1.00)" is a negative amount: a return line.
    assertEquals(100L, r.returns.single().amountCents)
  }

  @Test
  fun `PurchaseHistoryV3-like orchestra orders with grouped lines`() {
    val raw =
      """
      {"data": {"purchaseHistory": {"activeGroupsCount": 0, "searchType": "ALL", "banners": [],
        "filterGroups": [{"id": "type", "label": "Type", "filters": [{"id": "IN_CLUB", "label": "In-Club"}]}],
        "pageInfo": {"nextPageCursor": null, "prevPageCursor": null},
        "orders": [
          {"id": "200012340001", "displayId": "2000-1234-0001", "title": "Dec 05, 2026 purchase", "type": "IN_CLUB",
           "store": {"id": "4701", "name": "SAMPLE CLUB"}, "priceDetails": {"grandTotal": {"value": 18.10, "displayValue": "${'$'}18.10"}},
           "groups": [
             {"status": {"text": "Purchased"}, "items": [
               {"id": "g1", "name": "SAMPLE BREAD", "quantity": 2, "productInfo": {"itemNumber": "980700001", "usItemId": "555"},
                "priceInfo": {"linePrice": {"value": 7.96}, "unitPrice": {"value": 3.98}}},
               {"id": "g2", "name": "SAMPLE EGGS", "quantity": 1, "itemNumber": "980700002", "priceInfo": {"linePrice": {"value": 5.48}},
                "discounts": [{"value": 1.00}]}
             ]},
             {"status": {"text": "Returned"}, "items": [
               {"id": "g3", "name": "SAMPLE MILK", "quantity": 1, "itemNumber": "980700003", "priceInfo": {"linePrice": {"value": 4.66}}}
             ]}
           ]},
          {"id": "200012340002", "orderDate": "2026-11-20", "inClub": false, "groups": [
            {"status": {"text": "Delivered"}, "items": [{"name": "SAMPLE TENT", "quantity": 1, "itemNumber": "980700004", "priceInfo": {"linePrice": {"value": 99.00}}}]}
          ]}
        ], "searchInfo": {"term": null}}}}
      """.trimIndent()
    val result = SamsPurchaseParser.parse(raw, fallback, utc)
    assertEquals(2, result.receipts.size)
    val club = result.receipts.first { it.barcode == "2000-1234-0001" }
    assertEquals(LocalDate.of(2026, 12, 5), club.purchaseDate)
    assertEquals("warehouse", club.channel)
    assertEquals("4701", club.warehouseNumber)
    assertEquals(1810L, club.totalCents)
    val bread = club.items.first { it.itemNumber == "980700001" }
    assertEquals(2, bread.qty)
    assertEquals(398L, bread.unitPriceCents)
    assertEquals(100L, club.items.first { it.itemNumber == "980700002" }.instantSavingsCents)
    // A returned group: bought, then money back for it.
    assertEquals(RefundKind.RETURN, club.returns.single { it.itemNumber == "980700003" }.hint)
    val online = result.receipts.first { it.barcode == "200012340002" }
    assertEquals("online", online.channel)
    assertEquals(9900L, online.items.single().unitPriceCents)
  }

  @Test
  fun `orchestra items, trips without lines, fuel`() {
    val raw =
      """
      {"data": {"purchaseHistory": {"orders": [
        {"version": 1, "id": "900000001", "displayId": "9000-0000-01", "isInStore": true, "orderDate": "2026-12-13T18:00:00.000Z",
         "type": "IN_STORE", "title": "Dec 13 purchase", "priceDetails": {"orderTotal": {"displayValue": "${'$'}25.46", "value": 25.46}},
         "groups": [{"type": "IN_STORE", "status": {"text": "Purchased"}, "items": [
           {"id": "i1", "quantity": 2, "productInfo": {"name": "SAMPLE PAPER TOWELS", "usItemId": "123456789", "thumbnailUrl": "https://example.com/t.png"},
            "priceInfo": {"linePrice": {"displayValue": "${'$'}19.96", "value": 19.96}, "unitPrice": {"displayValue": "${'$'}9.98", "value": 9.98},
              "savings": {"displayValue": "${'$'}2.00", "value": 2.00}}},
           {"id": "i2", "quantity": 1, "productInfo": {"name": "SAMPLE COFFEE", "itemNumber": "980800002", "usItemId": "222"},
            "priceInfo": {"linePrice": {"displayValue": "${'$'}5.50"}}}
         ]}]},
        {"id": "900000002", "displayId": "9000-0000-02", "isInStore": true, "orderDate": "2026-12-10", "priceDetails": {"orderTotal": {"value": 41.00}},
         "groups": [{"items": [{"id": "x", "quantity": 1, "productInfo": {"name": "Item without number"}}]}]},
        {"id": "900000003", "displayId": "9000-0000-03", "orderDate": "2026-12-09", "type": "FUEL",
         "groups": [{"items": [{"quantity": 1, "productInfo": {"name": "UNLEADED"}, "gallons": 12.5, "pricePerGallon": 2.899,
           "priceInfo": {"linePrice": {"value": 36.24}}}]}]}
      ]}}}
      """.trimIndent()
    val result = SamsPurchaseParser.parse(raw, fallback, utc)
    assertEquals(3, result.receipts.size)
    val trip = result.receipts.first { it.barcode == "9000-0000-01" }
    assertEquals("warehouse", trip.channel)
    assertEquals(2546L, trip.totalCents)
    val towels = trip.items.first { it.itemNumber == "123456789" }
    assertEquals(2, towels.qty)
    assertEquals(998L, towels.unitPriceCents)
    assertEquals(100L, towels.instantSavingsCents)
    // A Sam's item number wins over the product id.
    assertEquals(550L, trip.items.first { it.itemNumber == "980800002" }.unitPriceCents)
    // A line known only by name: kept, keyed by name, priced later.
    val bare = result.receipts.first { it.barcode == "9000-0000-02" }
    assertEquals(SamsPurchaseParser.nameKey("Item without number"), bare.items.single().itemNumber)
    assertEquals(0L, bare.items.single().unitPriceCents)
    assertEquals(4100L, bare.totalCents)
    val gas = result.receipts.first { it.barcode == "9000-0000-03" }
    assertEquals("gas", gas.channel)
    val fuel = gas.items.single()
    assertEquals(3624L, fuel.unitPriceCents)
    assertEquals(12.5, fuel.fuelQuantity!!, 0.001)
    assertEquals(2899L, fuel.fuelPriceMilli)
  }

  @Test
  fun `list items without prices are kept, then a detail with prices wins`() {
    val list =
      """
      {"data": {"purchaseHistory": {"orders": [
        {"id": "700000001", "displayId": "7000-0000-01", "isInStore": true, "orderDate": "2026-12-13",
         "priceDetails": {"orderTotal": {"displayValue": "${'$'}21.46", "value": 21.46}},
         "groups": [{"store": {"id": "6612", "name": "SAMPLE CLUB"}, "status": {"statusType": "PURCHASED"}, "items": [
           {"id": "a", "uniqueId": "u1", "offerId": null, "usItemId": "11112222", "salesUnitType": "EACH", "quantity": 2,
            "imageInfo": {"thumbnailUrl": "https://example.com/a.png"}, "name": "SAMPLE PAPER TOWELS", "isUnavailable": false, "statusCode": "PURCHASED"},
           {"id": "b", "uniqueId": "u2", "offerId": null, "usItemId": null, "quantity": 1, "name": "SAMPLE ROTISSERIE CHICKEN", "statusCode": "PURCHASED"},
           {"id": "c", "uniqueId": "u3", "usItemId": "33334444", "quantity": 1, "name": "SAMPLE BLENDER", "statusCode": "RETURNED"}
         ]}]}
      ]}}}
      """.trimIndent()
    val unpriced = SamsPurchaseParser.parse(list, fallback, utc).receipts.single()
    assertEquals("6612", unpriced.warehouseNumber)
    assertEquals("SAMPLE CLUB", unpriced.warehouseName)
    assertEquals(3, unpriced.items.size)
    val towels = unpriced.items.first { it.itemNumber == "11112222" }
    assertEquals(com.revanthmukka.pricetrack.domain.store.IdTypes.SAMS_USITEM, towels.idType)
    assertEquals(0L, towels.unitPriceCents)
    // An in-club item without a catalog id is keyed by its name.
    val chicken = unpriced.items.first { it.description == "SAMPLE ROTISSERIE CHICKEN" }
    assertEquals(SamsPurchaseParser.nameKey("sample rotisserie chicken"), chicken.itemNumber)
    assertFalse(chicken.itemNumber.any(Char::isDigit))
    // A returned statusCode: bought, then returned.
    assertEquals(RefundKind.RETURN, unpriced.returns.single { it.itemNumber == "33334444" }.hint)

    val detail =
      """
      {"data": {"order": {"id": "700000001", "displayId": "7000-0000-01", "groups": [{"items": [
        {"quantity": 2, "name": "SAMPLE PAPER TOWELS", "itemNumber": "980900001", "usItemId": "11112222",
         "priceInfo": {"unitPrice": {"value": 9.98}, "linePrice": {"value": 19.96}, "savings": {"value": 2.00}}},
        {"quantity": 1, "name": "SAMPLE ROTISSERIE CHICKEN", "priceInfo": {"linePrice": {"displayValue": "${'$'}4.99"}}}
      ]}]}}}
      """.trimIndent()
    val merged = SamsPurchaseParser.parse("[$list, $detail]", fallback, utc).receipts.single()
    val pricedTowels = merged.items.first { it.description == "SAMPLE PAPER TOWELS" }
    assertEquals("980900001", pricedTowels.itemNumber)
    assertNull(pricedTowels.idType)
    assertEquals(998L, pricedTowels.unitPriceCents)
    assertEquals(100L, pricedTowels.instantSavingsCents)
    assertEquals(499L, merged.items.first { it.description == "SAMPLE ROTISSERIE CHICKEN" }.unitPriceCents)
    assertEquals(2146L, merged.totalCents)
  }

  @Test
  fun `nothing order-like gives no receipts and a warning`() {
    val result = SamsPurchaseParser.parse("""{"data": {"banners": [{"title": "Shop now", "id": "b1"}]}}""", fallback, utc)
    assertTrue(result.receipts.isEmpty())
    assertTrue(result.warnings.isNotEmpty())
  }
}
