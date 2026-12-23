package com.revanthmukka.pricetrack.domain.intake

import java.time.LocalDate

/** One purchased line read from an email, a shared page, a PDF or a screenshot. */
data class ParsedLine(
  val name: String,
  val productId: String = "",
  /** IdTypes constant (sku, tcin, itemId, asin, upc, homedepot_id, samsclub_item, costco_item, other). */
  val idType: String = "other",
  val qty: Int = 1,
  /** Price paid per unit, in cents, after line discounts when the text shows them. */
  val unitPriceCents: Long,
  val upc: String = "",
  val url: String = "",
)

/** What a purchase text yielded; the user reviews and edits it before anything is saved. */
data class ParsedOrder(
  /** StoreIds constant, or null when the store could not be recognized. */
  val store: String?,
  val orderId: String = "",
  val purchaseDate: LocalDate? = null,
  val lines: List<ParsedLine> = emptyList(),
  val totalCents: Long? = null,
  /** Product links found in the text (for the link flow when no lines were found). */
  val links: List<ProductRef> = emptyList(),
)

/** A store product identified from a URL. */
data class ProductRef(
  val store: String,
  val productId: String,
  val idType: String,
  val url: String,
)

/**
 * Reads order confirmation emails, shared text, PDF text and OCR text from screenshots.
 * STUB: replaced by the full implementation with per-store parsers.
 */
object PurchaseTextParser {
  fun detectStore(text: String): String? = null

  fun parse(
    text: String,
    today: LocalDate,
    hintStore: String? = null,
  ): ParsedOrder = ParsedOrder(store = hintStore ?: detectStore(text), links = ProductLinks.findAll(text))
}

/** Recognizes store product links and pulls out the product id. STUB: replaced by the full implementation. */
object ProductLinks {
  fun parse(url: String): ProductRef? = null

  fun findAll(text: String): List<ProductRef> = emptyList()
}
