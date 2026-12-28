package com.revanthmukka.pricetrack.domain.insights

/** Where an automatic category came from, strongest first. Stored by name in item_info.categorySource. */
enum class CategorySource { OVERRIDE, COSTCO, LEARNED, DECODER_HIGH, COUPON, DECODER_LOW, OTHER }

/** Everything known about one item number's category. Blank strings count as missing. */
data class CategoryEvidence(
  /** The user's choice (category_overrides). */
  val override: String? = null,
  /** From the Costco.com breadcrumb ([CostcoBreadcrumbs]). */
  val costco: String? = null,
  /** From the item's department ([DepartmentLearner]). */
  val learned: String? = null,
  /** The receipt text decoded ([ReceiptNameDecoder]). */
  val decoded: DecodedName? = null,
  /** A coupon title for the same item number, decoded. */
  val couponDecoded: DecodedName? = null,
  /** The full Costco.com product name decoded ("Jongga Sliced Napa Cabbage Kimchi, 52.9 oz"). */
  val nameDecoded: DecodedName? = null,
)

data class ResolvedCategory(
  val category: String,
  val source: CategorySource,
  val confidence: Double,
)

/**
 * Picks one category, first rung that has an answer wins: the user's override, Costco.com,
 * the learned department, a confident decode of the receipt text, a decoded coupon title,
 * a weak decode of the receipt text, then Other.
 */
object CategoryResolver {
  const val HIGH_CONFIDENCE = 0.7

  private fun String?.present(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

  /** The decode with a category and the highest confidence (earlier wins ties), or null. */
  fun bestDecoded(vararg reads: DecodedName?): DecodedName? =
    reads.filterNotNull().filter { it.category.present() != null && it.category != Categories.OTHER }.maxByOrNull { it.confidence }

  fun resolve(evidence: CategoryEvidence): ResolvedCategory {
    evidence.override.present()?.let { return ResolvedCategory(it, CategorySource.OVERRIDE, 1.0) }
    evidence.costco.present()?.let { return ResolvedCategory(it, CategorySource.COSTCO, 0.95) }
    evidence.learned.present()?.let { return ResolvedCategory(it, CategorySource.LEARNED, 0.85) }
    // The receipt text and the Costco.com name are two reads of the same item: the surer one counts.
    val decoded = bestDecoded(evidence.decoded, evidence.nameDecoded)
    if (decoded != null && decoded.confidence >= HIGH_CONFIDENCE) {
      return ResolvedCategory(decoded.category!!.trim(), CategorySource.DECODER_HIGH, decoded.confidence)
    }
    evidence.couponDecoded?.takeIf { it.category.present() != null }?.let {
      return ResolvedCategory(it.category!!.trim(), CategorySource.COUPON, it.confidence)
    }
    if (decoded != null) return ResolvedCategory(decoded.category!!.trim(), CategorySource.DECODER_LOW, decoded.confidence)
    return ResolvedCategory(Categories.OTHER, CategorySource.OTHER, 0.0)
  }
}

/** One item's vote for what its Costco department sells. */
data class DepartmentVote(
  val department: Int,
  val category: String,
  val source: CategorySource,
  val confidence: Double,
)

/**
 * Learns department to category from items whose category is trustworthy (Costco.com or a
 * confident decode). A department needs [minItems] such votes and one category holding at least
 * [minAgreement] of them; everything else stays unknown, so no department number is ever guessed.
 */
object DepartmentLearner {
  private val trusted = setOf(CategorySource.COSTCO, CategorySource.DECODER_HIGH)

  fun learn(
    votes: List<DepartmentVote>,
    minItems: Int = 3,
    minAgreement: Double = 0.8,
  ): Map<Int, String> =
    votes
      .filter { it.source in trusted && it.category.isNotBlank() && it.category != Categories.OTHER }
      .groupBy { it.department }
      .mapNotNull { (department, list) ->
        if (list.size < minItems) return@mapNotNull null
        val (category, count) = list.groupingBy { it.category.trim() }.eachCount().maxBy { it.value }
        if (count.toDouble() / list.size >= minAgreement) department to category else null
      }.toMap()
}
