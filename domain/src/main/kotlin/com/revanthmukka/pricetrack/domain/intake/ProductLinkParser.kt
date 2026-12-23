package com.revanthmukka.pricetrack.domain.intake

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * URL recognition behind [ProductLinks]. Hand-rolled splitting instead of java.net.URI so odd
 * characters in tracking parameters never throw.
 */
internal object ProductLinkParser {
  private data class SplitUrl(
    val host: String,
    val path: String,
    val query: Map<String, String>,
  )

  private val URL_SHAPE = Regex("""^(?:(https?)://)?([^/?#\s:@]+)(?::\d+)?([^?#\s]*)(?:\?([^#\s]*))?(?:#\S*)?$""", RegexOption.IGNORE_CASE)

  /** Finds http(s) URLs in text, HTML attributes included. Stops at whitespace, quotes and angle brackets. */
  val URL_IN_TEXT = Regex("""https?://[^\s"'<>\\^`{}|\[\]]+""", RegexOption.IGNORE_CASE)

  private val TARGET_PATH = Regex("""^/p/(?:[^/]+/)?-/A-(\d{8,9})(?:/|$)""", RegexOption.IGNORE_CASE)
  private val BESTBUY_SKU_PATH = Regex("""/(\d{6,8})\.p(?:/|$)""", RegexOption.IGNORE_CASE)
  private val BESTBUY_SKU_SEGMENT = Regex("""/sku/(\d{6,8})(?:/|$)""", RegexOption.IGNORE_CASE)
  private val BESTBUY_PRODUCT_CODE = Regex("""^/product/[^/]+/([A-Za-z0-9]{6,14})(?:/|$)""")
  private val HOME_DEPOT_PATH = Regex("""^/p/(?:[^/]+/)*(\d{9})/?$""")
  private val WALMART_PATH = Regex("""^/ip/(?:[^/]+/)?(\d{5,14})/?$""")
  private val AMAZON_PATH = Regex("""/(?:dp|gp/product|gp/aw/d|exec/obidos/asin|o/asin)/([A-Za-z0-9]{10})(?:[/?]|$)""")
  private val SAMS_PATH = Regex("""^/(?:ip|p)/(?:[^/]+/)?(\d{5,14}|prod\d{3,14})/?$""", RegexOption.IGNORE_CASE)
  private val COSTCO_PATH = Regex("""/[^/]*\.product\.(\d{3,14})\.html$""", RegexOption.IGNORE_CASE)
  private val TCIN = Regex("""^\d{8,9}$""")
  private val BESTBUY_SKU = Regex("""^\d{6,8}$""")

  fun parse(raw: String): ProductRef? {
    val url = cleanCandidate(raw)
    if (url.isEmpty() || url.length > 4000) return null
    val split = split(url) ?: return null
    unwrapRedirect(split)?.let { inner -> if (inner != url) return parse(inner) }
    val host = split.host
    return when {
      hostIs(host, "a.co") || hostIs(host, "amzn.to") || hostIs(host, "amzn.com") ->
        amazon(split) ?: if (split.path.trim('/').isEmpty()) null else ProductRef(StoreIds.AMAZON, "", IdTypes.OTHER, "https://$host${split.path}")
      hostIs(host, "target.com") -> target(split)
      hostIs(host, "bestbuy.com") -> bestBuy(split)
      hostIs(host, "homedepot.com") -> homeDepot(split)
      hostIs(host, "walmart.com") -> walmart(split)
      hostIs(host, "amazon.com") -> amazon(split)
      hostIs(host, "samsclub.com") -> samsClub(split)
      hostIs(host, "costco.com") -> costco(split)
      else -> null
    }
  }

  fun findAll(text: String): List<ProductRef> {
    if (text.isEmpty()) return emptyList()
    val seen = HashSet<String>()
    val out = ArrayList<ProductRef>()
    for (m in URL_IN_TEXT.findAll(text)) {
      val ref = parse(m.value) ?: continue
      val key = if (ref.productId.isEmpty()) "${ref.store}|url|${ref.url}" else "${ref.store}|${ref.productId}"
      if (seen.add(key)) out.add(ref)
    }
    return out
  }

  /** Decodes HTML entities that survive in raw hrefs and trims punctuation that ends a sentence. */
  fun cleanCandidate(raw: String): String {
    var s = raw.trim().replace("&amp;", "&").replace("&#38;", "&").replace("&#x26;", "&")
    s = s.trimStart('<', '(', '[', '"', '\'')
    while (s.isNotEmpty() && s.last() in ".,;:!?)]>\"'") s = s.dropLast(1)
    return s
  }

  private fun split(url: String): SplitUrl? {
    val m = URL_SHAPE.matchEntire(url) ?: return null
    val scheme = m.groupValues[1]
    val host = m.groupValues[2].lowercase().trimEnd('.')
    if (scheme.isEmpty() && !host.contains('.')) return null
    val path = m.groupValues[3].ifEmpty { "/" }
    val query = LinkedHashMap<String, String>()
    m.groupValues[4].split('&').forEach { pair ->
      if (pair.isEmpty()) return@forEach
      val k = pair.substringBefore('=')
      val v = pair.substringAfter('=', "")
      query.putIfAbsent(decode(k).lowercase(), decode(v))
    }
    return SplitUrl(host, path, query)
  }

  private fun decode(s: String): String =
    try {
      URLDecoder.decode(s, StandardCharsets.UTF_8)
    } catch (e: IllegalArgumentException) {
      s
    }

  /** Google and Outlook safe-link wrappers carry the real link in a query parameter. */
  private fun unwrapRedirect(u: SplitUrl): String? {
    val google = (hostIs(u.host, "google.com") && u.path == "/url")
    val outlook = u.host.endsWith("safelinks.protection.outlook.com")
    if (!google && !outlook) return null
    val inner = u.query["q"] ?: u.query["url"] ?: return null
    return inner.takeIf { it.startsWith("http", ignoreCase = true) }
  }

  private fun hostIs(
    host: String,
    domain: String,
  ): Boolean = host == domain || host.endsWith(".$domain")

  private fun canonical(
    u: SplitUrl,
    keep: List<Pair<String, String>> = emptyList(),
  ): String {
    val q = keep.joinToString("&") { "${it.first}=${it.second}" }
    return "https://${u.host}${u.path}" + if (q.isEmpty()) "" else "?$q"
  }

  private fun target(u: SplitUrl): ProductRef? {
    val m = TARGET_PATH.find(u.path) ?: return null
    val preselect = u.query["preselect"]?.takeIf { TCIN.matches(it) }
    val id = preselect ?: m.groupValues[1]
    val keep = if (preselect != null) listOf("preselect" to preselect) else emptyList()
    return ProductRef(StoreIds.TARGET, id, IdTypes.TCIN, canonical(u, keep))
  }

  private fun bestBuy(u: SplitUrl): ProductRef? {
    val isProductPage = u.path.startsWith("/site/", ignoreCase = true) || u.path.startsWith("/product/", ignoreCase = true)
    if (!isProductPage) return null
    val skuParam = u.query["skuid"]?.takeIf { BESTBUY_SKU.matches(it) }
    val sku = skuParam ?: BESTBUY_SKU_PATH.find(u.path)?.groupValues?.get(1) ?: BESTBUY_SKU_SEGMENT.find(u.path)?.groupValues?.get(1)
    if (sku != null) {
      val keep = if (u.query.containsKey("skuid")) listOf("skuId" to sku) else emptyList()
      return ProductRef(StoreIds.BEST_BUY, sku, IdTypes.SKU, canonical(u, keep))
    }
    val code = BESTBUY_PRODUCT_CODE.find(u.path)?.groupValues?.get(1) ?: return null
    if (!code.any { it.isDigit() } && !code.all { it.isUpperCase() }) return null
    return ProductRef(StoreIds.BEST_BUY, code, IdTypes.OTHER, canonical(u))
  }

  private fun homeDepot(u: SplitUrl): ProductRef? {
    val id = HOME_DEPOT_PATH.find(u.path)?.groupValues?.get(1) ?: return null
    return ProductRef(StoreIds.HOME_DEPOT, id, IdTypes.HOME_DEPOT, canonical(u))
  }

  private fun walmart(u: SplitUrl): ProductRef? {
    val id = WALMART_PATH.find(u.path)?.groupValues?.get(1) ?: return null
    return ProductRef(StoreIds.WALMART, id, IdTypes.WALMART_ITEM, canonical(u))
  }

  private fun amazon(u: SplitUrl): ProductRef? {
    val asin = AMAZON_PATH.find(u.path)?.groupValues?.get(1)?.uppercase() ?: return null
    if (!asin.any { it.isDigit() } && !asin.startsWith("B")) return null
    return ProductRef(StoreIds.AMAZON, asin, IdTypes.ASIN, "https://www.amazon.com/dp/$asin")
  }

  private fun samsClub(u: SplitUrl): ProductRef? {
    val id = SAMS_PATH.find(u.path)?.groupValues?.get(1)?.lowercase() ?: return null
    return ProductRef(StoreIds.SAMS_CLUB, id, IdTypes.SAMS_ITEM, canonical(u))
  }

  private fun costco(u: SplitUrl): ProductRef? {
    val id = COSTCO_PATH.find(u.path)?.groupValues?.get(1) ?: return null
    return ProductRef(StoreIds.COSTCO, id, IdTypes.OTHER, canonical(u))
  }
}
