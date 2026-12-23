package com.revanthmukka.pricetrack.domain.price

/** A price read from a product page. */
data class ExtractedPrice(
  val cents: Long,
  val currency: String = "USD",
  val name: String? = null,
  /** Where it came from: json-ld, meta, itemprop, next-data or embedded. */
  val source: String,
)

/** Reads the current price from product page HTML. STUB: replaced by the full implementation. */
object PriceExtractor {
  fun extract(html: String): ExtractedPrice? = null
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

/** Builds Best Buy Products API requests and parses responses. STUB: replaced by the full implementation. */
object BestBuyApi {
  fun skuUrl(
    sku: String,
    apiKey: String,
  ): String = ""

  fun upcUrl(
    upc: String,
    apiKey: String,
  ): String = ""

  fun parse(json: String): List<BestBuyProduct> = emptyList()
}
