package com.revanthmukka.pricetrack.ui.insights

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.db.ItemInfoEntity
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.data.repo.InsightsRepository
import com.revanthmukka.pricetrack.data.repo.ItemInfoRepository
import com.revanthmukka.pricetrack.data.repo.RecategorizeProgress
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.Categorizer
import com.revanthmukka.pricetrack.domain.insights.CategoryResolver
import com.revanthmukka.pricetrack.domain.insights.InsightsCsv
import com.revanthmukka.pricetrack.domain.insights.InsightsFilter
import com.revanthmukka.pricetrack.domain.insights.ItemKey
import com.revanthmukka.pricetrack.domain.insights.Period
import com.revanthmukka.pricetrack.domain.insights.PeriodKind
import com.revanthmukka.pricetrack.domain.insights.PriceHistory
import com.revanthmukka.pricetrack.domain.insights.PricePoint
import com.revanthmukka.pricetrack.domain.insights.PurchaseLine
import com.revanthmukka.pricetrack.domain.insights.ReceiptNameDecoder
import com.revanthmukka.pricetrack.domain.insights.RepeatPurchases
import com.revanthmukka.pricetrack.domain.insights.Rhythm
import com.revanthmukka.pricetrack.domain.insights.SpendingStats
import com.revanthmukka.pricetrack.domain.savings.ClaimRecord
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import com.revanthmukka.pricetrack.ui.savings.toClaimRecord
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

data class InsightsUiState(
  /** null while loading. */
  val stats: SpendingStats? = null,
  val accounts: List<AccountEntity> = emptyList(),
  val accountFilter: Long? = null,
  /** Stores with purchases (the store chips show when there are two or more). */
  val stores: List<String> = emptyList(),
  val storeFilter: String? = null,
  val period: Period = Period(),
  val increases: List<PriceHistory> = emptyList(),
  val bestPrices: List<PriceHistory> = emptyList(),
  val rhythms: List<Rhythm> = emptyList(),
  /** Any purchase at all, before filters. */
  val hasPurchases: Boolean = false,
  /** Readable name per item ("Kirkland Signature Ultra Filtered Milk" for "KS ULF MLK"). */
  val names: Map<ItemKey, String> = emptyMap(),
  /** Non-null while categories are being improved in the background. */
  val progress: RecategorizeProgress? = null,
  /** Costco.com lookups of purchased items; shown while some are still pending. */
  val coverage: com.revanthmukka.pricetrack.data.repo.CatalogCoverage? = null,
  /** Items in the filters that need a look: Needs review or a low-confidence guess. */
  val reviewCount: Int = 0,
  /** Non-null shows the on-device AI consent card. */
  val aiConsent: AiConsent? = null,
  /** Non-null offers "Categorization report". */
  val report: com.revanthmukka.pricetrack.domain.insights.CategorizationReport? = null,
) {
  fun nameOf(
    key: ItemKey,
    description: String,
  ): String = names[key] ?: description

  val loading: Boolean get() = stats == null
  val accountsById: Map<Long, AccountEntity> get() = accounts.associateBy { it.id }
  val multipleAccounts: Boolean get() = accounts.size > 1
}

/** One item in detail: every purchase (newest first), prices by day, deals and its category. */
data class ItemDetail(
  val key: ItemKey,
  val itemNumber: String,
  val description: String,
  val category: String,
  val overridden: Boolean,
  val department: Int?,
  val purchases: List<PurchaseLine>,
  val prices: List<PricePoint>,
  val deals: List<DealEntity>,
  /** Readable name; the receipt text ([description]) shows small underneath when it differs. */
  val name: String = description,
  /** "Category from: Costco.com · Confidence: High"; null for Needs review. */
  val origin: CategoryOrigin? = null,
)

/** The consent card: [downloading] is 0..1 while the on-device model downloads. */
data class AiConsent(
  val downloading: Float? = null,
)

/** One item in a category: totals for the filters, and every purchase newest first. */
data class CategoryItem(
  val key: ItemKey,
  val itemNumber: String,
  val description: String,
  val name: String,
  val cents: Long,
  val qty: Int,
  val trips: Int,
  val last: LocalDate,
  val purchases: List<PurchaseLine>,
  /** In Other, Needs review or Review: the category this item probably belongs in (one tap accepts it), or null. */
  val suggestion: String? = null,
  /** The item's category now (it differs from the drill-down's only in Review). */
  val category: String = "",
  val origin: CategoryOrigin? = null,
)

/** A category for the current filters: total, units and its items (most money first). */
data class CategoryDetail(
  val category: String,
  val cents: Long,
  val qty: Int,
  val items: List<CategoryItem>,
)

/** item_info's readable name, else the decoded receipt text, else the receipt text itself. */
fun readableName(
  description: String,
  info: ItemInfoEntity?,
): String = info?.readableName?.takeIf { it.isNotBlank() } ?: ReceiptNameDecoder.decode(description).readable.ifBlank { description }

/** User overrides first, then item_info's category, then the decoded receipt text (see [Categorizer]). */
fun categorizer(
  overrides: Map<String, String>,
  info: Map<String, ItemInfoEntity>,
): Categorizer =
  Categorizer(
    overrides,
    automatic = info.mapValues { it.value.category },
    names = info.mapValues { (_, i) -> i.costcoName.ifBlank { i.readableName } },
    trustedOther = info.values.filter { it.category == Categories.OTHER && it.categorySource == "COSTCO" }.mapTo(HashSet()) { it.itemNumber },
  )

/**
 * Where an item in Other probably belongs: [suggested] (an outside suggestion, e.g. on-device AI)
 * first, else the decoder over its readable name and receipt text. Null without an item number.
 */
fun suggestCategory(
  itemNumber: String,
  name: String,
  description: String,
  suggested: String? = null,
): String? {
  if (itemNumber.isBlank()) return null
  suggested?.trim()?.takeIf { it.isNotEmpty() && it != Categories.OTHER && it != Categories.NEEDS_REVIEW }?.let { return it }
  return CategoryResolver.bestDecoded(ReceiptNameDecoder.decode(name), ReceiptNameDecoder.decode(description))?.category?.takeIf { it != Categories.GAS }
}

/** Member and store filters only apply when there is more than one to pick from. */
private fun effectiveFilter(
  lines: List<PurchaseLine>,
  accounts: List<AccountEntity>,
  requested: InsightsFilter,
): Pair<InsightsFilter, List<String>> {
  val stores = lines.mapTo(LinkedHashSet()) { it.store }.sortedBy { Stores.displayName(it) }
  val filter =
    requested.copy(
      accountId = requested.accountId?.takeIf { id -> accounts.size > 1 && accounts.any { it.id == id } },
      store = requested.store?.takeIf { it in stores && stores.size > 1 },
    )
  return filter to stores
}

/** Pure: the items in [category] for the filters (used by the ViewModel and tests). */

/** Categorization report from item_info: where categories came from, how many need review, how sure, the 20 least sure (names cut to 12). */
fun categorizationReport(rows: Collection<ItemInfoEntity>): com.revanthmukka.pricetrack.domain.insights.CategorizationReport? {
  val known = rows.filter { it.category.isNotBlank() }
  if (known.isEmpty()) return null
  val unknown = known.count { it.category == com.revanthmukka.pricetrack.domain.insights.Categories.NEEDS_REVIEW || it.categorySource == "OTHER" }
  return com.revanthmukka.pricetrack.domain.insights.CategorizationReport(
    sourceMix = known.groupingBy { it.categorySource }.eachCount(),
    unknownPct = unknown * 100.0 / known.size,
    avgConfidence = known.sumOf { it.confidence } / known.size,
    lowest = known.sortedBy { it.confidence }.take(20).map { it.readableName.take(12) to it.confidence },
  )
}

/** The on-device AI's category per item number, offered on Review Other (never applied without a tap there). */
fun aiSuggestions(info: Map<String, ItemInfoEntity>): Map<String, String> =
  info.values.filter { it.aiCategory.isNotBlank() }.associate { it.itemNumber to it.aiCategory }

fun categoryDetail(
  category: String,
  lines: List<PurchaseLine>,
  overrides: Map<String, String>,
  info: Map<String, ItemInfoEntity>,
  accounts: List<AccountEntity>,
  requested: InsightsFilter,
  today: LocalDate,
  suggestions: Map<String, String> = emptyMap(),
): CategoryDetail {
  val (filter, _) = effectiveFilter(lines, accounts, requested)
  val categorize = categorizer(overrides, info)
  val newestFirst = compareByDescending<PurchaseLine> { it.date }.thenByDescending { it.lineId }
  // Items and categories only trust priced lines ($0 "price pending" lines wait in Unpriced).
  val filtered = filter.apply(lines, today).filter { !it.awaitingPrice }
  val inCategory =
    if (category == REVIEW_QUEUE) {
      // An item is reviewed as a whole, from its latest purchase.
      val flagged =
        filtered
          .groupBy { it.key }
          .filterValues { l -> l.maxWith(compareBy<PurchaseLine> { it.date }.thenBy { it.lineId }).let { needsReview(categorize.categorize(it), categoryOrigin(it, categorize.categorize(it), overrides, info)) } }
          .keys
      filtered.filter { it.key in flagged && !it.fuelLine }
    } else {
      filtered.filter { categorize.categorize(it) == category }
    }
  val suggests = category == Categories.OTHER || category == Categories.NEEDS_REVIEW || category == REVIEW_QUEUE
  val items =
    inCategory
      .groupBy { it.key }
      .map { (key, l) ->
        val sorted = l.sortedWith(newestFirst)
        val latest = sorted.first()
        val name = readableName(latest.description, info[latest.itemNumber])
        val current = categorize.categorize(latest)
        CategoryItem(
          key = key,
          itemNumber = latest.itemNumber,
          description = latest.description,
          name = name,
          cents = l.sumOf { it.totalCents },
          qty = l.sumOf { it.qty },
          trips = l.mapTo(HashSet()) { it.receiptId }.size,
          last = latest.date,
          purchases = sorted,
          suggestion = if (suggests) suggestCategory(latest.itemNumber, name, latest.description, suggestions[latest.itemNumber]) else null,
          category = current,
          origin = categoryOrigin(latest, current, overrides, info),
        )
      }.sortedWith(compareByDescending<CategoryItem> { it.cents }.thenBy { it.name })
  return CategoryDetail(category, inCategory.sumOf { it.totalCents }, inCategory.sumOf { it.qty }, items)
}

/** Pure: the Insights state for these inputs (runs on Dispatchers.Default in the ViewModel; used by tests). */
fun insightsState(
  lines: List<PurchaseLine>,
  overrides: Map<String, String>,
  claims: List<ClaimRecord>,
  accounts: List<AccountEntity>,
  requested: InsightsFilter,
  today: LocalDate,
  info: Map<String, ItemInfoEntity> = emptyMap(),
): InsightsUiState {
  val (filter, stores) = effectiveFilter(lines, accounts, requested)
  val categorizer = categorizer(overrides, info)
  val scoped = filter.allTime(lines)
  val histories = RepeatPurchases.priceHistories(scoped.filter { !it.awaitingPrice })
  // Latest description per item, then its readable name.
  val latest = HashMap<ItemKey, PurchaseLine>()
  scoped.forEach { l -> latest.merge(l.key, l) { a, b -> if (compareValuesBy(a, b, { it.date }, { it.lineId }) >= 0) a else b } }
  val inPeriod = filter.apply(lines, today)
  val reviewCount =
    inPeriod
      .filter { !it.fuelLine && !it.awaitingPrice }
      .groupBy { it.key }
      .count { (_, l) ->
        val last = l.maxWith(compareBy<PurchaseLine> { it.date }.thenBy { it.lineId })
        val category = categorizer.categorize(last)
        needsReview(category, categoryOrigin(last, category, overrides, info))
      }
  return InsightsUiState(
    stats = SpendingStats.of(inPeriod, scoped, categorizer::categorize, filter.claims(claims, today), today),
    accounts = accounts,
    accountFilter = filter.accountId,
    stores = stores,
    storeFilter = filter.store,
    period = filter.period,
    increases = RepeatPurchases.biggestIncreases(histories),
    bestPrices = RepeatPurchases.bestPrices(histories),
    rhythms = RepeatPurchases.rhythms(scoped),
    hasPurchases = lines.isNotEmpty(),
    names = latest.mapValues { (_, l) -> readableName(l.description, info[l.itemNumber]) },
    reviewCount = reviewCount,
  )
}

fun itemDetail(
  key: ItemKey,
  lines: List<PurchaseLine>,
  overrides: Map<String, String>,
  deals: List<DealEntity>,
  info: Map<String, ItemInfoEntity> = emptyMap(),
): ItemDetail? {
  val purchases = lines.filter { it.key == key && !it.awaitingPrice }.sortedWith(compareByDescending<PurchaseLine> { it.date }.thenByDescending { it.lineId })
  val latest = purchases.firstOrNull() ?: return null
  val categorizer = categorizer(overrides, info)
  val category = categorizer.categorize(latest)
  val prices =
    purchases
      .groupBy { it.date }
      .map { (date, day) -> PricePoint(date, com.revanthmukka.pricetrack.domain.Money.divide(day.sumOf { it.totalCents }, day.sumOf { it.qty })) }
      .sortedBy { it.date }
  return ItemDetail(
    key = key,
    itemNumber = latest.itemNumber,
    description = latest.description,
    category = category,
    overridden = categorizer.isOverridden(latest.itemNumber, latest.department),
    department = latest.department,
    purchases = purchases,
    prices = prices,
    deals = deals,
    name = readableName(latest.description, info[latest.itemNumber]),
    origin = categoryOrigin(latest, category, overrides, info),
  )
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class InsightsViewModel
  @Inject
  constructor(
    private val repo: InsightsRepository,
    private val itemInfo: ItemInfoRepository,
    adjustments: AdjustmentRepository,
    accountRepo: AccountRepository,
    private val documents: DocumentReader,
    private val clock: Clock,
    private val savedState: SavedStateHandle,
  ) : ViewModel() {
    private val lines = repo.observeLines().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    private val overrides = repo.observeOverrides().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    private val info = itemInfo.observeInfo().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    private val accounts = accountRepo.observeAccounts().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    private val claims =
      adjustments
        .observeHistory()
        .map { rows -> rows.mapNotNull { it.toClaimRecord(clock.zone) } }
        .distinctUntilChanged()

    private val filter =
      combine(
        savedState.getStateFlow(KEY_ACCOUNT, ALL),
        savedState.getStateFlow(KEY_STORE, ""),
        savedState.getStateFlow(KEY_PERIOD, PeriodKind.THREE_MONTHS.name),
        savedState.getStateFlow(KEY_FROM, NONE),
        savedState.getStateFlow(KEY_TO, NONE),
      ) { account, store, kind, from, to ->
        InsightsFilter(
          accountId = account.takeIf { it != ALL },
          store = store.ifEmpty { null },
          period =
            Period(
              runCatching { PeriodKind.valueOf(kind) }.getOrDefault(PeriodKind.THREE_MONTHS),
              from.takeIf { it != NONE }?.let(LocalDate::ofEpochDay),
              to.takeIf { it != NONE }?.let(LocalDate::ofEpochDay),
            ),
        )
      }.distinctUntilChanged()

    private val sources = combine(lines, overrides, info, ::Triple)

    private val aiAsked = kotlinx.coroutines.flow.MutableStateFlow(itemInfo.nanoAsked())

    /** "Use on-device AI to sort items?": shown once when the phone can download the model, and while it downloads. */
    private val aiConsent =
      combine(itemInfo.nanoStatus, itemInfo.nanoDownload, aiAsked) { status, progress, asked ->
        when {
          progress != null -> AiConsent(progress)
          status == com.revanthmukka.pricetrack.data.ai.NanoStatus.DOWNLOADABLE && !asked -> AiConsent(null)
          else -> null
        }
      }

    init {
      viewModelScope.launch { runCatching { itemInfo.refreshNano() } }
    }

    fun enableAi() {
      aiAsked.value = true
      itemInfo.enableNanoInBackground()
    }

    fun dismissAi() {
      aiAsked.value = true
      itemInfo.dismissNano()
    }

    /** Report text plus the on-device self-test (a fixed synthetic sample; no network). */
    suspend fun reportWithSelfTest(text: String): String = text + "\nOn-device AI self-test: " + runCatching { itemInfo.nanoSelfTest() }.getOrDefault("failed")

    val state: StateFlow<InsightsUiState> =
      combine(sources, claims, accounts, filter) { (l, o, i), c, a, f -> insightsState(l, o, c, a, f, LocalDate.now(clock), i) }
        .flowOn(Dispatchers.Default)
        // Progress ticks often, so it joins the finished state instead of recomputing it.
        .combine(itemInfo.progress) { s, p -> s.copy(progress = p) }
        .combine(itemInfo.coverage) { s, c -> s.copy(coverage = c) }
        .combine(aiConsent) { s, c -> s.copy(aiConsent = c) }
        .combine(info) { s, i -> s.copy(report = categorizationReport(i.values)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InsightsUiState())

    private val selectedCategory = savedState.getStateFlow(KEY_CATEGORY, "")

    /** The category drill-down, or null when closed. */
    val category: StateFlow<CategoryDetail?> =
      selectedCategory
        .flatMapLatest { name ->
          if (name.isEmpty()) {
            flowOf(null)
          } else {
            combine(sources, accounts, filter) { (l, o, i), a, f -> categoryDetail(name, l, o, i, a, f, LocalDate.now(clock), aiSuggestions(i)) }.flowOn(Dispatchers.Default)
          }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val selected = savedState.getStateFlow(KEY_ITEM, "")

    val detail: StateFlow<ItemDetail?> =
      selected
        .flatMapLatest { raw ->
          val key = decodeKey(raw) ?: return@flatMapLatest flowOf(null)
          val deals = if (key.id.all { it.isDigit() }) repo.observeDeals(key.id, key.store) else flowOf(emptyList())
          combine(sources, deals) { (l, o, i), d -> itemDetail(key, l, o, d, i) }.flowOn(Dispatchers.Default)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow = messages.receiveAsFlow()

    fun setAccountFilter(id: Long?) {
      savedState[KEY_ACCOUNT] = id ?: ALL
    }

    fun setStoreFilter(store: String?) {
      savedState[KEY_STORE] = store.orEmpty()
    }

    fun setPeriod(period: Period) {
      savedState[KEY_PERIOD] = period.kind.name
      savedState[KEY_FROM] = period.from?.toEpochDay() ?: NONE
      savedState[KEY_TO] = period.to?.toEpochDay() ?: NONE
    }

    fun openItem(key: ItemKey) {
      savedState[KEY_ITEM] = encodeKey(key)
    }

    fun closeItem() {
      savedState[KEY_ITEM] = ""
    }

    fun openCategory(name: String) {
      savedState[KEY_CATEGORY] = name
    }

    fun closeCategory() {
      savedState[KEY_CATEGORY] = ""
    }

    /** Sticks [category] to every item number in [itemNumbers] (category_overrides). */
    fun moveToCategory(
      itemNumbers: Collection<String>,
      category: String,
    ) {
      val numbers = itemNumbers.filter { it.isNotBlank() }.distinct()
      if (numbers.isEmpty()) return
      viewModelScope.launch {
        numbers.forEach { repo.setCategory(it, category) }
        messages.send(if (numbers.size == 1) "Moved 1 item to $category" else "Moved ${numbers.size} items to $category")
      }
    }

    /** Review Other: sticks each suggested category (item number to category) as the user's choice. */
    fun acceptSuggestions(accepted: Map<String, String>) {
      val picks = accepted.filter { (n, c) -> n.isNotBlank() && c.isNotBlank() }
      if (picks.isEmpty()) return
      viewModelScope.launch {
        picks.forEach { (n, c) -> repo.setCategory(n, c) }
        messages.send(if (picks.size == 1) "Moved 1 item to ${picks.values.first()}" else "Sorted ${picks.size} items out of Other")
      }
    }

    /** Sticks [category] to the item number, or to its whole department when [wholeDepartment]. */
    fun setCategory(
      item: ItemDetail,
      category: String,
      wholeDepartment: Boolean,
    ) {
      viewModelScope.launch {
        repo.setCategory(item.itemNumber, category, item.department?.takeIf { wholeDepartment })
        messages.send("${item.name.take(30)}: $category")
      }
    }

    fun resetCategory(item: ItemDetail) {
      viewModelScope.launch { repo.resetCategory(item.itemNumber) }
    }

    fun csvFileName(): String = "price-track-insights-${LocalDate.now(clock)}.csv"

    /** Writes the filtered purchases (period, member, store) as CSV to [uri], picked with the system file picker. */
    fun exportCsv(uri: Uri) {
      viewModelScope.launch {
        val result =
          runCatching {
            val all = lines.first()
            val o = overrides.first()
            val i = info.first()
            val list = accounts.first()
            val s = state.value
            val f = InsightsFilter(s.accountFilter, s.storeFilter, s.period)
            val today = LocalDate.now(clock)
            val (csv, count) =
              withContext(Dispatchers.Default) {
                val chosen = f.apply(all, today)
                val labels = list.associate { it.id to it.label }
                InsightsCsv.build(chosen, categorizer(o, i)::categorize, { labels[it].orEmpty() }, Stores::displayName) to chosen.size
              }
            documents.writeText(uri, csv)
            count
          }
        messages.send(
          result.fold(
            onSuccess = { "Exported $it purchase lines." },
            onFailure = { "Export failed: ${it.message ?: it.javaClass.simpleName}" },
          ),
        )
      }
    }

    private companion object {
      const val KEY_ACCOUNT = "insights_account"
      const val KEY_STORE = "insights_store"
      const val KEY_PERIOD = "insights_period"
      const val KEY_FROM = "insights_from"
      const val KEY_TO = "insights_to"
      const val KEY_ITEM = "insights_item"
      const val KEY_CATEGORY = "insights_category"
      const val ALL = -1L
      const val NONE = Long.MIN_VALUE

      fun encodeKey(key: ItemKey) = "${key.store}\n${key.id}"

      fun decodeKey(raw: String): ItemKey? = raw.split('\n', limit = 2).takeIf { it.size == 2 }?.let { ItemKey(it[0], it[1]) }
    }
  }
