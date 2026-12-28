package com.revanthmukka.pricetrack.ui.adjustments

import android.content.ClipData
import android.view.View
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.AssignmentReturn
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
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
import com.revanthmukka.pricetrack.domain.refresh.RefreshScope
import com.revanthmukka.pricetrack.domain.store.AdjustmentKind
import com.revanthmukka.pricetrack.domain.store.StorePolicy
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.AccountChip
import com.revanthmukka.pricetrack.ui.common.AccountFilterRow
import com.revanthmukka.pricetrack.ui.common.AnimatedMoney
import com.revanthmukka.pricetrack.ui.common.CouponSheet
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.common.LocalShortcuts
import com.revanthmukka.pricetrack.ui.common.Pill
import com.revanthmukka.pricetrack.ui.common.PullableFill
import com.revanthmukka.pricetrack.ui.common.RefreshableBox
import com.revanthmukka.pricetrack.ui.common.Shortcut
import com.revanthmukka.pricetrack.ui.common.SyncStatusText
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.common.rememberHingeAwareGrid
import com.revanthmukka.pricetrack.ui.members.isUntouchedDefault
import com.revanthmukka.pricetrack.ui.sync.RefreshViewModel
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
  onOpenCheckQueue: () -> Unit = {},
  onAddPurchase: () -> Unit = {},
  onShowCard: () -> Unit = {},
  onOpenSettings: () -> Unit = {},
  onAddMembers: () -> Unit = {},
  topBanner: @Composable () -> Unit = {},
  onSyncMember: (Long) -> Unit = {},
  onShowMemberCard: (Long) -> Unit = {},
  onShowBarcode: (value: String, title: String, subtitle: String) -> Unit = { _, _, _ -> },
  viewModel: AdjustmentsViewModel = hiltViewModel(),
  refreshVm: RefreshViewModel = hiltViewModel(),
) {
  val refreshing by refreshVm.refreshing.collectAsStateWithLifecycle()
  val refresh = { refreshVm.refresh(RefreshScope.HOME) }
  var howToClaim by rememberSaveable { mutableStateOf<String?>(null) }
  var checklist by rememberSaveable { mutableStateOf<String?>(null) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val scope = rememberCoroutineScope()
  val haptics = LocalHapticFeedback.current
  val clipboard = LocalClipboard.current
  val uriHandler = LocalUriHandler.current
  var adjusting by rememberSaveable { mutableStateOf<Long?>(null) }
  var reviewing by rememberSaveable { mutableStateOf<Long?>(null) }
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  val undoLabel = stringResource(R.string.action_undo)
  val returnedMessage = stringResource(R.string.marked_returned)
  val resources = androidx.compose.ui.platform.LocalResources.current

  val shortcuts = LocalShortcuts.current
  LaunchedEffect(shortcuts) { shortcuts.events.collect { if (it == Shortcut.REFRESH) refresh() } }

  LaunchedEffect(viewModel) {
    viewModel.eventFlow.collect { event ->
      when (event) {
        is AdjustmentsEvent.Resolved -> {
          val result = snackbar.showSnackbar(event.message, actionLabel = undoLabel, duration = SnackbarDuration.Long)
          if (result == SnackbarResult.ActionPerformed) viewModel.undo(event.id)
        }
        is AdjustmentsEvent.ResolvedMany -> {
          val result =
            snackbar.showSnackbar(
              resources.getQuantityString(R.plurals.moved_to_history, event.ids.size, event.ids.size),
              actionLabel = undoLabel,
              duration = SnackbarDuration.Long,
            )
          if (result == SnackbarResult.ActionPerformed) viewModel.undoMany(event.ids)
        }
        is AdjustmentsEvent.Returned -> {
          val result = snackbar.showSnackbar(returnedMessage, actionLabel = undoLabel, duration = SnackbarDuration.Long)
          if (result == SnackbarResult.ActionPerformed) viewModel.undoReturn(event.itemId)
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
          IconButton(onClick = onShowCard) {
            Icon(Icons.Outlined.CreditCard, contentDescription = stringResource(R.string.action_show_card))
          }
          if (refreshing || state.syncing) {
            CircularProgressIndicator(modifier = Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
          } else {
            IconButton(onClick = refresh) {
              Icon(Icons.Outlined.Sync, contentDescription = stringResource(R.string.action_sync_deals))
            }
          }
          IconButton(onClick = onOpenSettings) {
            Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.action_settings))
          }
        },
      )
    },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      topBanner()
      RefreshableBox(
        refreshing = refreshing || state.syncing,
        onRefresh = refresh,
        modifier = Modifier.weight(1f).fillMaxWidth(),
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
          onStoreFilter = viewModel::setStoreFilter,
          onOpenCheckQueue = onOpenCheckQueue,
          onHowToClaim = { howToClaim = it },
          onAddPurchase = onAddPurchase,
          onMarkReturned = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            viewModel.markReturned(it)
          },
          onAddMembers = onAddMembers,
          onReviewRefund = { reviewing = it.id },
          onSyncMember = onSyncMember,
          onConfirmClaimed = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            viewModel.confirmClaimed(it)
          },
          onNotYet = viewModel::notYetClaimed,
          onOpenGroup = { checklist = it },
        )
      }
    }
  }
  howToClaim?.let { store ->
    state.stores[store]?.let { policy -> HowToClaimSheet(policy, onOpenUrl = { runCatching { uriHandler.openUri(it) } }, onDismiss = { howToClaim = null }) }
  }

  state.groups.firstOrNull { it.key == checklist }?.let { group ->
    ClaimChecklistSheet(
      group = group,
      accountsById = state.accountsById,
      onShowCard = onShowMemberCard,
      onShowBarcode = onShowBarcode,
      onCopy = onCopy,
      onOpenUrl = { runCatching { uriHandler.openUri(it) } },
      onMarkClaimed = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        checklist = null
        viewModel.markClaimedMany(it)
      },
      onDismiss = { checklist = null },
    )
  }
  state.rows.firstOrNull { it.id == reviewing }?.let { row ->
    RefundReviewDialog(
      row = row,
      onDismiss = { reviewing = null },
      onPick = { asReturn ->
        reviewing = null
        viewModel.resolveRefund(row, asReturn)
      },
    )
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
  onStoreFilter: (String?) -> Unit = {},
  onOpenCheckQueue: () -> Unit = {},
  onHowToClaim: (String) -> Unit = {},
  onAddPurchase: () -> Unit = {},
  onMarkReturned: (AdjustmentRow) -> Unit = {},
  onAddMembers: () -> Unit = {},
  onReviewRefund: (AdjustmentRow) -> Unit = {},
  onSyncMember: (Long) -> Unit = {},
  onConfirmClaimed: (AdjustmentRow) -> Unit = {},
  onNotYet: (AdjustmentRow) -> Unit = {},
  onOpenGroup: (String) -> Unit = {},
) {
  val extra =
    GridExtras(
      onStoreFilter,
      onOpenCheckQueue,
      onHowToClaim,
      onAddPurchase,
      onMarkReturned,
      onAddMembers,
      onReviewRefund,
      onSyncMember,
      onConfirmClaimed,
      onNotYet,
      onOpenGroup,
    )
  when {
    state.loading -> PullableFill(modifier) { CircularProgressIndicator() }
    tabletop ->
      Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
          SummaryCard(state.summary, Modifier.padding(Spacing.lg).widthIn(max = Spacing.contentMaxWidth), state.perAccount)
        }
        AdjustmentGrid(state, Modifier.weight(1f), false, onCopy, onAdjust, onDismiss, onOpenUrl, onOpenSync, onOpenDeals, onAccountFilter, extra)
      }
    else -> AdjustmentGrid(state, modifier.fillMaxSize(), true, onCopy, onAdjust, onDismiss, onOpenUrl, onOpenSync, onOpenDeals, onAccountFilter, extra)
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
  extra: GridExtras = GridExtras(),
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
    if (state.accounts.singleOrNull()?.isUntouchedDefault() == true) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "members-prompt") { MembersPromptCard(extra.onAddMembers) }
    }
    if (state.needsCheck > 0) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "needs-check") { NeedsCheckCard(state.needsCheck, extra.onOpenCheckQueue) }
    }
    if (state.storesPresent.size > 1) {
      item(span = { GridItemSpan(maxLineSpan) }, key = "stores") {
        StoreFilterRow(state.storesPresent, state.storeFilter, extra.onStoreFilter)
      }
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
            actionLabel = stringResource(R.string.action_add_purchase),
            onAction = extra.onAddPurchase,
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
      if (state.rows.any { it.store == com.revanthmukka.pricetrack.domain.store.StoreIds.COSTCO }) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "sync-status") {
          ReceiptSyncStatus(
            members = state.accounts.filter { it.store == com.revanthmukka.pricetrack.domain.store.StoreIds.COSTCO },
            showNames = state.multipleAccounts,
            onSync = extra.onSyncMember,
          )
        }
      }
      state.groups.forEach { group ->
        item(span = { GridItemSpan(maxLineSpan) }, key = "group-${group.key}") {
          ClaimGroupHeader(group, onOpen = { extra.onOpenGroup(group.key) }, modifier = Modifier.animateItem())
        }
        items(group.items, key = { it.id }) { row ->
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
            policy = state.stores[row.store],
            showStore = state.storesPresent.size > 1 || row.store != com.revanthmukka.pricetrack.domain.store.StoreIds.COSTCO,
            onHowToClaim = { extra.onHowToClaim(row.store) },
            onMarkReturned = { extra.onMarkReturned(row) },
            onReviewRefund = { extra.onReviewRefund(row) },
            receiptSync =
              if (row.store == com.revanthmukka.pricetrack.domain.store.StoreIds.COSTCO) {
                receiptSyncOf(state.accountsById[row.accountId] ?: state.accounts.firstOrNull())
              } else {
                null
              },
            onSyncToCheck = { extra.onSyncMember(row.accountId) },
            onConfirmClaimed = { extra.onConfirmClaimed(row) },
            onNotYet = { extra.onNotYet(row) },
          )
        }
      }
      if (state.rows.any { it.store == com.revanthmukka.pricetrack.domain.store.StoreIds.COSTCO }) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "coverage") { CoverageNote() }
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
      if (summary.expiringSoonCount > 0 || summary.upcomingCount > 0 || summary.possiblyClaimedCount > 0) {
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
          if (summary.possiblyClaimedCount > 0) {
            Pill(
              text = pluralStringResource(R.plurals.possibly_claimed_count, summary.possiblyClaimedCount, summary.possiblyClaimedCount),
              container = MaterialTheme.colorScheme.surface,
              content = MaterialTheme.colorScheme.onSurface,
              icon = Icons.Outlined.Info,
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
  policy: StorePolicy? = null,
  showStore: Boolean = false,
  onHowToClaim: () -> Unit = {},
  onMarkReturned: () -> Unit = {},
  onReviewRefund: () -> Unit = {},
  receiptSync: ReceiptSync? = null,
  onSyncToCheck: () -> Unit = {},
  onConfirmClaimed: () -> Unit = {},
  onNotYet: () -> Unit = {},
) {
  val rebuy = policy?.kind == AdjustmentKind.RETURN_AND_REBUY
  // A refund receipt we couldn't read may be this claim: ask instead of counting it as ready.
  val askClaimed = row.possiblyClaimed && row.status == AdjustmentStatus.ELIGIBLE
  val daysLeft = row.daysLeft(today)
  val urgent = row.status == AdjustmentStatus.ELIGIBLE && daysLeft <= expiringSoonDays
  val adjustLabel = stringResource(R.string.action_mark_adjusted)
  val dismissLabel = stringResource(R.string.action_dismiss)
  val returnedLabel = stringResource(R.string.action_mark_returned)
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
              CustomAccessibilityAction(returnedLabel) {
                onMarkReturned()
                true
              },
            )
        },
  ) {
    Column(Modifier.padding(Spacing.lg)) {
      if (showStore) {
        Text(
          Stores.displayName(row.store),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
          modifier = Modifier.padding(bottom = Spacing.xs),
        )
      }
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
          DropdownMenuItem(
            text = { Text(returnedLabel) },
            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.AssignmentReturn, contentDescription = null) },
            onClick = {
              menuOpen = false
              onMarkReturned()
            },
          )
          if (row.sourceUrl.isNotEmpty()) {
            DropdownMenuItem(text = { Text(stringResource(R.string.action_view_coupon)) }, onClick = {
              menuOpen = false
              showCoupon = true
            })
          }
        }
      }
      Row(verticalAlignment = Alignment.Top) {
        // The readable name first ("Kirkland Signature Ultra Filtered Milk"), the receipt text small underneath.
        val readable = row.readableName.takeIf { it.isNotBlank() && !it.equals(row.description, ignoreCase = true) }
        Column(Modifier.weight(1f)) {
          Text(
            text = readable ?: row.description,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          if (readable != null) {
            Text(row.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
          }
        }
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
        text =
          warehouseLabel(row.warehouseName, row.warehouseNumber).let { where ->
            if (where.isBlank()) stringResource(R.string.bought_on, row.purchaseDate.compact()) else stringResource(R.string.bought_at, row.purchaseDate.compact(), where)
          },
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
            stringResource(if (rebuy) R.string.rebuy_save_amount else R.string.save_amount, Money.format(row.totalSavingsCents)),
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
        text =
          "${DealSources.label(row.dealSource)}: ${row.dealTitle} · " +
            (row.promoEnd?.let { "${row.promoStart.compact()}–${it.compact()}" } ?: stringResource(R.string.since_date, row.promoStart.compact())),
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
        if (com.revanthmukka.pricetrack.data.repo.DealNotes.checkAmount(row.dealNotes)) {
          com.revanthmukka.pricetrack.ui.deals.CheckAmountChip(onClick = { showCoupon = true })
        }
        if (askClaimed) {
          Pill(
            stringResource(R.string.possibly_claimed),
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer,
            icon = Icons.Outlined.Info,
          )
        }
        if (row.reviewRefundCents != null) {
          AssistChip(
            onClick = onReviewRefund,
            label = { Text(stringResource(R.string.refund_review), maxLines = 1) },
            leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(18.dp)) },
          )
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
        if (policy != null) {
          TextButton(onClick = onHowToClaim) { Text(stringResource(if (rebuy) R.string.action_how_to_rebuy else R.string.action_how_to_claim), maxLines = 1) }
        }
        if (row.sourceUrl.isNotEmpty() && row.dealSource != DealSources.PRICE_CHECK) {
          TextButton(onClick = { showCoupon = true }) {
            Icon(Icons.Outlined.ImageSearch, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.action_view_coupon), maxLines = 1)
          }
        }
        if (askClaimed) {
          TextButton(onClick = onNotYet) { Text(stringResource(R.string.action_not_yet), maxLines = 1) }
          FilledTonalButton(onClick = onConfirmClaimed) { Text(stringResource(R.string.action_yes_claimed), maxLines = 1) }
        } else {
          TextButton(onClick = onDismiss) { Text(dismissLabel, maxLines = 1) }
        }
        if (askClaimed) {
          // Answered above.
        } else if (receiptSync != null && !receiptSync.fresh && !rebuy) {
          // Receipts are old: syncing is the way to know whether it was already claimed.
          TextButton(onClick = onAdjust, enabled = row.status == AdjustmentStatus.ELIGIBLE) { Text(adjustLabel, maxLines = 1) }
          FilledTonalButton(onClick = onSyncToCheck) { Text(stringResource(R.string.sync_to_check), maxLines = 1) }
        } else {
          FilledTonalButton(onClick = onAdjust, enabled = row.status == AdjustmentStatus.ELIGIBLE) {
            Text(if (rebuy) stringResource(R.string.action_mark_rebought) else adjustLabel, maxLines = 1)
          }
        }
      }
      if (askClaimed) {
        Text(
          stringResource(R.string.possibly_claimed_body),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.align(Alignment.End),
        )
      } else if (receiptSync?.fresh == true && receiptSync.syncedOn != null) {
        Text(
          if (receiptSync.syncedOn == today) {
            stringResource(R.string.not_claimed_today)
          } else {
            stringResource(R.string.not_claimed_as_of, receiptSync.syncedOn.compact())
          },
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.align(Alignment.End),
        )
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
    else -> ""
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

/** Callbacks added for multi-store support, grouped so the grid keeps a stable signature. */
data class GridExtras(
  val onStoreFilter: (String?) -> Unit = {},
  val onOpenCheckQueue: () -> Unit = {},
  val onHowToClaim: (String) -> Unit = {},
  val onAddPurchase: () -> Unit = {},
  val onMarkReturned: (AdjustmentRow) -> Unit = {},
  val onAddMembers: () -> Unit = {},
  val onReviewRefund: (AdjustmentRow) -> Unit = {},
  val onSyncMember: (Long) -> Unit = {},
  val onConfirmClaimed: (AdjustmentRow) -> Unit = {},
  val onNotYet: (AdjustmentRow) -> Unit = {},
  val onOpenGroup: (String) -> Unit = {},
)

/** A Costco member's receipt sync, for "Not claimed as of today" and "Sync to check". */
data class ReceiptSync(
  /** The last successful sync is under 24 hours old. */
  val fresh: Boolean,
  val syncedOn: LocalDate?,
)

fun receiptSyncOf(
  member: AccountEntity?,
  now: java.time.Instant = java.time.Instant.now(),
): ReceiptSync {
  val at = member?.lastSyncAt?.takeIf { member.lastSyncOk }
  return ReceiptSync(
    fresh = at != null && java.time.Duration.between(at, now) < java.time.Duration.ofHours(24),
    syncedOn = at?.atZone(java.time.ZoneId.systemDefault())?.toLocalDate(),
  )
}

/** Under the total: when each Costco member's receipts were last synced, with Sync now. */
@Composable
internal fun ReceiptSyncStatus(
  members: List<AccountEntity>,
  showNames: Boolean,
  onSync: (Long) -> Unit,
  now: java.time.Instant = java.time.Instant.now(),
) {
  Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
    members.forEach { m ->
      val at = m.lastSyncAt
      val text =
        when {
          at == null -> stringResource(R.string.receipts_never_synced)
          !m.lastSyncOk -> stringResource(R.string.receipts_sync_failed)
          java.time.Duration.between(at, now) < java.time.Duration.ofHours(1) -> stringResource(R.string.receipts_synced_just_now)
          java.time.Duration.between(at, now) < java.time.Duration.ofHours(24) ->
            pluralStringResource(
              R.plurals.receipts_synced_hours,
              java.time.Duration.between(at, now).toHours().toInt(),
              java.time.Duration.between(at, now).toHours().toInt(),
            )
          else -> stringResource(R.string.receipts_not_synced_since, at.atZone(java.time.ZoneId.systemDefault()).toLocalDate().compact())
        }
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          if (showNames) "${m.label}: $text" else text,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onSync(m.id) }) { Text(stringResource(R.string.sync_now)) }
      }
    }
  }
}

/** "What was this refund?": a refund for the item that couldn't be classified on its own. */
@Composable
private fun RefundReviewDialog(
  row: AdjustmentRow,
  onDismiss: () -> Unit,
  onPick: (asReturn: Boolean) -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.refund_review_title)) },
    text = { Text(stringResource(R.string.refund_review_body, Money.format(row.reviewRefundCents ?: 0), row.description)) },
    confirmButton = { TextButton(onClick = { onPick(false) }) { Text(stringResource(R.string.refund_is_adjustment)) } },
    dismissButton = { TextButton(onClick = { onPick(true) }) { Text(stringResource(R.string.refund_is_return)) } },
  )
}

/** "Add the people who shop": shown while only the untouched default member exists. */
@Composable
private fun MembersPromptCard(onAddMembers: () -> Unit) {
  var hidden by rememberSaveable { mutableStateOf(false) }
  if (hidden) return
  OutlinedCard(Modifier.fillMaxWidth()) {
    Row(Modifier.padding(Spacing.lg), verticalAlignment = Alignment.Top) {
      Icon(Icons.Outlined.Groups, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = Spacing.xs))
      Spacer(Modifier.width(Spacing.md))
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.home_members_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.home_members_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.sm))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
          Button(onClick = onAddMembers) { Text(stringResource(R.string.action_add_people)) }
          TextButton(onClick = { hidden = true }) { Text(stringResource(R.string.wiz_skip)) }
        }
      }
    }
  }
}

/** "N prices to check": stores that blocked automatic checks, opened by the user instead. */
@Composable
private fun NeedsCheckCard(
  count: Int,
  onOpen: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    shape = MaterialTheme.shapes.large,
    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen),
  ) {
    Row(Modifier.padding(Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Outlined.TouchApp, contentDescription = null)
      Spacer(Modifier.width(Spacing.md))
      Column(Modifier.weight(1f)) {
        Text(pluralStringResource(R.plurals.needs_check_title, count, count), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.needs_check_body), style = MaterialTheme.typography.bodySmall)
      }
      Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null)
    }
  }
}

/** All stores / one chip per store that has suggestions. */
@Composable
private fun StoreFilterRow(
  stores: List<String>,
  selected: String?,
  onSelect: (String?) -> Unit,
) {
  Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
    FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(R.string.filter_all_stores)) })
    stores.forEach { id ->
      FilterChip(selected = selected == id, onClick = { onSelect(id) }, label = { Text(Stores.displayName(id), maxLines = 1) })
    }
  }
}

/** How to claim at this store: instructions, exclusions, window and where the policy comes from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HowToClaimSheet(
  policy: StorePolicy,
  onOpenUrl: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = Spacing.xl)
        .padding(bottom = Spacing.xl),
      verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
      Text(
        stringResource(R.string.how_to_claim_title, policy.displayName),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() },
      )
      if (policy.kind == AdjustmentKind.RETURN_AND_REBUY) {
        Text(pluralStringResource(R.plurals.rebuy_explainer, policy.windowDays, policy.windowDays, policy.displayName), style = MaterialTheme.typography.bodyLarge)
      } else {
        Text(pluralStringResource(R.plurals.window_explainer, policy.windowDays, policy.windowDays), style = MaterialTheme.typography.bodyLarge)
      }
      if (policy.windowNote.isNotBlank()) Text(policy.windowNote, style = MaterialTheme.typography.bodyMedium)
      Text(policy.claimInstructions, style = MaterialTheme.typography.bodyMedium)
      if (policy.exclusions.isNotBlank()) {
        Text(stringResource(R.string.exclusions_label), style = MaterialTheme.typography.titleSmall)
        Text(policy.exclusions, style = MaterialTheme.typography.bodyMedium)
      }
      if (policy.returnNotes.isNotBlank()) Text(policy.returnNotes, style = MaterialTheme.typography.bodySmall)
      if (policy.storeId == com.revanthmukka.pricetrack.domain.store.StoreIds.COSTCO) {
        Text(stringResource(R.string.online_claim_hint), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.coverage_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.coverage_body), style = MaterialTheme.typography.bodyMedium)
      }
      Text(
        stringResource(R.string.policy_checked, policy.lastVerified),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      if (policy.sourceUrl.isNotBlank()) {
        TextButton(onClick = { onOpenUrl(policy.sourceUrl) }) { Text(stringResource(R.string.action_store_policy)) }
      }
    }
  }
}
