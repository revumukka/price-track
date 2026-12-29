package com.revanthmukka.pricetrack.domain.receipt

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import com.revanthmukka.pricetrack.domain.store.IdTypes
import kotlin.math.abs

/**
 * Reads the text of a samsclub.com order page (the page's own innerText, or OCR of it): an item
 * name, then "Qty N", "$x.xx" (line total), "Each $x.xx", "Instant Savings -$x.xx", an optional
 * "Item # 980012345", then Subtotal / Tax / Total, a label and its amount on one line or two.
 * Lines that are not about an item (headings, addresses, payment) are skipped.
 */
object SamsOrderPageText {
  private val PRICE = Regex("""(-)?\s?\$\s?(\d{1,5}(?:,\d{3})*)\.(\d{2})""")
  private val QTY = Regex("""^(?:qty|quantity)\s*:?\s*(\d{1,3})\b|^(\d{1,3})\s*(?:x|items?)\b""", RegexOption.IGNORE_CASE)
  private val EACH = Regex("""\b(?:each|ea\.?|per\s+item|unit\s+price)\b""", RegexOption.IGNORE_CASE)
  private val SAVINGS = Regex("""instant\s*savings|\bsavings\b|\bdiscount\b|\byou\s+saved\b""", RegexOption.IGNORE_CASE)
  private val ITEM_NUMBER = Regex("""\bitem\s*(?:#|no\.?|number)?\s*:?\s*(\d{4,12})\b""", RegexOption.IGNORE_CASE)
  private val SUBTOTAL = Regex("""^sub\s*-?\s*total\b""", RegexOption.IGNORE_CASE)
  private val TAX = Regex("""^(?:estimated\s+)?(?:sales\s+)?tax(?:es)?\b""", RegexOption.IGNORE_CASE)
  private val TOTAL = Regex("""^(?:order\s+|grand\s+)?total\b""", RegexOption.IGNORE_CASE)
  private val SKIP =
    Regex(
      """^(order\b|items?\s*\(|purchased\b|purchase\s+date|club\b|payment|visa|mastercard|amex|discover|debit|card\b|ending\b|""" +
        """view\b|print\b|receipt\b|return\b|returned\b|buy\s+again|help\b|track\b|delivered\b|shipped\b|pickup\b|savings\s+summary|""" +
        """membership\b|sam'?s\s+club|deposit|bottle|fees?\b|tip\b|change\b|balance\b|paid\b)""",
      RegexOption.IGNORE_CASE,
    )

  fun parse(text: String): SamsReceiptScan {
    var subtotal: Long? = null
    var tax: Long? = null
    var total: Long? = null
    var pendingLabel: String? = null
    val items = mutableListOf<Item>()
    val names = mutableListOf<String>()
    var current: Item? = null

    fun startItem(): Item? {
      val name = names.maxByOrNull { it.length } ?: return null
      names.clear()
      return Item(name.take(120)).also {
        items += it
        current = it
      }
    }
    for (raw in text.lines()) {
      val line = raw.replace(Regex("""\s+"""), " ").trim()
      if (line.isEmpty()) continue
      val price = PRICE.find(line)
      val cents = price?.let { Money.parseCents(it.groupValues[2].replace(",", "") + "." + it.groupValues[3]) }
      // A label on one line, its amount on the next.
      val label = pendingLabel
      pendingLabel = null
      if (label != null && cents != null && (line.startsWith("$") || line.startsWith("-"))) {
        when (label) {
          "subtotal" -> subtotal = cents
          "tax" -> tax = cents
          "total" -> total = cents
        }
        continue
      }
      val head = if (price != null) line.substring(0, price.range.first).trim() else line
      when {
        SUBTOTAL.containsMatchIn(head) -> if (cents != null) subtotal = cents else pendingLabel = "subtotal"
        TAX.containsMatchIn(head) -> if (cents != null) tax = cents else pendingLabel = "tax"
        TOTAL.containsMatchIn(head) -> if (cents != null) total = cents else pendingLabel = "total"
        SAVINGS.containsMatchIn(head) -> if (cents != null) current?.let { it.savings += cents }
        ITEM_NUMBER.containsMatchIn(line) && price == null -> {
          val n = normalizeItemNumber(ITEM_NUMBER.find(line)!!.groupValues[1]).trimStart('0')
          (current?.takeIf { it.number == null } ?: startItem())?.number = n
        }
        QTY.containsMatchIn(line) && price == null -> {
          val m = QTY.find(line)!!
          val q = (m.groupValues[1].ifEmpty { m.groupValues[2] }).toInt().coerceAtLeast(1)
          (current?.takeIf { it.lineCents == null } ?: startItem())?.qty = q
        }
        cents != null && EACH.containsMatchIn(line) -> (current ?: startItem())?.unit = cents
        cents != null && head.isEmpty() -> {
          // A bare price: this item's line total (a new item when the last one is already priced).
          val target = current?.takeIf { it.lineCents == null && names.isEmpty() } ?: startItem() ?: current
          if (target != null && target.lineCents == null) target.lineCents = cents
        }
        cents != null && head.count(Char::isLetter) >= 3 && !SKIP.containsMatchIn(head) -> {
          // "Name $x.xx" on one line.
          names.clear()
          names += head
          startItem()?.lineCents = cents
        }
        price == null && line.count(Char::isLetter) >= 3 && !SKIP.containsMatchIn(line) -> {
          // A text line after a priced item starts the next item's name.
          if (current?.lineCents != null) current = null
          names += line
        }
      }
    }
    val priced = items.filter { it.lineCents != null || it.unit != null }
    val out =
      priced.map { i ->
        val qty = i.qty
        val unit = i.unit ?: Money.divide(i.lineCents ?: 0, qty)
        val number = i.number?.takeIf { it.length >= 4 }
        ParsedReceiptItem(
          itemNumber = number ?: SamsPurchaseParser.nameKey(i.name),
          description = i.name,
          qty = qty,
          unitPriceCents = unit,
          instantSavingsCents = if (i.savings > 0) Money.divide(i.savings, qty) else 0,
          idType = if (number == null) IdTypes.OTHER else null,
        )
      }
    // The line price shown is usually after savings ("$19.96", "Instant Savings -$2.00" below it).
    val shownNet = priced.sumOf { (it.lineCents ?: ((it.unit ?: 0) * it.qty)) }
    val net = out.sumOf { it.netUnitCents * it.qty }
    val tol = SamsReceiptScan.SUM_TOLERANCE_CENTS
    val sumMatches =
      listOf(net, shownNet).any { n ->
        (total != null && abs(n + (tax ?: 0) - total!!) <= tol) || (subtotal != null && abs(n - subtotal!!) <= tol)
      }
    return SamsReceiptScan(out, subtotal, tax, total, priced.size, sumMatches)
  }

  private class Item(
    val name: String,
    var number: String? = null,
    var qty: Int = 1,
    var unit: Long? = null,
    var lineCents: Long? = null,
    var savings: Long = 0,
  )
}

/** Vertical tiles for photographing a long page, and merging the text read from each. */
object OcrTiles {
  /** Top offsets of tiles of [tileHeight] covering [contentHeight] px, at most [maxTiles]. */
  fun tops(
    contentHeight: Int,
    tileHeight: Int,
    maxTiles: Int,
  ): List<Int> {
    if (contentHeight <= 0 || tileHeight <= 0 || maxTiles <= 0) return emptyList()
    val count = ((contentHeight + tileHeight - 1) / tileHeight).coerceIn(1, maxTiles)
    return (0 until count).map { i -> minOf(i * tileHeight, maxOf(0, contentHeight - tileHeight)) }.distinct()
  }

  /** Text of tiles in order; lines repeated across a tile edge (tiles may overlap) are kept once. */
  fun merge(texts: List<String>): String {
    val out = mutableListOf<String>()
    for (text in texts) {
      val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
      // Skip this tile's first lines when they repeat the end of what we have.
      var skip = 0
      for (k in minOf(lines.size, out.size, OVERLAP_LINES) downTo 1) {
        if (out.takeLast(k) == lines.take(k)) {
          skip = k
          break
        }
      }
      out += lines.drop(skip)
    }
    return out.joinToString("\n")
  }

  private const val OVERLAP_LINES = 8
}
