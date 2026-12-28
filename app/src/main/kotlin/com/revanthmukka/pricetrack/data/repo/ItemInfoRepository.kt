package com.revanthmukka.pricetrack.data.repo

import android.content.Context
import androidx.core.content.edit
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.ItemInfoEntity
import com.revanthmukka.pricetrack.data.db.ItemSummaryRow
import com.revanthmukka.pricetrack.di.ApplicationScope
import com.revanthmukka.pricetrack.domain.insights.CategoryEvidence
import com.revanthmukka.pricetrack.domain.insights.CategoryResolver
import com.revanthmukka.pricetrack.domain.insights.CategorySource
import com.revanthmukka.pricetrack.domain.insights.CostcoBreadcrumbs
import com.revanthmukka.pricetrack.domain.insights.DepartmentLearner
import com.revanthmukka.pricetrack.domain.insights.DepartmentVote
import com.revanthmukka.pricetrack.domain.insights.ReceiptNameDecoder
import com.revanthmukka.pricetrack.domain.insights.ResolvedCategory
import com.revanthmukka.pricetrack.domain.price.ProductInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** "Improving categories… 120/450". */
data class RecategorizeProgress(
  val done: Int,
  val total: Int,
)

/**
 * Readable names and automatic categories per item number (item_info), filled by the background
 * recategorize pass and by Costco.com lookups. The user's own category stays in category_overrides
 * and always wins when read.
 *
 * Order (see CategoryResolver): Costco.com breadcrumb, a department learned from the user's own
 * confidently named items, a confident decoder result, a coupon title, a weak decoder result, Other.
 */
@Singleton
class ItemInfoRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    @param:ApplicationContext private val context: Context,
    @param:ApplicationScope private val appScope: CoroutineScope,
    private val clock: Clock,
  ) {
    private val _progress = MutableStateFlow<RecategorizeProgress?>(null)
    private val mutex = Mutex()
    private val dao get() = db.itemInfoDao()

    /** Non-null while categories are being improved in the background. */
    val progress: StateFlow<RecategorizeProgress?> = _progress.asStateFlow()

    fun observeInfo(): Flow<Map<String, ItemInfoEntity>> = dao.observeAll().map { list -> list.associateBy { it.itemNumber } }

    /** Once per pipeline version after an upgrade, in the background. */
    fun recategorizeIfNeeded() {
      val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      if (prefs.getInt(KEY_VERSION, 0) >= PIPELINE_VERSION) return
      appScope.launch {
        runCatching { recategorize() }.onSuccess { prefs.edit { putInt(KEY_VERSION, PIPELINE_VERSION) } }
      }
    }

    /** After an import or a lookup: names and categories for new items, in the background. */
    fun recategorizeInBackground() {
      appScope.launch { runCatching { recategorize() } }
    }

    /** Most-bought and highest-spend items not looked up on Costco.com yet (gas and odd numbers skipped). */
    suspend fun nameLookupCandidates(limit: Int): List<String> {
      if (limit <= 0) return emptyList()
      val looked = dao.all().filter { it.lookupStatus.isNotEmpty() }.map { it.itemNumber }.toSet()
      return dao
        .costcoItems()
        .filter { !it.gas && it.itemNumber.length in ITEM_DIGITS && it.itemNumber.all(Char::isDigit) && it.itemNumber !in looked }
        .sortedWith(compareByDescending<ItemSummaryRow> { it.spentCents }.thenByDescending { it.trips })
        .take(limit)
        .map { it.itemNumber }
    }

    /** Saves what Costco.com showed for an item (kept for good; not found is remembered too). */
    suspend fun saveLookup(
      itemNumber: String,
      info: ProductInfo?,
    ) {
      val now = Instant.now(clock)
      val old = dao.get(itemNumber) ?: ItemInfoEntity(itemNumber = itemNumber, updatedAt = now)
      dao.upsertAll(
        listOf(
          old.copy(
            costcoName = info?.name?.takeIf { it.isNotBlank() } ?: old.costcoName,
            costcoBreadcrumb = info?.breadcrumb?.takeIf { it.isNotEmpty() }?.joinToString(CRUMB_SEPARATOR) ?: old.costcoBreadcrumb,
            lookupStatus = if (info != null) FOUND else NOT_FOUND,
            lookedUpAt = now,
            updatedAt = now,
          ),
        ),
      )
    }

    /** Re-resolves every Costco item's readable name and automatic category. */
    suspend fun recategorize() =
      mutex.withLock {
        val items = dao.costcoItems()
        if (items.isEmpty()) return@withLock
        val known = dao.all().associateBy { it.itemNumber }
        val titles = db.dealDao().itemTitles().groupBy({ it.itemNumber }, { it.itemName }).mapValues { (_, v) -> v.maxByOrNull { it.length }.orEmpty() }
        _progress.value = RecategorizeProgress(0, items.size)
        try {
          val plan = plan(items, known, titles)
          val now = Instant.now(clock)
          plan.chunked(CHUNK).forEachIndexed { index, chunk ->
            dao.upsertAll(chunk.map { it.copy(updatedAt = now) })
            _progress.value = RecategorizeProgress(minOf((index + 1) * CHUNK, items.size), items.size)
          }
        } finally {
          _progress.value = null
        }
      }

    companion object {
      const val FOUND = "found"
      const val NOT_FOUND = "not_found"
      private const val PREFS = "item_info"
      private const val KEY_VERSION = "pipeline_version"

      /** Bump when the decoder or the resolver changes, so everyone's items are categorized again. */
      private const val PIPELINE_VERSION = 1
      private const val CRUMB_SEPARATOR = " > "
      private const val CHUNK = 50
      private const val MAX_NAME = 200
      private val ITEM_DIGITS = 4..8

      /**
       * Pure: the item_info rows for [items], from what Costco.com showed ([known]), coupon titles
       * ([titles] by item number), the decoder, and departments learned from the user's own items.
       */
      fun plan(
        items: List<ItemSummaryRow>,
        known: Map<String, ItemInfoEntity>,
        titles: Map<String, String>,
      ): List<ItemInfoEntity> {
        val decoded = items.associate { it.itemNumber to ReceiptNameDecoder.decode(it.description) }
        val costco =
          items.associate { item ->
            item.itemNumber to known[item.itemNumber]?.costcoBreadcrumb?.takeIf { it.isNotBlank() }?.split(CRUMB_SEPARATOR)?.let(CostcoBreadcrumbs::categoryFor)
          }
        val votes =
          items.mapNotNull { item ->
            val dept = item.department ?: return@mapNotNull null
            val fromCostco = costco[item.itemNumber]
            val d = decoded.getValue(item.itemNumber)
            val cat = d.category
            when {
              fromCostco != null -> DepartmentVote(dept, fromCostco, CategorySource.COSTCO, 1.0)
              cat != null && d.confidence >= CategoryResolver.HIGH_CONFIDENCE -> DepartmentVote(dept, cat, CategorySource.DECODER_HIGH, d.confidence)
              else -> null
            }
          }
        val learned = DepartmentLearner.learn(votes)
        return items.map { item ->
          val old = known[item.itemNumber] ?: ItemInfoEntity(itemNumber = item.itemNumber, updatedAt = Instant.EPOCH)
          val title = titles[item.itemNumber].orEmpty()
          val d = decoded.getValue(item.itemNumber)
          val resolved =
            if (item.gas) {
              ResolvedCategory("Gas", CategorySource.COSTCO, 1.0)
            } else {
              CategoryResolver.resolve(
                CategoryEvidence(
                  costco = costco[item.itemNumber],
                  learned = item.department?.let { learned[it] },
                  decoded = d,
                  couponDecoded = title.takeIf { it.isNotBlank() }?.let(ReceiptNameDecoder::decode),
                  nameDecoded = old.costcoName.takeIf { it.isNotBlank() }?.let(ReceiptNameDecoder::decode),
                ),
              )
            }
          old.copy(
            readableName = old.costcoName.ifBlank { title }.ifBlank { d.readable }.take(MAX_NAME),
            category = resolved.category,
            categorySource = resolved.source.name,
            confidence = resolved.confidence,
          )
        }
      }
    }
  }
