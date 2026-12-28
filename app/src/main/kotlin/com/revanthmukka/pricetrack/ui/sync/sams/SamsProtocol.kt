package com.revanthmukka.pricetrack.ui.sync.sams

import com.revanthmukka.pricetrack.domain.store.StoreAccountStatus
import com.revanthmukka.pricetrack.ui.sync.BridgeMessage
import com.revanthmukka.pricetrack.ui.sync.BridgeProtocol
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Messages from assets/sams_receipts.js: the Costco bridge messages, with navigation kept on samsclub.com. */
object SamsProtocol {
  const val ORIGIN = "https://www.samsclub.com"
  const val HOST = "www.samsclub.com"
  const val HOME_URL = "$ORIGIN/"

  /** ReceiptEntity.source of receipts saved by the Sam's Club import. */
  const val SOURCE = "samsclub_sync"

  private val json = Json { ignoreUnknownKeys = true }
  private val ISO_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")

  fun parse(raw: String): BridgeMessage? {
    val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    if (obj["type"]?.jsonPrimitive?.contentOrNull != "navigate") return BridgeProtocol.parse(raw)
    val url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
    return if (url.startsWith("$ORIGIN/")) BridgeMessage.Navigate(url) else null
  }

  /** Fills the importer's placeholders (see BridgeProtocol.script for the Costco one). */
  fun script(
    template: String,
    attempt: Int,
    mode: String,
    since: String,
    known: List<String>,
  ): String =
    template
      .replace("__ATTEMPT__", attempt.coerceIn(1, MAX_ATTEMPT).toString())
      .replace("__MODE__", if (mode == "full") "full" else "incremental")
      .replace("__SINCE__", since.takeIf { ISO_DATE.matches(it) }.orEmpty())
      .replace("__KNOWN__", JsonArray(known.filter { b -> b.isNotEmpty() && b.all { it.isLetterOrDigit() || it == '-' || it == '_' } }.map { JsonPrimitive(it) }).toString())

  /** The store account status an importer error means (null: keep the status as it is). */
  fun statusFor(error: String): StoreAccountStatus? =
    when {
      error.startsWith("NEEDS_YOU") -> StoreAccountStatus.NEEDS_YOU
      error.startsWith("NOT_SIGNED_IN") || error.startsWith("AUTH") -> StoreAccountStatus.NEEDS_SIGN_IN
      error.startsWith("SITE_CHANGED") -> StoreAccountStatus.SITE_CHANGED
      else -> null
    }

  /** Evaluated on samsclub.com: "challenge", "out", "yes" (clearly signed in) or "unknown". No values leave the page. */
  const val PAGE_PROBE =
    "(function(){try{var p=String(location.pathname||'');var t=(document.title||'')+' '+String((document.body&&document.body.innerText)||'').slice(0,20000);" +
      "if(/are-you-human|captcha|\\/blocked/i.test(p)||/are you (a )?human|press\\s*(&|and)\\s*hold|robot or human|captcha/i.test(t))return 'challenge';" +
      "if(/\\/(login|signin|sign-in)\\b/i.test(p)||document.querySelector('input[type=\"password\"]'))return 'out';" +
      "if(document.readyState==='complete'&&/sign out|\\bhi,\\s*\\w+/i.test(t))return 'yes';" +
      "return 'unknown';}catch(e){return 'unknown';}})()"

  const val MAX_ATTEMPT = 3
}
