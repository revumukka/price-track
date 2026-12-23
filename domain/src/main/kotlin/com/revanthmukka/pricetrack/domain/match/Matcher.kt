package com.revanthmukka.pricetrack.domain.match

import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.text.Keywords
import java.math.BigDecimal
import java.time.LocalDate

data class MatchItem(
  val id: Long,
  val itemNumber: String,
  val description: String,
  val qty: Int,
  val unitPriceCents: Long,
  /** Per-unit instant savings already applied at the register. */
  val instantSavingsCents: Long,
  val purchaseDate: LocalDate,
  val expiresOn: LocalDate,
  /** Deals only ever match purchases from the same store. */
  val store: String = "costco",
) {
  val netUnitCents: Long get() = (unitPriceCents - instantSavingsCents).coerceAtLeast(0)
}

data class MatchDeal(
  val id: Long,
  val itemNumber: String,
  val title: String,
  val promoType: PromoType,
  val discountCents: Long?,
  val promoPriceCents: Long?,
  val promoStart: LocalDate,
  val promoEnd: LocalDate?,
  val quantityLimit: Int?,
  val matchMode: MatchMode,
  val keywords: Set<String>,
  val store: String = "costco",
)

data class ExistingAdjustment(
  val id: Long,
  val itemId: Long,
  val dealId: Long,
  val status: AdjustmentStatus,
)

data class Savings(
  val perUnitCents: Long,
  val totalCents: Long,
  val estimatedSaleCents: Long?,
)

data class PlannedAdjustment(
  /** Null for a new suggestion, else the row to update. */
  val existingId: Long?,
  val itemId: Long,
  val dealId: Long,
  val savings: Savings,
  val status: AdjustmentStatus,
  val matchType: MatchType,
)

data class MatchPlan(
  val upserts: List<PlannedAdjustment>,
  val deleteIds: List<Long>,
  val newlyEligible: Int,
  val newlyExpired: Int,
)

/**
 * Port of `matcher.py` with these fixes:
 *  - no bare 5-digit prefix matching; a prefix match also needs a shared distinctive word,
 *  - amount-off savings are capped at the net unit price actually paid,
 *  - items that already have an ADJUSTED record never get new suggestions,
 *  - stale open suggestions are removed for every match type, not just keyword matches,
 *  - exact BigDecimal cent math throughout.
 */
object Matcher {
  fun computeSavings(
    item: MatchItem,
    deal: MatchDeal,
  ): Savings {
    val perUnit: Long
    val estSale: Long?
    when (deal.promoType) {
      PromoType.FIXED_PRICE -> {
        val promo = deal.promoPriceCents ?: return Savings(0, 0, null)
        perUnit = item.netUnitCents - promo
        estSale = promo
      }
      PromoType.AMOUNT_OFF -> {
        val discount = deal.discountCents ?: return Savings(0, 0, null)
        perUnit = minOf(discount - item.instantSavingsCents, item.netUnitCents)
        estSale = (item.unitPriceCents - discount).coerceAtLeast(0)
      }
    }
    if (perUnit <= 0) return Savings(0, 0, estSale)
    val qualifiedQty = deal.quantityLimit?.takeIf { it > 0 }?.let { minOf(item.qty, it) } ?: item.qty
    val total = Money.toCents(Money.toDecimal(perUnit).multiply(BigDecimal(qualifiedQty)))
    return Savings(perUnit, total, estSale)
  }

  /** Port of `_keyword_matches` for "Item numbers vary" coupon cards. */
  fun keywordMatches(
    item: MatchItem,
    deal: MatchDeal,
  ): Boolean {
    val itemTokens = Keywords.receiptTokens(item.description)
    val keywords = deal.keywords.map { it.lowercase() }.toSet()
    if (itemTokens.intersect(keywords).isEmpty()) return false
    // OCR can leave a SKU inside the title without its "Item" label: a constraint, never proof.
    val numbers = Regex("""\b\d{6,7}\b""").findAll(deal.title).map { it.value }.toList()
    if (numbers.isNotEmpty()) return item.itemNumber in numbers
    for (word in Keywords.titleWords(deal.title)) {
      if (word in Keywords.NON_IDENTIFYING) continue
      // The first identifying word decides. A short word (e.g. "Lee") relies on the overlap above.
      return word in itemTokens && (word.length < 5 || word in keywords)
    }
    return false
  }

  /** A prefix-only item number match is allowed only with a shared distinctive word. */
  fun sharesDistinctiveWord(
    dealTitle: String,
    receiptDescription: String,
  ): Boolean = Keywords.distinctiveWords(dealTitle).intersect(Keywords.distinctiveWords(receiptDescription)).isNotEmpty()

  class DealIndex(
    deals: List<MatchDeal>,
  ) {
    val byItem: Map<String, List<MatchDeal>> =
      deals.filter { it.matchMode == MatchMode.EXACT }.groupBy { it.itemNumber }
    val byPrefix: Map<String, List<MatchDeal>> =
      deals.filter { it.matchMode == MatchMode.EXACT && it.itemNumber.length >= 5 }.groupBy { it.itemNumber.take(5) }
    val keyword: List<MatchDeal> = deals.filter { it.matchMode == MatchMode.KEYWORD }
  }

  /** Tiered candidates: exact, else corroborated prefix, else keyword. */
  fun candidates(
    item: MatchItem,
    index: DealIndex,
  ): List<Pair<MatchDeal, MatchType>> {
    val exact = index.byItem[item.itemNumber].orEmpty()
    if (exact.isNotEmpty()) return exact.map { it to MatchType.EXACT }
    if (item.itemNumber.length >= 5) {
      val prefix =
        index.byPrefix[item.itemNumber.take(5)]
          .orEmpty()
          .filter { it.itemNumber != item.itemNumber && sharesDistinctiveWord(it.title, item.description) }
      if (prefix.isNotEmpty()) return prefix.map { it to MatchType.PREFIX }
    }
    return index.keyword.filter { keywordMatches(item, it) }.map { it to MatchType.KEYWORD }
  }

  fun statusFor(
    item: MatchItem,
    deal: MatchDeal,
    today: LocalDate,
  ): AdjustmentStatus =
    when {
      item.expiresOn.isBefore(today) || (deal.promoEnd != null && deal.promoEnd.isBefore(today)) -> AdjustmentStatus.EXPIRED
      deal.promoStart.isAfter(today) -> AdjustmentStatus.UPCOMING
      else -> AdjustmentStatus.ELIGIBLE
    }

  /** Promo must overlap the purchase_date..expires_on adjustment window. */
  fun overlapsWindow(
    item: MatchItem,
    deal: MatchDeal,
  ): Boolean = !deal.promoStart.isAfter(item.expiresOn) && (deal.promoEnd == null || !deal.promoEnd.isBefore(item.purchaseDate))

  fun plan(
    items: List<MatchItem>,
    deals: List<MatchDeal>,
    existing: List<ExistingAdjustment>,
    today: LocalDate,
    minSavingsCents: Long,
  ): MatchPlan {
    // Deals only match purchases from the same store (a Target price drop never touches a Costco receipt).
    val indexes = deals.groupBy { it.store }.mapValues { DealIndex(it.value) }
    val empty = DealIndex(emptyList())
    val threshold = maxOf(1L, minSavingsCents)
    val existingByKey = existing.associateBy { it.itemId to it.dealId }
    val adjustedItems = existing.filter { it.status == AdjustmentStatus.ADJUSTED }.map { it.itemId }.toSet()
    val touched = HashSet<Long>()
    val upserts = mutableListOf<PlannedAdjustment>()
    var newlyEligible = 0
    var newlyExpired = 0

    for (item in items) {
      if (item.id in adjustedItems) {
        existing.filter { it.itemId == item.id }.forEach { touched += it.id }
        continue
      }
      for ((deal, type) in candidates(item, indexes[item.store] ?: empty)) {
        if (!overlapsWindow(item, deal)) continue
        val savings = computeSavings(item, deal)
        if (savings.totalCents < threshold) continue
        val target = statusFor(item, deal, today)
        val ex = existingByKey[item.id to deal.id]
        if (ex == null) {
          if (target == AdjustmentStatus.EXPIRED) continue // don't clutter new items with dead promos
          upserts += PlannedAdjustment(null, item.id, deal.id, savings, target, type)
          if (target == AdjustmentStatus.ELIGIBLE) newlyEligible++
        } else {
          touched += ex.id
          if (ex.status.isResolved) continue
          if (target == AdjustmentStatus.EXPIRED && ex.status != AdjustmentStatus.EXPIRED) newlyExpired++
          if (target == AdjustmentStatus.ELIGIBLE && ex.status == AdjustmentStatus.UPCOMING) newlyEligible++
          upserts += PlannedAdjustment(ex.id, item.id, deal.id, savings, target, type)
        }
      }
    }
    val deletes = existing.filter { it.id !in touched && !it.status.isResolved }.map { it.id }
    return MatchPlan(upserts, deletes, newlyEligible, newlyExpired)
  }

  /** Ordering for "one best deal per receipt item": eligible first, then exact > prefix > keyword, then savings. */
  val bestComparator: Comparator<Triple<AdjustmentStatus, MatchType, Long>> =
    compareBy<Triple<AdjustmentStatus, MatchType, Long>>(
      { if (it.first == AdjustmentStatus.ELIGIBLE) 0 else 1 },
      { it.second.rank },
      { -it.third },
    )

  fun <T> pickBestPerItem(
    rows: List<T>,
    itemId: (T) -> Long,
    key: (T) -> Triple<AdjustmentStatus, MatchType, Long>,
  ): List<T> =
    rows
      .filter { key(it).first.isOpen }
      .groupBy(itemId)
      .values
      .map { group -> group.minWith { a, b -> bestComparator.compare(key(a), key(b)) } }
}
