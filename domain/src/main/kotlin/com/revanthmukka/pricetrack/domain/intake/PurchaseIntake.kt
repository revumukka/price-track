package com.revanthmukka.pricetrack.domain.intake

import com.revanthmukka.pricetrack.domain.intake.parsers.GenericParser
import com.revanthmukka.pricetrack.domain.intake.parsers.LinkMatcher
import com.revanthmukka.pricetrack.domain.intake.parsers.OrderTotals
import com.revanthmukka.pricetrack.domain.intake.parsers.ReturnText
import com.revanthmukka.pricetrack.domain.intake.parsers.SourceLine
import com.revanthmukka.pricetrack.domain.intake.parsers.StoreDetector
import com.revanthmukka.pricetrack.domain.intake.parsers.StoreParsers
import com.revanthmukka.pricetrack.domain.store.StoreIds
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
  /** The text is a return or refund confirmation; [lines] are the returned items. */
  val isReturn: Boolean = false,
  /**
   * The text confirms a price adjustment or price match refund: [lines] are the items, with the
   * refunded difference as their price when shown, and [totalCents] the refund total.
   */
  val isPriceAdjustment: Boolean = false,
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
 * Pure and deterministic; never throws. Unreadable input gives an order with no lines.
 * Return and refund confirmations come back with [ParsedOrder.isReturn] set, the returned items
 * as lines, the original order number and the refund total when shown.
 */
object PurchaseTextParser {
  private const val MAX_INPUT = 500_000

  /** StoreIds constant from sender domains, brand words and order number formats, or null when unsure. */
  fun detectStore(text: String): String? =
    try {
      StoreDetector.detect(text)
    } catch (e: Exception) {
      null
    }

  fun parse(
    text: String,
    today: LocalDate,
    hintStore: String? = null,
  ): ParsedOrder {
    val raw = if (text.length > MAX_INPUT) text.take(MAX_INPUT) else text
    val links =
      try {
        ProductLinks.findAll(raw)
      } catch (e: Exception) {
        emptyList()
      }
    val store = hintStore?.takeIf { it in StoreIds.ALL } ?: detectStore(raw)
    return try {
      parseOrder(raw, today, store, links)
    } catch (e: Exception) {
      ParsedOrder(store = store, links = links)
    } catch (e: StackOverflowError) {
      ParsedOrder(store = store, links = links)
    }
  }

  private fun parseOrder(
    raw: String,
    today: LocalDate,
    store: String?,
    links: List<ProductRef>,
  ): ParsedOrder {
    val plain = if (IntakeText.looksLikeHtml(raw)) IntakeText.htmlToText(raw) else raw
    val isPriceAdjustment = ReturnText.isPriceAdjustment(plain)
    val isReturn = !isPriceAdjustment && ReturnText.isReturn(plain)
    val refund = isReturn || isPriceAdjustment
    val allLines = sourceLines(plain)
    // In a return email, headers like "Return received" would otherwise read as product names.
    val sourceLines = if (refund) allLines.filterNot { ReturnText.isFurniture(it.text) } else allLines
    val parser = StoreParsers.forStore(store)
    val drafts = parser.items(sourceLines).ifEmpty { if (parser !== GenericParser) GenericParser.items(sourceLines) else emptyList() }
    val lines = LinkMatcher.attach(drafts, sourceLines, store)
    val orderId = parser.orderId(plain).ifEmpty { if (store == null) "" else GenericParser.orderId(plain) }
    return ParsedOrder(
      store = store,
      orderId = orderId,
      purchaseDate = PurchaseDates.find(plain, today),
      lines = lines,
      totalCents =
        (if (refund) ReturnText.refundTotal(allLines.map { it.text }) else null)
          ?: OrderTotals.find(sourceLines.map { it.text }),
      links = links,
      isReturn = isReturn,
      isPriceAdjustment = isPriceAdjustment,
    )
  }

  /** Cleaned lines with URLs cut out and kept as product refs on the line they came from. */
  private fun sourceLines(plain: String): List<SourceLine> {
    val out = ArrayList<SourceLine>()
    plain.replace("\r\n", "\n").replace('\r', '\n').split('\n').forEach { rawLine ->
      val refs = ArrayList<ProductRef>()
      var line = rawLine
      if (line.contains("http", ignoreCase = true)) {
        ProductLinkParser.URL_IN_TEXT.findAll(line).forEach { m -> ProductLinkParser.parse(m.value)?.let(refs::add) }
        line = ProductLinkParser.URL_IN_TEXT.replace(line, " ").replace("<>", " ").replace("< >", " ").replace("()", " ")
      }
      val cleaned = IntakeText.cleanLine(line)
      if (cleaned.isNotEmpty() || refs.isNotEmpty()) out += SourceLine(out.size, cleaned, refs)
    }
    return out
  }
}

/** Recognizes store product links and pulls out the product id. */
object ProductLinks {
  /** A [ProductRef] for a store product page link, or null for search, cart, category and other pages. */
  fun parse(url: String): ProductRef? =
    try {
      ProductLinkParser.parse(url)
    } catch (e: Exception) {
      null
    }

  /** Every product link in [text] (plain text or HTML), in order, one per store and product id. */
  fun findAll(text: String): List<ProductRef> =
    try {
      ProductLinkParser.findAll(text)
    } catch (e: Exception) {
      emptyList()
    }
}
