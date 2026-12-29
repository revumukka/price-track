package com.revanthmukka.pricetrack.ui.sync.sams

import com.revanthmukka.pricetrack.domain.store.StoreAccountStatus
import com.revanthmukka.pricetrack.ui.sync.BridgeMessage
import com.revanthmukka.pricetrack.ui.sync.BridgeProtocol
import com.revanthmukka.pricetrack.ui.sync.StoreOrigins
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
    return if (StoreOrigins.SAMS.any { url.startsWith("$it/") }) BridgeMessage.Navigate(url) else null
  }

  /** www.samsclub.com or samsclub.com. */
  fun isSamsHost(host: String?): Boolean = StoreOrigins.allows(StoreOrigins.SAMS, host)

  private val HISTORY_PATH = Regex("purchase-?history|order-?history|/orders?\\b|/purchases?\\b", RegexOption.IGNORE_CASE)
  private val SIGN_IN_PATH = Regex("/(login|signin|sign-in)\\b", RegexOption.IGNORE_CASE)

  /** A route the importer should run on: purchase history (or the sign-in page it was sent to). */
  fun isImportRoute(
    path: String,
    target: String?,
  ): Boolean {
    val targetPath = target?.substringAfter("://")?.substringAfter('/', "")?.substringBefore('?')?.let { "/$it" }
    return HISTORY_PATH.containsMatchIn(path) || SIGN_IN_PATH.containsMatchIn(path) || (targetPath != null && targetPath.length > 1 && path.startsWith(targetPath))
  }

  /** The script was injected [START_TIMEOUT_MS] ago and has not said a word: it didn't start. */
  fun importerDidNotStart(
    now: Long,
    injectedAt: Long,
    heardSinceInject: Boolean,
  ): Boolean = injectedAt > 0 && !heardSinceInject && now - injectedAt >= START_TIMEOUT_MS

  /** Digits and long tokens out of a path, no query (for diagnostics). */
  fun scrubPath(path: String?): String =
    path.orEmpty().substringBefore('?').split('/').joinToString("/") { seg ->
      if (seg.count(Char::isDigit) >= 4 || seg.length >= 24) "<id>" else seg
    }.take(120)

  const val START_TIMEOUT_MS = 30_000L

  /** Fills the importer's placeholders (see BridgeProtocol.script for the Costco one). */
  fun script(
    template: String,
    attempt: Int,
    mode: String,
    since: String,
    known: List<String>,
    state: String = "{}",
  ): String =
    template
      .replace("__STATE__", safeState(state))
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

  /**
   * Evaluated on samsclub.com: "<state>|<typeof bridge>|<password field>", state one of "challenge",
   * "out", "yes" (clearly signed in) or "unknown". No values leave the page.
   */
  const val PAGE_PROBE =
    "(function(){var b=typeof window.PriceTrackBridge,pw=false;try{var p=String(location.pathname||'');" +
      "var body=String((document.body&&document.body.innerText)||'');var t=body.slice(0,20000);" +
      "pw=!!document.querySelector('input[type=\"password\"]');" +
      "var c=Array.prototype.map.call(document.querySelectorAll('a,button'),function(e){return String(e.innerText||e.textContent||'').trim();});" +
      "var has=function(r){return c.some(function(x){return r.test(x);});};" +
      "var s='unknown';" +
      "if(/^\\/(are-you-human|blocked)(\\/|$)/i.test(p)||(/are you (a )?human|press\\s*(&|and)\\s*hold|robot or human/i.test(t)&&body.length<1500))s='challenge';" +
      "else if(/\\bsign out\\b|\\blog out\\b/i.test(t)||/\\b[Hh]i,?\\s+[A-Z][a-z]+/.test(t)||(has(/^purchase history$/i)&&has(/^membership/i)))s='yes';" +
      "else if(/\\/(login|signin|sign-in)\\b/i.test(p)||pw||has(/^sign in$/i))s='out';" +
      "return s+'|'+b+'|'+pw;}catch(e){return 'unknown|'+b+'|'+pw;}})()"

  const val MAX_ATTEMPT = 12
  private const val MAX_STATE = 50_000

  /** The importer's own state object (pending trip ids, the order page tried), as a JSON object literal. */
  fun safeState(raw: String): String =
    runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()?.toString()?.takeIf { it.length <= MAX_STATE } ?: "{}"

  /** A receipt file the order page found, for on-device OCR. */
  class ReceiptAsset(
    val trip: String,
    val mime: String,
    val bytes: ByteArray,
  )

  /** {type:"receiptAsset", trip, mime, data(base64)} (at most [MAX_ASSET_BYTES]); null for anything else. */
  fun receiptAssetOf(raw: String): ReceiptAsset? {
    val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    if (obj["type"]?.jsonPrimitive?.contentOrNull != "receiptAsset") return null
    val data = obj["data"]?.jsonPrimitive?.contentOrNull ?: return null
    if (data.length > MAX_ASSET_BYTES / 3 * 4 + 4) return null
    val bytes = runCatching { java.util.Base64.getDecoder().decode(data) }.getOrNull() ?: return null
    val trip = obj["trip"]?.jsonPrimitive?.contentOrNull.orEmpty()
    return ReceiptAsset(trip, obj["mime"]?.jsonPrimitive?.contentOrNull.orEmpty().take(60), bytes).takeIf { trip.isNotBlank() && bytes.isNotEmpty() }
  }

  /** {type:"pageText", trip, text}: the order page's own text (at most [MAX_PAGE_TEXT] chars); null for anything else. */
  fun pageTextOf(raw: String): Pair<String, String>? {
    if (raw.length > MAX_PAGE_TEXT * 2) return null
    val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    if (obj["type"]?.jsonPrimitive?.contentOrNull != "pageText") return null
    val trip = obj["trip"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
    val text = obj["text"]?.jsonPrimitive?.contentOrNull?.take(MAX_PAGE_TEXT) ?: return null
    return trip to text
  }

  const val MAX_PAGE_TEXT = 60_000

  /** {type:"renderRequest", trip}: the app should photograph the order page. */
  fun renderRequestOf(raw: String): String? {
    val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    if (obj["type"]?.jsonPrimitive?.contentOrNull != "renderRequest") return null
    return obj["trip"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
  }

  const val MAX_ASSET_BYTES = 4 * 1024 * 1024

  /** The data of a {type:"state"} message, null for any other message. */
  fun stateOf(raw: String): JsonObject? {
    val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    if (obj["type"]?.jsonPrimitive?.contentOrNull != "state") return null
    return obj["data"] as? JsonObject
  }
}
