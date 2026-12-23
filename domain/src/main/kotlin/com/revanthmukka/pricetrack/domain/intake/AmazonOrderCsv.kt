package com.revanthmukka.pricetrack.domain.intake

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Reads Amazon's "Request Your Data" order history (Retail.OrderHistory.1.csv) into orders.
 * Columns are found by header name, so their order does not matter. Cancelled orders are skipped.
 */
object AmazonOrderCsv {
  private data class Row(
    val orderId: String,
    val date: LocalDate?,
    val line: ParsedLine,
    val owedCents: Long?,
  )

  fun parse(csv: String): List<ParsedOrder> =
    try {
      parseRows(csv)
    } catch (e: Exception) {
      emptyList()
    }

  private fun parseRows(csv: String): List<ParsedOrder> {
    val records = records(csv.removePrefix("\uFEFF"))
    if (records.isEmpty()) return emptyList()
    val header = records.first().map { it.trim().removePrefix("\uFEFF").lowercase() }

    fun col(vararg names: String): Int = names.firstNotNullOfOrNull { n -> header.indexOf(n).takeIf { it >= 0 } } ?: -1
    val iOrder = col("order id")
    val iDate = col("order date")
    val iAsin = col("asin", "asin/isbn")
    val iName = col("product name", "title")
    val iQty = col("quantity", "original quantity")
    val iUnit = col("unit price", "purchase price per unit", "item subtotal")
    val iOwed = col("total owed", "item total")
    val iStatus = col("order status")
    if (iOrder < 0) return emptyList()

    val rows = ArrayList<Row>()
    for (rec in records.drop(1)) {
      fun cell(i: Int): String = if (i in rec.indices) rec[i].trim() else ""
      val orderId = cell(iOrder)
      if (orderId.isEmpty()) continue
      val status = cell(iStatus).lowercase()
      if (status.startsWith("cancel")) continue
      val asin = cell(iAsin).uppercase().takeIf { Regex("^[A-Z0-9]{10}$").matches(it) }.orEmpty()
      val qty = cell(iQty).toBigDecimalOrNull()?.toInt()?.coerceIn(1, 999) ?: 1
      val unit = cents(cell(iUnit))
      val owed = cents(cell(iOwed))
      val unitCents = unit?.takeIf { it > 0 } ?: owed?.let { Money.divide(it, qty) } ?: 0L
      val name = cell(iName).ifEmpty { asin }
      if (name.isEmpty()) continue
      val line =
        ParsedLine(
          name = name.take(200),
          productId = asin,
          idType = if (asin.isNotEmpty()) IdTypes.ASIN else IdTypes.OTHER,
          qty = qty,
          unitPriceCents = unitCents,
          url = if (asin.isNotEmpty()) "https://www.amazon.com/dp/$asin" else "",
        )
      rows += Row(orderId, date(cell(iDate)), line, owed)
    }
    return rows
      .groupBy { it.orderId }
      .map { (id, group) ->
        val owed = group.mapNotNull { it.owedCents }
        ParsedOrder(
          store = StoreIds.AMAZON,
          orderId = id,
          purchaseDate = group.firstNotNullOfOrNull { it.date },
          lines = group.map { it.line },
          totalCents = if (owed.size == group.size) owed.sum() else null,
        )
      }
  }

  private fun cents(raw: String): Long? {
    val t = raw.replace("USD", "", ignoreCase = true).replace("'", "").trim()
    if (t.isEmpty() || t.equals("Not Available", true) || t.equals("Not Applicable", true)) return null
    return Money.parseCents(t)
  }

  private fun date(raw: String): LocalDate? {
    val t = raw.trim()
    if (t.length >= 10 && t[4] == '-') {
      return try {
        LocalDate.parse(t.substring(0, 10))
      } catch (e: DateTimeParseException) {
        null
      }
    }
    val m = Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})""").find(t) ?: return null
    return try {
      LocalDate.of(m.groupValues[3].toInt(), m.groupValues[1].toInt(), m.groupValues[2].toInt())
    } catch (e: Exception) {
      null
    }
  }

  /** RFC 4180 records: quoted fields may hold commas, doubled quotes and line breaks. */
  internal fun records(text: String): List<List<String>> {
    val out = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val field = StringBuilder()
    var inQuotes = false
    var i = 0
    while (i < text.length) {
      val c = text[i]
      if (inQuotes) {
        if (c == '"') {
          if (i + 1 < text.length && text[i + 1] == '"') {
            field.append('"')
            i++
          } else {
            inQuotes = false
          }
        } else {
          field.append(c)
        }
      } else {
        when (c) {
          '"' -> inQuotes = true
          ',' -> {
            row.add(field.toString())
            field.setLength(0)
          }
          '\r' -> Unit
          '\n' -> {
            row.add(field.toString())
            field.setLength(0)
            if (row.any { it.isNotBlank() }) out.add(row)
            row = ArrayList()
          }
          else -> field.append(c)
        }
      }
      i++
    }
    row.add(field.toString())
    if (row.any { it.isNotBlank() }) out.add(row)
    return out
  }
}
