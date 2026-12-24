package com.revanthmukka.pricetrack.ui.savings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.refresh.RefreshScope
import com.revanthmukka.pricetrack.domain.savings.ClaimRecord
import com.revanthmukka.pricetrack.domain.savings.MonthTotal
import com.revanthmukka.pricetrack.domain.savings.SavingsStats
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.AnimatedMoney
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.common.PullableFill
import com.revanthmukka.pricetrack.ui.common.RefreshableBox
import com.revanthmukka.pricetrack.ui.common.pretty
import com.revanthmukka.pricetrack.ui.common.rememberHingeAwareGrid
import com.revanthmukka.pricetrack.ui.sync.RefreshViewModel
import com.revanthmukka.pricetrack.ui.theme.AppTheme
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val monthYear = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

/** Below this width the screen stacks into one column (Fold cover screen, pop-up view, split screen). */
private val TwoColumnMinWidth = 600.dp

/** Two columns never stretch wider than this on desktop windows and external displays. */
private val TwoColumnMaxWidth = 1080.dp

/**
 * Money recovered so far: lifetime and this year, the last 12 months as a bar chart, best claims,
 * value per trip and breakdowns by store and member. [onBack] is null when it is a navigation
 * destination (rail or drawer) rather than a screen opened from History.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavingsScreen(
  onBack: (() -> Unit)?,
  viewModel: SavingsViewModel = hiltViewModel(),
  refreshVm: RefreshViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val refreshing by refreshVm.refreshing.collectAsStateWithLifecycle()
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.nav_savings)) },
        navigationIcon = {
          if (onBack != null) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
          }
        },
      )
    },
  ) { padding ->
    RefreshableBox(refreshing = refreshing, onRefresh = { refreshVm.refresh(RefreshScope.HISTORY) }, modifier = Modifier.fillMaxSize().padding(padding)) {
      SavingsContent(state, Modifier.fillMaxSize())
    }
  }
}

/** Stateless body, used by [SavingsScreen] and the layout tests. */
@Composable
fun SavingsContent(
  state: SavingsUiState,
  modifier: Modifier = Modifier,
) {
  val stats = state.stats
  if (stats == null) {
    // Still loading: an empty, scrollable page so a pull still refreshes.
    PullableFill(modifier) {}
    return
  }
  val scroll = rememberScrollState()
  if (stats.isEmpty) {
    Column(modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
      EmptyState(
        illustration = R.drawable.illus_coupon,
        title = stringResource(R.string.savings_empty_title),
        body = stringResource(R.string.savings_empty_body),
      )
    }
    return
  }
  BoxWithConstraints(modifier.fillMaxSize()) {
    val wide = maxWidth >= TwoColumnMinWidth
    Column(Modifier.fillMaxSize().verticalScroll(scroll), horizontalAlignment = Alignment.CenterHorizontally) {
      if (wide) {
        // Keeps each column on its own side of a vertical hinge (Fold in book posture).
        val grid = rememberHingeAwareGrid()
        Row(
          Modifier.widthIn(max = TwoColumnMaxWidth).fillMaxWidth().then(grid.modifier).padding(grid.contentPadding),
          horizontalArrangement = grid.horizontalArrangement,
        ) {
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            TotalsCard(stats)
            MonthlyCard(stats)
          }
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            Breakdowns(state, stats)
          }
        }
      } else {
        Column(
          Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().padding(Spacing.lg),
          verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
          TotalsCard(stats)
          MonthlyCard(stats)
          Breakdowns(state, stats)
        }
      }
    }
  }
}

@Composable
private fun Breakdowns(
  state: SavingsUiState,
  stats: SavingsStats,
) {
  BestClaimsCard(stats.bestClaims)
  SectionCard(stringResource(R.string.savings_by_store)) {
    stats.byStore.forEach { g ->
      BreakdownRow(
        title = Stores.displayName(g.key),
        claims = g.claims,
        cents = g.cents,
        fraction = g.cents.toFloat() / stats.lifetimeCents.coerceAtLeast(1),
      )
    }
  }
  if (state.showMembers) {
    val byId = state.accountsById
    SectionCard(stringResource(R.string.savings_by_member)) {
      stats.byMember.forEach { g ->
        val account = byId[g.key]
        BreakdownRow(
          title = account?.label ?: stringResource(R.string.savings_member_unknown),
          claims = g.claims,
          cents = g.cents,
          fraction = g.cents.toFloat() / stats.lifetimeCents.coerceAtLeast(1),
          account = account,
        )
      }
    }
  }
}

@Composable
private fun TotalsCard(stats: SavingsStats) {
  Surface(
    color = AppTheme.extended.savingsContainer,
    contentColor = AppTheme.extended.onSavingsContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(Spacing.xl)) {
      Column(Modifier.semantics(mergeDescendants = true) {}) {
        Text(stringResource(R.string.savings_lifetime), style = MaterialTheme.typography.titleMedium)
        AnimatedMoney(stats.lifetimeCents, MaterialTheme.typography.displaySmall)
      }
      FlowRow(
        Modifier.fillMaxWidth().padding(top = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
      ) {
        Stat(stringResource(R.string.savings_this_year), Money.format(stats.thisYearCents))
        Stat(
          stringResource(R.string.savings_value_per_trip),
          Money.format(stats.valuePerTripCents),
          pluralStringResource(R.plurals.savings_trips, stats.trips, stats.trips),
        )
      }
    }
  }
}

@Composable
private fun Stat(
  label: String,
  value: String,
  caption: String? = null,
) {
  Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Text(value, style = MaterialTheme.typography.titleLarge.merge(MoneyTextStyle))
    if (caption != null) Text(caption, style = MaterialTheme.typography.bodySmall)
  }
}

@Composable
private fun SectionCard(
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
private fun MonthlyCard(stats: SavingsStats) {
  var showList by rememberSaveable { mutableStateOf(false) }
  SectionCard(
    stringResource(R.string.savings_last_12_months),
    trailing = {
      Text(
        Money.format(stats.last12MonthsCents),
        style = MaterialTheme.typography.titleMedium.merge(MoneyTextStyle),
        color = AppTheme.extended.savings,
      )
    },
  ) {
    val best = stats.bestMonth
    val summary =
      if (best == null) {
        stringResource(R.string.savings_chart_summary_none)
      } else {
        stringResource(R.string.savings_chart_summary, Money.format(stats.last12MonthsCents), best.month.format(monthYear), Money.format(best.cents))
      }
    MonthlyBars(stats.months, summary)
    TextButton(onClick = { showList = !showList }) {
      Text(stringResource(if (showList) R.string.savings_hide_list else R.string.savings_show_list))
    }
    // Text version of the chart (TalkBack, large fonts): newest month first.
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

/** Twelve bars drawn on a Canvas, one per month, with single-letter month labels underneath. */
@Composable
private fun MonthlyBars(
  months: List<MonthTotal>,
  summary: String,
) {
  val barColor = AppTheme.extended.savings
  val zeroColor = MaterialTheme.colorScheme.outlineVariant
  val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val max = months.maxOfOrNull { it.cents }?.coerceAtLeast(1) ?: 1
  Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = summary }) {
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
      val slot = size.width / months.size
      val barWidth = slot * 0.6f
      val radius = CornerRadius(3.dp.toPx())
      months.forEachIndexed { i, m ->
        val height = if (m.cents <= 0) 2.dp.toPx() else maxOf(4.dp.toPx(), size.height * m.cents / max)
        val index = if (rtl) months.size - 1 - i else i
        drawRoundRect(
          color = if (m.cents <= 0) zeroColor else barColor,
          topLeft = Offset(index * slot + (slot - barWidth) / 2, size.height - height),
          size = Size(barWidth, height),
          cornerRadius = radius,
        )
      }
    }
    Row(Modifier.fillMaxWidth().padding(top = Spacing.xs)) {
      months.forEach { m ->
        Text(
          m.month.month.getDisplayName(TextStyle.NARROW, Locale.US),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          textAlign = TextAlign.Center,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun BestClaimsCard(claims: List<ClaimRecord>) {
  SectionCard(stringResource(R.string.savings_best_claims)) {
    claims.forEach { c ->
      Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
          Text(c.itemName, style = MaterialTheme.typography.bodyLarge, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
          Text(
            "${c.date.pretty()} · ${Stores.displayName(c.store)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(Modifier.width(Spacing.sm))
        Text(Money.format(c.refundCents), style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle), color = AppTheme.extended.savings)
      }
    }
  }
}

@Composable
private fun BreakdownRow(
  title: String,
  claims: Int,
  cents: Long,
  fraction: Float,
  account: AccountEntity? = null,
) {
  Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (account != null) {
        AccountAvatar(account)
        Spacer(Modifier.width(Spacing.sm))
      }
      Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
        Text(
          pluralStringResource(R.plurals.savings_claims, claims, claims),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(Modifier.width(Spacing.sm))
      Text(Money.format(cents), style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle))
    }
    // Share of everything recovered, as a thin bar.
    Box(
      Modifier
        .padding(top = Spacing.xs)
        .fillMaxWidth()
        .height(4.dp)
        .clip(RoundedCornerShape(2.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
      Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(AppTheme.extended.savings))
    }
  }
}

/** Two lines for names normally; with large fonts (150% and up) the whole name wraps instead of being cut. */
@Composable
private fun nameLines(): Int = if (LocalDensity.current.fontScale >= 1.5f) Int.MAX_VALUE else 2
