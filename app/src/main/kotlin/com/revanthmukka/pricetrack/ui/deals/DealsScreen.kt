package com.revanthmukka.pricetrack.ui.deals

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.repo.NewDeal
import com.revanthmukka.pricetrack.data.repo.OnlineStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.coupon.DealPrice
import com.revanthmukka.pricetrack.domain.coupon.DealPricing
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import com.revanthmukka.pricetrack.domain.refresh.RefreshScope
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.common.CouponSheet
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.common.LocalShortcuts
import com.revanthmukka.pricetrack.ui.common.Pill
import com.revanthmukka.pricetrack.ui.common.RefreshableBox
import com.revanthmukka.pricetrack.ui.common.Shortcut
import com.revanthmukka.pricetrack.ui.common.SyncStatusText
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.common.pretty
import com.revanthmukka.pricetrack.ui.common.rememberHingeAwareGrid
import com.revanthmukka.pricetrack.ui.sync.RefreshViewModel
import com.revanthmukka.pricetrack.ui.theme.AppTheme
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DealsScreen(
  snackbar: SnackbarHostState,
  onAddSavingsBook: () -> Unit = {},
  onContinueCostcoPrices: () -> Unit = {},
  onConnectSams: (() -> Unit)? = null,
  viewModel: DealsViewModel = hiltViewModel(),
  refreshVm: RefreshViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val refreshing by refreshVm.refreshing.collectAsStateWithLifecycle()
  val refresh = { refreshVm.refresh(RefreshScope.DEALS) }
  var adding by rememberSaveable { mutableStateOf(false) }
  var deleting by rememberSaveable { mutableStateOf<Long?>(null) }
  var menuOpen by remember { mutableStateOf(false) }
  val uriHandler = LocalUriHandler.current

  LaunchedEffect(viewModel) { viewModel.onShown() }
  LaunchedEffect(viewModel) { viewModel.messageFlow.collect { snackbar.showSnackbar(it) } }
  val searchFocus = remember { FocusRequester() }
  val shortcuts = LocalShortcuts.current
  LaunchedEffect(shortcuts) {
    shortcuts.events.collect {
      when (it) {
        Shortcut.REFRESH -> refresh()
        Shortcut.SEARCH -> runCatching { searchFocus.requestFocus() }
        Shortcut.NEW -> adding = true
        else -> Unit
      }
    }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.nav_deals)) },
        actions = {
          if (refreshing || state.syncing) {
            CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), strokeWidth = 2.dp)
          } else {
            IconButton(onClick = onAddSavingsBook) {
              Icon(Icons.Outlined.MenuBook, contentDescription = stringResource(R.string.action_add_instant_savings))
            }
            IconButton(onClick = refresh) { Icon(Icons.Outlined.Sync, contentDescription = stringResource(R.string.action_sync_deals)) }
          }
          if (state.hasCostcoPriceDeals) {
            Box {
              IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more)) }
              DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                  text = { Text(stringResource(R.string.refresh_costco_prices)) },
                  onClick = {
                    menuOpen = false
                    viewModel.refreshCostcoPrices()
                  },
                )
              }
            }
          }
        },
      )
    },
    floatingActionButton = {
      FloatingActionButton(onClick = { adding = true }) {
        Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.action_add_deal))
      }
    },
  ) { padding ->
    RefreshableBox(refreshing = refreshing || state.syncing, onRefresh = refresh, modifier = Modifier.fillMaxSize().padding(padding)) {
      val grid = rememberHingeAwareGrid(bottomPadding = 96.dp)
      LazyVerticalGrid(
        columns = grid.cells,
        modifier = Modifier.fillMaxSize().then(grid.modifier),
        contentPadding = grid.contentPadding,
        horizontalArrangement = grid.horizontalArrangement,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
      ) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "controls") {
          Column {
            OutlinedTextField(
              value = state.query,
              onValueChange = viewModel::setQuery,
              leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
              placeholder = { Text(stringResource(R.string.search_deals)) },
              singleLine = true,
              keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
              modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().focusRequester(searchFocus),
            )
            Row(
              Modifier.horizontalScroll(rememberScrollState()).padding(vertical = Spacing.sm),
              horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
              DealFilter.entries.forEach { f ->
                FilterChip(selected = state.filter == f, onClick = { viewModel.setFilter(f) }, label = { Text(f.label) })
              }
              FilterChip(
                selected = state.showExpired,
                onClick = { viewModel.setShowExpired(!state.showExpired) },
                label = { Text(stringResource(R.string.show_expired)) },
              )
            }
            SyncStatusLine(state)
            if (state.pricesPaused && state.hasCostcoPriceDeals) CostcoPricesPausedLine(onClick = onContinueCostcoPrices)
            // "Connect Sam's Club" goes straight to that store's add flow (no picker).
            if (onConnectSams != null && state.deals.any { it.store == com.revanthmukka.pricetrack.domain.store.StoreIds.SAMS_CLUB }) {
              TextButton(onClick = onConnectSams, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.connect_sams)) }
            }
          }
        }
        if (!state.loading && state.deals.isEmpty()) {
          item(span = { GridItemSpan(maxLineSpan) }, key = "empty") {
            EmptyState(
              illustration = R.drawable.illus_coupon,
              title = stringResource(if (state.totalCount == 0) R.string.empty_deals_title else R.string.empty_deals_filtered_title),
              body = stringResource(if (state.totalCount == 0) R.string.empty_deals_body else R.string.empty_deals_filtered_body),
              actionLabel = if (state.totalCount == 0) stringResource(R.string.action_sync_deals) else null,
              onAction = if (state.totalCount == 0) viewModel::syncNow else null,
            )
          }
        }
        items(state.deals, key = { it.id }) { deal ->
          DealCard(
            deal,
            state.today,
            paidUnitCents = state.paid["${deal.store}|${deal.itemNumber}"],
            onDelete = { deleting = deal.id },
            onOpen = { runCatching { uriHandler.openUri(deal.sourceUrl) } },
            onSetShelfPrice = { viewModel.setShelfPrice(deal.id, it) },
            lookingUp = deal.id in state.lookingUp,
            modifier = Modifier.animateItem(),
          )
        }
      }
    }
  }

  if (adding) {
    AddDealSheet(onDismiss = { adding = false }, onSave = {
      adding = false
      viewModel.add(it)
    })
  }
  deleting?.let { id ->
    AlertDialog(
      onDismissRequest = { deleting = null },
      title = { Text(stringResource(R.string.dialog_delete_deal_title)) },
      text = { Text(stringResource(R.string.dialog_delete_deal_body)) },
      confirmButton = {
        TextButton(onClick = {
          deleting = null
          viewModel.delete(id)
        }) { Text(stringResource(R.string.action_delete)) }
      },
      dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
    )
  }
}

private val timeFormat = DateTimeFormatter.ofPattern("MMM d, h:mm a", Locale.US)

/** One quiet line after a challenge paused automatic costco.com prices: tap to continue in the visible page. */
@Composable
internal fun CostcoPricesPausedLine(onClick: () -> Unit) {
  Text(
    stringResource(R.string.prices_paused),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.primary,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier =
      Modifier
        .heightIn(min = 48.dp)
        .clickable(role = Role.Button, onClick = onClick)
        .wrapContentHeight(Alignment.CenterVertically),
  )
}

@Composable
private fun SyncStatusLine(state: DealsUiState) {
  val at = state.status.lastDealSyncAt
  val text =
    if (at == null) {
      stringResource(R.string.deals_never_synced)
    } else {
      stringResource(R.string.deals_last_synced, at.atZone(ZoneId.systemDefault()).format(timeFormat), state.status.lastDealSyncMessage)
    }
  Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(bottom = Spacing.sm)) {
    if (!state.status.lastDealSyncOk) {
      Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(Spacing.xs))
    }
    SyncStatusText(summary = text, details = if (at == null) "" else state.status.lastDealSyncDetails)
  }
}

@Composable
internal fun DealCard(
  deal: DealEntity,
  today: LocalDate,
  paidUnitCents: Long?,
  onDelete: () -> Unit,
  onOpen: () -> Unit,
  modifier: Modifier = Modifier,
  onSetShelfPrice: (Long?) -> Unit = {},
  lookingUp: Boolean = false,
) {
  val expired = deal.promoEnd?.isBefore(today) == true
  var showCoupon by rememberSaveable { mutableStateOf(false) }
  var editingShelf by rememberSaveable { mutableStateOf(false) }
  if (editingShelf) {
    ShelfPriceDialog(
      initialCents = deal.shelfPriceCents,
      onDismiss = { editingShelf = false },
      onSave = {
        editingShelf = false
        onSetShelfPrice(it)
      },
    )
  }
  if (showCoupon) {
    CouponSheet(
      title = deal.itemName.ifBlank { "Item ${deal.itemNumber}" },
      details = "${DealSources.label(deal.source)} · ${deal.promoStart.compact()} – ${deal.promoEnd?.pretty() ?: "?"}",
      ocrText = deal.ocrText,
      sourceUrl = deal.sourceUrl,
      onOpenUrl = { onOpen() },
      onDismiss = { showCoupon = false },
    )
  }
  OutlinedCard(modifier = modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg)) {
      val price =
        DealPricing.describe(
          deal.promoType,
          deal.discountCents,
          deal.promoPriceCents,
          deal.regularPriceCents,
          deal.finalPriceCents,
          paidUnitCents,
          deal.shelfPriceCents,
          deal.onlinePriceCents,
          deal.onlineFinalCents,
          onlineIsWarehouse = deal.onlineStatus == OnlineStatus.WAREHOUSE,
        )
      Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
          Text(deal.itemName.ifBlank { "Item ${deal.itemNumber}" }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
          Text(
            if (deal.matchMode == MatchMode.KEYWORD) stringResource(R.string.item_numbers_vary) else "#${deal.itemNumber}",
            style = MaterialTheme.typography.labelLarge.merge(MoneyTextStyle),
            color = MaterialTheme.colorScheme.primary,
          )
        }
        // Tap the price to add or change the shelf price when the book doesn't print one.
        val editable = price !is DealPrice.Final && deal.promoType == PromoType.AMOUNT_OFF
        val addPrice = stringResource(R.string.add_price)
        DealPriceBlock(
          price = price,
          muted = expired,
          onAddPrice = if (editable) ({ editingShelf = true }) else null,
          lookingUp = lookingUp,
          modifier =
            Modifier
              .padding(start = Spacing.sm)
              .widthIn(max = 200.dp)
              .then(if (editable) Modifier.clickable(onClickLabel = addPrice) { editingShelf = true } else Modifier),
        )
      }
      Text(
        "${deal.promoStart.compact()} – ${deal.promoEnd?.pretty() ?: stringResource(R.string.no_end_date)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.xs),
      )
      FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(top = Spacing.sm)) {
        Pill(Stores.displayName(deal.store), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        if (com.revanthmukka.pricetrack.data.repo.DealNotes.checkAmount(deal.notes) || (price is DealPrice.OffOnly && price.checkAmount)) {
          // The book's cents may be superscript ("$3³⁰"): look at the scan.
          CheckAmountChip(onClick = { showCoupon = true })
        }
        Pill(DealSources.label(deal.source), MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
        deal.quantityLimit?.let { Pill(stringResource(R.string.limit_n, it), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer) }
        if (expired) Pill(stringResource(R.string.expired), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (deal.sourceUrl.isNotBlank()) {
          TextButton(onClick = { if (deal.ocrText.isNotBlank()) showCoupon = true else onOpen() }) {
            Icon(Icons.Outlined.ImageSearch, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.action_view_source))
          }
        }
        IconButton(onClick = onDelete) {
          Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.cd_delete_deal, deal.itemName))
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddDealSheet(
  onDismiss: () -> Unit,
  onSave: (NewDeal) -> Unit,
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = SheetValue.Hidden,
      enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
  var number by rememberSaveable { mutableStateOf("") }
  var name by rememberSaveable { mutableStateOf("") }
  var fixed by rememberSaveable { mutableStateOf(false) }
  var amount by rememberSaveable { mutableStateOf("") }
  var start by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
  var end by rememberSaveable { mutableStateOf(LocalDate.now().plusDays(27).toString()) }
  var limit by rememberSaveable { mutableStateOf("") }
  var picking by rememberSaveable { mutableStateOf<String?>(null) }

  val itemNumber = normalizeItemNumber(number)
  val cents = Money.parseCents(amount)
  val limitValue = limit.toIntOrNull()
  val startDate = LocalDate.parse(start)
  val endDate = LocalDate.parse(end)
  val valid =
    itemNumber.length in 4..10 &&
      cents != null &&
      cents > 0 &&
      !endDate.isBefore(startDate) &&
      (limit.isBlank() || (limitValue != null && limitValue in 1..99))

  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
    Column(
      Modifier
        .padding(horizontal = Spacing.xl)
        .padding(bottom = Spacing.xl)
        .navigationBarsPadding()
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
      Text(stringResource(R.string.action_add_deal), style = MaterialTheme.typography.titleLarge)
      OutlinedTextField(
        value = number,
        onValueChange = { number = it },
        label = { Text(stringResource(R.string.field_item_number)) },
        singleLine = true,
        isError = number.isNotEmpty() && itemNumber.length !in 4..10,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
      )
      OutlinedTextField(
        value = name,
        onValueChange = { name = it },
        label = { Text(stringResource(R.string.field_deal_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
      )
      SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(selected = !fixed, onClick = { fixed = false }, shape = SegmentedButtonDefaults.itemShape(0, 2)) {
          Text(stringResource(R.string.dollars_off))
        }
        SegmentedButton(selected = fixed, onClick = { fixed = true }, shape = SegmentedButtonDefaults.itemShape(1, 2)) {
          Text(stringResource(R.string.sale_price))
        }
      }
      OutlinedTextField(
        value = amount,
        onValueChange = { amount = it },
        label = { Text(stringResource(if (fixed) R.string.sale_price else R.string.dollars_off)) },
        prefix = { Text("$") },
        singleLine = true,
        isError = amount.isNotEmpty() && (cents == null || cents <= 0),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
      )
      Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        TextButton(onClick = { picking = "start" }) {
          Icon(Icons.Outlined.CalendarMonth, contentDescription = null)
          Spacer(Modifier.width(Spacing.xs))
          Text(stringResource(R.string.starts_value, startDate.pretty()))
        }
        TextButton(onClick = { picking = "end" }) {
          Text(stringResource(R.string.ends_value, endDate.pretty()))
        }
      }
      OutlinedTextField(
        value = limit,
        onValueChange = { limit = it.filter(Char::isDigit).take(2) },
        label = { Text(stringResource(R.string.field_limit)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
      )
      Button(
        enabled = valid,
        modifier = Modifier.fillMaxWidth(),
        onClick = {
          onSave(
            NewDeal(
              itemNumber = itemNumber,
              itemName = name.ifBlank { "Item $itemNumber" },
              source = DealSources.MANUAL,
              promoType = if (fixed) PromoType.FIXED_PRICE else PromoType.AMOUNT_OFF,
              discountCents = if (fixed) null else cents,
              promoPriceCents = if (fixed) cents else null,
              promoStart = startDate,
              promoEnd = endDate,
              quantityLimit = limitValue,
              notes = "Added manually",
            ),
          )
        },
      ) { Text(stringResource(R.string.action_save)) }
    }
  }

  picking?.let { which ->
    val initial = if (which == "start") startDate else endDate
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
      onDismissRequest = { picking = null },
      confirmButton = {
        TextButton(onClick = {
          pickerState.selectedDateMillis?.let {
            val d = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()
            if (which == "start") start = d else end = d
          }
          picking = null
        }) { Text(stringResource(R.string.action_ok)) }
      },
      dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.action_cancel)) } },
    ) { DatePicker(state = pickerState) }
  }
}

/**
 * "Final $Y" with "Reg $Z, $X off" (or "Costco.com $Z" / "Warehouse $Z") underneath; "Final about
 * $Y (you paid $P)"; or just "$X off", with "Getting price…" while costco.com is being checked.
 */
@Composable
internal fun DealPriceBlock(
  price: DealPrice,
  muted: Boolean,
  modifier: Modifier = Modifier,
  onAddPrice: (() -> Unit)? = null,
  lookingUp: Boolean = false,
) {
  val color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else AppTheme.extended.savings
  Column(modifier, horizontalAlignment = Alignment.End) {
    when (price) {
      is DealPrice.Final -> {
        Text(stringResource(R.string.final_price, Money.format(price.finalCents)), style = MaterialTheme.typography.titleLarge.merge(MoneyTextStyle), color = color)
        val parts =
          listOfNotNull(
            price.regularCents?.let { stringResource(R.string.reg_price, Money.format(it)) },
            price.offCents?.takeIf { it > 0 }?.let { stringResource(R.string.amount_off, Money.format(it)) },
          )
        if (parts.isNotEmpty()) {
          Text(parts.joinToString(", "), style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      is DealPrice.FromPaid -> {
        Text(stringResource(R.string.final_about, Money.format(price.finalCents)), style = MaterialTheme.typography.titleLarge.merge(MoneyTextStyle), color = color)
        Text(
          stringResource(R.string.you_paid_off, Money.format(price.paidCents), Money.format(price.offCents)),
          style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      is DealPrice.FromShelf -> {
        Text(stringResource(R.string.final_price, Money.format(price.finalCents)), style = MaterialTheme.typography.titleLarge.merge(MoneyTextStyle), color = color)
        Text(
          stringResource(R.string.shelf_price_off, Money.format(price.shelfCents), Money.format(price.offCents)),
          style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      is DealPrice.FromCostcoCom -> {
        Text(stringResource(R.string.final_price, Money.format(price.finalCents)), style = MaterialTheme.typography.titleLarge.merge(MoneyTextStyle), color = color)
        Text(
          stringResource(
            if (price.warehouse) R.string.warehouse_price_off else R.string.costco_com_price_off,
            Money.format(price.onlineCents),
            Money.format(price.offCents ?: 0),
          ),
          style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      is DealPrice.OffOnly -> {
        Text(stringResource(R.string.amount_off, Money.format(price.offCents)), style = MaterialTheme.typography.titleLarge.merge(MoneyTextStyle), color = color)
        if (!lookingUp && onAddPrice != null) {
          TextButton(onClick = onAddPrice, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.add_price)) }
        }
      }
    }
    // costco.com is being checked for a deal that has no better price yet.
    if (lookingUp && (price is DealPrice.OffOnly || price is DealPrice.FromPaid)) {
      Text(stringResource(R.string.getting_price), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

/** "Add the shelf price": the regular price on the shelf tag, so the row can show the final price. */
@Composable
private fun ShelfPriceDialog(
  initialCents: Long?,
  onDismiss: () -> Unit,
  onSave: (Long?) -> Unit,
) {
  var text by rememberSaveable { mutableStateOf(initialCents?.let { Money.plain(it) }.orEmpty()) }
  val cents = Money.parseCents(text)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.shelf_dialog_title)) },
    text = {
      Column {
        Text(stringResource(R.string.add_price_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
          value = text,
          onValueChange = { text = it.take(10) },
          label = { Text(stringResource(R.string.shelf_dialog_field)) },
          prefix = { Text("$") },
          singleLine = true,
          isError = text.isNotEmpty() && (cents == null || cents <= 0),
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
      }
    },
    confirmButton = {
      TextButton(enabled = cents != null && cents > 0, onClick = { onSave(cents) }) { Text(stringResource(R.string.action_save)) }
    },
    dismissButton = {
      Row {
        if (initialCents != null) TextButton(onClick = { onSave(null) }) { Text(stringResource(R.string.action_clear)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
      }
    },
  )
}

/** "Check amount": the SAVE amount could be dollars or superscript cents; tapping shows the coupon scan. */
@Composable
internal fun CheckAmountChip(onClick: () -> Unit) {
  androidx.compose.material3.AssistChip(
    onClick = onClick,
    label = { Text(stringResource(R.string.check_amount), maxLines = 1) },
    leadingIcon = {
      androidx.compose.material3.Icon(
        androidx.compose.material.icons.Icons.Outlined.Info,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
    },
  )
}
