package com.revanthmukka.pricetrack.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.refresh.RefreshScope
import com.revanthmukka.pricetrack.ui.common.AccountChip
import com.revanthmukka.pricetrack.ui.common.AccountFilterRow
import com.revanthmukka.pricetrack.ui.common.AnimatedMoney
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.common.Pill
import com.revanthmukka.pricetrack.ui.common.RefreshableBox
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.common.rememberHingeAwareGrid
import com.revanthmukka.pricetrack.ui.insights.InsightsPane
import com.revanthmukka.pricetrack.ui.sync.RefreshViewModel
import com.revanthmukka.pricetrack.ui.theme.AppTheme
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZoneId
import javax.inject.Inject

data class HistoryUiState(
  val loading: Boolean = true,
  val rows: List<AdjustmentRow> = emptyList(),
  val lifetimeCents: Long = 0,
  val accounts: List<AccountEntity> = emptyList(),
  /** null = all accounts. */
  val accountFilter: Long? = null,
  val filteredOut: Boolean = false,
) {
  val accountsById: Map<Long, AccountEntity> get() = accounts.associateBy { it.id }
  val multipleAccounts: Boolean get() = accounts.size > 1
}

@HiltViewModel
class HistoryViewModel
  @Inject
  constructor(
    private val repo: AdjustmentRepository,
    accounts: AccountRepository,
    private val savedState: SavedStateHandle,
  ) : ViewModel() {
    private val accountFilter = savedState.getStateFlow(KEY_ACCOUNT, ALL)

    fun setAccountFilter(id: Long?) {
      savedState[KEY_ACCOUNT] = id ?: ALL
    }

    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow = messages.receiveAsFlow()

    val state: StateFlow<HistoryUiState> =
      combine(repo.observeHistory(), repo.observeLifetimeSaved(), accounts.observeAccounts(), accountFilter) { all, total, list, raw ->
        val filter = raw.takeIf { it != ALL && list.size > 1 && list.any { a -> a.id == it } }
        val rows = if (filter == null) all else all.filter { it.accountId == filter }
        val lifetime =
          if (filter == null) {
            total
          } else {
            rows.filter { it.status == AdjustmentStatus.ADJUSTED }.sumOf { it.actualRefundCents ?: 0 }
          }
        HistoryUiState(false, rows, lifetime, list, filter, filteredOut = rows.isEmpty() && all.isNotEmpty())
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HistoryUiState())

    fun reopen(row: AdjustmentRow) {
      viewModelScope.launch {
        repo.reopen(row.id)
        messages.send("Reopened ${row.description.take(30)}")
      }
    }

    private companion object {
      const val KEY_ACCOUNT = "account_filter"
      const val ALL = -1L
    }
  }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
  snackbar: SnackbarHostState,
  onOpenSavings: () -> Unit,
  viewModel: HistoryViewModel = hiltViewModel(),
  refreshVm: RefreshViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val refreshing by refreshVm.refreshing.collectAsStateWithLifecycle()
  LaunchedEffect(viewModel) { viewModel.messageFlow.collect { snackbar.showSnackbar(it) } }
  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_history)) }) },
  ) { padding ->
    var tab by rememberSaveable { mutableIntStateOf(TAB_HISTORY) }
    Column(Modifier.fillMaxSize().padding(padding)) {
      HistoryTabs(tab, onSelect = { tab = it })
      RefreshableBox(refreshing = refreshing, onRefresh = { refreshVm.refresh(RefreshScope.HISTORY) }, modifier = Modifier.weight(1f).fillMaxWidth()) {
        if (tab == TAB_INSIGHTS) {
          InsightsPane(snackbar = snackbar, onOpenSavings = onOpenSavings)
        } else {
          HistoryList(state, viewModel, onOpenSavings)
        }
      }
    }
  }
}

const val TAB_HISTORY = 0
const val TAB_INSIGHTS = 1

/** History | Insights, centered and never wider than a phone so the segments stay readable. */
@Composable
fun HistoryTabs(
  selected: Int,
  onSelect: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val labels = listOf(stringResource(R.string.nav_history), stringResource(R.string.insights_tab_insights))
  Box(modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.xs), contentAlignment = Alignment.Center) {
    SingleChoiceSegmentedButtonRow(Modifier.widthIn(max = 480.dp).fillMaxWidth()) {
      labels.forEachIndexed { i, label ->
        SegmentedButton(
          selected = selected == i,
          onClick = { onSelect(i) },
          shape = SegmentedButtonDefaults.itemShape(i, labels.size),
        ) { Text(label, maxLines = 1) }
      }
    }
  }
}

@Composable
private fun HistoryList(
  state: HistoryUiState,
  viewModel: HistoryViewModel,
  onOpenSavings: () -> Unit,
) {
  val grid = rememberHingeAwareGrid()
  LazyVerticalGrid(
    columns = grid.cells,
    modifier = Modifier.fillMaxSize().then(grid.modifier),
    contentPadding = grid.contentPadding,
    horizontalArrangement = grid.horizontalArrangement,
    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
  ) {
    item(span = { GridItemSpan(maxLineSpan) }, key = "total") {
      // The lifetime total opens the Savings screen (chart, best claims, value per trip).
      Surface(
        onClick = onOpenSavings,
        color = AppTheme.extended.savingsContainer,
        contentColor = AppTheme.extended.onSavingsContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(Modifier.padding(Spacing.xl)) {
          Text(stringResource(R.string.lifetime_saved), style = MaterialTheme.typography.titleMedium)
          AnimatedMoney(state.lifetimeCents, MaterialTheme.typography.displaySmall)
          Row(Modifier.padding(top = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.savings_open), style = MaterialTheme.typography.labelLarge)
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
          }
        }
      }
    }
    if (state.multipleAccounts) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "accounts") {
        AccountFilterRow(state.accounts, state.accountFilter, viewModel::setAccountFilter)
      }
    }
    if (state.filteredOut) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "empty-account") {
        EmptyState(
          illustration = R.drawable.illus_tag,
          title = stringResource(R.string.empty_history_account_title),
          body = stringResource(R.string.empty_history_account_body),
          actionLabel = stringResource(R.string.filter_all_accounts),
          onAction = { viewModel.setAccountFilter(null) },
        )
      }
    } else if (!state.loading && state.rows.isEmpty()) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
        EmptyState(
          illustration = R.drawable.illus_tag,
          title = stringResource(R.string.empty_history_title),
          body = stringResource(R.string.empty_history_body),
        )
      }
    }
    items(state.rows, key = { it.id }) { row ->
      HistoryCard(
        row,
        account = if (state.multipleAccounts) state.accountsById[row.accountId] else null,
        onReopen = { viewModel.reopen(row) },
        modifier = Modifier.animateItem(),
      )
    }
  }
}

@Composable
private fun HistoryCard(
  row: AdjustmentRow,
  account: AccountEntity?,
  onReopen: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val adjusted = row.status == AdjustmentStatus.ADJUSTED
  OutlinedCard(modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg)) {
      Row(verticalAlignment = Alignment.Top) {
        Text(row.description, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Pill(
          stringResource(if (adjusted) R.string.status_adjusted else R.string.status_dismissed),
          if (adjusted) AppTheme.extended.savingsContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
          if (adjusted) AppTheme.extended.onSavingsContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Text(
        "#${row.itemNumber} · ${row.purchaseDate.compact()}" +
          (row.resolvedAt?.let { " · " + it.atZone(ZoneId.systemDefault()).toLocalDate().compact() } ?: ""),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (account != null) AccountChip(account, Modifier.padding(top = Spacing.xs))
      when (row.resolvedReason) {
        "detected" -> stringResource(R.string.detected_automatically)
        "returned" -> stringResource(R.string.returned_badge)
        else -> null
      }?.let {
        Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = Spacing.xs))
      }
      Row(Modifier.fillMaxWidth().padding(top = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        Text(
          if (adjusted) {
            stringResource(R.string.refunded_amount, Money.format(row.actualRefundCents ?: 0))
          } else {
            stringResource(R.string.would_have_saved, Money.format(row.totalSavingsCents))
          },
          style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle),
          color = if (adjusted) AppTheme.extended.savings else MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = onReopen) { Text(stringResource(R.string.action_reopen)) }
      }
    }
  }
}
