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

/** "Identifying items… 120/310": purchased Costco items looked up on Costco.com (found or not found) out of all. */
data class CatalogCoverage(
  val total: Int,
  val found: Int,
  val notFound: Int,
) {
  val resolved: Int get() = found + notFound
  val pending: Int get() = (total - resolved).coerceAtLeast(0)
}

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
    private val ai: com.revanthmukka.pricetrack.data.ai.OnDeviceCategorizer,
  ) {
    private val _coverage = MutableStateFlow<CatalogCoverage?>(null)

    /** How many purchased items Costco.com has identified so far (Insights shows it while some are pending). */
    val coverage: StateFlow<CatalogCoverage?> = _coverage.asStateFlow()

    private fun lookable(item: ItemSummaryRow): Boolean = !item.gas && item.itemNumber.length in ITEM_DIGITS && item.itemNumber.all(Char::isDigit)

    suspend fun refreshCoverage(): CatalogCoverage {
      val items = dao.costcoItems().filter(::lookable).map { it.itemNumber }.toSet()
      val info = dao.all().filter { it.itemNumber in items }
      return CatalogCoverage(items.size, info.count { it.lookupStatus == FOUND }, info.count { it.lookupStatus == NOT_FOUND }).also { _coverage.value = it }
    }

    /** Privacy-safe catalog facts for Copy diagnostics: coverage, where categories came from, unmapped Costco.com paths. */
    suspend fun diagnostics(): Map<String, Any> {
      val c = refreshCoverage()
      val info = dao.all()
      val unmapped =
        info
          .mapNotNull { it.costcoBreadcrumb.takeIf { b -> b.isNotBlank() } }
          .filter { CostcoBreadcrumbs.categoryFor(it.split(CRUMB_SEPARATOR)) == null }
          .groupingBy { it }
          .eachCount()
          .entries
          .sortedByDescending { it.value }
          .take(MAX_UNMAPPED)
          .map { it.key }
      return mapOf(
        "items" to c.total,
        "found" to c.found,
        "notFound" to c.notFound,
        "pending" to c.pending,
        "sources" to info.groupingBy { it.categorySource.ifBlank { "none" } }.eachCount(),
        "unmappedBreadcrumbs" to unmapped,
        "onDeviceAi" to ai.available(),
      )
    }

    /**
     * Asks the phone's on-device AI about items the rules left unsure (weak decoder guess or Other),
     * biggest spend first, [limit] per run. Foreground only (AICore blocks background use). Nothing
     * leaves the phone; on phones without the model it does nothing.
     */
    suspend fun classifyWithAi(limit: Int = AI_PER_RUN) {
      if (!ai.available()) return
      val spend = dao.costcoItems().associateBy { it.itemNumber }
      val unsure =
        dao
          .all()
          .filter { it.aiCategory.isBlank() && it.categorySource in AI_SOURCES && spend[it.itemNumber]?.gas == false }
          .sortedByDescending { spend[it.itemNumber]?.spentCents ?: 0 }
          .take(limit)
      if (unsure.isEmpty()) return
      var changed = false
      for (row in unsure) {
        val text = listOf(row.readableName, spend[row.itemNumber]?.description.orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(" / ")
        val answer = ai.categorize(text) ?: continue
        dao.get(row.itemNumber)?.let { dao.upsertAll(listOf(it.copy(aiCategory = answer.category, aiConfidence = answer.probability, updatedAt = Instant.now(clock)))) }
        changed = true
      }
      if (changed) recategorize()
    }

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
      // Found items are kept for good; not found ones are tried again after 30 days.
      val retryBefore = Instant.now(clock).minus(java.time.Duration.ofDays(NOT_FOUND_RETRY_DAYS))
      val looked =
        dao
          .all()
          .filter { it.lookupStatus == FOUND || (it.lookupStatus == NOT_FOUND && it.lookedUpAt?.isAfter(retryBefore) == true) }
          .map { it.itemNumber }
          .toSet()
      return dao
        .costcoItems()
        .filter { lookable(it) && it.itemNumber !in looked }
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
          val plan = plan(items, known, titles).map(::withAi)
          val now = Instant.now(clock)
          plan.chunked(CHUNK).forEachIndexed { index, chunk ->
            dao.upsertAll(chunk.map { it.copy(updatedAt = now) })
            _progress.value = RecategorizeProgress(minOf((index + 1) * CHUNK, items.size), items.size)
          }
        } finally {
          _progress.value = null
        }
        runCatching { refreshCoverage() }
      }

    companion object {
      const val FOUND = "found"
      const val NOT_FOUND = "not_found"
      private const val PREFS = "item_info"
      private const val KEY_VERSION = "pipeline_version"

      /** Bump when the decoder or the resolver changes, so everyone's items are categorized again. */
      private const val PIPELINE_VERSION = 2
      private const val CRUMB_SEPARATOR = " > "
      private const val CHUNK = 50
      private const val MAX_NAME = 200
      private val ITEM_DIGITS = 4..8
      private const val NOT_FOUND_RETRY_DAYS = 30L
      private const val MAX_UNMAPPED = 25
      private const val AI_PER_RUN = 40
      const val AI_SOURCE = "AI"

      /** Results the on-device AI may replace: a weak decoder guess or nothing. */
      private val AI_SOURCES = setOf(CategorySource.DECODER_LOW.name, CategorySource.OTHER.name, AI_SOURCE)

      /**
       * The on-device AI's answer, used only where the rules were unsure (below Costco.com, learned
       * departments, confident decoder results and coupon titles; the user's own choice still wins on read).
       */
      fun withAi(row: ItemInfoEntity): ItemInfoEntity =
        if (row.aiCategory.isNotBlank() && row.categorySource in setOf(CategorySource.DECODER_LOW.name, CategorySource.OTHER.name)) {
          row.copy(category = row.aiCategory, categorySource = AI_SOURCE, confidence = AI_CONFIDENCE)
        } else {
          row
        }

      private const val AI_CONFIDENCE = 0.6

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
