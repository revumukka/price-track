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
    assertEquals(
      BridgeMessage.Done(4, 0, "passive+replay"),
      BridgeProtocol.parse("""{"type":"done","count":4,"detailFailures":0,"strategy":"passive+replay","mode":"passive+replay"}"""),
    )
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
    assertTrue(BridgeProtocol.wrap(msg.receipts).contains("\"exportedBy\":\"Price Track\""))
  }

  @Test
  fun `refund receipts and price adjustment lines survive the bridge untouched`() {
    val msg =
      BridgeProtocol.parse(
        """{"type":"receipts","receipts":[
          {"transactionDate":"2026-12-04","transactionBarcode":"21000100000002612040001","transactionType":"Refund","total":-24.99,
           "warehouseNumber":"1001","itemArray":[{"itemNumber":"1111111","itemDescription01":"BLENDER","unit":-1,"amount":-24.99}]},
          {"transactionDate":"2026-12-16","transactionBarcode":"21000100000002612160002","transactionType":"Refund","total":-4.00,
           "warehouseNumber":"1001","itemArray":[{"itemNumber":"1648210","itemDescription01":"PRICE ADJ","unit":1,"amount":-4.00}]}]}""",
      ) as BridgeMessage.Receipts
    val wrapped = BridgeProtocol.wrap(msg.receipts)
    assertTrue(wrapped.contains("\"PRICE ADJ\""))
    assertTrue(wrapped.contains("-24.99"))
    val parsed = ReceiptJsonParser.parse(wrapped, LocalDate.of(2026, 12, 23))
    assertEquals(2, parsed.receipts.size)
    assertTrue(parsed.receipts.all { it.isRefund })
  }

  @Test
  fun `friendly errors explain what to do`() {
    assertTrue(BridgeProtocol.friendlyError("NOT_SIGNED_IN: no token").contains("not signed in"))
    assertTrue(BridgeProtocol.friendlyError("AUTH_EXPIRED: 401").contains("expired"))
    assertTrue(BridgeProtocol.friendlyError("SHAPE: missing").contains(".json"))
    assertTrue(BridgeProtocol.friendlyError("TypeError: Failed to fetch").contains("connection"))
    assertEquals(BridgeProtocol.NO_SESSION_MESSAGE, BridgeProtocol.friendlyError("NO_SESSION: rejected (HTTP 401)"))
    assertTrue(BridgeProtocol.NO_SESSION_MESSAGE.contains("Copy diagnostics"))
    val changed = BridgeProtocol.friendlyError("RECEIPTS_CHANGED: Costco changed how receipts load. Last error (hardcoded): HTTP_400")
    assertEquals("Costco changed how receipts load. Tap Copy diagnostics and send it.", changed)
    assertFalse(changed.contains("Costco Price Watch"))
  }

  @Test
  fun `diagnostics payload passes through as-is`() {
    val diag =
      BridgeProtocol.parse(
        """{"type":"diag","data":{"importer":2,"tokenKey":"localStorage:idToken","strategies":["storage","hardcoded","navigate"],
          "gatewayErrors":[{"via":"hardcoded","status":400,"statusCode":"APIGATEWAY.BACKEND.FAULT","descr":"x"}],
          "request":{"variableNames":["startDate","endDate"],"dateFormat":"MM/DD/YYYY"},
          "capture":{"operations":["receiptsWithCounts"],"receiptResponse":true}}}""",
      ) as BridgeMessage.Diag
    val text = diag.data.toString()
    assertTrue(text.contains("APIGATEWAY.BACKEND.FAULT"))
    assertTrue(text.contains("localStorage:idToken"))
    assertTrue(text.contains("receiptsWithCounts"))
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
    // Full history with receipts already saved; incremental since a date. Odd characters never reach the page.
    val full = BridgeProtocol.script(template, 6, 1, "full", "", listOf("21000100000002612010001", "online-7001", "bad'quote"))
    assertTrue(full.contains("var MODE = 'full';"))
    assertTrue(full.contains("var KNOWN = [\"21000100000002612010001\",\"online-7001\"];"))
    val inc = BridgeProtocol.script(template, 6, 1, "incremental", "2026-11-15")
    assertTrue(inc.contains("var MODE = 'incremental';") && inc.contains("var SINCE = '2026-11-15';") && inc.contains("var KNOWN = [];"))
    assertTrue(BridgeProtocol.script(template, 6, 1, "incremental", "11/15/2026').x").contains("var SINCE = '';"))
    listOf("__MODE__", "__SINCE__", "__KNOWN__").forEach { assertFalse(full.contains(it)) }
  }

  @Test
  fun `live progress snapshots are kept for diagnostics`() {
    val live = BridgeProtocol.parse("""{"type":"live","data":{"state":"running","mode":"full","listed":12,"posted":10}}""")
    assertTrue(live is BridgeMessage.Live)
    assertTrue((live as BridgeMessage.Live).data.toString().contains("\"listed\":12"))
  }

  @Test
  fun `history message carries the oldest date and completeness`() {
    assertEquals(BridgeMessage.History("2024-03-02", true), BridgeProtocol.parse("""{"type":"history","oldest":"2024-03-02","complete":true}"""))
    assertEquals(BridgeMessage.History("", false), BridgeProtocol.parse("""{"type":"history","oldest":"03/02/2024"}"""))
  }

  @Test
  fun `capture script only records costco hosts and never posts values`() {
    val capture = File("src/main/assets/costco_capture.js").readText()
    assertTrue(capture.contains("costco-x-authorization"))
    assertTrue(capture.contains(".costco.com"))
    // Since 2.6.1 it posts one thing to the app: a route change (kind and path, query cut off). Never headers, tokens or bodies.
    val posts = capture.lines().filter { it.contains("postMessage(") }
    assertEquals(1, posts.size)
    assertTrue(posts.single().contains("type: 'route'"))
    assertTrue(posts.single().contains("split('?')[0]"))
    listOf("headers", "authorization", "cookie", "body", "token").forEach { assertFalse(posts.single().contains(it, ignoreCase = true)) }
    // Records the site's request bodies and receipt responses, never sign-in traffic or passwords.
    assertTrue(capture.contains("__cpwRawFetch"))
    assertTrue(capture.contains("signin|logon|login"))
    assertTrue(capture.contains("/password/i"))
  }

  @Test
  fun `importer uses Price Track naming and the untouched fetch`() {
    val importer = File("src/main/assets/costco_receipts.js").readText()
    assertFalse(importer.contains("Costco Price Watch"))
    assertTrue(importer.contains("__cpwRawFetch"))
    assertTrue(importer.contains("RECEIPTS_CHANGED"))
  }

  @Test
  fun `a receipt sent twice keeps the copy with item lines`() {
    val bare = """{"type":"receipts","receipts":[{"transactionBarcode":"21000100000002612220302","transactionType":"Refund"},{"transactionBarcode":"21000100000002612100301"}]}"""
    val opened =
      """{"type":"receipts","receipts":[{"transactionBarcode":"21000100000002612220302","transactionType":"Refund",
        "itemArray":[{"itemNumber":"2039306","itemDescription01":"JS JEAN","unit":1,"amount":4.00}]}]}"""
    val all = (BridgeProtocol.parse(bare) as BridgeMessage.Receipts).receipts + (BridgeProtocol.parse(opened) as BridgeMessage.Receipts).receipts
    val merged = BridgeProtocol.preferDetailed(all)
    assertEquals(2, merged.size)
    assertTrue(merged[0].toString().contains("JS JEAN"))
    // A later copy without lines never replaces one with lines.
    assertEquals(merged, BridgeProtocol.preferDetailed(merged + (BridgeProtocol.parse(bare) as BridgeMessage.Receipts).receipts))
  }
}
