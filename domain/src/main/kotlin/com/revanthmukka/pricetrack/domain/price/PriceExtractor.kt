package com.revanthmukka.pricetrack.domain.price

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.math.BigDecimal
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** A price read from a product page. */
data class ExtractedPrice(
  val cents: Long,
  val currency: String = "USD",
  val name: String? = null,
  /** Where it came from: json-ld, meta, itemprop, next-data or embedded. */
  val source: String,
)

/**
 * Reads the current price from product page HTML. Tries schema.org JSON-LD first, then price meta
 * tags, then microdata (itemprop="price"), then the Next.js __NEXT_DATA__ blob, then price fields
 * embedded in other scripts. Never throws; null when no price is found.
 */
object PriceExtractor {
  private const val MAX_HTML = 6_000_000

  fun extract(html: String): ExtractedPrice? =
    try {
      val page = if (html.length > MAX_HTML) html.take(MAX_HTML) else html
      val doc = Jsoup.parse(page)
      fromJsonLd(doc) ?: fromMeta(doc) ?: fromItemprop(doc) ?: fromNextData(doc) ?: fromEmbedded(page, doc)
    } catch (e: Exception) {
      null
    } catch (e: StackOverflowError) {
      null
    }

  // ---- JSON-LD ----

  private data class OfferPrice(
    val cents: Long,
    val currency: String?,
    val inStock: Boolean?,
  )

  private fun fromJsonLd(doc: Document): ExtractedPrice? {
    val products = ArrayList<JsonObject>()
    val looseOffers = ArrayList<JsonObject>()
    for (script in doc.select("script[type]")) {
      if (!script.attr("type").contains("ld+json", ignoreCase = true)) continue
      val body =
        script
          .data()
          .trim()
          .removePrefix("<!--")
          .removeSuffix("-->")
          .removePrefix("//<![CDATA[")
          .removeSuffix("//]]>")
          .trim()
      val root = JsonWalk.parse(body) ?: continue
      collect(root, products, looseOffers, 0)
    }
    for (p in products) {
      val best = bestOffer(offersOf(p)) ?: continue
      val name = JsonWalk.str(p["name"])?.trim()?.takeIf { it.isNotEmpty() }
      return ExtractedPrice(best.cents, best.currency ?: "USD", name, "json-ld")
    }
    val best = bestOffer(looseOffers.flatMap(::offerPrices)) ?: return null
    return ExtractedPrice(best.cents, best.currency ?: "USD", null, "json-ld")
  }

  private fun types(o: JsonObject): List<String> = JsonWalk.list(o["@type"]).mapNotNull { JsonWalk.str(it)?.substringAfterLast('/') }

  /** Finds Product-like objects (and stray Offers) anywhere in a JSON-LD tree: @graph, arrays, mainEntity, hasVariant. */
  private fun collect(
    e: JsonElement,
    products: MutableList<JsonObject>,
    offers: MutableList<JsonObject>,
    depth: Int,
  ) {
    if (depth > 12) return
    when (e) {
      is JsonArray -> e.forEach { collect(it, products, offers, depth + 1) }
      is JsonObject -> {
        val t = types(e)
        when {
          t.any { it.equals("Product", true) || it.equals("IndividualProduct", true) || it.equals("ProductModel", true) } -> products += e
          t.any { it.equals("Offer", true) || it.equals("AggregateOffer", true) } && depth <= 2 -> offers += e
        }
        for ((key, value) in e) {
          if (key == "offers" || key == "@context") continue
          if (value is JsonObject || value is JsonArray) collect(value, products, offers, depth + 1)
        }
      }
      else -> Unit
    }
  }

  private fun offersOf(product: JsonObject): List<OfferPrice> {
    val direct = JsonWalk.list(product["offers"]).mapNotNull(JsonWalk::obj).flatMap(::offerPrices)
    if (direct.isNotEmpty()) return direct
    // A product with only a price on itself (seen on small shops).
    val own = JsonWalk.cents(product["price"]) ?: return emptyList()
    return listOf(OfferPrice(own, JsonWalk.str(product["priceCurrency"]), null))
  }

  private fun offerPrices(o: JsonObject): List<OfferPrice> {
    val isAggregate = types(o).any { it.equals("AggregateOffer", true) }
    val specs = JsonWalk.list(o["priceSpecification"]).mapNotNull(JsonWalk::obj)
    val cents =
      if (isAggregate) {
        JsonWalk.cents(o["lowPrice"]) ?: JsonWalk.cents(o["price"])
      } else {
        JsonWalk.cents(o["price"]) ?: specs.firstNotNullOfOrNull { JsonWalk.cents(it["price"]) }
      }
    val currency =
      JsonWalk.str(o["priceCurrency"])?.takeIf { it.isNotBlank() }
        ?: specs.firstNotNullOfOrNull { s -> JsonWalk.str(s["priceCurrency"])?.takeIf { it.isNotBlank() } }
    val availability = JsonWalk.str(o["availability"])
    val inStock =
      availability?.let { it.contains("InStock", true) || it.contains("LimitedAvailability", true) || it.contains("OnlineOnly", true) }
    if (cents != null) return listOf(OfferPrice(cents, currency, inStock))
    // AggregateOffer without lowPrice/price, but with nested offers.
    return if (isAggregate) JsonWalk.list(o["offers"]).mapNotNull(JsonWalk::obj).flatMap(::offerPrices) else emptyList()
  }

  private fun bestOffer(offers: List<OfferPrice>): OfferPrice? = offers.firstOrNull { it.inStock == true } ?: offers.firstOrNull()

  // ---- meta tags and microdata ----

  private fun metaContent(
    doc: Document,
    vararg keys: String,
  ): String? {
    for (k in keys) {
      val el = doc.selectFirst("meta[property=$k], meta[name=$k], meta[itemprop=$k]") ?: continue
      val v = el.attr("content").trim()
      if (v.isNotEmpty()) return v
    }
    return null
  }

  private fun pageName(doc: Document): String? = metaContent(doc, "og:title", "twitter:title")

  private fun fromMeta(doc: Document): ExtractedPrice? {
    val amount = metaContent(doc, "product:price:amount", "og:price:amount", "product:sale_price:amount") ?: return null
    val cents = JsonWalk.cents(JsonPrimitive(amount)) ?: return null
    val currency = metaContent(doc, "product:price:currency", "og:price:currency", "product:sale_price:currency") ?: "USD"
    return ExtractedPrice(cents, currency, pageName(doc), "meta")
  }

  private fun fromItemprop(doc: Document): ExtractedPrice? {
    for (el in doc.select("[itemprop=price]")) {
      val raw = el.attr("content").ifBlank { el.attr("value") }.ifBlank { el.text() }
      val cents = JsonWalk.cents(JsonPrimitive(raw)) ?: continue
      val scope = el.parents().firstOrNull { it.hasAttr("itemscope") && it.attr("itemtype").contains("Product", true) }
      val currencyEl: Element? = el.parent()?.selectFirst("[itemprop=priceCurrency]") ?: doc.selectFirst("[itemprop=priceCurrency]")
      val currency = currencyEl?.let(::contentOrText)?.takeIf { it.length == 3 } ?: "USD"
      val nameEl: Element? = scope?.selectFirst("[itemprop=name]")
      val name = nameEl?.let(::contentOrText)?.takeIf { it.isNotEmpty() } ?: pageName(doc)
      return ExtractedPrice(cents, currency, name, "itemprop")
    }
    return null
  }

  private fun contentOrText(el: Element): String {
    val content: String = el.attr("content")
    val text: String = el.text()
    return content.ifBlank { text }.trim()
  }

  // ---- __NEXT_DATA__ and other embedded JSON ----

  private fun fromNextData(doc: Document): ExtractedPrice? {
    val script = doc.selectFirst("script#__NEXT_DATA__") ?: return null
    val root = JsonWalk.parse(script.data()) ?: return null
    val found = findPriceInfo(root) ?: findCurrentPrice(root) ?: findFinalPrice(root) ?: return null
    return found.copy(name = found.name ?: pageName(doc))
  }

  /** `priceInfo.currentPrice.price`, the Walmart shape. */
  private fun findPriceInfo(e: JsonElement): ExtractedPrice? =
    walkObjects(e, 0) { o ->
      val current = JsonWalk.obj(JsonWalk.obj(o["priceInfo"])?.get("currentPrice")) ?: return@walkObjects null
      val cents = JsonWalk.cents(current["price"]) ?: return@walkObjects null
      val currency = JsonWalk.str(current["currencyUnit"]) ?: JsonWalk.str(current["currency"]) ?: "USD"
      ExtractedPrice(cents, currency, JsonWalk.str(o["name"]), "next-data")
    }

  /** `"currentPrice": {"price": ...}` or `"currentPrice": 19.99` anywhere. */
  private fun findCurrentPrice(e: JsonElement): ExtractedPrice? =
    walkObjects(e, 0) { o ->
      val cp = o["currentPrice"] ?: return@walkObjects null
      val cpObj = JsonWalk.obj(cp)
      val cents = (cpObj?.let { JsonWalk.cents(it["price"]) ?: JsonWalk.cents(it["value"]) }) ?: JsonWalk.cents(cp) ?: return@walkObjects null
      val currency = cpObj?.let { JsonWalk.str(it["currencyUnit"]) ?: JsonWalk.str(it["currency"]) } ?: "USD"
      ExtractedPrice(cents, currency, JsonWalk.str(o["name"]), "next-data")
    }

  /** A numeric `finalPrice` anywhere (or `finalPrice.value` / `finalPrice.price`). */
  private fun findFinalPrice(e: JsonElement): ExtractedPrice? =
    walkObjects(e, 0) { o ->
      val fp = o["finalPrice"] ?: return@walkObjects null
      val cents = JsonWalk.cents(fp) ?: JsonWalk.obj(fp)?.let { JsonWalk.cents(it["value"]) ?: JsonWalk.cents(it["price"]) } ?: return@walkObjects null
      ExtractedPrice(cents, "USD", JsonWalk.str(o["name"]), "next-data")
    }

  private fun walkObjects(
    e: JsonElement,
    depth: Int,
    visit: (JsonObject) -> ExtractedPrice?,
  ): ExtractedPrice? {
    if (depth > 40) return null
    return when (e) {
      is JsonObject -> visit(e) ?: e.values.firstNotNullOfOrNull { walkObjects(it, depth + 1, visit) }
      is JsonArray -> e.firstNotNullOfOrNull { walkObjects(it, depth + 1, visit) }
      else -> null
    }
  }

  private val EMBEDDED_CURRENT = Regex(""""currentPrice"\s*:\s*\{[^{}]{0,400}?"price"\s*:\s*"?(\d[\d,]*(?:\.\d+)?)""")
  private val EMBEDDED_FINAL = Regex(""""finalPrice"\s*:\s*"?(\d[\d,]*(?:\.\d+)?)""")

  private fun fromEmbedded(
    html: String,
    doc: Document,
  ): ExtractedPrice? {
    for (re in listOf(EMBEDDED_CURRENT, EMBEDDED_FINAL)) {
      val m = re.find(html) ?: continue
      val cents = JsonWalk.cents(JsonPrimitive(m.groupValues[1])) ?: continue
      return ExtractedPrice(cents, "USD", pageName(doc), "embedded")
    }
    return null
  }
}

/** A product from Best Buy's Products API. */
data class BestBuyProduct(
  val sku: String,
  val name: String,
  val salePriceCents: Long?,
  val regularPriceCents: Long?,
  val url: String = "",
  val upc: String = "",
  val onSale: Boolean = false,
)

/** Builds Best Buy Products API requests and parses responses. */
object BestBuyApi {
  private const val SHOW = "sku,name,salePrice,regularPrice,onSale,url,upc"
  private val DIGITS = Regex("""^\d{1,14}$""")

  /** Request URL for one SKU, or "" when [sku] is not all digits. */
  fun skuUrl(
    sku: String,
    apiKey: String,
  ): String {
    val s = sku.trim()
    if (!DIGITS.matches(s)) return ""
    return "https://api.bestbuy.com/v1/products/$s.json?show=$SHOW&apiKey=${encode(apiKey)}"
  }

  /** Request URL for a UPC search, or "" when [upc] is not all digits. */
  fun upcUrl(
    upc: String,
    apiKey: String,
  ): String {
    val u = upc.trim()
    if (!DIGITS.matches(u)) return ""
    return "https://api.bestbuy.com/v1/products(upc=$u)?format=json&show=$SHOW&apiKey=${encode(apiKey)}"
  }

  private fun encode(key: String): String = URLEncoder.encode(key.trim(), StandardCharsets.UTF_8).replace("+", "%20")

  /** Products from a single-product response or a `{"products": [...]}` search response; empty on bad JSON. */
  fun parse(json: String): List<BestBuyProduct> =
    try {
      val items =
        when (val root = JsonWalk.parse(json)) {
          is JsonObject -> (root["products"] as? JsonArray)?.toList() ?: listOf(root)
          is JsonArray -> root.toList()
          else -> emptyList()
        }
      items.mapNotNull { (it as? JsonObject)?.let(::product) }
    } catch (e: Exception) {
      emptyList()
    }

  private fun product(o: JsonObject): BestBuyProduct? {
    val rawSku = JsonWalk.str(o["sku"])?.trim() ?: return null
    val sku = rawSku.toBigDecimalOrNull()?.takeIf { it.signum() > 0 }?.let(::wholeNumber) ?: return null
    return BestBuyProduct(
      sku = sku,
      name = JsonWalk.str(o["name"])?.trim().orEmpty(),
      salePriceCents = JsonWalk.decimalCents(o["salePrice"]),
      regularPriceCents = JsonWalk.decimalCents(o["regularPrice"]),
      url = JsonWalk.str(o["url"])?.trim().orEmpty(),
      upc = JsonWalk.str(o["upc"])?.trim().orEmpty(),
      onSale = (o["onSale"] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.content.equals("true", true) } ?: false,
    )
  }

  private fun wholeNumber(v: BigDecimal): String? =
    try {
      v.toBigIntegerExact().toString()
    } catch (e: ArithmeticException) {
      null
    }
}
