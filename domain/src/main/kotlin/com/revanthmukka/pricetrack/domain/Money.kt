package com.revanthmukka.pricetrack.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * Exact money helpers. All amounts are stored as whole cents ([Long]) and every
 * division/multiplication goes through [BigDecimal] with HALF_UP rounding to cents.
 */
object Money {
  private val HUNDRED = BigDecimal(100)

  fun toDecimal(cents: Long): BigDecimal = BigDecimal.valueOf(cents, 2)

  /** Rounds a decimal dollar amount to whole cents (HALF_UP). */
  fun toCents(dollars: BigDecimal): Long = dollars.setScale(2, RoundingMode.HALF_UP).multiply(HUNDRED).longValueExact()

  /** Parses user or JSON text like "$1,234.5", "-10.00" or "12" into cents; null when unreadable. */
  fun parseCents(raw: String?): Long? {
    val cleaned = raw?.trim()?.replace("$", "")?.replace(",", "")?.trim().orEmpty()
    if (cleaned.isEmpty()) return null
    return cleaned.toBigDecimalOrNull()?.let(::toCents)
  }

  /** Splits a line total across [qty] units, rounding the unit amount HALF_UP to cents. */
  fun divide(
    cents: Long,
    qty: Int,
  ): Long {
    if (qty <= 1) return cents
    return toCents(toDecimal(cents).divide(BigDecimal(qty), 2, RoundingMode.HALF_UP))
  }

  fun format(cents: Long): String = NumberFormat.getCurrencyInstance(Locale.US).format(toDecimal(cents))

  /** Plain "12.34" form suitable for editable text fields. */
  fun plain(cents: Long): String = toDecimal(cents).toPlainString()
}
