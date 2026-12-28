package com.revanthmukka.pricetrack.domain.insights

import com.revanthmukka.pricetrack.domain.Money

/** Purchases as CSV (RFC 4180 quoting; text cells that look like formulas get a leading apostrophe). */
object InsightsCsv {
  const val HEADER = "date,store,warehouse,member,item number,description,category,qty,unit price,line total"

  fun build(
    lines: List<PurchaseLine>,
    categoryOf: (PurchaseLine) -> String,
    memberOf: (Long) -> String,
    storeName: (String) -> String,
  ): String =
    buildString {
      append(HEADER).append("\r\n")
      lines.sortedWith(compareBy<PurchaseLine> { it.date }.thenBy { it.lineId }).forEach { l ->
        val warehouse = if (l.online) "online" else l.warehouseName.trim()
        val cells =
          listOf(
            l.date.toString(),
            text(storeName(l.store)),
            text(warehouse),
            text(memberOf(l.accountId)),
            text(l.itemNumber),
            text(l.description),
            text(categoryOf(l)),
            l.qty.toString(),
            Money.plain(l.netUnitCents),
            Money.plain(l.totalCents),
          )
        cells.joinTo(this, ",") { quote(it) }
        append("\r\n")
      }
    }

  /** Spreadsheet apps run cells starting with = + - @ (or tab/CR) as formulas. */
  private fun text(value: String): String = if (value.isNotEmpty() && value[0] in "=+-@\t\r") "'$value" else value

  private fun quote(value: String): String =
    if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
}
