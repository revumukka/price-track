package com.revanthmukka.pricetrack.domain.price

import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.math.BigDecimal
import java.math.RoundingMode

/** What a costco.com page showed for one item, as read inside the app's WebView. */
data class CostcoPageScan(
  val url: String,
  val title: String = "",
  /** JSON bodies of the site's own search/product API responses (captured in the page). */
  val apiTexts: List<String> = emptyList(),
  /** The rendered page text. */
  val pageText: String = "",
  /** application/ld+json blocks on the page. */
  val jsonLd: List<String> = emptyList(),
  /** The page script saw a challenge, queue, or sign-in wall. */
  val challenge: Boolean = false,
  /** The page's category breadcrumb (JSON-LD BreadcrumbList or the rendered one). */
  val breadcrumb: List<String> = emptyList(),
  /** The page heading (h1), read only on a page labeled with the item number. */
  val heading: String = "",
)

sealed interface CostcoLookup {
  data class Found(
    val itemNumber: String,
    /** The online price before any discount. */
    val onlineCents: Long,
    /** The price after a discount costco.com already shows, or null when none is shown. */
    val siteFinalCents: Long?,
    val name: String = "",
    val url: String = "",
    /** The price is the one for a warehouse (from the site's own product data), not costco.com's. */
    val warehouse: Boolean = false,
  ) : CostcoLookup {
    /** Final price: costco.com's own discounted price, else the online price minus the book discount. */
    fun finalCents(bookDiscountCents: Long?): Long =
      siteFinalCents ?: (onlineCents - (bookDiscountCents ?: 0)).coerceAtLeast(0)
  }

  data object NotFound : CostcoLookup

  /** A captcha, queue or sign-in wall: stop and let the user continue on the page. */
  data object Challenge : CostcoLookup
}

/**
 * Reads an item's price from what costco.com itself loaded: first its own API JSON, then
 * schema.org JSON-LD, then the rendered text. A result only counts when the item number on the
 * page matches one asked for (warehouse and online numbers can differ). Never guesses.
 */
object CostcoComPrices {
  private val json =
    Json {
      ignoreUnknownKeys = true
      isLenient = true
    }
  private val ITEM_KEY = Regex("""(?i)^(?:item_?(?:number|no|num|id)|itemnumber|partnumber|part_number|sku|product_?id|catentry_?id|id)$""")
  private val FINAL_KEY = Regex("""(?i)(?:sale|final|your|current|offer|after|discounted|promo|instant)[_ ]?(?:price|amount|value)?|price_?(?:sale|final|after)""")
  private val REGULAR_KEY = Regex("""(?i)(?:list|regular|was|original|base|strike|msrp)[_ ]?price|price_?(?:list|regular|was|original)""")
  private val PLAIN_PRICE_KEY = Regex("""(?i)^(?:price|item_?price|online_?price|item_location_pricing_salePrice|value)$""")
  private val CHALLENGE =
    Regex(
      """(?i)captcha|are you a robot|access denied|pardon our interruption|queue-it|you are now in line|unusual traffic|verify you are human|request unsuccessful|incapsula""",
    )
  private val SIGN_IN_WALL = Regex("""(?i)/LogonForm|signin\.costco\.com""")
  private val DOLLAR = Regex("""\$\s?(\d{1,3}(?:,\d{3})+|\d{1,6})\.(\d{2})""")
  private val AFTER_OFF = Regex("""(?i)\$\s?(\d{1,3}(?:,\d{3})+|\d{1,6})\.(\d{2})\s*(?:\*\s*)?after\s*\$\s?(\d{1,4}(?:\.\d{2})?)\s*off""")
  private val OFF = Regex("""(?i)\$\s?(\d{1,4}(?:\.\d{2})?)\s*off""")
  private const val WINDOW = 400
  private val WAREHOUSE_NUMBER_KEY = Regex("""(?i)^(?:warehouse_?(?:number|nbr|no|num|id)|whs_?(?:number|nbr|no|num|id)?|wh_?(?:number|nbr|id))$""")
  private val WAREHOUSE_KEY = Regex("""(?i)warehouse""")

  /** costco.com's own online fulfilment locations ("847_0-wm", "9847-wcs") and other online markers. */
  private val ONLINE_LOCATION = Regex("""(?i)^(?:9?847\b|9?847_|online|ecom|web|dotcom)""")
  private val CHANNEL_KEY = Regex("""(?i)^(?:channel|sales_?channel|fulfil+ment_?(?:type|channel)|price_?channel)$""")
  private val WAREHOUSE_CHANNEL = Regex("""(?i)^(?:warehouse|in_?warehouse|in_?store|store|bm|brick.*)$""")
  private val ONLINE_CHANNEL = Regex("""(?i)online|ecom|web|delivery|ship|dotcom""")

  /** True when a page (URL, title or text) is a challenge, queue or sign-in wall. */
  fun isChallenge(
    url: String,
    title: String,
    text: String,
  ): Boolean = SIGN_IN_WALL.containsMatchIn(url) || CHALLENGE.containsMatchIn(title) || CHALLENGE.containsMatchIn(text.take(4000))

  fun parse(
    scan: CostcoPageScan,
    itemNumbers: Collection<String>,
  ): CostcoLookup {
    if (scan.challenge || isChallenge(scan.url, scan.title, scan.pageText)) return CostcoLookup.Challenge
    val wanted = itemNumbers.map(::normalizeItemNumber).filter { it.length >= 4 }.toSet()
    if (wanted.isEmpty()) return CostcoLookup.NotFound
    // A warehouse price in what the site loaded wins over the costco.com price.
    for (text in scan.apiTexts) warehousePrice(text, wanted, scan.url)?.let { return it }
    for (text in scan.apiTexts) fromJson(text, wanted, scan.url)?.let { return it }
    for (text in scan.jsonLd) fromJsonLd(text, wanted, scan.url)?.let { return it }
    fromText(scan.pageText, wanted, scan.url)?.let { return it }
    return CostcoLookup.NotFound
  }

  /** Any JSON tree: an object whose item-number field matches, with price fields on it or one level down. */
  fun fromJson(
    text: String,
    wanted: Set<String>,
    url: String = "",
  ): CostcoLookup.Found? {
    val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return null
    return walk(root, wanted, url, depth = 0)
  }

  private fun walk(
    e: JsonElement,
    wanted: Set<String>,
    url: String,
    depth: Int,
  ): CostcoLookup.Found? {
    if (depth > 12) return null
    when (e) {
      is JsonObject -> {
        val number =
          e.entries.firstNotNullOfOrNull { (k, v) ->
            if (!ITEM_KEY.matches(k)) return@firstNotNullOfOrNull null
            val raw = (v as? JsonPrimitive)?.contentOrNull ?: (v as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
            raw?.let { normalizeItemNumber(it) }?.takeIf { it in wanted }
          }
        if (number != null) {
          prices(e)?.let { (online, final) ->
            val name =
              e.entries.firstOrNull { (k, _) -> k.contains("name", ignoreCase = true) || k.contains("title", ignoreCase = true) }
                ?.value?.let { (it as? JsonPrimitive)?.contentOrNull ?: (it as? JsonArray)?.firstOrNull()?.let { x -> (x as? JsonPrimitive)?.contentOrNull } }
                .orEmpty()
            return CostcoLookup.Found(number, online, final, name.take(120), url)
          }
        }
        for (v in e.values) walk(v, wanted, url, depth + 1)?.let { return it }
      }
      is JsonArray -> for (v in e) walk(v, wanted, url, depth + 1)?.let { return it }
      else -> Unit
    }
    return null
  }

  /**
   * A warehouse-specific price in the site's own product data (its `products` response): an entry
   * for the item tied to a warehouse number that is not costco.com's online location, an entry whose
   * channel is the warehouse, or a "warehouse" price object or field on the item. Never guesses:
   * entries for other items or for costco.com online are ignored.
   */
  fun warehousePrice(
    text: String,
    wanted: Set<String>,
    url: String = "",
  ): CostcoLookup.Found? {
    if (!WAREHOUSE_KEY.containsMatchIn(text) && !text.contains("whs", ignoreCase = true)) return null
    val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return null
    return walkWarehouse(root, wanted, url, context = null, depth = 0)
  }

  private fun itemNumberOf(
    o: JsonObject,
    wanted: Set<String>,
  ): String? =
    o.entries.firstNotNullOfOrNull { (k, v) ->
      if (!ITEM_KEY.matches(k) || WAREHOUSE_NUMBER_KEY.matches(k)) return@firstNotNullOfOrNull null
      val raw = (v as? JsonPrimitive)?.contentOrNull ?: (v as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull }
      raw?.let { normalizeItemNumber(it) }?.takeIf { it in wanted }
    }

  private fun JsonObject.text(key: Regex): String? =
    entries.firstNotNullOfOrNull { (k, v) -> if (key.matches(k)) (v as? JsonPrimitive)?.contentOrNull?.trim() else null }

  private fun walkWarehouse(
    e: JsonElement,
    wanted: Set<String>,
    url: String,
    context: String?,
    depth: Int,
  ): CostcoLookup.Found? {
    if (depth > 12) return null
    when (e) {
      is JsonObject -> {
        val number = itemNumberOf(e, wanted) ?: context
        if (number != null) {
          warehouseEntry(e)?.let { (online, final) -> return CostcoLookup.Found(number, online, final, url = url, warehouse = true) }
        }
        for (v in e.values) walkWarehouse(v, wanted, url, number, depth + 1)?.let { return it }
      }
      is JsonArray -> for (v in e) walkWarehouse(v, wanted, url, context, depth + 1)?.let { return it }
      else -> Unit
    }
    return null
  }

  /** (price, final or null) when [o] is a warehouse price entry or carries a warehouse price. */
  private fun warehouseEntry(o: JsonObject): Pair<Long, Long?>? {
    val location = o.text(WAREHOUSE_NUMBER_KEY)
    val channel = o.text(CHANNEL_KEY)
    if (channel != null && ONLINE_CHANNEL.containsMatchIn(channel)) return null
    if (location != null && (location.isEmpty() || ONLINE_LOCATION.containsMatchIn(location))) return null
    if (location != null || (channel != null && WAREHOUSE_CHANNEL.matches(channel))) {
      ownPrices(o)?.let { return it }
    }
    // "warehousePrice": 12.49, or "warehouse": { "price": 12.49 } on the item.
    for ((k, v) in o) {
      if (!WAREHOUSE_KEY.containsMatchIn(k) || WAREHOUSE_NUMBER_KEY.matches(k)) continue
      when (v) {
        is JsonPrimitive -> if (k.contains("price", ignoreCase = true)) cents(v)?.let { return it to null }
        is JsonObject -> {
          val loc = v.text(WAREHOUSE_NUMBER_KEY)
          if (loc != null && (loc.isEmpty() || ONLINE_LOCATION.containsMatchIn(loc))) continue
          ownPrices(v)?.let { return it }
        }
        else -> Unit
      }
    }
    return null
  }

  /** Like [prices], but only from the object's own fields (a warehouse entry, not its parent product). */
  private fun ownPrices(o: JsonObject): Pair<Long, Long?>? {
    val flat = JsonObject(o.filterValues { it !is JsonObject && it !is JsonArray || (it is JsonArray && it.firstOrNull() is JsonPrimitive) })
    val priceObjects = o.filter { (k, v) -> v is JsonObject && k.contains("price", ignoreCase = true) }
    return prices(JsonObject(flat + priceObjects))
  }

  /** (online, site final or null) from price-like fields of an object (and its direct children). */
  private fun prices(o: JsonObject): Pair<Long, Long?>? {
    val fields = mutableListOf<Pair<String, Long>>()

    fun collect(obj: JsonObject) {
      for ((k, v) in obj) {
        val cents = (v as? JsonPrimitive)?.let(::cents) ?: (v as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.let(::cents) }
        if (cents != null && (k.contains("price", ignoreCase = true) || PLAIN_PRICE_KEY.matches(k))) fields += k to cents
      }
    }
    collect(o)
    o.values.filterIsInstance<JsonObject>().forEach(::collect)
    if (fields.isEmpty()) return null
    val regular = fields.firstOrNull { REGULAR_KEY.containsMatchIn(it.first) }?.second
    val final = fields.firstOrNull { FINAL_KEY.containsMatchIn(it.first) && !REGULAR_KEY.containsMatchIn(it.first) }?.second
    val plain = fields.firstOrNull { PLAIN_PRICE_KEY.matches(it.first) }?.second
    val online = regular ?: plain ?: final ?: fields.first().second
    val siteFinal = final?.takeIf { it < online } ?: plain?.takeIf { regular != null && it < regular }
    return online to siteFinal
  }

  private fun cents(p: JsonPrimitive): Long? {
    if (p is JsonNull) return null
    val raw = p.contentOrNull?.trim()?.removePrefix("$")?.replace(",", "") ?: return null
    val value = raw.toBigDecimalOrNull() ?: return null
    if (value.signum() <= 0 || value > BigDecimal(100_000)) return null
    return value.setScale(2, RoundingMode.HALF_UP).movePointRight(2).toLong()
  }

  /** schema.org Product with a matching sku/mpn/productID and an Offer price. */
  fun fromJsonLd(
    text: String,
    wanted: Set<String>,
    url: String = "",
  ): CostcoLookup.Found? {
    val root = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return null
    val products = mutableListOf<JsonObject>()

    fun find(e: JsonElement) {
      when (e) {
        is JsonObject -> {
          val type = e["@type"]
          val isProduct = (type as? JsonPrimitive)?.contentOrNull == "Product" || (type as? JsonArray)?.any { (it as? JsonPrimitive)?.contentOrNull == "Product" } == true
          if (isProduct) products += e
          e.values.forEach(::find)
        }
        is JsonArray -> e.forEach(::find)
        else -> Unit
      }
    }
    find(root)
    for (p in products) {
      val ids = listOf("sku", "mpn", "productID", "gtin").mapNotNull { (p[it] as? JsonPrimitive)?.contentOrNull?.let(::normalizeItemNumber) }
      val number = ids.firstOrNull { it in wanted } ?: continue
      val offers = p["offers"]
      val offer = (offers as? JsonObject) ?: (offers as? JsonArray)?.firstOrNull() as? JsonObject ?: continue
      val price = (offer["price"] as? JsonPrimitive)?.let(::cents) ?: (offer["lowPrice"] as? JsonPrimitive)?.let(::cents) ?: continue
      val name = (p["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
      return CostcoLookup.Found(number, price, null, name.take(120), url)
    }
    return null
  }

  /** Rendered text: a price near "Item <number>" (product pages show the item number next to the price). */
  fun fromText(
    text: String,
    wanted: Set<String>,
    url: String = "",
  ): CostcoLookup.Found? {
    if (text.isBlank()) return null
    for (number in wanted) {
      // Only "Item 1896208" counts: a bare number could be the search box or another product.
      val at = Regex("""(?i)\bitem\s*#?\s*$number\b""").find(text) ?: continue
      val window = text.substring((at.range.first - WINDOW).coerceAtLeast(0), (at.range.last + WINDOW).coerceAtMost(text.length))
      AFTER_OFF.find(window)?.let { m ->
        val final = dollars(m.groupValues[1], m.groupValues[2])
        val off = m.groupValues[3].toBigDecimalOrNull()?.movePointRight(2)?.toLong() ?: 0
        return CostcoLookup.Found(number, final + off, final, url = url)
      }
      val prices = DOLLAR.findAll(window).map { dollars(it.groupValues[1], it.groupValues[2]) }.filter { it > 0 }.toList()
      if (prices.isEmpty()) continue
      val off = OFF.find(window)?.groupValues?.get(1)?.toBigDecimalOrNull()?.movePointRight(2)?.toLong()
      if (off != null && prices.size >= 2) {
        // "$24.99 ... $5 OFF ... $19.99": the site shows both the price and the discounted one.
        val candidates = prices.filter { it != off }
        val high = candidates.maxOrNull() ?: continue
        val low = candidates.minOrNull() ?: continue
        if (high - low == off) return CostcoLookup.Found(number, high, low, url = url)
      }
      return CostcoLookup.Found(number, prices.first(), null, url = url)
    }
    return null
  }

  private fun dollars(
    whole: String,
    frac: String,
  ): Long = (whole.replace(",", "").toLongOrNull() ?: 0) * 100 + (frac.toLongOrNull() ?: 0)
}
