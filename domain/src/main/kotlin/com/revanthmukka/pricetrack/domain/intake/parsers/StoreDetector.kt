package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.StoreIds

/** Scores sender domains, brand words and order number formats to tell which store an order text is from. */
internal object StoreDetector {
  private data class Signal(
    val store: String,
    val regex: Regex,
    val weight: Int,
  )

  private fun r(p: String) = Regex(p, RegexOption.IGNORE_CASE)

  private val SIGNALS =
    listOf(
      Signal(StoreIds.BEST_BUY, Regex("""\bBBY\d{2}-\d{6,}"""), 5),
      Signal(StoreIds.BEST_BUY, r("""\bbestbuy\.com\b|@(?:\w+\.)*bestbuy\.com"""), 3),
      Signal(StoreIds.BEST_BUY, r("""\bbest\s*buy\b"""), 2),
      Signal(StoreIds.BEST_BUY, r("""\bgeek\s*squad\b|\bmy\s*best\s*buy\b"""), 1),
      Signal(StoreIds.TARGET, r("""\btarget\.com\b"""), 3),
      Signal(StoreIds.TARGET, r("""\btarget\s+(?:order|circle|redcard|app|store|pickup|drive\s*up)\b|\bshopping\s+(?:at|with)\s+target\b|\bdrive\s*up\b"""), 2),
      Signal(StoreIds.TARGET, r("""\border\b[^\n\d]{0,20}(?:10\d{13}|9\d{12,14})(?!\d)"""), 3),
      Signal(StoreIds.HOME_DEPOT, r("""\bhomedepot\.com\b"""), 3),
      Signal(StoreIds.HOME_DEPOT, r("""\b(?:the\s+)?home\s*depot\b"""), 2),
      Signal(StoreIds.HOME_DEPOT, r("""\border\s*(?:number|no\.?|#)\s*[:#]?\s*[WH]\d{6,}"""), 3),
      Signal(StoreIds.HOME_DEPOT, r("""\binternet\s*#\s*\d{9}\b"""), 2),
      Signal(StoreIds.WALMART, r("""\bwalmart\.com\b"""), 3),
      Signal(StoreIds.WALMART, r("""\bwalmart\b"""), 2),
      Signal(StoreIds.WALMART, r("""\border\s*(?:number|no\.?|#)?\s*[:#]?\s*2000\d{3}-?\d{6,10}(?!\d)"""), 2),
      Signal(StoreIds.AMAZON, r("""\bamazon\.com\b|\bamzn\.to/|\ba\.co/"""), 3),
      Signal(StoreIds.AMAZON, r("""\border\s*#?\s*:?\s*\d{3}-\d{7}-\d{7}\b"""), 4),
      Signal(StoreIds.AMAZON, r("""(?<![\d-])\d{3}-\d{7}-\d{7}(?![\d-])"""), 2),
      Signal(StoreIds.SAMS_CLUB, r("""\bsamsclub\.com\b"""), 3),
      Signal(StoreIds.SAMS_CLUB, r("""\bsam'?s\s*club\b|\bsam’s\s*club\b"""), 3),
      Signal(StoreIds.SAMS_CLUB, r("""\bmember'?s\s*mark\b"""), 1),
      Signal(StoreIds.COSTCO, r("""\bcostco\.com\b"""), 3),
      Signal(StoreIds.COSTCO, r("""\bcostco\s*wholesale\b"""), 3),
      Signal(StoreIds.COSTCO, r("""\bcostco\b"""), 1),
      Signal(StoreIds.COSTCO, r("""\bkirkland\s*signature\b"""), 1),
    )

  fun detect(text: String): String? {
    if (text.isBlank()) return null
    val sample = if (text.length > 400_000) text.take(400_000) else text
    val scores = HashMap<String, Int>()
    for (s in SIGNALS) if (s.regex.containsMatchIn(sample)) scores.merge(s.store, s.weight, Int::plus)
    val ranked = scores.entries.sortedByDescending { it.value }
    val best = ranked.firstOrNull() ?: return null
    if (best.value < 2) return null
    val second = ranked.getOrNull(1)?.value ?: 0
    return if (best.value > second) best.key else null
  }
}
