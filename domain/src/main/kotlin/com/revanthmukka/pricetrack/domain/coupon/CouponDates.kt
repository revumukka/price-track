package com.revanthmukka.pricetrack.domain.coupon

import com.revanthmukka.pricetrack.domain.DateRange
import com.revanthmukka.pricetrack.domain.PartialRange
import java.time.DateTimeException
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Promotion date rules for coupon-book pages, weekly coupon pages and RSS posts.
 *
 * Fixes the Python version, which required a year on both ends of a footer range and
 * silently invented `today + 28 days` when nothing was readable. Here:
 *  - "Savings valid Nov. 16 - Dec. 20, 2026": the start has no year, so it takes the end
 *    year, minus one when the start month is after the end month (Dec 28 - Jan 3, 2027).
 *  - "Dec. 21, 2026 - Jan. 18,2027": optional periods/commas/spaces; separators -, –, —,
 *    "to", "through", "thru".
 *  - Numeric ranges such as "12/7/26 - 12/13/26".
 *  - Nothing readable returns null. Callers decide the fallback; nothing is invented.
 */
object CouponDates {
  private const val MONTH = "(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*"
  private const val SEP = """\s*(?:-|–|—|‒|―|\bto\b|\bthrough\b|\bthru\b)\s*"""
  private const val NUM_DATE = """(\d{1,2})/(\d{1,2})/(\d{2,4})"""

  private val wordRange =
    Regex(
      """\b$MONTH\.?\s*(\d{1,2})(?:\s*,?\s*(\d{4}))?$SEP$MONTH\.?\s*(\d{1,2})\s*,?\s*(\d{4})""",
      RegexOption.IGNORE_CASE,
    )
  private val wordRangeNoYear =
    Regex("""\b$MONTH\.?\s*(\d{1,2})$SEP(?:$MONTH)?\.?\s*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
  private val numericRange = Regex("""\b$NUM_DATE$SEP$NUM_DATE\b""", RegexOption.IGNORE_CASE)

  private val cardValidNumericRange = Regex("""\bvalid\s*:?\s*(?:from\s+)?$NUM_DATE$SEP$NUM_DATE\b""", RegexOption.IGNORE_CASE)
  private val cardValidWordRange =
    Regex(
      """\bvalid\s*:?\s*(?:from\s+)?$MONTH\.?\s*(\d{1,2})(?:\s*,?\s*(\d{4}))?$SEP(?:$MONTH)?\.?\s*(\d{1,2})(?:\s*,?\s*(\d{4}))?""",
      RegexOption.IGNORE_CASE,
    )
  private val cardThroughNumeric =
    Regex("""\b(?:valid\s+)?(?:through|thru|until|ends?)\s*:?\s*$NUM_DATE\b""", RegexOption.IGNORE_CASE)
  private val cardThroughWord =
    Regex(
      """\b(?:valid\s+)?(?:through|thru|until|ends?)\s*:?\s*$MONTH\.?\s*(\d{1,2})(?:\s*,?\s*(\d{4}))?""",
      RegexOption.IGNORE_CASE,
    )

  /** Longest plausible promo window; anything longer is treated as an OCR misread. */
  private const val MAX_SPAN_DAYS = 120L

  fun monthNumber(name: String): Int? =
    when (name.take(3).lowercase()) {
      "jan" -> 1
      "feb" -> 2
      "mar" -> 3
      "apr" -> 4
      "may" -> 5
      "jun" -> 6
      "jul" -> 7
      "aug" -> 8
      "sep" -> 9
      "oct" -> 10
      "nov" -> 11
      "dec" -> 12
      else -> null
    }

  private fun date(
    year: Int,
    month: Int,
    day: Int,
  ): LocalDate? =
    try {
      LocalDate.of(year, month, day)
    } catch (_: DateTimeException) {
      null
    }

  private fun year(raw: String): Int? {
    val y = raw.toIntOrNull() ?: return null
    return if (raw.length == 2) 2000 + y else y
  }

  private fun numericDate(
    m: String,
    d: String,
    y: String,
  ): LocalDate? {
    val yy = year(y) ?: return null
    return date(yy, m.toIntOrNull() ?: return null, d.toIntOrNull() ?: return null)
  }

  private fun valid(range: DateRange): DateRange? {
    val span = ChronoUnit.DAYS.between(range.start, range.end)
    return if (span in 0..MAX_SPAN_DAYS) range else null
  }

  /** Start year defaults to the end year, minus one when the range crosses New Year. */
  internal fun inferStartYear(
    startMonth: Int,
    endMonth: Int,
    endYear: Int,
  ): Int = if (startMonth > endMonth) endYear - 1 else endYear

  /** Finds a page/footer or post-level range anywhere in [text]. */
  fun findRange(text: String): DateRange? {
    for (m in wordRange.findAll(text)) {
      val g = m.groupValues
      val sm = monthNumber(g[1]) ?: continue
      val em = monthNumber(g[4]) ?: continue
      val ey = g[6].toInt()
      val sy = g[3].toIntOrNull() ?: inferStartYear(sm, em, ey)
      val s = date(sy, sm, g[2].toInt()) ?: continue
      val e = date(ey, em, g[5].toInt()) ?: continue
      valid(DateRange(s, e))?.let { return it }
    }
    for (m in numericRange.findAll(text)) {
      val g = m.groupValues
      val s = numericDate(g[1], g[2], g[3]) ?: continue
      val e = numericDate(g[4], g[5], g[6]) ?: continue
      valid(DateRange(s, e))?.let { return it }
    }
    return null
  }

  /**
   * Finds a range written without any year (e.g. "Dec. 7 - 13") using [referenceYear] for the end.
   */
  fun findRangeWithoutYear(
    text: String,
    referenceYear: Int,
  ): DateRange? {
    for (m in wordRangeNoYear.findAll(text)) {
      val g = m.groupValues
      val sm = monthNumber(g[1]) ?: continue
      val em = if (g[3].isNotEmpty()) monthNumber(g[3]) ?: continue else sm
      val sy = inferStartYear(sm, em, referenceYear)
      val s = date(sy, sm, g[2].toInt()) ?: continue
      val e = date(referenceYear, em, g[4].toInt()) ?: continue
      valid(DateRange(s, e))?.let { return it }
    }
    return null
  }

  /**
   * Per-card overrides such as "Valid 12/7/26 - 12/13/26" or "Valid through 12/16/26".
   * [referenceYear] (from the page/post range) fills in years that the card omits.
   */
  fun findCardOverride(
    zoneText: String,
    referenceYear: Int?,
  ): PartialRange? {
    cardValidNumericRange.find(zoneText)?.let { m ->
      val g = m.groupValues
      val s = numericDate(g[1], g[2], g[3])
      val e = numericDate(g[4], g[5], g[6])
      if (s != null && e != null) valid(DateRange(s, e))?.let { return PartialRange(it.start, it.end) }
    }
    cardValidWordRange.find(zoneText)?.let { m ->
      val g = m.groupValues
      val sm = monthNumber(g[1])
      val em = if (g[4].isNotEmpty()) monthNumber(g[4]) else sm
      val ey = g[6].toIntOrNull() ?: g[3].toIntOrNull() ?: referenceYear
      if (sm != null && em != null && ey != null) {
        val sy = g[3].toIntOrNull() ?: inferStartYear(sm, em, ey)
        val s = date(sy, sm, g[2].toInt())
        val e = date(ey, em, g[5].toInt())
        if (s != null && e != null) valid(DateRange(s, e))?.let { return PartialRange(it.start, it.end) }
      }
    }
    cardThroughNumeric.find(zoneText)?.let { m ->
      val g = m.groupValues
      numericDate(g[1], g[2], g[3])?.let { return PartialRange(null, it) }
    }
    cardThroughWord.find(zoneText)?.let { m ->
      val g = m.groupValues
      val mm = monthNumber(g[1])
      val yy = g[3].toIntOrNull() ?: referenceYear
      if (mm != null && yy != null) date(yy, mm, g[2].toInt())?.let { return PartialRange(null, it) }
    }
    return null
  }

  /** Most common range among [ranges]; ties go to the latest-ending range. */
  fun mostCommon(ranges: List<DateRange>): DateRange? =
    ranges
      .groupingBy { it }
      .eachCount()
      .entries
      .maxWithOrNull(compareBy<Map.Entry<DateRange, Int>> { it.value }.thenBy { it.key.end })
      ?.key

  /**
   * Resolution order for one coupon card: card override > page footer > most common range on
   * other pages of the same post > RSS post range. Returns null when unknown, in which case the
   * deal must NOT be saved (and the page must not be marked scanned, so it is retried).
   */
  fun resolve(
    cardOverride: PartialRange?,
    pageRange: DateRange?,
    commonRange: DateRange?,
    postRange: DateRange?,
  ): DateRange? {
    val base = pageRange ?: commonRange ?: postRange
    if (cardOverride != null) {
      val start = cardOverride.start ?: base?.start?.takeIf { !it.isAfter(cardOverride.end) } ?: return null
      return DateRange(start, cardOverride.end)
    }
    return base
  }
}
