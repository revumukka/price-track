package com.revanthmukka.pricetrack.ui.sync

import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class BridgeProtocolTest {
  @Test
  fun `parses every message type`() {
    assertEquals(BridgeMessage.Progress("Fetching", 2, 6), BridgeProtocol.parse("""{"type":"progress","message":"Fetching","step":2,"steps":6}"""))
    assertEquals(BridgeMessage.Done(12, 1), BridgeProtocol.parse("""{"type":"done","count":12,"detailFailures":1}"""))
    assertEquals(BridgeMessage.Error("AUTH_EXPIRED: x"), BridgeProtocol.parse("""{"type":"error","message":"AUTH_EXPIRED: x"}"""))
    val receipts = BridgeProtocol.parse("""{"type":"receipts","receipts":[{"a":1},{"b":2}]}""") as BridgeMessage.Receipts
    assertEquals(2, receipts.receipts.size)
    assertEquals(
      BridgeMessage.Navigate("https://www.costco.com/myaccount/#/app/x/ordersandpurchases"),
      BridgeProtocol.parse("""{"type":"navigate","url":"https://www.costco.com/myaccount/#/app/x/ordersandpurchases"}"""),
    )
    // Navigation is only ever allowed within www.costco.com
    assertNull(BridgeProtocol.parse("""{"type":"navigate","url":"https://evil.example.com/"}"""))
    assertTrue(BridgeProtocol.parse("""{"type":"diag","data":{"strategies":["storage"]}}""") is BridgeMessage.Diag)
    assertNull(BridgeProtocol.parse("not json"))
    assertNull(BridgeProtocol.parse("""{"type":"unknown"}"""))
  }

  @Test
  fun `wrapped receipts round trip through the receipt parser`() {
    val msg =
      BridgeProtocol.parse(
        """{"type":"receipts","receipts":[{"transactionDate":"2026-12-01","transactionBarcode":"21000100000002612010001",
          "warehouseName":"MAIN","warehouseNumber":"1001","itemArray":[{"itemNumber":"1648210","itemDescription01":"HUGGIES","unit":1,"amount":49.99}]}]}""",
      ) as BridgeMessage.Receipts
    val parsed = ReceiptJsonParser.parse(BridgeProtocol.wrap(msg.receipts), LocalDate.of(2026, 12, 23))
    assertEquals(1, parsed.receipts.size)
    assertEquals(4999L, parsed.receipts.single().items.single().unitPriceCents)
  }

  @Test
  fun `friendly errors explain what to do`() {
    assertTrue(BridgeProtocol.friendlyError("NOT_SIGNED_IN: no token").contains("not signed in"))
    assertTrue(BridgeProtocol.friendlyError("AUTH_EXPIRED: 401").contains("expired"))
    assertTrue(BridgeProtocol.friendlyError("SHAPE: missing").contains(".json"))
    assertTrue(BridgeProtocol.friendlyError("TypeError: Failed to fetch").contains("connection"))
    assertEquals(BridgeProtocol.NO_SESSION_MESSAGE, BridgeProtocol.friendlyError("NO_SESSION: rejected (HTTP 401)"))
    assertTrue(BridgeProtocol.NO_SESSION_MESSAGE.contains("Copy diagnostics"))
  }

  @Test
  fun `session probe only reports signed in for real signed-in pages`() {
    assertTrue(BridgeProtocol.probeSaysSignedIn("\"in\""))
    assertFalse(BridgeProtocol.probeSaysSignedIn("\"out\""))
    assertFalse(BridgeProtocol.probeSaysSignedIn("\"unknown\""))
    assertFalse(BridgeProtocol.probeSaysSignedIn(null))
    assertTrue(BridgeProtocol.probeSaysSignedIn("\"yes\""))
    assertTrue(BridgeProtocol.probeIsConfident("\"yes\""))
    assertFalse(BridgeProtocol.probeIsConfident("\"in\""))
    assertFalse(BridgeProtocol.SESSION_PROBE.contains("idToken"))
  }

  @Test
  fun `importer script placeholder is filled and clamped`() {
    val template = File("src/main/assets/costco_receipts.js").readText()
    assertTrue(template.contains("__LOOKBACK_MONTHS__"))
    assertTrue(template.contains("__ATTEMPT__"))
    val script = BridgeProtocol.script(template, 99, attempt = 2)
    assertFalse(script.contains("__LOOKBACK_MONTHS__"))
    assertFalse(script.contains("__ATTEMPT__"))
    assertTrue(script.contains("var ATTEMPT = 2;"))
    assertTrue(script.contains("var LOOKBACK_MONTHS = 24;"))
    assertTrue(script.contains("ecom-api.costco.com/ebusiness/order/v1/orders/graphql"))
    assertTrue(script.contains("receiptsWithCounts"))
  }

  @Test
  fun `capture script only records costco hosts and never posts values`() {
    val capture = File("src/main/assets/costco_capture.js").readText()
    assertTrue(capture.contains("costco-x-authorization"))
    assertTrue(capture.contains(".costco.com"))
    assertFalse(capture.contains("postMessage"))
  }
}
