package com.revanthmukka.pricetrack.ui.sync

import com.revanthmukka.pricetrack.domain.store.StoreAccountStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Messages posted by assets/costco_receipts.js through the origin-restricted bridge. */
sealed interface BridgeMessage {
  data class Progress(
    val message: String,
    val step: Int,
    val steps: Int,
  ) : BridgeMessage

  data class Receipts(
    val receipts: List<JsonElement>,
  ) : BridgeMessage

  data class Log(
    val message: String,
  ) : BridgeMessage

  data class Done(
    val count: Int,
    val detailFailures: Int,
    /** Which importer strategy delivered the receipts (passive, replay, hardcoded, cookie, or a combination). */
    val strategy: String = "",
  ) : BridgeMessage

  data class Error(
    val message: String,
  ) : BridgeMessage

  /** The page looks signed in but no session was readable: open Orders & Purchases and retry. */
  data class Navigate(
    val url: String,
  ) : BridgeMessage

  /** A full-history import ended: the oldest receipt date reached, and whether Costco had nothing older. */
  data class History(
    val oldest: String,
    val complete: Boolean,
  ) : BridgeMessage

  /** Membership card number found on the signed-in page (used to own shared household receipts). */
  data class Account(
    val membershipNumber: String,
  ) : BridgeMessage

  /**
   * Privacy-safe diagnostics: storage key names, token key name, strategy trail, HTTP codes, the first
   * 500 characters of gateway error descriptions, our request's variable names and date format, and the
   * site's captured operation names, variable names, date formats and header names. Never token,
   * cookie, email, name or membership values.
   */
  data class Diag(
    val data: JsonElement,
  ) : BridgeMessage

  /** A client-side route change on the store page (single-page apps load no new page). */
  data class Route(
    val path: String,
  ) : BridgeMessage

  /** Live import progress (strategy, chunk, counts, recent scrubbed log lines), sent while it runs. */
  data class Live(
    val data: JsonElement,
  ) : BridgeMessage
}

object BridgeProtocol {
  const val BRIDGE_NAME = "PriceTrackBridge"
  const val ALLOWED_ORIGIN = "https://www.costco.com"
  const val ALLOWED_HOST = "www.costco.com"
  const val SIGN_IN_URL = "https://www.costco.com/LogonForm"
  const val ORDERS_URL = "https://www.costco.com/myaccount/#/app/4900eb1f-0c10-4bd9-99c3-c59e6c1ecebf/ordersandpurchases"

  /**
   * Evaluated on costco.com pages. Reports "out" only for real signed-out cues (sign-in form,
   * LogonForm URL, "Sign In / Register" in the header); a missing token never means signed out.
   */
  const val SESSION_PROBE =
    "(function(){try{var p=String(location.pathname||'').toLowerCase();" +
      "if(/logonform|\\/login|\\/signin/.test(p))return 'out';" +
      "if(document.querySelector('input[type=\"password\"]'))return 'out';" +
      "var t=String((document.body&&document.body.innerText)||'').slice(0,20000);" +
      "if(/sign\\s*in\\s*\\/\\s*register/i.test(t))return 'out';" +
      // Confident only once the page has rendered, shows no sign-in wording at all and has the
      // signed-in header ("Account") or an account page URL. Used to import without a tap.
      "if(document.readyState==='complete'&&t.length>500&&!/sign\\s*in/i.test(t)&&" +
      "(/\\/myaccount/.test(p)||/\\bAccount\\b/.test(t)))return 'yes';" +
      "return 'in';}catch(e){return 'unknown';}})()"

  /** evaluateJavascript returns the JSON-encoded result of [SESSION_PROBE]. */
  fun probeSaysSignedIn(result: String?): Boolean = result?.trim('"').let { it == "in" || it == "yes" }

  /** True only when the page positively looks signed in (safe to import without asking). */
  fun probeIsConfident(result: String?): Boolean = result?.trim('"') == "yes"

  private val json = Json { ignoreUnknownKeys = true }
  private val ISO_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")

  fun parse(raw: String): BridgeMessage? {
    val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null

    fun str(key: String) = obj[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    fun int(key: String) = obj[key]?.jsonPrimitive?.intOrNull ?: 0
    return when (str("type")) {
      "progress" -> BridgeMessage.Progress(str("message"), int("step"), int("steps"))
      "receipts" -> BridgeMessage.Receipts((obj["receipts"] as? JsonArray)?.toList().orEmpty())
      "log" -> BridgeMessage.Log(str("message"))
      "done" -> BridgeMessage.Done(int("count"), int("detailFailures"), str("strategy").take(MAX_STRATEGY_LENGTH))
      "error" -> BridgeMessage.Error(str("message"))
      "navigate" -> str("url").takeIf { it.startsWith("https://www.costco.com/") }?.let { BridgeMessage.Navigate(it) }
      "diag" -> obj["data"]?.let { BridgeMessage.Diag(it) }
      "live" -> obj["data"]?.let { BridgeMessage.Live(it) }
      "route" -> BridgeMessage.Route(str("path").take(MAX_ROUTE_LENGTH))
      "history" ->
        BridgeMessage.History(
          str("oldest").takeIf { ISO_DATE.matches(it) }.orEmpty(),
          obj["complete"]?.jsonPrimitive?.booleanOrNull == true,
        )
      "account" -> str("membershipNumber").filter(Char::isDigit).takeIf { it.length >= 6 }?.let { BridgeMessage.Account(it) }
      else -> null
    }
  }

  /**
   * One copy per receipt barcode, in first-seen order, keeping the copy with the most item lines (a
   * receipt can arrive twice: once without lines, then again after the Orders page opened it).
   */
  fun preferDetailed(receipts: List<JsonElement>): List<JsonElement> {
    val out = mutableListOf<JsonElement>()
    val indexByBarcode = HashMap<String, Int>()
    for (r in receipts) {
      val barcode = ((r as? JsonObject)?.get("transactionBarcode") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
      val at = barcode?.let { indexByBarcode[it] }
      when {
        barcode == null -> out += r
        at == null -> {
          indexByBarcode[barcode] = out.size
          out += r
        }
        lineCount(r) > lineCount(out[at]) -> out[at] = r
      }
    }
    return out
  }

  private fun lineCount(r: JsonElement): Int = ((r as? JsonObject)?.get("itemArray") as? JsonArray)?.size ?: 0

  /** Wraps collected receipts in the GraphQL shape that [ReceiptJsonParser] accepts. */
  fun wrap(receipts: List<JsonElement>): String =
    buildJsonObject {
      put(
        "data",
        buildJsonObject {
          put("receiptsWithCounts", buildJsonObject { put("receipts", JsonArray(receipts)) })
        },
      )
      put("exportedBy", "Price Track")
    }.toString()

  /** Turns importer error codes into plain-language guidance. */
  fun friendlyError(message: String): String =
    when {
      message.startsWith("NOT_SIGNED_IN") ->
        "You're not signed in yet. Sign in to costco.com above, then tap Import receipts."
      message.startsWith("AUTH_EXPIRED") ->
        "Your Costco sign-in expired. Sign in again, then retry the import."
      message.startsWith("NO_SESSION") -> NO_SESSION_MESSAGE
      message.startsWith("RECEIPTS_CHANGED") -> RECEIPTS_CHANGED_MESSAGE
      message.startsWith("BUSY") -> "An import is already running."
      message.contains("Failed to fetch", ignoreCase = true) || message.contains("NetworkError", ignoreCase = true) ->
        "Couldn't reach Costco's receipts service. Check your connection and try again."
      message.startsWith("SHAPE") || message.startsWith("GRAPHQL") || message.startsWith("BAD_RESPONSE") ->
        "Costco's receipts service answered in an unexpected way, so it may have changed. " +
          "You can still import a receipts .json file from the Receipts tab. Details: ${message.take(220)}"
      else -> "Import failed: ${message.take(240)}"
    }

  /** Store status after an importer error; null (network trouble, busy) keeps the saved status. */
  fun statusFor(message: String): StoreAccountStatus? =
    when {
      message.startsWith("Costco needs you") -> StoreAccountStatus.NEEDS_YOU
      message.startsWith("NOT_SIGNED_IN") || message.startsWith("AUTH_EXPIRED") || message.startsWith("NO_SESSION") -> StoreAccountStatus.NEEDS_SIGN_IN
      message.startsWith("RECEIPTS_CHANGED") || message.startsWith("SHAPE") || message.startsWith("GRAPHQL") || message.startsWith("BAD_RESPONSE") ->
        StoreAccountStatus.SITE_CHANGED
      else -> null
    }

  /** Every importer strategy (the site's own response, replaying its request, our query) failed. */
  const val RECEIPTS_CHANGED_MESSAGE = "Costco changed how receipts load. Tap Copy diagnostics and send it."

  private const val MAX_STRATEGY_LENGTH = 40
  private const val MAX_ROUTE_LENGTH = 200

  const val NO_SESSION_MESSAGE =
    "You're signed in, but Price Track couldn't read your Costco sign-in. Tap Copy diagnostics and send it to the developer."

  /**
   * Fills the importer's placeholders. [mode] "full" pages back through the whole history, else
   * "incremental" from [since] (ISO date). [known] receipts already saved with priced lines are skipped.
   */
  fun script(
    template: String,
    lookbackMonths: Int,
    attempt: Int = 1,
    mode: String = "incremental",
    since: String = "",
    known: List<String> = emptyList(),
  ): String =
    template
      .replace("__LOOKBACK_MONTHS__", lookbackMonths.coerceIn(1, 24).toString())
      .replace("__ATTEMPT__", attempt.coerceIn(1, 2).toString())
      .replace("__MODE__", if (mode == "full") "full" else "incremental")
      .replace("__SINCE__", since.takeIf { ISO_DATE.matches(it) }.orEmpty())
      .replace("__KNOWN__", JsonArray(known.filter { b -> b.all { it.isLetterOrDigit() || it == '-' } }.map { JsonPrimitive(it) }).toString())
}
