package com.revanthmukka.pricetrack.ui.sync.sams

import com.revanthmukka.pricetrack.domain.store.StoreAccountStatus
import com.revanthmukka.pricetrack.ui.sync.BridgeMessage
import com.revanthmukka.pricetrack.ui.sync.StoreOrigins
import com.revanthmukka.pricetrack.ui.sync.ThirdPartySignIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SamsProtocolTest {
  @Test
  fun `navigation stays on www samsclub com, other messages are the Costco ones`() {
    assertEquals(
      BridgeMessage.Navigate("https://www.samsclub.com/account/history"),
      SamsProtocol.parse("""{"type":"navigate","url":"https://www.samsclub.com/account/history"}"""),
    )
    assertNull(SamsProtocol.parse("""{"type":"navigate","url":"https://www.costco.com/x"}"""))
    assertNull(SamsProtocol.parse("""{"type":"navigate","url":"https://www.samsclub.com.evil.example/"}"""))
    assertEquals(BridgeMessage.Progress("x", 1, 3), SamsProtocol.parse("""{"type":"progress","message":"x","step":1,"steps":3}"""))
    assertEquals(BridgeMessage.Error("NEEDS_YOU: check"), SamsProtocol.parse("""{"type":"error","message":"NEEDS_YOU: check"}"""))
    assertNull(SamsProtocol.parse("not json"))
  }

  @Test
  fun `importer errors map to store account statuses`() {
    assertEquals(StoreAccountStatus.NEEDS_YOU, SamsProtocol.statusFor("NEEDS_YOU: Complete the site's check to continue."))
    assertEquals(StoreAccountStatus.NEEDS_SIGN_IN, SamsProtocol.statusFor("NOT_SIGNED_IN: Sign in"))
    assertEquals(StoreAccountStatus.NEEDS_SIGN_IN, SamsProtocol.statusFor("AUTH: HTTP 401"))
    assertEquals(StoreAccountStatus.SITE_CHANGED, SamsProtocol.statusFor("SITE_CHANGED: nothing readable"))
    assertNull(SamsProtocol.statusFor("TIMEOUT: request"))
  }

  @Test
  fun `the importer script gets every placeholder, with unsafe ids dropped`() {
    val template = File("src/main/assets/sams_receipts.js").readText()
    val script = SamsProtocol.script(template, attempt = 99, mode = "full", since = "bad", known = listOf("S410-001", "x'); alert(1);//"))
    assertFalse(Regex("__[A-Z]+__").containsMatchIn(script))
    assertTrue(script.contains("var ATTEMPT = ${SamsProtocol.MAX_ATTEMPT};"))
    assertTrue(script.contains("var MODE = 'full';"))
    assertTrue(script.contains("var SINCE = '';"))
    assertTrue(script.contains("var KNOWN = [\"S410-001\"];"))
  }

  @Test
  fun `the capture never keeps sign-in traffic or bot-check headers`() {
    val capture = File("src/main/assets/sams_capture.js").readText()
    assertTrue(capture.contains("SENSITIVE_URL") && capture.contains("/password/i.test(body)"))
    assertTrue(capture.contains("BOT_HEADER"))
  }

  @Test
  fun `per-store origin allow-list`() {
    assertEquals(setOf("https://www.costco.com"), StoreOrigins.COSTCO)
    assertEquals(setOf("https://www.samsclub.com", "https://samsclub.com"), StoreOrigins.SAMS)
    assertTrue(StoreOrigins.allows(StoreOrigins.COSTCO, "www.costco.com"))
    assertFalse(StoreOrigins.allows(StoreOrigins.COSTCO, "costco.com"))
    assertFalse(StoreOrigins.allows(StoreOrigins.COSTCO, "www.samsclub.com"))
    assertTrue(StoreOrigins.allows(StoreOrigins.SAMS, "www.samsclub.com"))
    assertTrue(StoreOrigins.allows(StoreOrigins.SAMS, "samsclub.com"))
    assertFalse(StoreOrigins.allows(StoreOrigins.SAMS, "evil.samsclub.com.example"))
    assertFalse(StoreOrigins.allows(StoreOrigins.SAMS, "accounts.google.com"))
    assertFalse(StoreOrigins.allows(StoreOrigins.SAMS, null))
    assertEquals(BridgeMessage.Navigate("https://samsclub.com/orders"), SamsProtocol.parse("""{"type":"navigate","url":"https://samsclub.com/orders"}"""))
  }

  @Test
  fun `watchdog says the importer did not start after 30 s of silence`() {
    assertFalse(SamsProtocol.importerDidNotStart(now = 29_999, injectedAt = 1, heardSinceInject = false))
    assertTrue(SamsProtocol.importerDidNotStart(now = 30_001, injectedAt = 1, heardSinceInject = false))
    assertFalse(SamsProtocol.importerDidNotStart(now = 90_000, injectedAt = 1, heardSinceInject = true))
    assertFalse(SamsProtocol.importerDidNotStart(now = 90_000, injectedAt = 0, heardSinceInject = false))
  }

  @Test
  fun `routes that run the importer`() {
    assertTrue(SamsProtocol.isImportRoute("/orders", null))
    assertTrue(SamsProtocol.isImportRoute("/account/history-of-purchases", "https://www.samsclub.com/account/history-of-purchases"))
    assertTrue(SamsProtocol.isImportRoute("/login", null))
    assertFalse(SamsProtocol.isImportRoute("/ip/sample/123", null))
    assertEquals("/orders/<id>", SamsProtocol.scrubPath("/orders/200012345?x=1"))
    assertEquals(BridgeMessage.Route("/orders"), SamsProtocol.parse("""{"type":"route","kind":"pushState","path":"/orders"}"""))
  }

  @Test
  fun `receipt image and render request messages`() {
    val asset = SamsProtocol.receiptAssetOf("""{"type":"receiptAsset","trip":"7000-0001","mime":"image/png","data":"iVBORw0KGgoBAgM="}""")
    assertEquals("7000-0001", asset?.trip)
    assertEquals(11, asset?.bytes?.size)
    assertNull(SamsProtocol.receiptAssetOf("""{"type":"receiptAsset","trip":"","mime":"image/png","data":"iVBORw0KGgoBAgM="}"""))
    assertNull(SamsProtocol.receiptAssetOf("""{"type":"receiptAsset","trip":"x","data":"not base64 ***"}"""))
    assertEquals("7000-0002", SamsProtocol.renderRequestOf("""{"type":"renderRequest","trip":"7000-0002"}"""))
    assertNull(SamsProtocol.renderRequestOf("""{"type":"log","message":"x"}"""))
  }

  @Test
  fun `order page text message`() {
    assertEquals("7000-0001" to "Qty 1\n$4.99", SamsProtocol.pageTextOf("""{"type":"pageText","trip":"7000-0001","text":"Qty 1\n$4.99"}"""))
    assertNull(SamsProtocol.pageTextOf("""{"type":"pageText","trip":"","text":"x"}"""))
    assertNull(SamsProtocol.pageTextOf("""{"type":"log","message":"x"}"""))
  }

  @Test
  fun `importer state round-trips as a JSON object only`() {
    val state = SamsProtocol.stateOf("""{"type":"state","data":{"pending":[{"id":"7000-1","ids":{"id":"7001"}}],"nav":{"idx":0}}}""")
    assertEquals("7000-1", state?.get("pending").toString().substringAfter("\"id\":\"").substringBefore("\""))
    assertEquals("{}", SamsProtocol.safeState("not json"))
    assertEquals("{}", SamsProtocol.safeState("[1,2]"))
    assertNull(SamsProtocol.stateOf("""{"type":"log","message":"x"}"""))
  }

  @Test
  fun `sign in with Google or Apple is kept out of store pages`() {
    assertTrue(ThirdPartySignIn.blocks("accounts.google.com"))
    assertTrue(ThirdPartySignIn.blocks("APPLEID.APPLE.COM"))
    assertTrue(ThirdPartySignIn.blocks("foo.accounts.google.com"))
    assertFalse(ThirdPartySignIn.blocks("www.samsclub.com"))
    assertFalse(ThirdPartySignIn.blocks("google.com"))
    assertFalse(ThirdPartySignIn.blocks(null))
  }
}
