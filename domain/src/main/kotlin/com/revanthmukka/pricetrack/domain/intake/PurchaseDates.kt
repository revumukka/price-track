package com.revanthmukka.pricetrack.domain.intake

import java.time.DateTimeException
import java.time.LocalDate

/** Finds the purchase date in order text ("Order date", "Placed on", "Order Placed: December 3, 2026", "12/03/2026"). */
internal object PurchaseDates {
  private const val MONTHS =
    "january|february|march|april|may|june|july|august|september|october|november|december|" +
      "sept|jan|feb|mar|apr|jun|jul|aug|sep|oct|nov|dec"

  private val MONTH_DAY_YEAR = Regex("""\b($MONTHS)\.?\s*(\d{1,2})(?:st|nd|rd|th)?\s*,?\s*(\d{4})\b""", RegexOption.IGNORE_CASE)
  private val DAY_MONTH_YEAR = Regex("""\b(\d{1,2})(?:st|nd|rd|th)?\s+($MONTHS)\.?,?\s+(\d{4})\b""", RegexOption.IGNORE_CASE)
  private val NUMERIC = Regex("""(?<![\d/.-])(\d{1,2})\s?[/.-]\s?(\d{1,2})\s?[/.-]\s?(\d{4}|\d{2})(?![\d/.-])""")
  private val ISO = Regex("""(?<!\d)(\d{4})-(\d{2})-(\d{2})(?!\d)""")
  private val MONTH_DAY = Regex("""\b($MONTHS)\.?\s+(\d{1,2})(?:st|nd|rd|th)?\b(?!\s*,?\s*\d)""", RegexOption.IGNORE_CASE)

  private val LABEL =
    Regex(
      """(?i)\b(order\s*placed(?:\s*on)?|ordered\s*on|ordered|placed\s*on|order\s*date|date\s*ordered|date\s*placed|""" +
        """date\s*of\s*purchase|purchase\s*date|purchased\s*on|purchased|transaction\s*date|order\s*submitted)\b\s*[:\-]?""",
    )

  fun find(
    text: String,
    today: LocalDate,
  ): LocalDate? {
    for (m in LABEL.findAll(text)) {
      val window = text.substring(m.range.last + 1, minOf(text.length, m.range.last + 1 + 60))
      firstDate(window, today, allowNoYear = true, nearStartOnly = true)?.let { return it }
    }
    return firstDate(text, today, allowNoYear = false, nearStartOnly = false)
  }

  /** Earliest-positioned date in [s]; in unlabeled text dates after [today] (delivery estimates) are skipped. */
  fun firstDate(
    s: String,
    today: LocalDate,
    allowNoYear: Boolean,
    nearStartOnly: Boolean,
  ): LocalDate? {
    data class Hit(
      val pos: Int,
      val date: LocalDate,
    )
    val hits = ArrayList<Hit>()
    MONTH_DAY_YEAR.findAll(s).forEach { m -> date(m.groupValues[3], month(m.groupValues[1]), m.groupValues[2])?.let { hits += Hit(m.range.first, it) } }
    DAY_MONTH_YEAR.findAll(s).forEach { m -> date(m.groupValues[3], month(m.groupValues[2]), m.groupValues[1])?.let { hits += Hit(m.range.first, it) } }
    NUMERIC.findAll(s).forEach { m ->
      val y = m.groupValues[3].let { if (it.length == 2) "20$it" else it }
      date(y, m.groupValues[1].toIntOrNull(), m.groupValues[2])?.let { hits += Hit(m.range.first, it) }
    }
    ISO.findAll(s).forEach { m -> date(m.groupValues[1], m.groupValues[2].toIntOrNull(), m.groupValues[3])?.let { hits += Hit(m.range.first, it) } }
    if (allowNoYear) {
      MONTH_DAY.findAll(s).forEach { m ->
        val mo = month(m.groupValues[1]) ?: return@forEach
        val d = m.groupValues[2].toIntOrNull() ?: return@forEach
        val thisYear = safeDate(today.year, mo, d) ?: return@forEach
        hits += Hit(m.range.first, if (thisYear.isAfter(today)) thisYear.minusYears(1) else thisYear)
      }
    }
    val sorted = hits.sortedBy { it.pos }
    if (nearStartOnly) {
      val first = sorted.firstOrNull() ?: return null
      return first.date.takeIf { first.pos <= 25 && plausible(it, today) }
    }
    return sorted.firstOrNull { plausible(it.date, today) && !it.date.isAfter(today.plusDays(1)) }?.date
  }

  private fun plausible(
    d: LocalDate,
    today: LocalDate,
  ): Boolean = d.year in 2000..(today.year + 1)

  private fun month(name: String): Int? {
    val n = name.lowercase().take(3)
    return listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec").indexOf(n).takeIf { it >= 0 }?.plus(1)
  }

  private fun date(
    year: String,
    month: Int?,
    day: String,
  ): LocalDate? {
    val y = year.toIntOrNull() ?: return null
    val d = day.toIntOrNull() ?: return null
    return safeDate(y, month ?: return null, d)
  }

  private fun safeDate(
    y: Int,
    m: Int,
    d: Int,
  ): LocalDate? =
    try {
      LocalDate.of(y, m, d)
    } catch (e: DateTimeException) {
      null
    }
}
