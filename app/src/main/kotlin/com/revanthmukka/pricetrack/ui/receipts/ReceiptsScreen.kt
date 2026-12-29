package com.revanthmukka.pricetrack.ui.receipts

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.AssignmentReturn
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PostAdd
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.ViewWeek
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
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
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.ReceiptItemEntity
import com.revanthmukka.pricetrack.data.db.ReceiptSummary
import com.revanthmukka.pricetrack.data.db.ReceiptWithItems
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.account.ReceiptOwnership
import com.revanthmukka.pricetrack.domain.refresh.RefreshScope
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.adjustments.warehouseLabel
import com.revanthmukka.pricetrack.ui.card.BarcodeImage
import com.revanthmukka.pricetrack.ui.common.AccountChip
import com.revanthmukka.pricetrack.ui.common.AccountFilterRow
import com.revanthmukka.pricetrack.ui.common.AccountPickerDialog
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.common.LabeledValue
import com.revanthmukka.pricetrack.ui.common.LocalShortcuts
import com.revanthmukka.pricetrack.ui.common.Pill
import com.revanthmukka.pricetrack.ui.common.PullableFill
import com.revanthmukka.pricetrack.ui.common.RefreshableBox
import com.revanthmukka.pricetrack.ui.common.Shortcut
import com.revanthmukka.pricetrack.ui.common.pretty
import com.revanthmukka.pricetrack.ui.sync.RefreshViewModel
import com.revanthmukka.pricetrack.ui.theme.AppTheme
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalMaterial3AdaptiveApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun ReceiptsScreen(
  snackbar: SnackbarHostState,
  onOpenSync: () -> Unit,
  onAddReceipt: () -> Unit,
  onScanned: (String) -> Unit = {},
  onCheckPrice: (Long) -> Unit = {},
  onShowBarcode: (value: String, title: String, subtitle: String) -> Unit = { _, _, _ -> },
  viewModel: ReceiptsViewModel = hiltViewModel(),
  refreshVm: RefreshViewModel = hiltViewModel(),
) {
  val refreshing by refreshVm.refreshing.collectAsStateWithLifecycle()
  val context = androidx.compose.ui.platform.LocalContext.current
  val scanFailed = stringResource(R.string.scan_unavailable)
  // Google code scanner: no camera permission needed, the scan UI runs in Google Play services.
  val scan: () -> Unit = {
    val options =
      GmsBarcodeScannerOptions
        .Builder()
        .setBarcodeFormats(Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8)
        .enableAutoZoom()
        .build()
    GmsBarcodeScanning
      .getClient(context, options)
      .startScan()
      .addOnSuccessListener { code -> code.rawValue?.filter(Char::isDigit)?.takeIf { it.length >= 8 }?.let(onScanned) }
      .addOnFailureListener { viewModel.say(scanFailed) }
  }
  val list by viewModel.list.collectAsStateWithLifecycle()
  val detail by viewModel.detail.collectAsStateWithLifecycle()
  val readableNames by viewModel.readableNames.collectAsStateWithLifecycle()
  val pricesUnavailable by viewModel.pricesUnavailable.collectAsStateWithLifecycle()
  val ocrPriced by viewModel.ocrPriced.collectAsStateWithLifecycle()
  val importing by viewModel.importing.collectAsStateWithLifecycle()
  val pendingImport by viewModel.pendingImport.collectAsStateWithLifecycle()
  if (pendingImport) {
    AccountPickerDialog(
      title = stringResource(R.string.import_pick_account),
      accounts = list.accounts,
      initial = list.accountFilter,
      onDismiss = viewModel::cancelImport,
      onPick = viewModel::confirmImport,
      confirmLabel = stringResource(R.string.action_import),
    )
  }
  // Two panes from medium widths (the Fold inner screen is about 700 dp wide), one pane on compact windows.
  val adaptiveInfo = currentWindowAdaptiveInfoV2()
  val baseDirective = calculatePaneScaffoldDirective(adaptiveInfo)
  val directive =
    if (adaptiveInfo.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)) {
      baseDirective.copy(maxHorizontalPartitions = 2, horizontalPartitionSpacerSize = Spacing.xl)
    } else {
      baseDirective
    }
  val navigator = rememberListDetailPaneScaffoldNavigator<Long>(scaffoldDirective = directive)
  val scope = rememberCoroutineScope()
  val selected = navigator.currentDestination?.contentKey
  val singlePane = navigator.scaffoldDirective.maxHorizontalPartitions == 1

  LaunchedEffect(selected) { viewModel.select(selected) }
  LaunchedEffect(viewModel) { viewModel.messageFlow.collect { snackbar.showSnackbar(it) } }

  val picker =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importFile(uri)
    }
  val openPicker = { picker.launch(arrayOf("application/json", "text/plain", "text/csv", "text/comma-separated-values", "application/octet-stream")) }
  val shortcuts = LocalShortcuts.current
  LaunchedEffect(shortcuts) {
    shortcuts.events.collect {
      when (it) {
        Shortcut.IMPORT -> openPicker()
        Shortcut.NEW -> onAddReceipt()
        else -> Unit
      }
    }
  }
  val activity = LocalActivity.current
  var dropHover by remember { mutableStateOf(false) }
  // Drag a receipts .json file (or JSON text) from My Files / Chrome in split screen onto the list.
  val dropTarget =
    remember(viewModel, activity) {
      object : DragAndDropTarget {
        override fun onEntered(event: DragAndDropEvent) {
          dropHover = true
        }

        override fun onExited(event: DragAndDropEvent) {
          dropHover = false
        }

        override fun onEnded(event: DragAndDropEvent) {
          dropHover = false
        }

        override fun onDrop(event: DragAndDropEvent): Boolean {
          dropHover = false
          val dragEvent = event.toAndroidDragEvent()
          val item = dragEvent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0) ?: return false
          val uri = item.uri
          return if (uri != null) {
            val permissions = activity?.requestDragAndDropPermissions(dragEvent)
            viewModel.importFile(uri) { permissions?.release() }
            true
          } else {
            val text = item.text?.toString() ?: return false
            viewModel.importText(text)
            true
          }
        }
      }
    }

  SharedTransitionLayout {
    NavigableListDetailPaneScaffold(
      navigator = navigator,
      listPane = {
        AnimatedPane {
          ReceiptListPane(
            state = list,
            importing = importing,
            today = viewModel.today,
            selectedId = selected,
            snackbar = snackbar,
            onSelect = { id -> scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, id) } },
            onAccountFilter = viewModel::setAccountFilter,
            onOpenSync = onOpenSync,
            onImport = openPicker,
            onScan = scan,
            dropHover = dropHover,
            modifier =
              Modifier.dragAndDropTarget(
                shouldStartDragAndDrop = { e ->
                  e.mimeTypes().any { it == "application/json" || it.startsWith("text/") || it == "application/octet-stream" }
                },
                target = dropTarget,
              ),
            onAddReceipt = onAddReceipt,
            refreshing = refreshing,
            onRefresh = { refreshVm.refresh(RefreshScope.PURCHASES) },
            sharedScope = if (singlePane) this@SharedTransitionLayout else null,
            visibilityScope = this,
          )
        }
      },
      detailPane = {
        AnimatedPane {
          val current = detail
          when {
            selected == null ->
              EmptyState(
                illustration = R.drawable.illus_receipt,
                title = stringResource(R.string.select_receipt_title),
                body = stringResource(R.string.select_receipt_body),
                modifier = Modifier.fillMaxSize(),
              )
            current == null || current.receipt.id != selected ->
              Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else ->
              ReceiptDetailPane(
                receipt = current,
                readableNames = readableNames,
                pricesUnavailable = current.receipt.barcode in pricesUnavailable,
                ocrCheck = ocrPriced[current.receipt.barcode],
                accounts = list.accountsById,
                showBack = navigator.scaffoldValue[ListDetailPaneScaffoldRole.List] == PaneAdaptedValue.Hidden,
                snackbar = snackbar,
                onBack = { scope.launch { navigator.navigateBack() } },
                onDelete = {
                  viewModel.deleteReceipt(current.receipt.id)
                  scope.launch { navigator.navigateBack() }
                },
                onDeleteItem = viewModel::deleteItem,
                onAddItem = { viewModel.addItem(current, it) },
                onCheckPrice = onCheckPrice,
                onShowBarcode = onShowBarcode,
                onMarkReturned = viewModel::markReturned,
                onUndoReturn = viewModel::undoReturn,
                onResolveRefund = viewModel::resolveRefund,
                refreshing = refreshing,
                onRefresh = {
                  if (current.receipt.store == StoreIds.COSTCO) {
                    refreshVm.refresh(RefreshScope.RECEIPT, current.receipt.accountId)
                  } else {
                    refreshVm.refresh(RefreshScope.HISTORY)
                  }
                },
                sharedScope = if (singlePane) this@SharedTransitionLayout else null,
                visibilityScope = this,
              )
          }
        }
      },
    )
  }
}

/** Container transform between a receipt card and its detail header when only one pane is visible. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Modifier.sharedReceipt(
  id: Long,
  sharedScope: SharedTransitionScope?,
  visibilityScope: AnimatedVisibilityScope,
): Modifier {
  if (sharedScope == null) return this
  return with(sharedScope) {
    this@sharedReceipt.sharedBounds(rememberSharedContentState("receipt-$id"), animatedVisibilityScope = visibilityScope)
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun ReceiptListPane(
  state: ReceiptListState,
  importing: Boolean,
  today: LocalDate,
  selectedId: Long?,
  snackbar: SnackbarHostState,
  onSelect: (Long) -> Unit,
  onAccountFilter: (Long?) -> Unit,
  onOpenSync: () -> Unit,
  onImport: () -> Unit,
  onAddReceipt: () -> Unit,
  onScan: () -> Unit,
  sharedScope: SharedTransitionScope?,
  visibilityScope: AnimatedVisibilityScope,
  modifier: Modifier = Modifier,
  dropHover: Boolean = false,
  refreshing: Boolean = false,
  onRefresh: () -> Unit = {},
) {
  Scaffold(
    modifier =
      modifier.then(
        if (dropHover) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large) else Modifier,
      ),
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.nav_receipts)) },
        actions = {
          IconButton(onClick = onScan) { Icon(Icons.Outlined.QrCodeScanner, contentDescription = stringResource(R.string.action_scan_barcode)) }
          IconButton(onClick = onImport) { Icon(Icons.Outlined.FileOpen, contentDescription = stringResource(R.string.action_import_json)) }
          IconButton(onClick = onOpenSync) { Icon(Icons.Outlined.CloudSync, contentDescription = stringResource(R.string.action_sync_costco)) }
          if (refreshing) {
            CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
          } else {
            IconButton(onClick = onRefresh) { Icon(Icons.Outlined.Sync, contentDescription = stringResource(R.string.action_refresh)) }
          }
        },
      )
    },
    floatingActionButton = {
      ExtendedFloatingActionButton(
        onClick = onAddReceipt,
        icon = { Icon(Icons.Outlined.PostAdd, contentDescription = null) },
        text = { Text(stringResource(R.string.action_add_purchase)) },
      )
    },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      if (importing) LinearProgressIndicator(Modifier.fillMaxWidth())
      AccountFilterRow(
        accounts = state.accounts,
        selected = state.accountFilter,
        onSelect = onAccountFilter,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
      )
      RefreshableBox(refreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.weight(1f).fillMaxWidth()) {
        when {
          state.loading -> PullableFill { CircularProgressIndicator() }
          state.filteredOut ->
            PullableFill {
              EmptyState(
                illustration = R.drawable.illus_receipt,
                title = stringResource(R.string.empty_receipts_account_title),
                body = stringResource(R.string.empty_receipts_account_body),
                actionLabel = stringResource(R.string.filter_all_accounts),
                onAction = { onAccountFilter(null) },
              )
            }
          state.receipts.isEmpty() ->
            PullableFill {
              EmptyState(
                illustration = R.drawable.illus_receipt,
                title = stringResource(R.string.empty_receipts_title),
                body = stringResource(R.string.empty_receipts_body),
                actionLabel = stringResource(R.string.action_add_purchase),
                onAction = onAddReceipt,
              )
            }
          else ->
            LazyColumn(
              contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = 96.dp),
              verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
              items(state.receipts, key = { it.id }) { r ->
                ReceiptRow(
                  r,
                  today,
                  account = if (state.multipleAccounts) state.accountsById[r.accountId] else null,
                  selected = r.id == selectedId,
                  onClick = { onSelect(r.id) },
                  modifier = Modifier.animateItem().sharedReceipt(r.id, sharedScope, visibilityScope),
                )
              }
            }
        }
      }
    }
  }
}

@Composable
private fun ReceiptRow(
  r: ReceiptSummary,
  today: LocalDate,
  account: AccountEntity?,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val total = r.totalCents ?: r.itemsTotalCents ?: 0
  val daysLeft = r.expiresOn?.let { ChronoUnit.DAYS.between(today, it) }
  ElevatedCard(
    modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
    colors =
      if (selected) {
        androidx.compose.material3.CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
      } else {
        androidx.compose.material3.CardDefaults.elevatedCardColors()
      },
  ) {
    Row(Modifier.padding(Spacing.lg), verticalAlignment = Alignment.CenterVertically) {
      com.revanthmukka.pricetrack.ui.common.StoreIcon(r.store, size = 40.dp)
      Spacer(Modifier.width(Spacing.md))
      Column(Modifier.weight(1f)) {
        Text(
          Stores.displayName(r.store),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.primary,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(r.purchaseDate.pretty(), style = MaterialTheme.typography.titleMedium)
          if (r.barcode.isNotBlank()) {
            Spacer(Modifier.width(Spacing.xs))
            Icon(
              Icons.Outlined.ViewWeek,
              contentDescription = stringResource(R.string.cd_has_receipt_barcode),
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(18.dp),
            )
          }
        }
        Text(
          warehouseLabel(r.warehouseName, r.warehouseNumber),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          pluralStringResource(R.plurals.n_items, r.itemCount, r.itemCount),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (account != null) {
          Spacer(Modifier.height(Spacing.xs))
          AccountChip(account)
        }
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(Money.format(total), style = MaterialTheme.typography.titleMedium.merge(MoneyTextStyle))
        if (daysLeft != null) {
          val open = daysLeft >= 0
          Pill(
            text =
              if (open) {
                pluralStringResource(R.plurals.window_days_left, daysLeft.toInt(), daysLeft.toInt())
              } else {
                stringResource(R.string.window_closed)
              },
            container = if (open) AppTheme.extended.savingsContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
            content = if (open) AppTheme.extended.onSavingsContainer else MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalSharedTransitionApi::class)
@Composable
private fun ReceiptDetailPane(
  receipt: ReceiptWithItems,
  readableNames: Map<String, String> = emptyMap(),
  pricesUnavailable: Boolean = false,
  ocrCheck: Boolean? = null,
  accounts: Map<Long, AccountEntity>,
  showBack: Boolean,
  snackbar: SnackbarHostState,
  onBack: () -> Unit,
  onDelete: () -> Unit,
  onDeleteItem: (Long) -> Unit,
  onAddItem: (com.revanthmukka.pricetrack.domain.ParsedReceiptItem) -> Unit,
  onCheckPrice: (Long) -> Unit,
  onShowBarcode: (String, String, String) -> Unit,
  onMarkReturned: (Long) -> Unit,
  onUndoReturn: (Long) -> Unit,
  onResolveRefund: (itemId: Long, asReturn: Boolean) -> Unit,
  sharedScope: SharedTransitionScope?,
  visibilityScope: AnimatedVisibilityScope,
  refreshing: Boolean = false,
  onRefresh: () -> Unit = {},
) {
  var confirmDelete by rememberSaveable { mutableStateOf(false) }
  var itemToDelete by rememberSaveable { mutableStateOf<Long?>(null) }
  var adding by rememberSaveable { mutableStateOf(false) }
  var reviewingItem by rememberSaveable { mutableStateOf<Long?>(null) }
  receipt.items.firstOrNull { it.id == reviewingItem }?.let { item ->
    AlertDialog(
      onDismissRequest = { reviewingItem = null },
      title = { Text(stringResource(R.string.refund_review_title)) },
      text = { Text(stringResource(R.string.refund_review_body, Money.format(item.reviewRefundCents ?: 0), item.description)) },
      confirmButton = {
        TextButton(onClick = {
          reviewingItem = null
          onResolveRefund(item.id, false)
        }) { Text(stringResource(R.string.refund_is_adjustment)) }
      },
      dismissButton = {
        TextButton(onClick = {
          reviewingItem = null
          onResolveRefund(item.id, true)
        }) { Text(stringResource(R.string.refund_is_return)) }
      },
    )
  }
  val r = receipt.receipt
  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text(Stores.displayName(r.store) + " · " + r.purchaseDate.pretty()) },
        navigationIcon = {
          if (showBack) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
          }
        },
        actions = {
          IconButton(onClick = { confirmDelete = true }) {
            Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_delete_receipt))
          }
        },
      )
    },
  ) { padding ->
    RefreshableBox(refreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize().padding(padding)) {
      LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = Spacing.xxl),
      ) {
        item("header") {
          Column(
            Modifier
              .padding(Spacing.lg)
              .widthIn(max = Spacing.contentMaxWidth)
              .sharedReceipt(r.id, sharedScope, visibilityScope),
          ) {
            // The receipt's own barcode on top, for the returns desk (Costco) or the order number (other stores).
            if (r.barcode.isNotBlank()) {
              val label = stringResource(if (r.store == StoreIds.COSTCO) R.string.receipt_barcode else R.string.order_number)
              val subtitle = Stores.displayName(r.store) + " · " + r.purchaseDate.pretty()
              ReceiptBarcode(value = r.barcode, label = label, onClick = { onShowBarcode(r.barcode, label, subtitle) })
              Spacer(Modifier.height(Spacing.md))
            }
            val place = warehouseLabel(r.warehouseName, r.warehouseNumber)
            if (place.isNotBlank()) {
              Text(place, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            }
            if (accounts.size > 1) {
              accounts[r.accountId]?.let { owner ->
                Spacer(Modifier.height(Spacing.sm))
                AccountChip(owner, prefix = stringResource(R.string.bought_with))
              }
              val others = ReceiptOwnership.decodeSeen(r.alsoSeenIn).mapNotNull { accounts[it]?.label }
              if (others.isNotEmpty()) {
                Spacer(Modifier.height(Spacing.xs))
                Text(
                  stringResource(R.string.also_seen_in, others.joinToString(", ")),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            Spacer(Modifier.height(Spacing.md))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xl)) {
              LabeledValue(stringResource(R.string.label_total), Money.format(r.totalCents ?: receipt.items.sumOf { it.netUnitCents * it.qty }))
              LabeledValue(stringResource(R.string.label_items), receipt.items.size.toString())
              receipt.items.minOfOrNull { it.expiresOn }?.let { LabeledValue(stringResource(R.string.label_window_ends), it.pretty()) }
            }
            // Prices read from a receipt photo can be misread: say so (and when they don't add up).
            if (ocrCheck != null) {
              Spacer(Modifier.height(Spacing.sm))
              Text(
                stringResource(if (ocrCheck) R.string.sams_prices_ocr_check else R.string.sams_prices_ocr),
                style = MaterialTheme.typography.bodySmall,
                color = if (ocrCheck) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            // Sam's lines still at $0: the order total is what was paid; say when the prices can't be read.
            if (receipt.items.any { it.unitPriceCents == 0L && it.idType != "costco_item" }) {
              Spacer(Modifier.height(Spacing.sm))
              Text(
                stringResource(if (pricesUnavailable) R.string.sams_prices_unavailable else R.string.sams_prices_pending_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Spacer(Modifier.height(Spacing.md))
            OutlinedButton(onClick = { adding = true }) {
              Icon(Icons.Outlined.Add, contentDescription = null)
              Spacer(Modifier.width(Spacing.xs))
              Text(stringResource(R.string.add_item))
            }
          }
          HorizontalDivider()
        }
        items(receipt.items, key = { it.id }) { item ->
          ItemRow(
            item,
            readable = readableNames[item.itemNumber],
            onDelete = { itemToDelete = item.id },
            onCheckPrice = { onCheckPrice(item.id) },
            onMarkReturned = { onMarkReturned(item.id) },
            onUndoReturn = { onUndoReturn(item.id) },
            onReviewRefund = { reviewingItem = item.id },
          )
        }
      }
    }
  }

  if (confirmDelete) {
    AlertDialog(
      onDismissRequest = { confirmDelete = false },
      title = { Text(stringResource(R.string.dialog_delete_receipt_title)) },
      text = { Text(stringResource(R.string.dialog_delete_receipt_body)) },
      confirmButton = {
        TextButton(onClick = {
          confirmDelete = false
          onDelete()
        }) { Text(stringResource(R.string.action_delete)) }
      },
      dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
  }
  itemToDelete?.let { id ->
    AlertDialog(
      onDismissRequest = { itemToDelete = null },
      title = { Text(stringResource(R.string.dialog_delete_item_title)) },
      confirmButton = {
        TextButton(onClick = {
          itemToDelete = null
          onDeleteItem(id)
        }) { Text(stringResource(R.string.action_delete)) }
      },
      dismissButton = { TextButton(onClick = { itemToDelete = null }) { Text(stringResource(R.string.action_cancel)) } },
    )
  }
  if (adding) {
    AddItemDialog(onDismiss = { adding = false }, onAdd = {
      adding = false
      onAddItem(it)
    })
  }
}

/** White card with the receipt or order barcode and its number; tap for the bright full-screen view. */
@Composable
internal fun ReceiptBarcode(
  value: String,
  label: String,
  onClick: () -> Unit,
) {
  val hint = stringResource(R.string.barcode_tap_hint)
  Surface(
    color = Color.White,
    contentColor = Color.Black,
    shape = MaterialTheme.shapes.medium,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier =
      Modifier
        .fillMaxWidth()
        .widthIn(max = 480.dp)
        .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick),
  ) {
    Column(Modifier.padding(Spacing.md), horizontalAlignment = Alignment.CenterHorizontally) {
      Text(label, style = MaterialTheme.typography.labelLarge, color = Color(0xFF333333))
      Spacer(Modifier.height(Spacing.xs))
      BarcodeImage(value, Modifier.fillMaxWidth().height(72.dp))
      Spacer(Modifier.height(Spacing.xs))
      Text(value, style = MaterialTheme.typography.bodyMedium.merge(MoneyTextStyle), color = Color.Black)
    }
  }
}

@Composable
private fun ItemRow(
  item: ReceiptItemEntity,
  readable: String? = null,
  onDelete: () -> Unit,
  onCheckPrice: () -> Unit,
  onMarkReturned: () -> Unit,
  onUndoReturn: () -> Unit,
  onReviewRefund: () -> Unit = {},
) {
  val savings =
    if (item.instantSavingsCents > 0) " · " + stringResource(R.string.instant_savings_short, Money.format(item.instantSavingsCents)) else ""
  var menu by remember { mutableStateOf(false) }
  ListItem(
    supportingContent = {
      Column {
        Text(
          // A $0 line from a store list (no prices yet) waits for its order details.
          if (item.unitPriceCents == 0L && item.idType != "costco_item") {
            "#${item.itemNumber.takeUnless { it.startsWith("name:") }.orEmpty()} · ${item.qty} × " + stringResource(R.string.price_pending)
          } else {
            "#${item.itemNumber} · ${item.qty} × ${Money.format(item.unitPriceCents)}$savings"
          },
          style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle),
        )
        if (item.returnedQty > 0) {
          Spacer(Modifier.height(Spacing.xs))
          Pill(
            text =
              if (item.fullyReturned) {
                stringResource(R.string.returned_badge)
              } else {
                pluralStringResource(R.plurals.returned_partial, item.qty, item.returnedQty, item.qty)
              },
            container = MaterialTheme.colorScheme.surfaceContainerHighest,
            content = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        item.claimedCents?.let {
          Spacer(Modifier.height(Spacing.xs))
          Pill(
            text = stringResource(R.string.claimed_badge, Money.format(it)),
            container = AppTheme.extended.savingsContainer,
            content = AppTheme.extended.onSavingsContainer,
          )
        }
        if (item.reviewRefundCents != null) {
          TextButton(onClick = onReviewRefund, contentPadding = PaddingValues(0.dp)) { Text(stringResource(R.string.refund_review)) }
        }
        item.lastPriceCents?.let {
          if (!item.fullyReturned) {
            Text(stringResource(R.string.last_checked_price, Money.format(it)), style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle))
          }
        }
      }
    },
    trailingContent = {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(Money.format(item.netUnitCents * item.qty), style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle))
        if (item.productUrl.isNotBlank() && !item.fullyReturned) {
          IconButton(onClick = onCheckPrice) {
            Icon(Icons.Outlined.TravelExplore, contentDescription = stringResource(R.string.cd_check_price, item.description))
          }
        }
        Box {
          IconButton(onClick = { menu = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.cd_item_actions, item.description))
          }
          DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (!item.fullyReturned) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.action_mark_returned)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.AssignmentReturn, contentDescription = null) },
                onClick = {
                  menu = false
                  onMarkReturned()
                },
              )
            }
            if (item.returnedQty > 0) {
              DropdownMenuItem(text = { Text(stringResource(R.string.action_undo_return)) }, onClick = {
                menu = false
                onUndoReturn()
              })
            }
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_delete)) },
              leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
              onClick = {
                menu = false
                onDelete()
              },
            )
          }
        }
      }
    },
  ) {
    // The readable name first, the receipt's own text small underneath.
    val title = readable?.takeIf { it.isNotBlank() && !it.equals(item.description, ignoreCase = true) }
    Column {
      Text(
        title ?: item.description,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        color = if (item.fullyReturned) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
      )
      if (title != null) {
        Text(item.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
      }
    }
  }
}
