package com.revanthmukka.pricetrack.domain.insights

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

/** Everything known about one purchased item, as the on-device model sees it. */
data class ItemInputs(
  val itemNumber: String,
  /** Store id, e.g. costco, samsclub. */
  val store: String,
  val storeName: String,
  /** Receipt text(s) for this item number (abbreviated, as printed). */
  val receiptTexts: List<String>,
  val department: Int? = null,
  /** The store website's own product name, when looked up. */
  val siteName: String = "",
  val breadcrumb: String = "",
  val couponTitle: String = "",
  val unitPriceCents: Long? = null,
)

/** A category the user picked for an item, shown to the model as an example (on the phone only). */
data class Correction(
  val text: String,
  val category: String,
)

/** The model's validated answer for one item. */
data class Understanding(
  /** Expanded readable name, or empty when the model's name used words not in the inputs. */
  val name: String,
  /** One of [ItemUnderstanding.allowed], or empty for unknown. */
  val category: String,
  val subcategory: String,
  val confidence: Double,
)

/**
 * The on-device model (Gemini Nano) as the main interpreter of receipt items: one prompt for a few
 * items, a strict JSON answer, and validation so nothing is invented. Pure, so prompts, parsing and
 * validation are unit tested; the app runs the model.
 */
object ItemUnderstanding {
  /** Raise when the prompt or validation changes, so cached answers are asked again. */
  const val PROMPT_VERSION = 1
  const val UNKNOWN = "unknown"
  const val MIN_CONFIDENCE = 0.6

  /** Categories the model may answer (Gas comes from fuel receipts, Other is the user's own choice). */
  val allowed: List<String> = Categories.ALL.filter { it != Categories.GAS && it != Categories.OTHER }

  private val json = Json { ignoreUnknownKeys = true }

  /** Stable fingerprint of what the model saw, so an item is asked again only when its inputs change. */
  fun inputHash(inputs: ItemInputs): String {
    val raw =
      listOf(
        inputs.store,
        inputs.receiptTexts.sorted().joinToString("|"),
        inputs.department?.toString().orEmpty(),
        inputs.siteName,
        inputs.breadcrumb,
        inputs.couponTitle,
        PROMPT_VERSION.toString(),
      ).joinToString("\u0001")
    return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
  }

  /** One prompt for [items] (keep it to a handful), with up to 20 of the user's own corrections as examples. */
  fun prompt(
    items: List<ItemInputs>,
    corrections: List<Correction>,
  ): String =
    buildString {
      appendLine("You read abbreviated store receipt lines and identify each product.")
      appendLine("Allowed categories: ${allowed.joinToString(", ")}.")
      appendLine("Rules:")
      appendLine("- category must be exactly one allowed category, or \"$UNKNOWN\" if unsure.")
      appendLine("- name expands abbreviations into plain words. Use only words implied by the inputs. Never add a brand, size or flavor that is not in the inputs.")
      appendLine("- subcategory is 1 to 3 words.")
      appendLine("- confidence is 0 to 1.")
      appendLine("Reply with only a JSON array, one object per item: [{\"id\":\"...\",\"name\":\"...\",\"category\":\"...\",\"subcategory\":\"...\",\"confidence\":0.0}]")
      if (corrections.isNotEmpty()) {
        appendLine("The shopper's own choices (follow them for similar items):")
        corrections.takeLast(MAX_CORRECTIONS).forEach { appendLine("- \"${clip(it.text)}\" is ${it.category}") }
      }
      appendLine("Items:")
      items.forEach { appendLine(describe(it)) }
    }

  private fun describe(i: ItemInputs): String {
    val parts =
      buildList {
        add("\"id\":\"${i.itemNumber}\"")
        add("\"store\":\"${clip(i.storeName)}\"")
        add("\"receipt\":\"${clip(i.receiptTexts.distinct().take(3).joinToString(" / "))}\"")
        if (i.siteName.isNotBlank()) add("\"website name\":\"${clip(i.siteName)}\"")
        if (i.breadcrumb.isNotBlank()) add("\"website category\":\"${clip(i.breadcrumb)}\"")
        if (i.couponTitle.isNotBlank()) add("\"coupon\":\"${clip(i.couponTitle)}\"")
        i.department?.let { add("\"department\":$it") }
        i.unitPriceCents?.let { add("\"price\":\"$${it / 100}.${"%02d".format(it % 100)}\"") }
      }
    return "{" + parts.joinToString(",") + "}"
  }

  private fun clip(s: String): String = s.replace('"', '\'').replace('\n', ' ').trim().take(MAX_FIELD)

  /**
   * Strictly parses the model's reply. Returns answers by item number for [items]; entries with an
   * unknown id, a category outside [allowed], or a bad confidence are dropped. A name using words
   * not found in the inputs (or their known abbreviation expansions) is dropped, keeping the category.
   * Null when the reply has no JSON array at all (the caller retries once, shorter).
   */
  fun parse(
    reply: String,
    items: List<ItemInputs>,
  ): Map<String, Understanding>? {
    val start = reply.indexOf('[')
    val end = reply.lastIndexOf(']')
    if (start < 0 || end <= start) return null
    val array = runCatching { json.parseToJsonElement(reply.substring(start, end + 1)) as? JsonArray }.getOrNull() ?: return null
    val byId = items.associateBy { it.itemNumber }
    val out = LinkedHashMap<String, Understanding>()
    for (element in array) {
      val o = element as? JsonObject ?: continue
      val id = o["id"]?.jsonPrimitive?.contentOrNull?.trim() ?: continue
      val inputs = byId[id] ?: continue
      val rawCategory = o["category"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      val category = allowed.firstOrNull { it.equals(rawCategory, ignoreCase = true) }.orEmpty()
      val confidence = o["confidence"]?.jsonPrimitive?.doubleOrNull?.takeIf { it in 0.0..1.0 } ?: continue
      val name = o["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(MAX_NAME)
      val sub = o["subcategory"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(MAX_SUB)
      out[id] = Understanding(if (grounded(name, inputs)) name else "", category, if (category.isEmpty()) "" else sub, if (category.isEmpty()) 0.0 else confidence)
    }
    return out
  }

  /**
   * True when every word of [name] comes from the inputs: a word in the receipt, website name,
   * breadcrumb or coupon title (a 3+ letter prefix match counts, so "Org" grounds "Organic"), or in
   * the decoder's expansion of the receipt text ("MLK" grounds "Milk"), or a small set of joiners.
   */
  fun grounded(
    name: String,
    inputs: ItemInputs,
  ): Boolean {
    if (name.isBlank()) return false
    val sources = inputs.receiptTexts + inputs.siteName + inputs.breadcrumb + inputs.couponTitle + inputs.receiptTexts.map { ReceiptNameDecoder.decode(it).readable }
    val vocab = sources.flatMap(::words).toSet()
    return words(name).all { w -> w in JOINERS || w.all(Char::isDigit) || vocab.any { v -> v == w || (v.length >= 3 && w.startsWith(v)) || (w.length >= 3 && v.startsWith(w)) } }
  }

  private fun words(s: String): List<String> = s.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }

  /**
   * The decoder as a sanity check: when a confident decoder result disagrees with the model, the
   * model's confidence drops below [MIN_CONFIDENCE] so the item lands in Review instead of being
   * silently switched.
   */
  fun reconcile(
    model: Understanding,
    decoded: DecodedName,
  ): Understanding =
    if (model.category.isNotEmpty() && decoded.category != null && decoded.confidence >= CategoryResolver.HIGH_CONFIDENCE && decoded.category != model.category) {
      model.copy(confidence = minOf(model.confidence, MIN_CONFIDENCE - 0.05))
    } else {
      model
    }

  /**
   * A user correction carries over to items with nearly the same name (shared expanded words,
   * Jaccard ≥ 0.6, brand words ignored). Returns the category, or null.
   */
  fun similarCorrection(
    readable: String,
    corrected: List<Pair<String, String>>,
  ): String? {
    val mine = significant(readable)
    if (mine.size < 2) return null
    return corrected
      .mapNotNull { (text, category) ->
        val theirs = significant(text)
        val shared = mine.intersect(theirs).size
        val score = shared.toDouble() / (mine.union(theirs).size).coerceAtLeast(1)
        if (shared >= 2 && score >= SIMILAR) category to score else null
      }.maxByOrNull { it.second }
      ?.first
  }

  private fun significant(s: String): Set<String> = words(s).filter { it.length >= 3 && it !in BRAND_WORDS && !it.all(Char::isDigit) }.toSet()

  /** Fixed synthetic receipt lines and their right category, for the on-device self-test (no network). */
  val SELF_TEST: List<Pair<String, String>> =
    listOf(
      "KS ORG WH MK" to Categories.DAIRY,
      "KS LG EGGS 24CT" to Categories.DAIRY,
      "SHRD MOZZ CHS" to Categories.DAIRY,
      "BNLS SKNLS CHKN BRST" to Categories.MEAT,
      "ATL SALMON FLT" to Categories.MEAT,
      "GRND BEEF 88/12" to Categories.MEAT,
      "ORG BANANAS" to Categories.PRODUCE,
      "STRAWBERRIES 2LB" to Categories.PRODUCE,
      "BABY SPINACH" to Categories.PRODUCE,
      "CROISSANTS 12CT" to Categories.BAKERY,
      "KS BAGELS" to Categories.BAKERY,
      "EVOO 2L" to Categories.PANTRY,
      "BASMATI RICE 25LB" to Categories.PANTRY,
      "FRZN BLUEBERRIES" to Categories.FROZEN,
      "FROZEN PIZZA 4PK" to Categories.FROZEN,
      "TORTILLA CHIPS" to Categories.SNACKS,
      "MIXED NUTS 2.5LB" to Categories.SNACKS,
      "KS WTR 40PK" to Categories.BEVERAGES,
      "COLD BREW COFFEE 12PK" to Categories.BEVERAGES,
      "KS CAB SAUV 750ML" to Categories.ALCOHOL,
      "LAUNDRY DTRG 200LD" to Categories.HOUSEHOLD,
      "DISH PODS 115CT" to Categories.HOUSEHOLD,
      "BATH TISSUE 30RL" to Categories.PAPER,
      "PAPER TOWELS 12RL" to Categories.PAPER,
      "SHAMPOO 2PK" to Categories.HEALTH,
      "DIAPERS SZ 4" to Categories.BABY,
      "DOG FOOD 40LB" to Categories.PET,
      "USB C CABLE 3PK" to Categories.ELECTRONICS,
      "MENS JEANS 34X32" to Categories.APPAREL,
      "PATIO UMBRELLA" to Categories.HOME,
    )

  private val JOINERS = setOf("and", "with", "of", "the", "for", "in", "pack", "pk", "count", "ct", "oz", "lb", "lbs", "gal", "fl", "ml", "kg", "each", "per", "or", "to")
  private val BRAND_WORDS = setOf("kirkland", "signature", "member", "mark", "organic", "brand", "pack", "count")
  private const val MAX_CORRECTIONS = 20
  private const val MAX_FIELD = 120
  private const val MAX_NAME = 120
  private const val MAX_SUB = 40
  private const val SIMILAR = 0.6
}
