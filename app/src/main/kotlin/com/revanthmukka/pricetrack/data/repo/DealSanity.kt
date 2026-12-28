package com.revanthmukka.pricetrack.data.repo

import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.coupon.DiscountSanity

/**
 * Runs [DiscountSanity] over every stored amount-off deal with all the prices now known for it (book
 * regular price, typed shelf price, Costco.com or warehouse price, the most the user paid for the
 * item). Fixes the amount in place (same id and dedup key, so suggestions stay linked), keeps derived
 * prices consistent, and sets or clears the Check amount mark. Called before every recompute, so a
 * price that arrives later (a Costco.com lookup, a receipt) fixes a misread amount right away.
 * Returns how many deals changed.
 */
internal suspend fun sanitizeDeals(db: AppDatabase): Int {
  val paid = db.receiptDao().maxPaidByItem().associate { it.itemNumber to it.cents }
  var changed = 0
  for (deal in db.dealDao().all()) {
    val fixed = sanitized(deal, paid[deal.itemNumber]) ?: continue
    db.dealDao().update(fixed)
    changed++
  }
  return changed
}

/** The deal with a plausible amount, or null when nothing changes. */
internal fun sanitized(
  deal: DealEntity,
  paidCents: Long?,
): DealEntity? {
  val discount = deal.discountCents
  if (deal.promoType != PromoType.AMOUNT_OFF || discount == null || discount <= 0) return null
  // A regular price computed as final + the (possibly misread) discount says nothing on its own.
  val derivedRegular = deal.finalPriceCents != null && deal.regularPriceCents == deal.finalPriceCents + discount
  val known = listOf(if (derivedRegular) null else deal.regularPriceCents, deal.shelfPriceCents, deal.onlinePriceCents, paidCents)
  val flagged = DealNotes.checkAmount(deal.notes)
  val sane = DiscountSanity.check(discount, known, "${deal.itemName} ${deal.ocrText}", flagged, deal.finalPriceCents)
  val newDiscount = sane.discountCents
  val regular = if (derivedRegular && newDiscount != discount) deal.finalPriceCents!! + newDiscount else deal.regularPriceCents
  val online = deal.onlinePriceCents
  // A Costco.com final we computed (online - discount, or 0) follows the amount; the site's own final stays.
  val computedOnlineFinal = online != null && (deal.onlineFinalCents == null || deal.onlineFinalCents <= 0 || deal.onlineFinalCents == online - discount)
  val onlineFinal = if (computedOnlineFinal && online != null) DiscountSanity.finalOrNull(online, newDiscount) else deal.onlineFinalCents
  val notes =
    when {
      sane.checkAmount && !flagged -> (deal.notes.trim() + " " + DealNotes.CHECK_AMOUNT).trim().take(500)
      !sane.checkAmount && flagged -> deal.notes.replace(DealNotes.CHECK_AMOUNT, "").trim()
      else -> deal.notes
    }
  val fixed = deal.copy(discountCents = newDiscount, regularPriceCents = regular, onlineFinalCents = onlineFinal, notes = notes)
  return fixed.takeIf { it != deal }
}
