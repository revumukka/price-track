package com.revanthmukka.pricetrack.ui.insights

import com.revanthmukka.pricetrack.data.db.ItemInfoEntity
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.CategoryResolver
import com.revanthmukka.pricetrack.domain.insights.PurchaseLine
import com.revanthmukka.pricetrack.domain.insights.ReceiptNameDecoder

/** Where a category came from, as the user sees it ("Category from: Costco.com"). */
enum class CategoryOriginKind { COSTCO, AI, YOU, LEARNED, RULES }

enum class ConfidenceLevel {
  LOW,
  MEDIUM,
  HIGH,
  ;

  companion object {
    fun of(confidence: Double): ConfidenceLevel =
      when {
        confidence >= 0.8 -> HIGH
        confidence >= REVIEW_BELOW -> MEDIUM
        else -> LOW
      }
  }
}

data class CategoryOrigin(
  val kind: CategoryOriginKind,
  val confidence: Double,
) {
  val level: ConfidenceLevel get() = ConfidenceLevel.of(confidence)
}

/** Items below this confidence (and not the user's own choice) go to Review. */
const val REVIEW_BELOW = 0.6

/** Drill-down key for the Review queue (Needs review plus low-confidence items); never a category. */
const val REVIEW_QUEUE = "@review"

/** item_info.categorySource to what the user sees; null for "nothing found" (OTHER, blank). */
fun originKind(categorySource: String): CategoryOriginKind? =
  when (categorySource) {
    "COSTCO" -> CategoryOriginKind.COSTCO
    "NANO", "AI" -> CategoryOriginKind.AI
    "OVERRIDE" -> CategoryOriginKind.YOU
    "LEARNED" -> CategoryOriginKind.LEARNED
    "DECODER_HIGH", "DECODER_LOW", "COUPON" -> CategoryOriginKind.RULES
    else -> null
  }

/**
 * Why [line] shows [category]: the user's choice (item or department), item_info's source when it
 * produced this category, otherwise the on-phone rules with the decoder's confidence. Null for
 * Needs review.
 */
fun categoryOrigin(
  line: PurchaseLine,
  category: String,
  overrides: Map<String, String>,
  info: Map<String, ItemInfoEntity>,
): CategoryOrigin? {
  if (category == Categories.NEEDS_REVIEW) return null
  val dept = line.department?.let(Categories::departmentKey)
  if ((line.itemNumber.isNotBlank() && line.itemNumber in overrides) || (dept != null && dept in overrides)) return CategoryOrigin(CategoryOriginKind.YOU, 1.0)
  if (line.fuelLine) return CategoryOrigin(CategoryOriginKind.RULES, 1.0)
  val row = info[line.itemNumber]
  if (row != null && row.category == category) {
    originKind(row.categorySource)?.let { kind -> return CategoryOrigin(kind, row.confidence.takeIf { it > 0 } ?: if (kind == CategoryOriginKind.COSTCO) 0.95 else 0.5) }
  }
  val name = row?.let { it.costcoName.ifBlank { it.readableName } }.orEmpty()
  val decoded = CategoryResolver.bestDecoded(ReceiptNameDecoder.decode(line.description), name.takeIf { it.isNotBlank() }?.let(ReceiptNameDecoder::decode))
  // Keyword rules alone (no decode agrees) are a weak guess.
  return CategoryOrigin(CategoryOriginKind.RULES, decoded?.takeIf { it.category == category }?.confidence ?: 0.5)
}

/** Needs review, or a weak automatic guess the user hasn't confirmed. */
fun needsReview(
  category: String,
  origin: CategoryOrigin?,
): Boolean = category == Categories.NEEDS_REVIEW || (origin != null && origin.kind != CategoryOriginKind.YOU && origin.confidence < REVIEW_BELOW)
