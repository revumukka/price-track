package com.revanthmukka.pricetrack.ui.insights

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.ItemKey
import com.revanthmukka.pricetrack.domain.insights.ItemTotal
import com.revanthmukka.pricetrack.domain.insights.Period
import com.revanthmukka.pricetrack.domain.insights.PeriodKind
import com.revanthmukka.pricetrack.domain.insights.PriceHistory
import com.revanthmukka.pricetrack.domain.insights.Rhythm
import com.revanthmukka.pricetrack.domain.insights.SpendingStats
import com.revanthmukka.pricetrack.domain.insights.WarehouseKey
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.AccountFilterRow
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.common.pretty
import com.revanthmukka.pricetrack.ui.common.rememberHingeAwareGrid
import com.revanthmukka.pricetrack.ui.theme.AppTheme
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

/** Below this width Insights stacks into one column (cover screen, pop-up view, split screen). */
private val TwoColumnMinWidth = 600.dp

/** Two columns never stretch wider than this. */
private val TwoColumnMaxWidth = 1080.dp

/** Rows shown before "Show more", and how many more each tap adds. */
private const val PAGE = 5
private const val PAGE_STEP = 10

/** What the Insights body can ask for; defaults keep layout tests short. */
data class InsightsActions(
  val onAccount: (Long?) -> Unit = {},
  val onStore: (String?) -> Unit = {},
  val onPeriod: (Period) -> Unit = {},
  val onOpenItem: (ItemKey) -> Unit = {},
  val onOpenCategory: (String) -> Unit = {},
  val onOpenReview: () -> Unit = {},
  val onEnableAi: () -> Unit = {},
  val onDismissAi: () -> Unit = {},
  val onCopyReport: (String) -> Unit = {},
  val onEditCategory: (ItemKey) -> Unit = {},
  val onOpenSavings: () -> Unit = {},
  val onExport: () -> Unit = {},
)

/** History > Insights with its ViewModel: CSV export, item detail sheet and category picker. */
@Composable
fun InsightsPane(
  snackbar: SnackbarHostState,
  onOpenSavings: () -> Unit,
  modifier: Modifier = Modifier,
  viewModel: InsightsViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val detail by viewModel.detail.collectAsStateWithLifecycle()
  val category by viewModel.category.collectAsStateWithLifecycle()
  val clipboard = LocalClipboard.current
  val scope = rememberCoroutineScope()
  // "sheet" shows the item detail; "category" jumps straight to the category picker (long press).
  var mode by rememberSaveable { mutableStateOf(MODE_SHEET) }
  LaunchedEffect(viewModel) { viewModel.messageFlow.collect { snackbar.showSnackbar(it) } }
  val export =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
      if (uri != null) viewModel.exportCsv(uri)
    }
  InsightsContent(
    state = state,
    actions =
      InsightsActions(
        onAccount = viewModel::setAccountFilter,
        onStore = viewModel::setStoreFilter,
        onPeriod = viewModel::setPeriod,
        onOpenItem = {
          mode = MODE_SHEET
          viewModel.openItem(it)
        },
        onEditCategory = {
          mode = MODE_CATEGORY
          viewModel.openItem(it)
        },
        onOpenCategory = viewModel::openCategory,
        onOpenReview = { viewModel.openCategory(REVIEW_QUEUE) },
        onCopyReport = { text ->
          scope.launch {
            val full = viewModel.reportWithSelfTest(text)
            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Categorization report", full)))
          }
        },
        onEnableAi = viewModel::enableAi,
        onDismissAi = viewModel::dismissAi,
        onOpenSavings = onOpenSavings,
        onExport = { export.launch(viewModel.csvFileName()) },
      ),
    modifier = modifier,
  )
  // The category sheet comes first so an item opened from it stacks on top.
  category?.let { c ->
    CategorySheet(
      detail = c,
      accountsById = state.accountsById,
      showMembers = state.multipleAccounts,
      onDismiss = viewModel::closeCategory,
      onOpenItem = {
        mode = MODE_SHEET
        viewModel.openItem(it)
      },
      onMove = viewModel::moveToCategory,
      onAccept = viewModel::acceptSuggestions,
    )
  }
  val item = detail ?: return
  if (mode == MODE_CATEGORY) {
    CategoryDialog(
      item = item,
      onDismiss = viewModel::closeItem,
      onPick = { category, whole ->
        viewModel.setCategory(item, category, whole)
        viewModel.closeItem()
      },
      onReset = {
        viewModel.resetCategory(item)
        viewModel.closeItem()
      },
    )
  } else {
    ItemDetailSheet(
      item = item,
      accountsById = state.accountsById,
      showMembers = state.multipleAccounts,
      onDismiss = viewModel::closeItem,
      onPickCategory = { category, whole -> viewModel.setCategory(item, category, whole) },
      onResetCategory = { viewModel.resetCategory(item) },
    )
  }
}

private const val MODE_SHEET = "sheet"
private const val MODE_CATEGORY = "category"

/** Stateless Insights body, used by [InsightsPane] and the layout tests. Always scrolls, so a pull refreshes. */
@Composable
fun InsightsContent(
  state: InsightsUiState,
  actions: InsightsActions,
  modifier: Modifier = Modifier,
) {
  val scroll = rememberScrollState()
  BoxWithConstraints(modifier.fillMaxSize()) {
    val wide = maxWidth >= TwoColumnMinWidth
    val viewport = maxHeight
    Column(
      Modifier.fillMaxWidth().verticalScroll(scroll).heightIn(min = viewport),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      val stats = state.stats
      Column(
        Modifier.widthIn(max = if (wide) TwoColumnMaxWidth else Spacing.contentMaxWidth).fillMaxWidth().padding(horizontal = Spacing.lg),
      ) {
        if (state.hasPurchases) Filters(state, actions)
        state.progress?.let { p ->
          Text(
            stringResource(R.string.categories_improving, p.done, p.total),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs),
          )
        }
        state.aiConsent?.let { c ->
          AiConsentCard(visible = true, downloading = c.downloading, onEnable = actions.onEnableAi, onDismiss = actions.onDismissAi, modifier = Modifier.padding(top = Spacing.sm))
        }
        state.coverage?.takeIf { it.pending > 0 && state.hasPurchases }?.let { c ->
          Text(
            stringResource(R.string.items_identifying, c.resolved, c.total),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs),
          )
        }
      }
      when {
        stats == null -> Unit
        !state.hasPurchases ->
          EmptyState(
            illustration = R.drawable.illus_tag,
            title = stringResource(R.string.insights_empty_title),
            body = stringResource(R.string.insights_empty_body),
          )
        stats.isEmpty ->
          EmptyState(
            illustration = R.drawable.illus_tag,
            title = stringResource(R.string.insights_empty_filtered_title),
            body = stringResource(R.string.insights_empty_filtered_body),
          )
        wide -> {
          // Keeps each column on its own side of a vertical hinge (Fold in book posture).
          val grid = rememberHingeAwareGrid()
          Row(
            Modifier.widthIn(max = TwoColumnMaxWidth).fillMaxWidth().then(grid.modifier).padding(grid.contentPadding),
            horizontalArrangement = grid.horizontalArrangement,
          ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.md)) { MoneyCards(state, stats, actions) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.md)) { ItemCards(state, stats, actions) }
          }
        }
        else ->
          Column(
            Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
          ) {
            MoneyCards(state, stats, actions)
            ItemCards(state, stats, actions)
          }
      }
    }
  }
}

@Composable
private fun MoneyCards(
  state: InsightsUiState,
  stats: SpendingStats,
  actions: InsightsActions,
) {
  TotalsCard(stats, actions.onExport)
  if (stats.trips > 0) CategoriesCard(state, stats, actions)
  TrendCard(stats)
  WhereCard(state, stats)
  if (stats.gas.fillUps > 0) GasCard(stats)
  SavingsCard(stats, actions.onOpenSavings)
}

@Composable
private fun ItemCards(
  state: InsightsUiState,
  stats: SpendingStats,
  actions: InsightsActions,
) {
  if (stats.topItems.isNotEmpty()) {
    ItemListCard(stringResource(R.string.insights_top_items), stats.topItems, state, actions) { Money.format(it.cents) }
  }
  if (stats.frequent.isNotEmpty()) {
    ItemListCard(stringResource(R.string.insights_frequent), stats.frequent, state, actions) { pluralStringResource(R.plurals.savings_trips, it.trips, it.trips) }
  }
  if (state.increases.isNotEmpty()) PriceChangeCard(stringResource(R.string.insights_increases), state.increases, best = false, state, actions)
  if (state.bestPrices.isNotEmpty()) PriceChangeCard(stringResource(R.string.insights_best_prices), state.bestPrices, best = true, state, actions)
  if (state.rhythms.isNotEmpty()) RhythmCard(state.rhythms, state, actions)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Filters(
  state: InsightsUiState,
  actions: InsightsActions,
) {
  var picking by rememberSaveable { mutableStateOf(false) }
  Column(Modifier.fillMaxWidth().padding(top = Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
      PeriodKind.entries.forEach { kind ->
        FilterChip(
          selected = state.period.kind == kind,
          onClick = { if (kind == PeriodKind.CUSTOM) picking = true else actions.onPeriod(Period(kind)) },
          label = { Text(periodLabel(kind)) },
        )
      }
    }
    val range = state.period.takeIf { it.kind == PeriodKind.CUSTOM }?.range(LocalDate.MAX)
    if (range != null) {
      Text(
        stringResource(R.string.insights_range, range.start.pretty(), range.endInclusive.pretty()),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (state.multipleAccounts) AccountFilterRow(state.accounts, state.accountFilter, actions.onAccount)
    if (state.stores.size > 1) {
      Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        FilterChip(selected = state.storeFilter == null, onClick = { actions.onStore(null) }, label = { Text(stringResource(R.string.filter_all_stores)) })
        state.stores.forEach { id ->
          FilterChip(selected = state.storeFilter == id, onClick = { actions.onStore(id) }, label = { Text(Stores.displayName(id), maxLines = 1) }, leadingIcon = { com.revanthmukka.pricetrack.ui.common.StoreIcon(id, size = 18.dp, name = "") })
        }
      }
    }
  }
  if (picking) {
    val picker =
      rememberDateRangePickerState(
        initialSelectedStartDateMillis = state.period.from?.toUtcMillis(),
        initialSelectedEndDateMillis = state.period.to?.toUtcMillis(),
      )
    DatePickerDialog(
      onDismissRequest = { picking = false },
      confirmButton = {
        val start = picker.selectedStartDateMillis
        TextButton(
          enabled = start != null,
          onClick = {
            val from = start!!.toLocalDate()
            val to = picker.selectedEndDateMillis?.toLocalDate() ?: from
            actions.onPeriod(Period(PeriodKind.CUSTOM, from, to))
            picking = false
          },
        ) { Text(stringResource(R.string.action_ok)) }
      },
      dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.action_cancel)) } },
    ) {
      DateRangePicker(picker, Modifier.weight(1f), title = { Text(stringResource(R.string.insights_pick_dates), Modifier.padding(start = Spacing.xl, top = Spacing.lg)) })
    }
  }
}

private fun LocalDate.toUtcMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@Composable
private fun periodLabel(kind: PeriodKind): String =
  stringResource(
    when (kind) {
      PeriodKind.THIS_MONTH -> R.string.insights_period_month
      PeriodKind.THREE_MONTHS -> R.string.insights_period_3_months
      PeriodKind.THIS_YEAR -> R.string.insights_period_year
      PeriodKind.ALL_TIME -> R.string.insights_period_all
      PeriodKind.CUSTOM -> R.string.insights_period_custom
    },
  )

@Composable
private fun TotalsCard(
  stats: SpendingStats,
  onExport: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(Spacing.xl)) {
      Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(stringResource(R.string.insights_spent), style = MaterialTheme.typography.titleMedium)
        Text(Money.format(stats.totalCents), style = MaterialTheme.typography.displaySmall.merge(MoneyTextStyle))
        if (stats.gas.cents > 0) Text(stringResource(R.string.insights_plus_gas, Money.format(stats.gas.cents)), style = MaterialTheme.typography.bodySmall)
      }
      FlowRow(
        Modifier.fillMaxWidth().padding(top = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
      ) {
        Stat(stringResource(R.string.insights_trips), stats.trips.toString())
        Stat(stringResource(R.string.insights_avg_basket), Money.format(stats.avgBasketCents))
      }
      TextButton(onClick = onExport, modifier = Modifier.padding(top = Spacing.xs)) {
        Icon(Icons.Outlined.FileDownload, contentDescription = null)
        Spacer(Modifier.width(Spacing.sm))
        Text(stringResource(R.string.insights_export))
      }
    }
  }
}

@Composable
private fun Stat(
  label: String,
  value: String,
) {
  Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Text(value, style = MaterialTheme.typography.titleLarge.merge(MoneyTextStyle))
  }
}

@Composable
internal fun SectionCard(
  title: String,
  modifier: Modifier = Modifier,
  trailing: (@Composable () -> Unit)? = null,
  content: @Composable () -> Unit,
) {
  OutlinedCard(modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
      FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
      ) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        trailing?.invoke()
      }
      content()
    }
  }
}

@Composable
private fun CategoriesCard(
  state: InsightsUiState,
  stats: SpendingStats,
  actions: InsightsActions,
) {
  val onOpen = actions.onOpenCategory
  var reporting by rememberSaveable { mutableStateOf(false) }
  val slices = stats.categories
  val top = slices.first()
  val total = stats.totalCents.coerceAtLeast(1)
  val summary = stringResource(R.string.insights_categories_summary, top.key, Money.format(top.cents), percent(top.cents, total))
  var shown by rememberSaveable { mutableIntStateOf(PAGE) }
  SectionCard(
    stringResource(R.string.insights_categories),
    trailing =
      if (state.reviewCount > 0) {
        { TextButton(onClick = actions.onOpenReview) { Text(stringResource(R.string.categories_review_entry, state.reviewCount)) } }
      } else {
        null
      },
  ) {
    // Unpriced (trip totals not yet split into items) is gray and opens nothing.
    val gray = MaterialTheme.colorScheme.outline
    val colors = slices.mapIndexed { i, s -> if (s.key == Categories.UNPRICED) gray else sliceColor(i) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
      Donut(slices.map { it.cents }, summary, onSlice = { i -> slices[i].key.takeIf { it != Categories.UNPRICED }?.let(onOpen) }, colors = colors)
    }
    // The accessible version of the chart: every category, biggest first.
    slices.take(shown).forEachIndexed { i, s ->
      ShareRow(
        title = s.key,
        caption = pluralStringResource(R.plurals.insights_units, s.count, s.count),
        cents = s.cents,
        fraction = s.cents.toFloat() / total,
        color = colors[i],
        dot = true,
        onClick = if (s.key == Categories.UNPRICED) null else ({ onOpen(s.key) }),
      )
    }
    ShowMore(slices.size, shown) { shown += PAGE_STEP }
    UnpricedNote(stats)
    state.report?.let { r ->
      TextButton(onClick = { reporting = true }) { Text(stringResource(R.string.categories_report)) }
      if (reporting) CategorizationReportDialog(r, onCopy = actions.onCopyReport, onDismiss = { reporting = false })
    }
  }
}

/** "3 items waiting for prices": their lines are $0 until the store posts prices, so item lists skip them. */
@Composable
private fun UnpricedNote(stats: SpendingStats) {
  val n = stats.unpricedItems
  if (n <= 0) return
  Text(
    pluralStringResource(R.plurals.insights_unpriced_note, n, n),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

private fun percent(
  part: Long,
  total: Long,
): Int = if (total <= 0) 0 else Math.round(part * 100.0 / total).toInt()

@Composable
private fun TrendCard(stats: SpendingStats) {
  var showList by rememberSaveable { mutableStateOf(false) }
  SectionCard(
    stringResource(R.string.savings_last_12_months),
    trailing = { Text(Money.format(stats.last12MonthsCents), style = MaterialTheme.typography.titleMedium.merge(MoneyTextStyle)) },
  ) {
    val best = stats.bestMonth
    val summary =
      if (best == null) {
        stringResource(R.string.insights_trend_summary_none)
      } else {
        stringResource(R.string.insights_trend_summary, Money.format(stats.last12MonthsCents), best.month.format(monthYear), Money.format(best.cents))
      }
    MonthBars(stats.months, summary, MaterialTheme.colorScheme.primary)
    TextButton(onClick = { showList = !showList }) {
      Text(stringResource(if (showList) R.string.savings_hide_list else R.string.savings_show_list))
    }
    AnimatedVisibility(showList) {
      Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        stats.months.asReversed().forEach { m ->
          Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Text(m.month.format(monthYear), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(Money.format(m.cents), style = MaterialTheme.typography.bodyMedium.merge(MoneyTextStyle))
          }
        }
      }
    }
  }
}

@Composable
private fun WhereCard(
  state: InsightsUiState,
  stats: SpendingStats,
) {
  if (stats.trips == 0) return
  val total = stats.totalCents.coerceAtLeast(1)
  val color = MaterialTheme.colorScheme.primary
  if (state.multipleAccounts || stats.byMember.size > 1) {
    val byId = state.accountsById
    SectionCard(stringResource(R.string.savings_by_member)) {
      stats.byMember.forEach { s ->
        val account = byId[s.key]
        ShareRow(
          title = account?.label ?: stringResource(R.string.savings_member_unknown),
          caption = pluralStringResource(R.plurals.savings_trips, s.count, s.count),
          cents = s.cents,
          fraction = s.cents.toFloat() / total,
          color = color,
          account = account,
        )
      }
    }
  }
  var shown by rememberSaveable { mutableIntStateOf(PAGE) }
  SectionCard(stringResource(R.string.insights_by_warehouse)) {
    stats.byWarehouse.take(shown).forEach { s ->
      ShareRow(
        title = warehouseLabel(s.key),
        caption = pluralStringResource(R.plurals.savings_trips, s.count, s.count),
        cents = s.cents,
        fraction = s.cents.toFloat() / total,
        color = color,
      )
    }
    ShowMore(stats.byWarehouse.size, shown) { shown += PAGE_STEP }
  }
  if (stats.online.cents > 0 && stats.inStore.cents > 0) {
    SectionCard(stringResource(R.string.insights_online_vs_store)) {
      listOf(stats.inStore to R.string.insights_in_store, stats.online to R.string.insights_online).forEach { (s, label) ->
        ShareRow(
          title = stringResource(label),
          caption = pluralStringResource(R.plurals.savings_trips, s.count, s.count),
          cents = s.cents,
          fraction = s.cents.toFloat() / total,
          color = color,
        )
      }
    }
  }
}

@Composable
private fun warehouseLabel(key: WarehouseKey): String =
  when {
    key.online -> stringResource(R.string.insights_online_store, Stores.displayName(key.store))
    key.name.isBlank() -> Stores.displayName(key.store)
    else -> key.name
  }

@Composable
private fun GasCard(stats: SpendingStats) {
  val gas = stats.gas
  SectionCard(
    stringResource(R.string.insights_gas),
    trailing = { Text(Money.format(gas.cents), style = MaterialTheme.typography.titleMedium.merge(MoneyTextStyle)) },
  ) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
      Stat(stringResource(R.string.insights_fill_ups), gas.fillUps.toString())
      if (gas.gallons > 0) Stat(stringResource(R.string.insights_gallons), String.format(Locale.US, "%.1f", gas.gallons))
      gas.avgPriceMilli?.let { Stat(stringResource(R.string.insights_per_gallon), pricePerGallon(it)) }
    }
  }
}

/** $3.459: fuel prices keep the tenth of a cent. */
private fun pricePerGallon(milli: Long): String =
  NumberFormat
    .getCurrencyInstance(Locale.US)
    .apply {
      minimumFractionDigits = 3
      maximumFractionDigits = 3
    }.format(BigDecimal.valueOf(milli, 3))

@Composable
private fun SavingsCard(
  stats: SpendingStats,
  onOpenSavings: () -> Unit,
) {
  SectionCard(
    stringResource(R.string.nav_savings),
    trailing = {
      Text(Money.format(stats.savingsCents), style = MaterialTheme.typography.titleMedium.merge(MoneyTextStyle), color = AppTheme.extended.savings)
    },
  ) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
      Stat(stringResource(R.string.insights_instant_savings), Money.format(stats.instantSavingsCents))
      Stat(stringResource(R.string.insights_recovered), Money.format(stats.recoveredCents))
    }
    TextButton(onClick = onOpenSavings) {
      Text(stringResource(R.string.savings_open))
      Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
    }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ItemRow(
  key: ItemKey,
  actions: InsightsActions,
  content: @Composable () -> Unit,
) {
  val edit = stringResource(R.string.insights_change_category)
  Box(
    Modifier
      .fillMaxWidth()
      .clip(MaterialTheme.shapes.small)
      .combinedClickable(onLongClickLabel = edit, onLongClick = { actions.onEditCategory(key) }, onClick = { actions.onOpenItem(key) })
      .heightIn(min = 48.dp)
      .padding(vertical = Spacing.xs),
    contentAlignment = Alignment.CenterStart,
  ) { content() }
}

@Composable
private fun ItemListCard(
  title: String,
  items: List<ItemTotal>,
  state: InsightsUiState,
  actions: InsightsActions,
  trailing: @Composable (ItemTotal) -> String,
) {
  var shown by rememberSaveable(title) { mutableIntStateOf(PAGE) }
  SectionCard(title) {
    state.stats?.let { UnpricedNote(it) }
    items.take(shown).forEach { item ->
      ItemRow(item.key, actions) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            val name = state.nameOf(item.key, item.description)
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
            ReceiptText(name, item.description)
            Text(
              stringResource(R.string.insights_item_caption, pluralStringResource(R.plurals.insights_units, item.qty, item.qty), Money.format(item.avgUnitCents)),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Spacer(Modifier.width(Spacing.sm))
          Text(trailing(item), style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle))
        }
      }
    }
    ShowMore(items.size, shown) { shown += PAGE_STEP }
  }
}

@Composable
private fun PriceChangeCard(
  title: String,
  items: List<PriceHistory>,
  best: Boolean,
  state: InsightsUiState,
  actions: InsightsActions,
) {
  var shown by rememberSaveable(title) { mutableIntStateOf(PAGE) }
  val up = MaterialTheme.colorScheme.error
  val good = AppTheme.extended.savings
  SectionCard(title) {
    items.take(shown).forEach { h ->
      ItemRow(h.key, actions) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Column(Modifier.weight(1f)) {
            val name = state.nameOf(h.key, h.description)
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
            ReceiptText(name, h.description)
            Text(
              if (best) {
                stringResource(R.string.insights_best_caption, Money.format(h.lowest.unitCents), h.lowest.date.pretty(), Money.format(h.latest.unitCents))
              } else {
                stringResource(R.string.insights_change_caption, Money.format(h.first.unitCents), Money.format(h.latest.unitCents))
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Spacer(Modifier.width(Spacing.sm))
          Sparkline(h.points, if (best) good else up, Modifier.width(56.dp).height(28.dp))
          Spacer(Modifier.width(Spacing.sm))
          val pct = if (best) -(h.belowLatestPct ?: 0.0) else h.changePct ?: 0.0
          Text(
            String.format(Locale.US, "%+.1f%%", pct),
            style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle),
            color = if (best) good else up,
          )
        }
      }
    }
    ShowMore(items.size, shown) { shown += PAGE_STEP }
  }
}

@Composable
private fun RhythmCard(
  rhythms: List<Rhythm>,
  state: InsightsUiState,
  actions: InsightsActions,
) {
  var shown by rememberSaveable { mutableIntStateOf(PAGE) }
  SectionCard(stringResource(R.string.insights_rhythm)) {
    rhythms.take(shown).forEach { r ->
      ItemRow(r.key, actions) {
        Column(Modifier.fillMaxWidth()) {
          val name = state.nameOf(r.key, r.description)
          Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
          ReceiptText(name, r.description)
          Text(
            pluralStringResource(R.plurals.insights_rhythm_line, r.everyDays, r.everyDays, r.next.compact()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
    ShowMore(rhythms.size, shown) { shown += PAGE_STEP }
  }
}

@Composable
internal fun ShowMore(
  total: Int,
  shown: Int,
  onMore: () -> Unit,
) {
  if (total > shown) TextButton(onClick = onMore) { Text(stringResource(R.string.insights_show_more)) }
}

/** A name, a caption and an amount over a thin bar showing its share. */
@Composable
private fun ShareRow(
  title: String,
  caption: String,
  cents: Long,
  fraction: Float,
  color: Color,
  account: AccountEntity? = null,
  dot: Boolean = false,
  onClick: (() -> Unit)? = null,
) {
  val open = stringResource(R.string.categories_show_items)
  val click = if (onClick == null) Modifier else Modifier.clip(MaterialTheme.shapes.small).clickable(onClickLabel = open, onClick = onClick).heightIn(min = 48.dp)
  Column(Modifier.fillMaxWidth().then(click).semantics(mergeDescendants = true) {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (account != null) {
        AccountAvatar(account)
        Spacer(Modifier.width(Spacing.sm))
      } else if (dot) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(Spacing.sm))
      }
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
        Text(caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Spacer(Modifier.width(Spacing.sm))
      Text(Money.format(cents), style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle))
    }
    ShareBar(fraction, color)
  }
}

@Composable
private fun ShareBar(
  fraction: Float,
  color: Color,
  height: Dp = 4.dp,
) {
  Box(
    Modifier
      .padding(top = Spacing.xs)
      .fillMaxWidth()
      .height(height)
      .clip(RoundedCornerShape(2.dp))
      .background(MaterialTheme.colorScheme.surfaceContainerHighest),
  ) {
    Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height).background(color))
  }
}

/** Two lines for names normally; with large fonts (150% and up) the whole name wraps instead. */
@Composable
internal fun nameLines(): Int = if (LocalDensity.current.fontScale >= 1.5f) Int.MAX_VALUE else 2
