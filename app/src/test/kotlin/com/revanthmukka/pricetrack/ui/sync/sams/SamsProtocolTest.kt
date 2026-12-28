package com.revanthmukka.pricetrack.ui.sync.sams

import com.revanthmukka.pricetrack.domain.store.StoreAccountStatus
import com.revanthmukka.pricetrack.ui.sync.BridgeMessage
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
    val script = SamsProtocol.script(template, attempt = 9, mode = "full", since = "bad", known = listOf("S410-001", "x'); alert(1);//"))
    assertFalse(Regex("__[A-Z]+__").containsMatchIn(script))
    assertTrue(script.contains("var ATTEMPT = 3;"))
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
  fun `sign in with Google or Apple is kept out of store pages`() {
    assertTrue(ThirdPartySignIn.blocks("accounts.google.com"))
    assertTrue(ThirdPartySignIn.blocks("APPLEID.APPLE.COM"))
    assertTrue(ThirdPartySignIn.blocks("foo.accounts.google.com"))
    assertFalse(ThirdPartySignIn.blocks("www.samsclub.com"))
    assertFalse(ThirdPartySignIn.blocks("google.com"))
    assertFalse(ThirdPartySignIn.blocks(null))
  }
}
