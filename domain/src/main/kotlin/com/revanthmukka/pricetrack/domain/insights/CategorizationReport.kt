package com.revanthmukka.pricetrack.domain.insights

import java.util.Locale

/**
 * How well items are categorized, for Insights > Categorization report (filled by the repository).
 * [sourceMix]: item count per item_info.categorySource (COSTCO, NANO, AI, OVERRIDE, LEARNED,
 * DECODER_HIGH, DECODER_LOW, COUPON, OTHER); [unknownPct] 0..100 of items in Needs review;
 * [avgConfidence] 0..1; [lowest]: the least sure items (name, confidence), lowest first.
 */
data class CategorizationReport(
  val sourceMix: Map<String, Int>,
  val unknownPct: Double,
  val avgConfidence: Double,
  val lowest: List<Pair<String, Double>>,
) {
  /** Plain text for Copy (support and bug reports). */
  fun toText(): String =
    buildString {
      appendLine("Price Track categorization report")
      appendLine("Sources:")
      sourceMix.entries.sortedByDescending { it.value }.forEach { (k, v) -> appendLine("  ${k.ifBlank { "none" }}: $v") }
      appendLine(String.format(Locale.US, "Needs review: %.1f%%", unknownPct))
      appendLine(String.format(Locale.US, "Average confidence: %.2f", avgConfidence))
      if (lowest.isNotEmpty()) {
        appendLine("Least sure:")
        lowest.forEach { (name, c) -> appendLine(String.format(Locale.US, "  %.2f  %s", c, name)) }
      }
    }.trimEnd()
}
