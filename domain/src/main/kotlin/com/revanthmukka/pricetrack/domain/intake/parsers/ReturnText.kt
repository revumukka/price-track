package com.revanthmukka.pricetrack.domain.intake.parsers

/**
 * Tells return and refund confirmations ("We've received your return", "Refund issued") apart
 * from order confirmations, from any store. Order emails that only mention a return policy,
 * a "Returns" link or a return-by date are not returns.
 */
internal object ReturnText {
  private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)

  private val CUES =
    listOf(
      r("""\breturns?\s+(?:has\s+been\s+|have\s+been\s+|was\s+|is\s+|were\s+)?(?:received|processed|started|complete|completed|initiated|approved|confirmed|created|accepted)\b"""),
      r("""\byour\s+return\b(?!s|\s*(?:policy|window|period|options?|eligibility|date|by|-by|deadline|privileges))"""),
      r("""\b(?:we(?:'|’)?ve|we\s+have|we)\s+received\s+your\s+return"""),
      r("""\brefunds?\s+(?:has\s+been\s+|have\s+been\s+|was\s+|is\s+)?(?:issued|processed|initiated|completed|approved|sent|on\s+(?:the|its)\s+way)\b"""),
      r("""\brefund\s+of\s+\$"""),
      r("""(?<!\bbe\s)(?<!\bbe\s\s)\brefunded\b"""),
      r("""\bcredit\s+(?:has\s+been\s+|was\s+|is\s+)?issued\b"""),
      r("""\breturn\s+confirmation\b"""),
      r("""\byour\s+refund\b(?!\s*policy)"""),
      // A "Returned items" heading on its own short line.
      Regex("""(?im)^\s*(?:returned\s+items?|items?\s+returned|returned\s+item\(s\)|item\(s\)\s+returned)\b[^.\n]{0,24}$"""),
    )

  /** Lines about policies and windows never count as return cues. */
  private val POLICY = r("""\bpolic(?:y|ies)\b|\bwindow\b|\beligible\b|\bwithin\s+\d+\s+days\b|\breturn\s+by\b|\bfree\s+returns\b|\bstart\s+a\s+return\b""")

  /** Return/refund headers and fields that the line reader must not mistake for product names. */
  private val FURNITURE =
    r("""^\s*(?:returns?|returned|refunds?|refunded|rma|reason(?:\s+for\s+return)?\s*:|drop\s*-?\s*off|credit\s+(?:issued|of|to|amount|total)|we(?:'|’)?ve|we\s+have)\b""")

  private val ADJUSTMENT_CUES =
    listOf(
      r("""\bprice\s+adjustments?\b"""),
      r("""\bprice\s+match(?:ed|ing)?\b"""),
      r("""\bprice\s+protection\b"""),
      r("""\brefund(?:ed)?\s+(?:you\s+)?the\s+(?:price\s+)?difference\b"""),
      r("""\bdifference\s+(?:has\s+been\s+|was\s+)?(?:refunded|credited)\b"""),
    )

  /** A price adjustment or price match refund confirmation (money back for a lower price, item kept). */
  fun isPriceAdjustment(text: String): Boolean {
    for (line in text.lineSequence()) {
      if (line.isBlank() || POLICY.containsMatchIn(line)) continue
      if (ADJUSTMENT_CUES.any { it.containsMatchIn(line) }) return true
    }
    return false
  }

  fun isReturn(text: String): Boolean {
    for (line in text.lineSequence()) {
      if (line.isBlank() || POLICY.containsMatchIn(line)) continue
      if (CUES.any { it.containsMatchIn(line) }) return true
    }
    return false
  }

  /** True for "Return received", "Refund issued to Visa", "Reason: changed my mind" and similar rows. */
  fun isFurniture(line: String): Boolean {
    val t = line.trim()
    if (t.isEmpty()) return false
    if (FURNITURE.containsMatchIn(t)) return true
    if (ADJUSTMENT_CUES.any { it.containsMatchIn(t) } && !Regex("""\$\s?\d""").containsMatchIn(t)) return true
    return CUES.any { it.containsMatchIn(t) }
  }

  private val REFUND_TOTAL =
    r("""^\s*(?:total\s+refund(?:ed)?|refund\s+total|refunded\s+total|total\s+refund\s+amount|refund\s+amount|amount\s+refunded|refund(?:ed)?)\b[^$\d\n]{0,24}\$\s?(\d{1,3}(?:,\d{3})+|\d{1,6})(?:\.(\d{2}))?""")
  private val REFUND_OF = r("""\brefund\s+of\s+\$\s?(\d{1,3}(?:,\d{3})+|\d{1,6})(?:\.(\d{2}))?""")

  /** The refund total ("Refund total $189.99", "a refund of $24.00"), or null when not shown. */
  fun refundTotal(lines: List<String>): Long? {
    var best: Long? = null
    for (line in lines) {
      val m = REFUND_TOTAL.find(line) ?: REFUND_OF.find(line) ?: continue
      val dollars = m.groupValues[1].replace(",", "").toLongOrNull() ?: continue
      val cents = dollars * 100 + (m.groupValues[2].toLongOrNull() ?: 0L)
      if (cents <= 0) continue
      // A labeled total beats a per-line amount, so keep the largest refund figure.
      if (best == null || cents > best) best = cents
    }
    return best
  }
}
