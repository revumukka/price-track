package com.revanthmukka.pricetrack.ui.adjustments

import android.content.ClipData
import android.view.View
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.DashboardSummary
import com.revanthmukka.pricetrack.data.repo.daysLeft
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.AccountChip
import com.revanthmukka.pricetrack.ui.common.AccountFilterRow
import com.revanthmukka.pricetrack.ui.common.AnimatedMoney
import com.revanthmukka.pricetrack.ui.common.CouponSheet
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.common.LocalShortcuts
import com.revanthmukka.pricetrack.ui.common.Pill
import com.revanthmukka.pricetrack.ui.common.Shortcut
import com.revanthmukka.pricetrack.ui.common.SyncStatusText
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.common.rememberHingeAwareGrid
import com.revanthmukka.pricetrack.ui.theme.AppTheme
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdjustmentsScreen(
  snackbar: SnackbarHostState,
  onOpenSync: () -> Unit,
  onOpenDeals: () -> Unit,
  viewModel: AdjustmentsViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val haptics = LocalHapticFeedback.current
  val clipboard = LocalClipboard.current
  val uriHandler = LocalUriHandler.current
  var adjusting by rememberSaveable { mutableStateOf<Long?>(null) }
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  val undoLabel = stringResource(R.string.action_undo)

  val shortcuts = LocalShortcuts.current
  LaunchedEffect(shortcuts) { shortcuts.events.collect { if (it == Shortcut.REFRESH) viewModel.refresh() } }

  LaunchedEffect(viewModel) {
    viewModel.eventFlow.collect { event ->
      when (event) {
        is AdjustmentsEvent.Resolved -> {
          val result = snackbar.showSnackbar(event.message, actionLabel = undoLabel, duration = SnackbarDuration.Long)
          if (result == SnackbarResult.ActionPerformed) viewModel.undo(event.id)
        }
      }
    }
  }

  val copiedMessage = stringResource(R.string.copied_item_number)
  val onCopy: (String) -> Unit = { number ->
    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    scope.launch {
      clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Costco item number", number)))
      snackbar.showSnackbar(copiedMessage.format(number))
    }
  }

  Scaffold(
    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.app_name)) },
        scrollBehavior = scrollBehavior,
        actions = {
          if (state.syncing) {
            CircularProgressIndicator(modifier = Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
          } else {
            IconButton(onClick = viewModel::refresh) {
              Icon(Icons.Outlined.Sync, contentDescription = stringResource(R.string.action_sync_deals))
            }
          }
        },
      )
    },
  ) { padding ->
    PullToRefreshBox(
      isRefreshing = state.syncing,
      onRefresh = viewModel::refresh,
      modifier = Modifier.fillMaxSize().padding(padding),
    ) {
      AdjustmentsBody(
        state = state,
        tabletop = currentWindowAdaptiveInfoV2().windowPosture.isTabletop,
        onCopy = onCopy,
        onAdjust = { adjusting = it.id },
        onDismiss = {
          haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          viewModel.dismiss(it)
        },
        onOpenUrl = { runCatching { uriHandler.openUri(it) } },
        onOpenSync = onOpenSync,
        onOpenDeals = onOpenDeals,
        onAccountFilter = viewModel::setAccountFilter,
      )
    }
  }

  val target = state.rows.firstOrNull { it.id == adjusting }
  if (target != null) {
    MarkAdjustedDialog(
      row = target,
      onDismiss = { adjusting = null },
      onConfirm = { cents ->
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        viewModel.markAdjusted(target, cents)
        adjusting = null
      },
    )
  }
}

/** Stateless body; in tabletop posture the total sits above the hinge and the list below it. */
@Composable
internal fun AdjustmentsBody(
  state: AdjustmentsUiState,
  tabletop: Boolean,
  onCopy: (String) -> Unit,
  onAdjust: (AdjustmentRow) -> Unit,
  onDismiss: (AdjustmentRow) -> Unit,
  onOpenUrl: (String) -> Unit,
  onOpenSync: () -> Unit,
  onOpenDeals: () -> Unit,
  modifier: Modifier = Modifier,
  onAccountFilter: (Long?) -> Unit = {},
) {
  when {
    state.loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    tabletop ->
      Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
          SummaryCard(state.summary, Modifier.padding(Spacing.lg).widthIn(max = Spacing.contentMaxWidth), state.perAccount)
        }
        AdjustmentGrid(state, Modifier.weight(1f), false, onCopy, onAdjust, onDismiss, onOpenUrl, onOpenSync, onOpenDeals, onAccountFilter)
      }
    else -> AdjustmentGrid(state, modifier.fillMaxSize(), true, onCopy, onAdjust, onDismiss, onOpenUrl, onOpenSync, onOpenDeals, onAccountFilter)
  }
}

@Composable
internal fun AdjustmentGrid(
  state: AdjustmentsUiState,
  modifier: Modifier,
  showSummary: Boolean,
  onCopy: (String) -> Unit,
  onAdjust: (AdjustmentRow) -> Unit,
  onDismiss: (AdjustmentRow) -> Unit,
  onOpenUrl: (String) -> Unit,
  onOpenSync: () -> Unit,
  onOpenDeals: () -> Unit,
  onAccountFilter: (Long?) -> Unit = {},
) {
  val grid = rememberHingeAwareGrid()
  LazyVerticalGrid(
    columns = grid.cells,
    modifier = modifier.then(grid.modifier),
    contentPadding = grid.contentPadding,
    horizontalArrangement = grid.horizontalArrangement,
    verticalArrangement = Arrangement.spacedBy(Spacing.md),
  ) {
    if (showSummary && (state.receiptCount > 0 || state.rows.isNotEmpty())) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "summary") { SummaryCard(state.summary, perAccount = state.perAccount) }
    }
    if (state.multipleAccounts) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "accounts") {
        AccountFilterRow(state.accounts, state.accountFilter, onAccountFilter)
      }
    }
    if (state.rows.isEmpty()) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
        if (state.receiptCount == 0) {
          EmptyState(
            illustration = R.drawable.illus_receipt,
            title = stringResource(R.string.empty_no_receipts_title),
            body = stringResource(R.string.empty_no_receipts_body),
            actionLabel = stringResource(R.string.action_sync_costco),
            onAction = onOpenSync,
          )
        } else {
          EmptyState(
            illustration = R.drawable.illus_tag,
            title = stringResource(R.string.empty_no_matches_title),
            body = stringResource(R.string.empty_no_matches_body),
            actionLabel = stringResource(R.string.action_browse_deals),
            onAction = onOpenDeals,
          )
        }
      }
    } else {
      items(state.rows, key = { it.id }) { row ->
        AdjustmentCard(
          row = row,
          account = if (state.multipleAccounts) state.accountsById[row.accountId] else null,
          today = state.today,
          expiringSoonDays = state.expiringSoonDays,
          onCopy = onCopy,
          onAdjust = { onAdjust(row) },
          onDismiss = { onDismiss(row) },
          onOpenUrl = onOpenUrl,
          modifier = Modifier.animateItem(),
        )
      }
    }
    if (state.syncStatus.lastDealSyncMessage.isNotEmpty()) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "status") {
        SyncStatusText(
          summary = stringResource(R.string.last_deal_sync, state.syncStatus.lastDealSyncMessage),
          details = state.syncStatus.lastDealSyncDetails,
          modifier = Modifier.padding(top = Spacing.sm),
        )
      }
    }
  }
}

@Composable
fun SummaryCard(
  summary: DashboardSummary,
  modifier: Modifier = Modifier,
  perAccount: List<Pair<AccountEntity, Long>> = emptyList(),
) {
  Surface(
    color = MaterialTheme.colorScheme.primaryContainer,
    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    shape = MaterialTheme.shapes.large,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(Modifier.padding(Spacing.xl)) {
      Text(
        stringResource(R.string.ready_to_claim),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
      )
      AnimatedMoney(cents = summary.readyCents, style = MaterialTheme.typography.displayMedium)
      Text(
        pluralStringResource(R.plurals.items_ready, summary.readyCount, summary.readyCount),
        style = MaterialTheme.typography.bodyLarge,
      )
      // Which member card to bring: per-account totals when more than one account has something.
      if (perAccount.size > 1 || (perAccount.size == 1 && perAccount.first().second != summary.readyCents)) {
        Spacer(Modifier.height(Spacing.sm))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
          perAccount.forEach { (account, cents) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
              AccountAvatar(account, size = 20.dp)
              Spacer(Modifier.width(Spacing.xs))
              Text("${account.label} ${Money.format(cents)}", style = MaterialTheme.typography.bodyMedium.merge(MoneyTextStyle))
            }
          }
        }
      }
      if (summary.expiringSoonCount > 0 || summary.upcomingCount > 0) {
        Spacer(Modifier.height(Spacing.md))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
          if (summary.expiringSoonCount > 0) {
            Pill(
              text = pluralStringResource(R.plurals.expiring_soon, summary.expiringSoonCount, summary.expiringSoonCount),
              container = AppTheme.extended.urgentContainer,
              content = AppTheme.extended.onUrgentContainer,
              icon = Icons.Outlined.Schedule,
            )
          }
          if (summary.upcomingCount > 0) {
            Pill(
              text = pluralStringResource(R.plurals.upcoming, summary.upcomingCount, summary.upcomingCount),
              container = MaterialTheme.colorScheme.surface,
              content = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }
    }
  }
}

@Composable
fun AdjustmentCard(
  row: AdjustmentRow,
  today: LocalDate,
  expiringSoonDays: Int,
  onCopy: (String) -> Unit,
  onAdjust: () -> Unit,
  onDismiss: () -> Unit,
  onOpenUrl: (String) -> Unit,
  modifier: Modifier = Modifier,
  account: AccountEntity? = null,
) {
  val daysLeft = row.daysLeft(today)
  val urgent = row.status == AdjustmentStatus.ELIGIBLE && daysLeft <= expiringSoonDays
  val adjustLabel = stringResource(R.string.action_mark_adjusted)
  val dismissLabel = stringResource(R.string.action_dismiss)
  var menuOpen by remember { mutableStateOf(false) }
  var showCoupon by rememberSaveable { mutableStateOf(false) }
  if (showCoupon) {
    CouponSheet(
      title = row.dealTitle,
      details = "${DealSources.label(row.dealSource)} · ${row.promoStart.compact()}–${row.promoEnd?.compact() ?: "?"}",
      ocrText = row.dealOcrText,
      sourceUrl = row.sourceUrl,
      onOpenUrl = onOpenUrl,
      onDismiss = { showCoupon = false },
    )
  }
  ElevatedCard(
    modifier =
      modifier
        .fillMaxWidth()
        .animateContentSize()
        // Right-click (mouse / trackpad) or long-press (touch, S Pen) opens the context menu.
        .pointerInput(row.id) {
          awaitPointerEventScope {
            while (true) {
              val event = awaitPointerEvent(PointerEventPass.Initial)
              if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                event.changes.forEach { it.consume() }
                menuOpen = true
              }
            }
          }
        }.pointerInput(row.id) { detectTapGestures(onLongPress = { menuOpen = true }) }
        .onKeyEvent { e ->
          val isMenuKey = e.key == Key.Menu || (e.key == Key.F10 && e.isShiftPressed)
          if (e.type == KeyEventType.KeyUp && isMenuKey) {
            menuOpen = true
            true
          } else {
            false
          }
        }.semantics {
          customActions =
            listOf(
              CustomAccessibilityAction(adjustLabel) {
                onAdjust()
                true
              },
              CustomAccessibilityAction(dismissLabel) {
                onDismiss()
                true
              },
            )
        },
  ) {
    Column(Modifier.padding(Spacing.lg)) {
      Box {
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
          DropdownMenuItem(
            text = { Text(stringResource(R.string.action_copy_item)) },
            leadingIcon = { Icon(Icons.Outlined.ContentCopy, contentDescription = null) },
            onClick = {
              menuOpen = false
              onCopy(row.itemNumber)
            },
          )
          if (row.status == AdjustmentStatus.ELIGIBLE) {
            DropdownMenuItem(text = { Text(adjustLabel) }, onClick = {
              menuOpen = false
              onAdjust()
            })
          }
          DropdownMenuItem(text = { Text(dismissLabel) }, onClick = {
            menuOpen = false
            onDismiss()
          })
          if (row.sourceUrl.isNotEmpty()) {
            DropdownMenuItem(text = { Text(stringResource(R.string.action_view_coupon)) }, onClick = {
              menuOpen = false
              showCoupon = true
            })
          }
        }
      }
      Row(verticalAlignment = Alignment.Top) {
        Text(
          text = row.description,
          style = MaterialTheme.typography.titleMedium,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(Spacing.sm))
        val daysText =
          when {
            row.status == AdjustmentStatus.UPCOMING -> stringResource(R.string.starts_on, row.promoStart.compact())
            daysLeft <= 0L -> stringResource(R.string.last_day)
            else -> pluralStringResource(R.plurals.days_left, daysLeft.toInt(), daysLeft.toInt())
          }
        Pill(
          text = daysText,
          container = if (urgent) AppTheme.extended.urgentContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
          content = if (urgent) AppTheme.extended.onUrgentContainer else MaterialTheme.colorScheme.onSurfaceVariant,
          icon = Icons.Outlined.Schedule,
        )
      }
      Spacer(Modifier.height(Spacing.xs))
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier
            // Drag the item number out as text (e.g. into Samsung Notes in split screen).
            .dragAndDropSource { _ ->
              DragAndDropTransferData(
                ClipData.newPlainText("Costco item number", row.itemNumber),
                flags = View.DRAG_FLAG_GLOBAL,
              )
            }.clickable(role = Role.Button, onClickLabel = stringResource(R.string.action_copy_item)) { onCopy(row.itemNumber) }
            .padding(vertical = Spacing.xs),
      ) {
        Text("#${row.itemNumber}", style = MaterialTheme.typography.labelLarge.merge(MoneyTextStyle), color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(Spacing.xs))
        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
      }
      Text(
        text = stringResource(R.string.bought_at, row.purchaseDate.compact(), warehouseLabel(row.warehouseName, row.warehouseNumber)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (account != null) {
        AccountChip(account, prefix = stringResource(R.string.bought_with), modifier = Modifier.padding(top = Spacing.xs))
      }
      Spacer(Modifier.height(Spacing.md))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(Money.format(row.netUnitCents), style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle))
        Icon(
          Icons.AutoMirrored.Outlined.ArrowForward,
          contentDescription = stringResource(R.string.cd_now),
          modifier = Modifier.padding(horizontal = Spacing.xs).size(18.dp),
        )
        val sale =
          row.estimatedSaleCents?.let { Money.format(it) }
            ?: if (row.promoType == PromoType.AMOUNT_OFF) "-${Money.format(row.discountCents ?: 0)}" else ""
        Text(sale, style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle))
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
          Text(
            stringResource(R.string.save_amount, Money.format(row.totalSavingsCents)),
            style = MaterialTheme.typography.titleLarge.merge(MoneyTextStyle),
            color = AppTheme.extended.savings,
          )
          if (row.qty > 1) {
            Text(
              stringResource(R.string.per_unit_times, Money.format(row.savingsPerUnitCents), minOf(row.qty, row.quantityLimit ?: row.qty)),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
      Spacer(Modifier.height(Spacing.sm))
      Text(
        text = "${DealSources.label(row.dealSource)}: ${row.dealTitle} · ${row.promoStart.compact()}–${row.promoEnd?.compact() ?: "?"}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        modifier = Modifier.padding(top = Spacing.sm),
      ) {
        row.quantityLimit?.let {
          Pill(stringResource(R.string.limit_n, it), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        }
        if (row.matchType.needsVerification) {
          Pill(
            stringResource(R.string.auto_matched_verify),
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            icon = Icons.Outlined.Info,
          )
        }
      }
      // Wraps onto a second line in narrow cards (cover screen, split screen, large fonts).
      FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
      ) {
        if (row.sourceUrl.isNotEmpty()) {
          TextButton(onClick = { showCoupon = true }) {
            Icon(Icons.Outlined.ImageSearch, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.action_view_coupon), maxLines = 1)
          }
        }
        TextButton(onClick = onDismiss) { Text(dismissLabel, maxLines = 1) }
        FilledTonalButton(onClick = onAdjust, enabled = row.status == AdjustmentStatus.ELIGIBLE) { Text(adjustLabel, maxLines = 1) }
      }
    }
  }
}

fun warehouseLabel(
  name: String,
  number: String,
): String =
  when {
    name.isNotBlank() && number.isNotBlank() -> "$name #$number"
    name.isNotBlank() -> name
    number.isNotBlank() -> "Warehouse #$number"
    else -> "Costco"
  }

@Composable
private fun MarkAdjustedDialog(
  row: AdjustmentRow,
  onDismiss: () -> Unit,
  onConfirm: (Long) -> Unit,
) {
  var text by rememberSaveable { mutableStateOf(Money.plain(row.totalSavingsCents)) }
  val cents = Money.parseCents(text)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.dialog_adjusted_title)) },
    text = {
      Column {
        Text(stringResource(R.string.dialog_adjusted_body, row.description))
        Spacer(Modifier.height(Spacing.md))
        OutlinedTextField(
          value = text,
          onValueChange = { text = it },
          label = { Text(stringResource(R.string.field_refund)) },
          prefix = { Text("$") },
          singleLine = true,
          isError = cents == null || cents < 0,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
      }
    },
    confirmButton = {
      TextButton(enabled = cents != null && cents >= 0, onClick = { cents?.let(onConfirm) }) {
        Text(stringResource(R.string.action_save))
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
