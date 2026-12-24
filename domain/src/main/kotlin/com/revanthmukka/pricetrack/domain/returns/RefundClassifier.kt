package com.revanthmukka.pricetrack.domain.returns

import kotlin.math.abs

/** What a refund line on a receipt (or a refund email) is. */
enum class RefundKind {
  /** The item went back: it gets no more suggestions. */
  RETURN,

  /** Money back for a price drop (claimed at the counter or by chat): the suggestion was claimed. */
  PRICE_ADJUSTMENT,

  /** Can't tell; the user picks Return or Price adjustment. */
  REVIEW,
}

/**
 * Tells a price adjustment refund from a return. A price adjustment gives back the difference
 * (less than what was paid, usually the coupon's discount); a return gives back the price paid.
 * Words on the line decide first ("PRICE ADJ", "P/A", "PRICE MATCH" vs "RETURN"), then amounts.
 * With an open suggestion for the item, an in-between amount counts as a price adjustment;
 * otherwise the user is asked. Never guesses a return for a small partial refund.
 */
object RefundClassifier {
  private val ADJUSTMENT =
    Regex(
      """\bPRICE\s*-?\s*ADJ|\bP\s*/\s*A\b|\bPRC\s*ADJ|\bADJ(?:USTMENT|USTED)?\b|\bPRICE\s*MATCH|\bPRICE\s*PROTECT|\bDIFFERENCE\b""",
      RegexOption.IGNORE_CASE,
    )
  private val RETURN = Regex("""\bRETURN(?:ED|S)?\b|\bRTN\b|\bRETN\b""", RegexOption.IGNORE_CASE)

  /** Tolerance when an amount should equal a known saving: $0.05 per unit. */
  const val MATCH_TOLERANCE_CENTS = 5L

  /** Normalized keywords on a refund line for diagnostics: "PA", "ADJ", "PRICE MATCH", "RETURN", or "none". */
  fun keywordsOf(description: String): String {
    val d = description.uppercase()
    val found =
      listOfNotNull(
        "PA".takeIf { Regex("""\bP\s*/\s*A\b|\bPA\b""").containsMatchIn(d) },
        "PRICE ADJ".takeIf { Regex("""PRICE\s*-?\s*ADJ|PRC\s*ADJ""").containsMatchIn(d) },
        "ADJ".takeIf { Regex("""\bADJ(?:USTMENT|USTED)?\b""").containsMatchIn(d) },
        "PRICE MATCH".takeIf { d.contains("PRICE MATCH") },
        "RETURN".takeIf { RETURN.containsMatchIn(d) },
      )
    return found.joinToString(",").ifEmpty { "none" }
  }

  /** A hint from the line's own words, or null when they say nothing. */
  fun hintFrom(description: String): RefundKind? =
    when {
      ADJUSTMENT.containsMatchIn(description) -> RefundKind.PRICE_ADJUSTMENT
      RETURN.containsMatchIn(description) -> RefundKind.RETURN
      else -> null
    }

  /**
   * @param amountCents refunded amount for the line (positive).
   * @param qty units on the refund line.
   * @param paidUnitCents what was paid per unit for the matching purchase (after instant savings), if found.
   * @param openSavingsPerUnitCents savings per unit of an open suggestion for that item, if any.
   * @param dealDiscountPerUnitCents the coupon discount per unit behind that suggestion, if any.
   */
  fun classify(
    amountCents: Long,
    qty: Int,
    hint: RefundKind?,
    paidUnitCents: Long?,
    openSavingsPerUnitCents: Long?,
    dealDiscountPerUnitCents: Long?,
  ): RefundKind {
    if (hint == RefundKind.PRICE_ADJUSTMENT || hint == RefundKind.RETURN) return hint
    val units = qty.coerceAtLeast(1)
    val perUnit = amountCents / units
    if (paidUnitCents != null && paidUnitCents > 0) {
      val returnTolerance = maxOf(MATCH_TOLERANCE_CENTS, paidUnitCents / 50)
      // About what was paid (or more, with tax): a return.
      if (perUnit >= paidUnitCents - returnTolerance) return RefundKind.RETURN
    }
    val clearlyLess = paidUnitCents == null || perUnit <= paidUnitCents * 9 / 10
    if (!clearlyLess) return RefundKind.REVIEW
    val matchesSaving =
      listOfNotNull(openSavingsPerUnitCents, dealDiscountPerUnitCents).any { abs(it - perUnit) <= MATCH_TOLERANCE_CENTS }
    return when {
      matchesSaving -> RefundKind.PRICE_ADJUSTMENT
      // Partial money back while a suggestion is open: most likely that suggestion was claimed.
      openSavingsPerUnitCents != null -> RefundKind.PRICE_ADJUSTMENT
      else -> RefundKind.REVIEW
    }
  }
}
