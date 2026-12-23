package com.revanthmukka.pricetrack.domain.coupon

/**
 * Turns noisy OCR coupon titles into short, readable names, e.g.
 * "$2 Dawn Platinum Advanced Power 90 ani sza Dishwashing Liquid DAWN. Fresh Rain Scent, 90"
 * -> "Dawn Platinum Advanced Power Dishwashing Liquid Fresh Rain".
 *
 * Rules: strip price/badge fragments ("$2", "$2*", "$A70", "SAVE", "OFF"); drop tokens shorter than
 * three characters (except a count before a unit, as in "3 PACK"); drop short all-lowercase tokens,
 * which are almost always OCR noise on coupon art; drop symbol-only tokens; remove repeated words;
 * cap the result at about 60 characters on a word boundary.
 */
object CouponTitleCleaner {
  const val MAX_LENGTH = 60

  private val leadingFragment =
    Regex("""^(?:SAVE|OFF|[S$]\d{1,4}(?:\.\d{2})?[*?]?|\d{1,4}(?:\.\d{2})?[*?])\s+""", RegexOption.IGNORE_CASE)
  private val unitWords = setOf("pack", "pk", "ct", "count", "oz", "lb", "lbs", "rolls", "pods", "pairs", "pc", "pcs")
  private val edgePunctuation = charArrayOf('.', ',', ';', ':', '|', '*', '®', '™', '"', '\'', '(', ')', '[', ']', '-', '_')

  fun clean(raw: String): String {
    var text = raw.replace(Regex("\\s+"), " ").trim()
    repeat(4) { text = leadingFragment.replace(text, "").trim() }
    val tokens = text.split(' ').map { it.trim(*edgePunctuation) }.filter { it.isNotEmpty() }
    val kept = mutableListOf<String>()
    val seen = HashSet<String>()
    var keepNextUnit = false
    for ((i, token) in tokens.withIndex()) {
      if (keepNextUnit) {
        keepNextUnit = false
        kept += token // the unit after a count, e.g. "11 ct"
        continue
      }
      if (token.startsWith("$")) continue // stray price fragments such as "$A70" or "$2*"
      val letters = token.count { it.isLetter() }
      val alnum = token.count { it.isLetterOrDigit() }
      if (alnum * 2 < token.length) continue // mostly symbols
      val isCount = token.all { it.isDigit() } && tokens.getOrNull(i + 1)?.lowercase()?.trim(*edgePunctuation) in unitWords
      if (token.length < 3 && !isCount) continue
      if (letters == token.length && token.length <= 3 && token.all { it.isLowerCase() }) continue // "ani", "sza"
      val key = token.lowercase()
      if (!isCount && !seen.add(key)) continue
      kept += token
      if (isCount) keepNextUnit = true
    }
    return truncate(kept.joinToString(" "))
  }

  private fun truncate(text: String): String {
    if (text.length <= MAX_LENGTH) return text
    val cut = text.take(MAX_LENGTH + 1)
    val space = cut.lastIndexOf(' ')
    return (if (space > MAX_LENGTH / 2) cut.substring(0, space) else text.take(MAX_LENGTH)).trimEnd()
  }
}
