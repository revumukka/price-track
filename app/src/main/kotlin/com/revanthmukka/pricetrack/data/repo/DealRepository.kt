package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.CouponPageEntity
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.domain.DateRange
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import com.revanthmukka.pricetrack.domain.price.PriceCandidate
import com.revanthmukka.pricetrack.domain.store.StoreIds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** deals.onlineStatus values (no schema change: a warehouse price is a status, not a column). */
object OnlineStatus {
  const val FOUND = "found"
  const val WAREHOUSE = "warehouse"
  const val NOT_FOUND = "not_found"
}

internal fun onlineStatusOf(
  found: Boolean,
  warehouse: Boolean,
): String =
  when {
    !found -> OnlineStatus.NOT_FOUND
    warehouse -> OnlineStatus.WAREHOUSE
    else -> OnlineStatus.FOUND
  }

/** An active Costco deal with an exact item number and no printed or typed price: costco.com can fill it in. */
fun DealEntity.wantsCostcoPrice(today: LocalDate): Boolean =
  store == StoreIds.COSTCO &&
    matchMode == MatchMode.EXACT &&
    promoType == PromoType.AMOUNT_OFF &&
    finalPriceCents == null &&
    shelfPriceCents == null &&
    normalizeItemNumber(itemNumber).length >= 4 &&
    (promoEnd == null || !promoEnd.isBefore(today))

/** A deal ready to be stored (from OCR, post text or the manual form). */
data class NewDeal(
  val itemNumber: String,
  val itemName: String,
  val source: String,
  val promoType: PromoType,
  val discountCents: Long?,
  val promoPriceCents: Long?,
  val promoStart: LocalDate,
  val promoEnd: LocalDate?,
  val quantityLimit: Int?,
  val sourceUrl: String = "",
  val notes: String = "",
  val matchMode: MatchMode = MatchMode.EXACT,
  val keywords: List<String> = emptyList(),
  val ocrText: String = "",
  val store: String = StoreIds.COSTCO,
  val regularPriceCents: Long? = null,
  val finalPriceCents: Long? = null,
)

@Singleton
class DealRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val matching: MatchingEngine,
    private val clock: Clock,
  ) {
    private val dao get() = db.dealDao()

    fun observeDeals(): Flow<List<DealEntity>> = dao.observeAll()

    fun observePaid(): Flow<Map<String, Long>> =
      db.receiptDao().observePaid().map { rows -> rows.associate { "${it.store}|${it.itemNumber}" to it.netUnitCents } }

    suspend fun addManual(deal: NewDeal) {
      upsert(deal, Instant.now(clock))
      matching.recompute()
    }

    suspend fun delete(id: Long) {
      dao.delete(id)
      matching.recompute()
    }

    /** Pages already read by the current coupon parser; older pages are read again once. */
    suspend fun scannedPages(postUrl: String): Set<String> = dao.scannedPages(postUrl, CouponPageVersions.CURRENT).toSet()

    /**
     * Costco deals that still need a price: active, an exact item number, no book or shelf price,
     * and not looked up on costco.com in the last week. [ids] limits it to those deals.
     */
    suspend fun needingOnlinePrice(
      today: LocalDate,
      ids: Set<Long>? = null,
      now: Instant = Instant.now(clock),
    ): List<DealEntity> =
      dao
        .all()
        .filter { d ->
          (ids == null || d.id in ids) &&
            d.wantsCostcoPrice(today) &&
            (ids != null || d.onlineCheckedAt == null || d.onlineCheckedAt.isBefore(now.minus(java.time.Duration.ofDays(7))))
        }.sortedBy { it.promoEnd ?: LocalDate.MAX }

    /** Every Costco deal that can get a costco.com price, with its last lookup (the auto lookup policy picks). */
    suspend fun costcoPriceCandidates(today: LocalDate): List<PriceCandidate> =
      dao
        .all()
        .filter { it.wantsCostcoPrice(today) }
        .sortedBy { it.promoEnd ?: LocalDate.MAX }
        .map { PriceCandidate(it.id, it.itemNumber, it.onlineCheckedAt, it.onlinePriceCents != null, it.discountCents) }

    suspend fun saveOnlinePrice(
      dealId: Long,
      onlineCents: Long?,
      finalCents: Long?,
      url: String,
      found: Boolean,
      warehouse: Boolean = false,
    ) = dao.setOnlinePrice(dealId, onlineCents, finalCents, url.take(500), Instant.now(clock), onlineStatusOf(found, warehouse))

    /** The shelf price the user typed for a deal (null clears it). */
    suspend fun setShelfPrice(
      dealId: Long,
      cents: Long?,
    ) = dao.setShelfPrice(dealId, cents)

    suspend fun knownPageRanges(postUrl: String): List<DateRange> =
      dao.pageRanges(postUrl).mapNotNull { r ->
        val s = r.promoStart
        val e = r.promoEnd
        if (s != null && e != null) DateRange(s, e) else null
      }

    /** Stores a page's deals and (optionally) marks the page scanned in ONE transaction. */
    suspend fun savePage(
      page: CouponPageEntity?,
      deals: List<NewDeal>,
    ): Int {
      val now = Instant.now(clock)
      return db.withTransaction {
        deals.forEach { upsert(it, now) }
        page?.let { dao.insertPage(it) }
        deals.size
      }
    }

    suspend fun saveDeals(deals: List<NewDeal>): Int = savePage(null, deals)

    /** Port of `upsert_price_observation` / `upsert_keyword_observation`. */
    private suspend fun upsert(
      deal: NewDeal,
      now: Instant,
    ) {
      val keywordStr =
        deal.keywords
          .map { it.lowercase().trim() }
          .filter { it.length >= 5 }
          .toSortedSet()
          .joinToString(",")
      val itemNumber = if (deal.matchMode == MatchMode.KEYWORD) "VAR" else normalizeItemNumber(deal.itemNumber)
      require(deal.matchMode == MatchMode.KEYWORD || itemNumber.length >= 4) { "Item number must have at least 4 digits." }
      when (deal.promoType) {
        PromoType.AMOUNT_OFF -> require((deal.discountCents ?: 0) > 0) { "Enter the dollar amount off." }
        PromoType.FIXED_PRICE -> require(deal.promoPriceCents != null && deal.promoPriceCents >= 0) { "Enter the sale price." }
      }
      val key = dedupKey(itemNumber, deal, keywordStr)
      val existing = dao.findByDedupKey(key)
      if (existing == null) {
        dao.insert(
          DealEntity(
            store = deal.store,
            itemNumber = itemNumber,
            itemName = deal.itemName.trim().take(200),
            source = deal.source,
            promoType = deal.promoType,
            discountCents = deal.discountCents,
            promoPriceCents = deal.promoPriceCents,
            promoStart = deal.promoStart,
            promoEnd = deal.promoEnd,
            quantityLimit = deal.quantityLimit,
            sourceUrl = deal.sourceUrl.trim(),
            notes = deal.notes.trim().take(500),
            matchMode = deal.matchMode,
            matchKeywords = keywordStr,
            dedupKey = key,
            fetchedAt = now,
            ocrText = deal.ocrText.trim().take(1_000),
            regularPriceCents = deal.regularPriceCents,
            finalPriceCents = deal.finalPriceCents,
          ),
        )
      } else {
        dao.update(
          existing.copy(
            itemName = deal.itemName.trim().ifEmpty { existing.itemName }.take(200),
            sourceUrl = deal.sourceUrl.trim().ifEmpty { existing.sourceUrl },
            notes = deal.notes.trim().ifEmpty { existing.notes }.take(500),
            quantityLimit = deal.quantityLimit ?: existing.quantityLimit,
            ocrText = deal.ocrText.trim().ifEmpty { existing.ocrText }.take(1_000),
            regularPriceCents = deal.regularPriceCents ?: existing.regularPriceCents,
            finalPriceCents = deal.finalPriceCents ?: existing.finalPriceCents,
            fetchedAt = now,
          ),
        )
      }
    }

    private fun dedupKey(
      itemNumber: String,
      deal: NewDeal,
      keywords: String,
    ): String {
      val raw =
        listOf(
          itemNumber,
          deal.store,
          deal.source.lowercase(),
          "ALL",
          deal.promoType.name,
          deal.promoStart.toString(),
          deal.promoEnd?.toString().orEmpty(),
          deal.promoPriceCents?.toString().orEmpty(),
          deal.discountCents?.toString().orEmpty(),
          keywords,
        ).joinToString("|")
      val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
      return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
  }

/**
 * Version of the coupon page reading (OCR cards, dates, prices). Raise it when parsing improves:
 * pages read by an older version are downloaded and read once more, and their deals are updated in
 * place (same ids, so suggestions stay linked).
 */
object CouponPageVersions {
  /** 2 = 2.3.1: YOUR COST / final prices. 3 = 2.5.2: superscript cents ("SAVE $3³⁰" is $3.30, not $330). */
  const val CURRENT = 3
}

/** Marks in a deal's notes. */
object DealNotes {
  /** The SAVE amount may be dollars or superscript cents: the user should look at the scan. */
  const val CHECK_AMOUNT = "[check amount]"

  fun checkAmount(notes: String): Boolean = notes.contains(CHECK_AMOUNT)
}
