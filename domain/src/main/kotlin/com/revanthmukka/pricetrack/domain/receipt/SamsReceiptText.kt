package com.revanthmukka.pricetrack.domain.receipt

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import com.revanthmukka.pricetrack.domain.store.IdTypes
import kotlin.math.abs

/** Lines and totals read from a photo of a Sam's Club receipt (OCR text). */
data class SamsReceiptScan(
  val items: List<ParsedReceiptItem>,
  val subtotalCents: Long?,
  val taxCents: Long?,
  val totalCents: Long?,
  /** Text lines that looked like item lines. */
  val linesParsed: Int,
  /** The item lines (after savings) plus tax add up to the total within [SUM_TOLERANCE_CENTS], or to the subtotal. */
  val sumMatches: Boolean,
) {
  companion object {
    const val SUM_TOLERANCE_CENTS = 5L
  }
}

/**
 * Reads the text of a Sam's Club receipt (on-device OCR of the receipt image or the order page):
 * "980012345 MM ALMONDS 14.98 N" item lines, "2 @ 9.98" quantity lines, "INST SV … 3.00-" savings
 * for the line above, then SUBTOTAL / TAX / TOTAL. OCR can misread, so the caller treats the result
 * as medium confidence and checks [SamsReceiptScan.sumMatches] against the order total. Prices with
 * superscript cents ("14⁹⁸") are read as dollars and cents.
 */
object SamsReceiptText {
  private const val PRICE = """(\d{1,5})(?:[.,](\d{2})|([⁰¹²³⁴⁵⁶⁷⁸⁹]{2}))"""
  private val TRAILING_PRICE = Regex("""(-)?\$?\s?$PRICE\s*(-)?\s*[A-Z]{0,2}\s*$""")
  private val QTY_LINE = Regex("""^\s*(\d{1,3})\s*@\s*\$?\s?$PRICE""")
  private val SUBTOTAL = Regex("""^\s*SUB\s*-?\s*TOTAL\b""", RegexOption.IGNORE_CASE)
  private val TAX = Regex("""^\s*(?:SALES\s*)?TAX\b""", RegexOption.IGNORE_CASE)
  private val TOTAL = Regex("""^\s*\**\s*(?:ORDER\s*)?TOTAL\b""", RegexOption.IGNORE_CASE)
  private val SAVINGS = Regex("""INST(?:ANT)?\s*S(?:AVINGS|V)\b|\bSAVINGS\b|\bIS\s+\d""", RegexOption.IGNORE_CASE)
  private val NOT_ITEM =
    Regex(
      """\b(VISA|MASTERCARD|AMEX|DISCOVER|DEBIT|CREDIT|CASH|CHANGE|BALANCE|AUTH|APPROVED|TEND|MEMBER|ITEMS SOLD|CARD|EBT|PAYMENT|REFUND DUE|SAVED)\b""",
      RegexOption.IGNORE_CASE,
    )
  private val ITEM_NUMBER = Regex("""(?<![\d.])(\d{4,12})(?![\d.])""")
  private const val SUPERSCRIPTS = "⁰¹²³⁴⁵⁶⁷⁸⁹"

  fun parse(text: String): SamsReceiptScan {
    var subtotal: Long? = null
    var tax: Long? = null
    var total: Long? = null
    val items = mutableListOf<Line>()
    var parsed = 0
    for (raw in text.lines()) {
      val line = raw.trim()
      if (line.isEmpty()) continue
      val qty = QTY_LINE.find(line)
      if (qty != null && items.isNotEmpty()) {
        val last = items.last()
        last.qty = qty.groupValues[1].toInt().coerceAtLeast(1)
        last.unit = cents(qty.groupValues[2], qty.groupValues[3], qty.groupValues[4])
        continue
      }
      val m = TRAILING_PRICE.find(line) ?: continue
      val amount = cents(m.groupValues[2], m.groupValues[3], m.groupValues[4]) ?: continue
      val negative = m.groupValues[1].isNotEmpty() || m.groupValues[5].isNotEmpty()
      val head = line.substring(0, m.range.first).trim()
      when {
        SUBTOTAL.containsMatchIn(line) -> subtotal = amount
        TAX.containsMatchIn(line) -> tax = amount
        TOTAL.containsMatchIn(line) -> total = amount
        SAVINGS.containsMatchIn(head) -> {
          // Savings for the item it names, else the line above.
          val number = ITEM_NUMBER.find(head)?.value?.let { normalizeItemNumber(it).trimStart('0') }
          val target = items.lastOrNull { number != null && it.number == number } ?: items.lastOrNull()
          if (target != null) target.savings += amount
        }
        negative || NOT_ITEM.containsMatchIn(head) -> Unit
        else -> {
          val numberMatch = ITEM_NUMBER.find(head)
          val name = (if (numberMatch != null) head.removeRange(numberMatch.range) else head).replace(Regex("""\s+"""), " ").trim()
          if (name.count(Char::isLetter) < 2) continue
          parsed++
          items += Line(numberMatch?.value?.let { normalizeItemNumber(it).trimStart('0') }, name.take(120), amount)
        }
      }
    }
    val out =
      items.map { l ->
        val qty = l.qty
        val unit = l.unit ?: Money.divide(l.lineCents, qty)
        val number = l.number?.takeIf { it.length >= 4 }
        ParsedReceiptItem(
          itemNumber = number ?: SamsPurchaseParser.nameKey(l.name),
          description = l.name,
          qty = qty,
          unitPriceCents = unit,
          instantSavingsCents = if (l.savings > 0) Money.divide(l.savings, qty) else 0,
          idType = if (number == null) IdTypes.OTHER else null,
        )
      }
    val net = out.sumOf { it.netUnitCents * it.qty }
    val sumMatches =
      (total != null && abs(net + (tax ?: 0) - total) <= SamsReceiptScan.SUM_TOLERANCE_CENTS) ||
        (subtotal != null && abs(net - subtotal) <= SamsReceiptScan.SUM_TOLERANCE_CENTS)
    return SamsReceiptScan(out, subtotal, tax, total, parsed, sumMatches)
  }

  private fun cents(
    dollars: String,
    decimals: String,
    superscript: String,
  ): Long? {
    val d = dollars.toLongOrNull() ?: return null
    val c = decimals.ifEmpty { superscript.map { SUPERSCRIPTS.indexOf(it) }.joinToString("") }.toLongOrNull() ?: return null
    return d * HUNDRED + c
  }

  private const val HUNDRED = 100L

  private class Line(
    val number: String?,
    val name: String,
    val lineCents: Long,
    var qty: Int = 1,
    var unit: Long? = null,
    var savings: Long = 0,
  )
}
