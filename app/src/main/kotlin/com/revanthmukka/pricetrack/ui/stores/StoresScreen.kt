package com.revanthmukka.pricetrack.ui.stores

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MemberReceiptCount
import com.revanthmukka.pricetrack.data.repo.RemoveReceipts
import com.revanthmukka.pricetrack.domain.store.MembershipCards
import com.revanthmukka.pricetrack.domain.store.StoreChip
import com.revanthmukka.pricetrack.domain.store.StoreChips
import com.revanthmukka.pricetrack.domain.store.StoreImport
import com.revanthmukka.pricetrack.domain.store.StorePicker
import com.revanthmukka.pricetrack.ui.AccountsViewModel
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.theme.Spacing
import com.revanthmukka.pricetrack.ui.update.agoText
import java.time.Duration
import java.time.Instant

/** Card numbers shorter than this are partial (older versions asked for the last 4 digits) and can't be shown as a barcode. */
const val MIN_CARD_DIGITS = 6

/** One row of the Stores tab. */
data class StoreRow(
  val account: AccountEntity,
  val ownerName: String,
  val chip: StoreChip,
  val receipts: MemberReceiptCount?,
) {
  val hasCard: Boolean get() = MembershipCards.normalize(account.membershipNumber).length >= MIN_CARD_DIGITS
  val canImport: Boolean get() = StoreImport.supported(account.store)
}

/** What the Stores tab can do (the screen wires it; tests pass no-ops). */
data class StoresActions(
  val onAdd: () -> Unit = {},
  val onAddCard: () -> Unit = {},
  val onSettings: () -> Unit = {},
  val onShowCard: (Long) -> Unit = {},
  val onSync: (AccountEntity) -> Unit = {},
  val onFix: (AccountEntity) -> Unit = {},
  val onEdit: (Long) -> Unit = {},
  val onMove: (Long, Int) -> Unit = { _, _ -> },
  val onReimport: (AccountEntity) -> Unit = {},
  val onDisconnect: (AccountEntity) -> Unit = {},
  val onRemove: (AccountEntity) -> Unit = {},
  val onSaveSuggestion: (Long, String) -> Unit = { _, _ -> },
  val onDismissSuggestion: (Long) -> Unit = {},
)

fun storeRows(
  accounts: List<AccountEntity>,
  people: Map<Long, String>,
  counts: Map<Long, MemberReceiptCount>,
  syncing: Set<Long>,
): List<StoreRow> =
  accounts.map { a ->
    StoreRow(
      account = a,
      ownerName = a.ownerPersonId?.let { people[it] } ?: a.label,
      chip = StoreChips.chip(a.store, a.status, a.lastSyncAt != null, a.lastSyncOk, a.id in syncing),
      receipts = counts[a.id],
    )
  }

/** Stores: every store account with its status, one "needs attention" banner, and the add flow. */
@Composable
fun StoresScreen(
  snackbar: SnackbarHostState,
  actions: StoresActions,
  viewModel: AccountsViewModel,
) {
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  val people by viewModel.people.collectAsStateWithLifecycle()
  val counts by viewModel.receiptCounts.collectAsStateWithLifecycle()
  val syncing by viewModel.syncing.collectAsStateWithLifecycle()
  val suggestions by viewModel.cardSuggestions.collectAsStateWithLifecycle()
  var removingId by rememberSaveable { mutableStateOf<Long?>(null) }
  val resources = LocalResources.current
  LaunchedEffect(viewModel, resources) {
    viewModel.removalFlow.collect { r ->
      val result =
        snackbar.showSnackbar(resources.getString(R.string.store_removed, r.label), actionLabel = resources.getString(R.string.action_undo), duration = SnackbarDuration.Short)
      if (result == SnackbarResult.ActionPerformed) viewModel.undoRemove(r.id)
    }
  }
  LaunchedEffect(viewModel) { viewModel.messageFlow.collect { snackbar.showSnackbar(it) } }
  val rows = storeRows(accounts, people.associate { it.id to it.name }, counts, syncing)
  StoresContent(
    rows = rows,
    suggestions = suggestions,
    sharedSessionNote = !viewModel.isolatedSessions && accounts.count { StoreImport.supported(it.store) } > 1,
    snackbar = snackbar,
    actions = actions.copy(onRemove = { removingId = it.id }),
  )
  removingId?.let { id ->
    val account = accounts.firstOrNull { it.id == id }
    val other = accounts.firstOrNull { it.id != id }
    if (account == null || other == null) {
      removingId = null
    } else {
      RemoveStoreDialog(
        account = account,
        keepUnder = other,
        count = { viewModel.receiptCount(id) },
        onDismiss = { removingId = null },
        onRemove = { choice ->
          removingId = null
          viewModel.remove(account, choice)
        },
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoresContent(
  rows: List<StoreRow>,
  suggestions: Map<Long, String>,
  sharedSessionNote: Boolean,
  snackbar: SnackbarHostState,
  actions: StoresActions,
) {
  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.stores_title)) },
        actions = {
          IconButton(onClick = actions.onSettings) { Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.action_settings)) }
        },
      )
    },
    floatingActionButton = {
      if (rows.isNotEmpty()) {
        ExtendedFloatingActionButton(
          onClick = actions.onAdd,
          icon = { Icon(Icons.Outlined.Add, contentDescription = null) },
          text = { Text(stringResource(R.string.action_add_store)) },
        )
      }
    },
  ) { padding ->
    if (rows.isEmpty()) {
      Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        EmptyState(
          illustration = R.drawable.illus_tag,
          title = stringResource(R.string.stores_empty_title),
          body = stringResource(R.string.stores_empty_body),
          actionLabel = stringResource(R.string.action_add_store),
          onAction = actions.onAdd,
        )
        TextButton(onClick = actions.onAddCard, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_just_card)) }
      }
      return@Scaffold
    }
    val attention = rows.filter { StoreChips.needsAttention(it.chip) }
    LazyVerticalGrid(
      columns = GridCells.Adaptive(minSize = 340.dp),
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, top = Spacing.sm, bottom = 96.dp),
      horizontalArrangement = Arrangement.spacedBy(Spacing.md),
      verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
      if (attention.isNotEmpty()) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "attention") {
          AttentionBanner(attention, onFix = { actions.onFix(attention.first().account) })
        }
      }
      if (sharedSessionNote) {
        item(span = { GridItemSpan(maxLineSpan) }, key = "shared") {
          Text(stringResource(R.string.stores_shared_session), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      rows.forEach { row ->
        suggestions[row.account.id]?.let { number ->
          item(span = { GridItemSpan(maxLineSpan) }, key = "suggest-${row.account.id}") {
            CardSuggestion(row.account.label, number, onSave = { actions.onSaveSuggestion(row.account.id, number) }, onDismiss = { actions.onDismissSuggestion(row.account.id) })
          }
        }
      }
      items(rows, key = { it.account.id }) { row ->
        val index = rows.indexOf(row)
        StoreCard(row, canMoveUp = index > 0, canMoveDown = index < rows.lastIndex, canRemove = rows.size > 1, actions = actions)
      }
    }
  }
}

@Composable
private fun AttentionBanner(
  rows: List<StoreRow>,
  onFix: () -> Unit,
) {
  Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)) {
    Row(Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.xs, bottom = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Outlined.WarningAmber, contentDescription = null)
      Spacer(Modifier.width(Spacing.md))
      Text(
        if (rows.size == 1) stringResource(R.string.stores_attention_one, rowTitle(rows.first())) else pluralStringResource(R.plurals.stores_attention_many, rows.size, rows.size),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.weight(1f),
      )
      TextButton(onClick = onFix, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_fix)) }
    }
  }
}

@Composable
private fun rowTitle(row: StoreRow): String = if (row.account.store == StorePicker.OTHER) row.account.label else storeName(row.account.store)

@Composable
private fun StoreCard(
  row: StoreRow,
  canMoveUp: Boolean,
  canMoveDown: Boolean,
  canRemove: Boolean,
  actions: StoresActions,
) {
  val a = row.account
  var menu by rememberSaveable { mutableStateOf(false) }
  val title = rowTitle(row)
  OutlinedCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        com.revanthmukka.pricetrack.ui.common.StoreIcon(a.store, size = 40.dp, name = title)
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
          Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
          if (a.store != StorePicker.OTHER || row.ownerName != a.label) {
            Text(row.ownerName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
          }
        }
        IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.cd_store_actions, title)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
          val close: (() -> Unit) -> () -> Unit = { action ->
            {
              menu = false
              action()
            }
          }
          DropdownMenuItem(text = { Text(stringResource(R.string.action_edit)) }, onClick = close { actions.onEdit(a.id) })
          if (canMoveUp) DropdownMenuItem(text = { Text(stringResource(R.string.action_move_up)) }, onClick = close { actions.onMove(a.id, -1) })
          if (canMoveDown) DropdownMenuItem(text = { Text(stringResource(R.string.action_move_down)) }, onClick = close { actions.onMove(a.id, 1) })
          if (row.canImport && a.lastSyncAt != null) {
            DropdownMenuItem(text = { Text(stringResource(R.string.action_reimport_history)) }, onClick = close { actions.onReimport(a) })
          }
          if (row.canImport && a.lastSyncAt != null && row.chip != StoreChip.NEEDS_SIGN_IN) {
            DropdownMenuItem(text = { Text(stringResource(R.string.action_disconnect)) }, onClick = close { actions.onDisconnect(a) })
          }
          if (canRemove) DropdownMenuItem(text = { Text(stringResource(R.string.action_remove)) }, onClick = close { actions.onRemove(a) })
        }
      }
      Spacer(Modifier.height(Spacing.sm))
      Row(verticalAlignment = Alignment.CenterVertically) {
        StatusChip(row.chip)
        Spacer(Modifier.width(Spacing.sm))
        Text(statLine(row), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
      Spacer(Modifier.height(Spacing.sm))
      FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (row.hasCard) {
          OutlinedButton(onClick = { actions.onShowCard(a.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Outlined.CreditCard, contentDescription = null)
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.action_show_card))
          }
        }
        when {
          !row.canImport -> Unit
          StoreChips.needsAttention(row.chip) -> TextButton(onClick = { actions.onFix(a) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_fix)) }
          row.chip == StoreChip.CARD_ONLY -> TextButton(onClick = { actions.onFix(a) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_connect_store)) }
          row.chip == StoreChip.CONNECTED -> TextButton(onClick = { actions.onSync(a) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_sync)) }
          else -> Unit
        }
      }
    }
  }
}

/** "312 receipts · synced 2 h ago", or the card number for card-only rows. */
@Composable
private fun statLine(row: StoreRow): String {
  val res = LocalResources.current
  val a = row.account
  if (!row.canImport || (row.chip == StoreChip.CARD_ONLY && a.lastSyncAt == null)) {
    return if (row.hasCard) stringResource(R.string.store_card_masked, MembershipCards.mask(a.membershipNumber)) else stringResource(R.string.store_no_card)
  }
  val n = row.receipts?.count ?: 0
  val synced =
    a.lastSyncAt?.let { stringResource(R.string.store_synced_ago, agoText(res, Duration.between(it, Instant.now()).toMinutes().coerceAtLeast(0))) }
      ?: stringResource(R.string.store_never_synced)
  return pluralStringResource(R.plurals.store_receipts, n, n) + " · " + synced
}

@Composable
private fun StatusChip(chip: StoreChip) {
  val label =
    when (chip) {
      StoreChip.CONNECTED -> R.string.chip_connected
      StoreChip.SYNCING -> R.string.chip_syncing
      StoreChip.NEEDS_SIGN_IN -> R.string.chip_needs_sign_in
      StoreChip.NEEDS_YOU -> R.string.chip_needs_you
      StoreChip.CARD_ONLY -> R.string.chip_card_only
      StoreChip.SITE_CHANGED -> R.string.chip_site_changed
    }
  val attention = StoreChips.needsAttention(chip)
  AssistChip(
    onClick = {},
    enabled = false,
    label = { Text(stringResource(label), maxLines = 1) },
    colors =
      AssistChipDefaults.assistChipColors(
        disabledContainerColor = if (attention) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        disabledLabelColor = if (attention) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
      ),
    border = null,
  )
}

@Composable
private fun CardSuggestion(
  label: String,
  number: String,
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  OutlinedCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg)) {
      Text(stringResource(R.string.card_suggest_title, label), style = MaterialTheme.typography.titleSmall)
      Text(stringResource(R.string.card_suggest_body, MembershipCards.mask(number)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_no_thanks)) }
        TextButton(onClick = onSave) { Text(stringResource(R.string.action_save)) }
      }
    }
  }
}

@Composable
private fun RemoveStoreDialog(
  account: AccountEntity,
  keepUnder: AccountEntity,
  count: suspend () -> Int,
  onDismiss: () -> Unit,
  onRemove: (RemoveReceipts) -> Unit,
) {
  var receipts by rememberSaveable { mutableStateOf<Int?>(null) }
  LaunchedEffect(account.id) { receipts = count() }
  val n = receipts
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.remove_account_title, account.label)) },
    text = {
      Column {
        if (n != null && n > 0) {
          Text(pluralStringResource(R.plurals.remove_account_body, n, account.label, n))
          Spacer(Modifier.height(Spacing.sm))
          TextButton(onClick = { onRemove(RemoveReceipts.MoveTo(keepUnder.id)) }) { Text(stringResource(R.string.remove_move_to, keepUnder.label)) }
          TextButton(onClick = { onRemove(RemoveReceipts.Delete) }) { Text(stringResource(R.string.remove_delete), color = MaterialTheme.colorScheme.error) }
        } else if (n == 0) {
          Text(stringResource(R.string.remove_account_empty, account.label))
        }
      }
    },
    confirmButton = {
      if (n == 0) TextButton(onClick = { onRemove(RemoveReceipts.Delete) }) { Text(stringResource(R.string.action_remove)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
