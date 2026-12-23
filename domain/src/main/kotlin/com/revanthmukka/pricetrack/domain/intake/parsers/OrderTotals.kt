package com.revanthmukka.pricetrack.domain.intake.parsers

/** Finds the order total: "Order Total", "Grand Total", "Total charged" beat a plain "Total". */
internal object OrderTotals {
  private val LABEL =
    Regex(
      """(?i)^(?:(order\s*total|grand\s*total|total\s*charged|amount\s*charged|total\s*paid|payment\s*total|charged)|""" +
        """(estimated\s*total|est\.?\s*total|total\s*after\s*tax)|(total))\b(?!\s*(?:savings|saved|tax\b|before|items?\b|discount|qty|quantity|""" +
        """weight|pieces|you\s*saved))""",
    )

  fun find(lines: List<String>): Long? {
    var best: Pair<Int, Long>? = null
    for ((i, line) in lines.withIndex()) {
      val m = LABEL.find(line) ?: continue
      val rank =
        when {
          m.groups[1] != null -> 0
          m.groups[2] != null -> 1
          else -> 2
        }
      if (best != null && best.first <= rank) continue
      val here = LineSyntax.money(line, allowBare = true).firstOrNull { it.cents > 0 && it.role != MoneyToken.Role.DISCOUNT }
      val next =
        lines.getOrNull(i + 1)?.takeIf { it.length <= 24 }?.let { n ->
          LineSyntax.money(n, allowBare = true).firstOrNull { it.cents > 0 && it.role != MoneyToken.Role.DISCOUNT }
        }
      val cents = (here ?: next)?.cents ?: continue
      best = rank to cents
    }
    return best?.second
  }
}
