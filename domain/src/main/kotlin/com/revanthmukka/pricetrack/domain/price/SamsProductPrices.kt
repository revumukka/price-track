package com.revanthmukka.pricetrack.domain.price

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

/** What a samsclub.com product or search page said about one item. */
sealed interface SamsLookup {
  /** A human check, queue or sign-in wall: stop and pause. */
  data object Challenge : SamsLookup

  /** The page loaded but never showed this item. */
  data object NotFound : SamsLookup

  data class Found(
    val itemNumber: String,
    val name: String,
    /** The price the page shows (after any Instant Savings when the page says so). */
    val priceCents: Long?,
    /** Instant Savings amount per unit, when the item has one. */
    val savingsCents: Long?,
    /** Last day of the Instant Savings, when shown. */
    val savingsEnd: LocalDate?,
    /** Price before savings, when the page shows it. */
    val regularCents: Long?,
  ) : SamsLookup {
    val hasSavings: Boolean get() = (savingsCents ?: 0) > 0
  }
}

/**
 * Reads the Instant Savings badge of one Sam's Club item from what the page itself loaded (the
 * site's own product/search JSON captured in the page), then JSON-LD, then the rendered text. Keys
 * are discovered from candidate lists because the real shape is unknown. Pure: no network.
 */
object SamsProductPrices {
  private val ITEM_KEYS = listOf("itemNumber", "itemNo", "itemNbr", "itemId", "skuId", "sku", "productId", "usItemId")
  private val NAME_KEYS = listOf("productName", "name", "title", "displayName", "shortDescription")
  private val FINAL_KEYS = listOf("finalPrice", "priceAfterSavings", "currentPrice", "memberPrice", "salePrice", "price")
  private val REGULAR_KEYS = listOf("listPrice", "wasPrice", "originalPrice", "basePrice", "regularPrice", "startPrice", "beforeSavingsPrice")
  private val SAVINGS_KEYS = listOf("savingsAmount", "instantSavings", "instantSavingsAmount", "savings", "promoSavings", "savingsValue", "discountAmount", "discount")
  private val END_KEYS = listOf("savingsEndDate", "promoEndDate", "offerEndDate", "endDate", "validUntil", "validThrough", "expirationDate", "endTime", "endsOn", "priceValidUntil")
  private val SAVINGS_OBJECT = Regex("""saving|promo|discount|instant|offer""", RegexOption.IGNORE_CASE)
  private val MONEY_INNER = listOf("amount", "value", "currencyAmount", "price", "displayValue", "formattedAmount")
  private val PRICE_TEXT = Regex("""\$\s?(\d{1,5}(?:,\d{3})*\.\d{2})""")
  private val SAVINGS_BEFORE = Regex("""(?:instant\s*savings|savings|save)[ \t:]*\$\s?(\d{1,4}(?:\.\d{2})?)""", RegexOption.IGNORE_CASE)
  private val SAVINGS_AFTER = Regex("""\$\s?(\d{1,4}(?:\.\d{2})?)[ \t]*(?:off\b|instant[ \t]*savings)""", RegexOption.IGNORE_CASE)
  private val END_TEXT =
    Regex(
      """(?:ends?|through|thru|until|valid\s*(?:through|thru|until))\s+((?:\d{1,2}/\d{1,2}(?:/\d{2,4})?)|(?:[A-Za-z]{3,9}\.?\s+\d{1,2}(?:,?\s+\d{4})?))""",
      RegexOption.IGNORE_CASE,
    )
  private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
  private const val MAX_DEPTH = 10
  private const val STALE_END_DAYS = 30L

  fun parse(
    scan: CostcoPageScan,
    itemNumber: String,
    today: LocalDate,
  ): SamsLookup {
    if (scan.challenge) return SamsLookup.Challenge
    val wanted = normalizeItemNumber(itemNumber).trimStart('0')
    if (wanted.isEmpty()) return SamsLookup.NotFound
    for (text in scan.apiTexts) {
      val root = JsonWalk.parse(text) ?: continue
      val hit = findItem(root, wanted, 0) ?: continue
      read(hit, wanted, today)?.let { return it }
    }
    for (text in scan.jsonLd) {
      val root = JsonWalk.parse(text) as? JsonObject ?: continue
      if (normalizeItemNumber(JsonWalk.str(root["sku"])).trimStart('0') != wanted) continue
      val offers = JsonWalk.list(root["offers"]).firstOrNull() as? JsonObject
      val price = JsonWalk.cents(offers?.get("price"))
      val textSavings = fromText(scan.pageText, wanted, today)
      return SamsLookup.Found(
        wanted,
        JsonWalk.str(root["name"]).orEmpty(),
        price,
        textSavings?.savingsCents,
        textSavings?.savingsEnd ?: endDate(offers?.get("priceValidUntil"), today).takeIf { textSavings?.hasSavings == true },
        textSavings?.regularCents,
      )
    }
    return fromText(scan.pageText, wanted, today) ?: SamsLookup.NotFound
  }

  /** The smallest object whose item key equals [wanted]. */
  private fun findItem(
    e: JsonElement,
    wanted: String,
    depth: Int,
  ): JsonObject? {
    if (depth > MAX_DEPTH) return null
    return when (e) {
      is JsonObject -> {
        if (ITEM_KEYS.any { normalizeItemNumber(JsonWalk.str(e[it])).trimStart('0') == wanted }) return e
        e.values.firstNotNullOfOrNull { findItem(it, wanted, depth + 1) }
      }
      is JsonArray -> e.firstNotNullOfOrNull { findItem(it, wanted, depth + 1) }
      else -> null
    }
  }

  private fun read(
    o: JsonObject,
    wanted: String,
    today: LocalDate,
  ): SamsLookup.Found? {
    var savings: Long? = null
    var end: LocalDate? = null
    var finalCents: Long? = null
    var regular: Long? = null

    fun visit(
      obj: JsonObject,
      inSavings: Boolean,
      depth: Int,
    ) {
      if (depth > 4) return
      if (savings == null) savings = SAVINGS_KEYS.firstNotNullOfOrNull { k -> obj[k]?.let(::money) }
      if (inSavings && savings == null) savings = MONEY_INNER.firstNotNullOfOrNull { k -> obj[k]?.let(::money) }
      if (end == null && (inSavings || savings != null)) end = END_KEYS.firstNotNullOfOrNull { endDate(obj[it], today) }
      if (finalCents == null && !inSavings) finalCents = FINAL_KEYS.firstNotNullOfOrNull { k -> obj[k]?.let(::money) }
      if (regular == null && !inSavings) regular = REGULAR_KEYS.firstNotNullOfOrNull { k -> obj[k]?.let(::money) }
      for ((k, v) in obj) {
        val child = SAVINGS_OBJECT.containsMatchIn(k)
        when (v) {
          is JsonObject -> visit(v, inSavings || child, depth + 1)
          is JsonArray -> v.filterIsInstance<JsonObject>().take(3).forEach { visit(it, inSavings || child, depth + 1) }
          else -> Unit
        }
      }
    }
    visit(o, false, 0)
    if (savings == null && finalCents == null) return null
    return SamsLookup.Found(wanted, NAME_KEYS.firstNotNullOfOrNull { JsonWalk.str(o[it])?.takeIf(String::isNotBlank) }.orEmpty(), finalCents, savings, end, regular)
  }

  /** Rendered text, only when the page labels this item number. */
  private fun fromText(
    text: String,
    wanted: String,
    today: LocalDate,
  ): SamsLookup.Found? {
    if (!Regex("""item\s*#?\s*:?\s*0*$wanted\b""", RegexOption.IGNORE_CASE).containsMatchIn(text)) return null
    val savingsMatch = SAVINGS_BEFORE.find(text) ?: SAVINGS_AFTER.find(text)
    val savings = savingsMatch?.let { m -> Money.parseCents(m.groupValues[1]) }?.takeIf { it > 0 }
    val price = PRICE_TEXT.findAll(text).map { it.groupValues[1] }.firstOrNull { savingsMatch == null || !savingsMatch.value.contains(it) }?.let(Money::parseCents)
    val end = if (savings != null && savingsMatch != null) END_TEXT.find(text, savingsMatch.range.first)?.let { wordOrUsDate(it.groupValues[1], today) } else null
    return SamsLookup.Found(wanted, "", price, savings, end, null)
  }

  private fun money(e: JsonElement): Long? =
    when (e) {
      is JsonObject -> MONEY_INNER.firstNotNullOfOrNull { k -> e[k]?.let { JsonWalk.cents(it) } }
      is JsonNull -> null
      else -> JsonWalk.cents(e)
    }

  private fun endDate(
    e: JsonElement?,
    today: LocalDate,
  ): LocalDate? {
    val p = e as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    if (!p.isString) {
      val n = p.content.toLongOrNull() ?: return null
      val millis = if (n > 100_000_000_000L) n else n * 1000
      return java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
    }
    return ReceiptJsonParser.coerceDate(p.content) ?: wordOrUsDate(p.content, today)
  }

  /** "12/28", "12/28/26", "Dec 28" or "December 28, 2026"; a date without a year is this year (or next). */
  private fun wordOrUsDate(
    raw: String,
    today: LocalDate,
  ): LocalDate? {
    val s = raw.trim()
    ReceiptJsonParser.coerceDate(s)?.let { return it }
    val us = Regex("""^(\d{1,2})/(\d{1,2})$""").find(s)
    val word = Regex("""^([A-Za-z]{3,9})\.?\s+(\d{1,2})(?:,?\s+(\d{4}))?$""").find(s)
    val (month, day, year) =
      when {
        us != null -> Triple(us.groupValues[1].toInt(), us.groupValues[2].toInt(), null)
        word != null -> Triple(MONTHS.indexOf(word.groupValues[1].lowercase().take(3)) + 1, word.groupValues[2].toInt(), word.groupValues[3].toIntOrNull())
        else -> return null
      }
    val date = runCatching { LocalDate.of(year ?: today.year, month, day) }.getOrNull() ?: return null
    return if (year == null && date.isBefore(today.minusDays(STALE_END_DAYS))) date.plusYears(1) else date
  }
}
