package com.revanthmukka.pricetrack.data.repo

import android.util.Log
import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.db.OpenItemRow
import com.revanthmukka.pricetrack.data.net.BlockedException
import com.revanthmukka.pricetrack.data.net.HttpFetcher
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.price.BestBuyApi
import com.revanthmukka.pricetrack.domain.price.PriceExtractor
import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.PriceSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

data class PriceCheckResult(
  val checked: Int = 0,
  val drops: Int = 0,
  /** Items the store blocked (or that had no readable price); the user can tap to check them. */
  val needsTapCheck: Int = 0,
  val blockedHosts: Set<String> = emptySet(),
)

/** Price statuses stored on each item. */
object PriceStatus {
  const val OK = "OK"
  const val BLOCKED = "BLOCKED"
  const val NO_PRICE = "NO_PRICE"
  const val UNSUPPORTED = "UNSUPPORTED"
  const val NEEDS_KEY = "NEEDS_KEY"
}

/**
 * Checks today's price of items still inside their claim window: Best Buy through its official API
 * (with the user's key), other stores with one polite page request per item. A refusal (403, 429,
 * challenge page) stops all requests to that host and backs off; the items are queued for "tap to
 * check", where the user opens the page themselves. Nothing here tries to get around a block.
 */
@Singleton
class PriceCheckService
  @Inject
  constructor(
    private val db: AppDatabase,
    private val http: HttpFetcher,
    private val settings: SettingsRepository,
    private val stores: StoreRepository,
    private val matching: MatchingEngine,
    private val clock: Clock,
  ) {
    private val mutex = Mutex()

    fun observeNeedsCheck(today: LocalDate): Flow<List<OpenItemRow>> = db.receiptDao().observeNeedsCheck(today)

    suspend fun runBackground(): PriceCheckResult =
      mutex.withLock {
        val prefs = settings.current()
        if (!prefs.priceChecks) return@withLock PriceCheckResult()
        val now = Instant.now(clock)
        val today = LocalDate.now(clock)
        val setups = stores.setups().associateBy { it.id }
        val backoff = settings.hostBackoff().filterValues { it.isAfter(now) }.toMutableMap()
        val candidates =
          db
            .receiptDao()
            .openItems(today)
            .filter { setups[it.store]?.enabled != false }
            .filter { setups[it.store]?.policy?.priceSource != PriceSource.COUPON_BOOK }
            .filter { it.lastPriceAt == null || Duration.between(it.lastPriceAt, now) >= MIN_RECHECK }
            .take(MAX_PER_RUN)
        var checked = 0
        var drops = 0
        val blocked = mutableSetOf<String>()
        for ((index, item) in candidates.withIndex()) {
          val source = setups[item.store]?.policy?.priceSource ?: PriceSource.PRODUCT_PAGE
          try {
            val cents =
              when (source) {
                PriceSource.BEST_BUY_API -> bestBuyPrice(item, prefs.bestBuyApiKey)
                else -> pagePrice(item, backoff)
              }
            if (cents != null) {
              checked++
              if (recordInternal(item, cents, "check")) drops++
            }
          } catch (e: CancellationException) {
            throw e
          } catch (e: BlockedException) {
            val until = now.plusSeconds((e.retryAfterSeconds ?: DEFAULT_BACKOFF_S).coerceIn(MIN_BACKOFF_S, MAX_BACKOFF_S))
            backoff[e.host] = until
            blocked += e.host
            settings.setHostBackoff(e.host, until)
            db.receiptDao().setPriceStatus(item.id, PriceStatus.BLOCKED, item.productUrl.isNotBlank())
          } catch (e: IOException) {
            Log.i(TAG, "Price check failed for item ${item.id}: ${e.message}")
          }
          if (index < candidates.lastIndex) delay(REQUEST_GAP_MS)
        }
        if (checked > 0) matching.recompute()
        val needs = db.receiptDao().openItems(today).count { it.needsTapCheck }
        PriceCheckResult(checked, drops, needs, blocked)
      }

    /** Best Buy Products API with the user's key; without a key the item is queued for tap to check. */
    private suspend fun bestBuyPrice(
      item: OpenItemRow,
      key: String,
    ): Long? {
      if (key.isBlank()) {
        db.receiptDao().setPriceStatus(item.id, PriceStatus.NEEDS_KEY, item.productUrl.isNotBlank())
        return null
      }
      val url =
        when {
          item.idType == IdTypes.SKU && item.itemNumber.isNotBlank() -> BestBuyApi.skuUrl(item.itemNumber, key)
          item.upc.isNotBlank() -> BestBuyApi.upcUrl(item.upc, key)
          item.idType == IdTypes.UPC -> BestBuyApi.upcUrl(item.itemNumber, key)
          else -> ""
        }
      if (url.isBlank()) {
        db.receiptDao().setPriceStatus(item.id, PriceStatus.UNSUPPORTED, item.productUrl.isNotBlank())
        return null
      }
      val product = BestBuyApi.parse(http.text(url)).firstOrNull()
      if (product == null) {
        db.receiptDao().setPriceStatus(item.id, PriceStatus.NO_PRICE, item.productUrl.isNotBlank())
        return null
      }
      if (item.productUrl.isBlank() && product.url.isNotBlank()) db.receiptDao().setProductUrl(item.id, product.url)
      delay(BEST_BUY_GAP_MS) // stay far below the API's per-second limit
      return product.salePriceCents ?: product.regularPriceCents
    }

    /** One polite request for the product page; a host that refused is skipped until its backoff ends. */
    private suspend fun pagePrice(
      item: OpenItemRow,
      backoff: Map<String, Instant>,
    ): Long? {
      if (item.productUrl.isBlank()) {
        db.receiptDao().setPriceStatus(item.id, PriceStatus.UNSUPPORTED, false)
        return null
      }
      val host = runCatching { URI(item.productUrl).host }.getOrNull().orEmpty()
      if (backoff.containsKey(host)) {
        db.receiptDao().setPriceStatus(item.id, PriceStatus.BLOCKED, true)
        return null
      }
      val price = PriceExtractor.extract(http.text(item.productUrl))
      if (price == null) {
        db.receiptDao().setPriceStatus(item.id, PriceStatus.NO_PRICE, true)
        return null
      }
      return price.cents
    }

    /**
     * Saves a price the user saw on the store's page ("tap to check") or that a check returned, then
     * re-matches. Returns true when it is lower than what was paid.
     */
    suspend fun record(
      itemId: Long,
      cents: Long,
      source: String,
    ): Boolean {
      val item = db.receiptDao().openItem(itemId) ?: return false
      val dropped = recordInternal(item, cents, source)
      matching.recompute()
      return dropped
    }

    private suspend fun recordInternal(
      item: OpenItemRow,
      cents: Long,
      source: String,
    ): Boolean {
      val now = Instant.now(clock)
      val today = LocalDate.now(clock)
      val productKey = item.itemNumber.ifBlank { item.upc.ifBlank { "item${item.id}" } }
      val key = "price:${item.store}:$productKey"
      db.withTransaction {
        db.receiptDao().setPrice(item.id, cents, now)
        val dao = db.dealDao()
        val existing = dao.findByDedupKey(key)
        val deal =
          DealEntity(
            id = existing?.id ?: 0,
            store = item.store,
            itemNumber = productKey,
            itemName = item.description,
            source = SOURCE_PRICE_CHECK,
            promoType = PromoType.FIXED_PRICE,
            discountCents = null,
            promoPriceCents = cents,
            promoStart = if (existing != null && existing.promoPriceCents == cents) existing.promoStart else today,
            promoEnd = null,
            quantityLimit = null,
            sourceUrl = item.productUrl,
            notes = if (source == "tap") "Price you checked on the store page" else "Automatic price check",
            matchMode = MatchMode.EXACT,
            matchKeywords = "",
            dedupKey = key,
            fetchedAt = now,
            finalPriceCents = cents,
            regularPriceCents = existing?.regularPriceCents,
          )
        if (existing == null) dao.insert(deal) else dao.update(deal)
      }
      return cents < item.netUnitCents
    }

    companion object {
      const val SOURCE_PRICE_CHECK = com.revanthmukka.pricetrack.domain.DealSources.PRICE_CHECK
      private const val TAG = "PriceCheck"
      private const val MAX_PER_RUN = 15
      private val MIN_RECHECK: Duration = Duration.ofHours(20)
      private const val REQUEST_GAP_MS = 2_000L
      private const val BEST_BUY_GAP_MS = 400L
      private const val DEFAULT_BACKOFF_S = 6L * 60 * 60
      private const val MIN_BACKOFF_S = 30L * 60
      private const val MAX_BACKOFF_S = 24L * 60 * 60
    }
  }
