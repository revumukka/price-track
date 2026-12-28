package com.revanthmukka.pricetrack.data.repo

import android.content.Context
import androidx.core.content.edit
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.ItemInfoEntity
import com.revanthmukka.pricetrack.data.db.ItemSummaryRow
import com.revanthmukka.pricetrack.data.db.PurchasedItemRow
import com.revanthmukka.pricetrack.di.ApplicationScope
import com.revanthmukka.pricetrack.domain.insights.CategoryEvidence
import com.revanthmukka.pricetrack.domain.insights.CategoryResolver
import com.revanthmukka.pricetrack.domain.insights.CategorySource
import com.revanthmukka.pricetrack.domain.insights.Correction
import com.revanthmukka.pricetrack.domain.insights.CostcoBreadcrumbs
import com.revanthmukka.pricetrack.domain.insights.DepartmentLearner
import com.revanthmukka.pricetrack.domain.insights.DepartmentVote
import com.revanthmukka.pricetrack.domain.insights.ItemInputs
import com.revanthmukka.pricetrack.domain.insights.ItemUnderstanding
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
    private val nano: com.revanthmukka.pricetrack.data.ai.NanoInterpreter,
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
        "onDeviceAi" to nano.refreshStatus().name,
        "report" to report(info),
      )
    }

    /** Categorization quality: source mix, share needing review, average confidence, the 20 least sure (names cut to 12 chars). */
    private fun report(info: List<ItemInfoEntity>): Map<String, Any> {
      val rows = info.filter { it.category.isNotBlank() }
      val unknown = rows.count { it.category == NEEDS_REVIEW || it.categorySource == CategorySource.OTHER.name }
      return mapOf(
        "unknownPct" to if (rows.isEmpty()) 0.0 else unknown * 100.0 / rows.size,
        "avgConfidence" to if (rows.isEmpty()) 0.0 else rows.sumOf { it.confidence } / rows.size,
        "lowest" to rows.sortedBy { it.confidence }.take(LOWEST).map { "${it.readableName.take(MASK)}: ${"%.2f".format(it.confidence)}" },
      )
    }

    // ---- On-device AI (Gemini Nano): the main interpreter of receipt items ----

    private val nanoPrefs get() = context.getSharedPreferences(NANO_PREFS, Context.MODE_PRIVATE)

    /** Insights asks once "Use on-device AI to sort items?" when the model can be downloaded. */
    val nanoStatus = nano.status
    val nanoDownload = nano.downloadProgress

    fun nanoAsked(): Boolean = nanoPrefs.getBoolean(KEY_NANO_ASKED, false)

    /** "Not now": not asked again. */
    fun dismissNano() = nanoPrefs.edit { putBoolean(KEY_NANO_ASKED, true) }

    suspend fun refreshNano() = nano.refreshStatus()

    fun enableNanoInBackground() {
      appScope.launch { runCatching { enableNano() } }
    }

    /** "Turn on": download the model once, then read every item. */
    suspend fun enableNano() {
      nanoPrefs.edit { putBoolean(KEY_NANO_ASKED, true) }
      if (nano.refreshStatus() == com.revanthmukka.pricetrack.data.ai.NanoStatus.DOWNLOADABLE) nano.download()
      understandWithNano()
    }

    private suspend fun purchased(): List<PurchasedItemRow> = dao.purchasedItems().filter { !it.gas && it.itemNumber.isNotBlank() }

    private fun inputsFor(
      item: PurchasedItemRow,
      info: ItemInfoEntity?,
      title: String,
    ) = ItemInputs(
      itemNumber = item.itemNumber,
      store = item.store,
      storeName = com.revanthmukka.pricetrack.domain.store.Stores.displayName(item.store),
      receiptTexts = listOf(item.description),
      department = item.department,
      siteName = info?.costcoName.orEmpty(),
      breadcrumb = info?.costcoBreadcrumb.orEmpty(),
      couponTitle = title,
      unitPriceCents = item.unitCents,
    )

    /** The user's own category picks, newest last, as (item text, category). */
    private suspend fun corrections(info: Map<String, ItemInfoEntity>): List<Pair<String, String>> {
      val text = purchased().associate { it.itemNumber to it.description }
      return db.categoryDao().all().sortedBy { it.updatedAt }.mapNotNull { o ->
        val name = info[o.itemNumber]?.readableName?.takeIf { it.isNotBlank() } ?: text[o.itemNumber] ?: return@mapNotNull null
        name to o.category
      }
    }

    /**
     * Foreground only (AICore blocks background use): asks the on-device model about items it hasn't
     * seen, or whose inputs changed (a Costco.com name arrived), biggest spend first, a few per prompt.
     * Answers are validated (category from our list, no invented words) and cached by an input
     * fingerprint, so each item is asked once per change. Does nothing when the phone has no model.
     */
    suspend fun understandWithNano(limit: Int = NANO_PER_RUN) {
      if (nano.refreshStatus() != com.revanthmukka.pricetrack.data.ai.NanoStatus.AVAILABLE) return
      val info = dao.all().associateBy { it.itemNumber }
      val titles = db.dealDao().itemTitles().groupBy({ it.itemNumber }, { it.itemName }).mapValues { (_, v) -> v.maxByOrNull { it.length }.orEmpty() }
      val todo =
        purchased()
          .map { inputsFor(it, info[it.itemNumber], titles[it.itemNumber].orEmpty()) to it.spentCents }
          .filter { (inputs, _) -> info[inputs.itemNumber]?.aiInputHash != ItemUnderstanding.inputHash(inputs) }
          .sortedByDescending { it.second }
          .take(limit)
          .map { it.first }
      if (todo.isEmpty()) return
      val examples = corrections(info).map { (t, c) -> Correction(t, c) }
      var changed = false
      for (batch in todo.chunked(NANO_BATCH)) {
        val answers = ask(batch, examples) ?: batch.flatMap { one -> ask(listOf(one), emptyList()).orEmpty().entries.map { it.toPair() } }.toMap()
        val now = Instant.now(clock)
        val rows =
          batch.mapNotNull { inputs ->
            val answer = answers[inputs.itemNumber] ?: return@mapNotNull null
            val decoded = ReceiptNameDecoder.decode(inputs.receiptTexts.first())
            val checked = ItemUnderstanding.reconcile(answer, decoded)
            val old = dao.get(inputs.itemNumber) ?: ItemInfoEntity(itemNumber = inputs.itemNumber, store = inputs.store, updatedAt = now)
            old.copy(
              aiName = checked.name,
              aiCategory = checked.category,
              aiSubcategory = checked.subcategory,
              aiConfidence = checked.confidence,
              aiInputHash = ItemUnderstanding.inputHash(inputs),
              updatedAt = now,
            )
          }
        if (rows.isNotEmpty()) {
          dao.upsertAll(rows)
          changed = true
        }
      }
      if (changed) recategorize()
    }

    private suspend fun ask(
      batch: List<ItemInputs>,
      examples: List<Correction>,
    ): Map<String, com.revanthmukka.pricetrack.domain.insights.Understanding>? =
      nano.generate(ItemUnderstanding.prompt(batch, examples), maxOutputTokens = NANO_TOKENS_PER_ITEM * batch.size)?.let { ItemUnderstanding.parse(it, batch) }

    /** On-device self-test: a fixed synthetic sample, read by the model; "27/30 right" (no network). */
    suspend fun nanoSelfTest(): String {
      if (nano.refreshStatus() != com.revanthmukka.pricetrack.data.ai.NanoStatus.AVAILABLE) return "On-device AI is not available on this phone."
      val sample = ItemUnderstanding.SELF_TEST.mapIndexed { i, (text, _) -> ItemInputs("t$i", "costco", "Costco", listOf(text)) }
      var right = 0
      var answered = 0
      for (batch in sample.chunked(NANO_BATCH)) {
        val answers = ask(batch, emptyList()).orEmpty()
        batch.forEach { inputs ->
          val expected = ItemUnderstanding.SELF_TEST[inputs.itemNumber.drop(1).toInt()].second
          val got = answers[inputs.itemNumber]?.category ?: return@forEach
          answered++
          if (got == expected) right++
        }
      }
      return "$right/${sample.size} right ($answered answered)"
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
        // Every store's items (Costco.com breadcrumbs only exist for Costco ones).
        val all = purchased()
        val storeOf = all.associate { it.itemNumber to it.store }
        val items = all.map { ItemSummaryRow(it.itemNumber, it.description, it.department, it.spentCents, it.trips, it.gas) }
        if (items.isEmpty()) return@withLock
        val known = dao.all().associateBy { it.itemNumber }
        val titles = db.dealDao().itemTitles().groupBy({ it.itemNumber }, { it.itemName }).mapValues { (_, v) -> v.maxByOrNull { it.length }.orEmpty() }
        _progress.value = RecategorizeProgress(0, items.size)
        try {
          val corrected = corrections(known)
          val plan =
            plan(items, known, titles).map { row ->
              val store = storeOf[row.itemNumber] ?: row.store
              withSimilar(withNano(row), corrected).copy(store = store)
            }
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
      private const val PIPELINE_VERSION = 3
      private const val CRUMB_SEPARATOR = " > "
      private const val CHUNK = 50
      private const val MAX_NAME = 200
      private val ITEM_DIGITS = 4..8
      private const val NOT_FOUND_RETRY_DAYS = 30L
      private const val MAX_UNMAPPED = 25
      const val NANO_SOURCE = "NANO"
      const val NEEDS_REVIEW = com.revanthmukka.pricetrack.domain.insights.Categories.NEEDS_REVIEW
      private const val NANO_PER_RUN = 60
      private const val NANO_BATCH = 5
      private const val NANO_TOKENS_PER_ITEM = 90
      private const val NANO_PREFS = "on_device_ai"
      private const val KEY_NANO_ASKED = "asked"
      private const val LOWEST = 20
      private const val MASK = 12
      private const val SIMILAR_CONFIDENCE = 0.8

      /** Rules results the on-device AI outranks when it is sure (never Costco.com's own category). */
      private val NANO_OUTRANKS =
        setOf(CategorySource.LEARNED.name, CategorySource.DECODER_HIGH.name, CategorySource.COUPON.name, CategorySource.DECODER_LOW.name, CategorySource.OTHER.name, "AI")

      /**
       * Precedence after the rules: the store's own breadcrumb stays; otherwise a sure on-device AI
       * answer (confidence >= 0.6, for the current inputs) wins over learned departments and the
       * decoder, and its checked name replaces a decoded one. Nothing sure at all is "Needs review",
       * never a silent Other. (The user's own choice wins on read.)
       */
      fun withNano(row: ItemInfoEntity): ItemInfoEntity {
        val sure = row.aiInputHash.isNotBlank() && row.aiCategory.isNotBlank() && row.aiConfidence >= ItemUnderstanding.MIN_CONFIDENCE
        val withAi =
          if (sure && row.categorySource in NANO_OUTRANKS) {
            row.copy(
              category = row.aiCategory,
              categorySource = NANO_SOURCE,
              confidence = row.aiConfidence,
              readableName = if (row.costcoName.isBlank() && row.aiName.isNotBlank()) row.aiName.take(MAX_NAME) else row.readableName,
            )
          } else {
            row
          }
        return if (withAi.categorySource == CategorySource.OTHER.name) withAi.copy(category = NEEDS_REVIEW) else withAi
      }

      /** A user correction carries to items with nearly the same name, unless Costco.com or the AI is sure. */
      fun withSimilar(
        row: ItemInfoEntity,
        corrected: List<Pair<String, String>>,
      ): ItemInfoEntity {
        if (row.categorySource == CategorySource.COSTCO.name || row.categorySource == NANO_SOURCE) return row
        val category = ItemUnderstanding.similarCorrection(row.readableName, corrected) ?: return row
        return row.copy(category = category, categorySource = CategorySource.LEARNED.name, confidence = SIMILAR_CONFIDENCE)
      }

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
