package com.revanthmukka.pricetrack.ui.intake

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.AssignmentReturn
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.ReturnCandidateRow
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.store.AdjustmentKind
import com.revanthmukka.pricetrack.domain.store.ClaimWindows
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.AccountPickerDialog
import com.revanthmukka.pricetrack.ui.common.pretty
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PurchaseEditorScreen(
  onBack: () -> Unit,
  onSaved: (String) -> Unit,
  onOpenSavingsBook: () -> Unit = {},
  viewModel: PurchaseEditorViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val setups by viewModel.setups.collectAsStateWithLifecycle()
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  val snackbar = remember { SnackbarHostState() }
  var pickingDate by rememberSaveable { mutableStateOf(false) }
  var editingIndex by rememberSaveable { mutableStateOf<Int?>(null) }
  var adding by rememberSaveable { mutableStateOf(false) }
  var pickingAccount by rememberSaveable { mutableStateOf(false) }

  LaunchedEffect(viewModel) {
    viewModel.eventFlow.collect {
      when (it) {
        is EditorEvent.Saved -> onSaved(it.message)
        is EditorEvent.Error -> snackbar.showSnackbar(it.message)
        EditorEvent.OpenSavingsBook -> onOpenSavingsBook()
      }
    }
  }

  val draft = state.draft
  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.editor_title)) },
        navigationIcon = {
          IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
        },
        actions = {
          TextButton(onClick = viewModel::save, enabled = state.canSave) { Text(stringResource(R.string.action_save)) }
        },
      )
    },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      if (state.working || state.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
      LazyColumn(
        contentPadding = PaddingValues(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
      ) {
        state.note?.let { note ->
          item("note") {
            Surface(
              color = MaterialTheme.colorScheme.secondaryContainer,
              contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
              shape = MaterialTheme.shapes.medium,
              modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(),
            ) { Text(note, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(Spacing.md)) }
          }
        }
        if (draft.isReturn) {
          item("return") {
            ListItem(
              modifier =
                Modifier
                  .widthIn(max = Spacing.contentMaxWidth)
                  .fillMaxWidth()
                  .toggleable(value = true, role = Role.Switch, onValueChange = { viewModel.setReturn(false) }),
              leadingContent = { Icon(Icons.AutoMirrored.Outlined.AssignmentReturn, contentDescription = null) },
              trailingContent = { Switch(checked = true, onCheckedChange = null) },
            ) { Text(stringResource(if (draft.isPriceAdjustment) R.string.editor_is_price_adjustment else R.string.editor_is_return)) }
          }
        }
        if (draft.pickingReturn) {
          item("return-pick") {
            ReturnPicker(
              candidates = state.returnCandidates,
              onMark = viewModel::markPickedReturned,
              modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(),
            )
          }
        }
        item("store") {
          Column(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth()) {
            Text(stringResource(R.string.field_store), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Spacing.xs))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
              setups.filter { it.enabled || it.id == draft.store }.forEach { s ->
                FilterChip(selected = draft.store == s.id, onClick = { viewModel.setStore(s.id) }, label = { Text(s.policy.displayName) })
              }
            }
            val deadline = viewModel.deadline(state, setups)
            val setup = setups.firstOrNull { it.id == draft.store }
            if (deadline != null && setup != null) {
              val days = ClaimWindows.daysLeft(deadline, LocalDate.now())
              Spacer(Modifier.height(Spacing.xs))
              val left = days.coerceAtLeast(0).toInt()
              Text(
                pluralStringResource(
                  if (setup.policy.kind == AdjustmentKind.RETURN_AND_REBUY) R.plurals.editor_return_by else R.plurals.editor_claim_by,
                  left,
                  deadline.pretty(),
                  left,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
        item("details") {
          Column(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            OutlinedButton(onClick = { pickingDate = true }, modifier = Modifier.fillMaxWidth()) {
              Icon(Icons.Outlined.CalendarMonth, contentDescription = null)
              Spacer(Modifier.width(Spacing.sm))
              Text(stringResource(R.string.purchase_date_value, state.date.pretty()))
            }
            OutlinedTextField(
              value = draft.orderId,
              onValueChange = { v -> viewModel.edit { it.copy(orderId = v.take(40)) } },
              label = { Text(stringResource(R.string.field_order_id)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
              value = draft.location,
              onValueChange = { v -> viewModel.edit { it.copy(location = v.take(60)) } },
              label = { Text(stringResource(R.string.field_location)) },
              singleLine = true,
              modifier = Modifier.fillMaxWidth(),
            )
            // Who paid: household members (Costco logins double as members for every store).
            if (accounts.size > 1) {
              val chosen = accounts.firstOrNull { it.id == draft.accountId } ?: accounts.first()
              OutlinedButton(onClick = { pickingAccount = true }, modifier = Modifier.fillMaxWidth()) {
                AccountAvatar(chosen)
                Spacer(Modifier.width(Spacing.sm))
                Text(stringResource(R.string.field_account_value, chosen.label))
              }
            }
            Spacer(Modifier.height(Spacing.sm))
            Text(stringResource(R.string.label_items), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
          }
        }
        itemsIndexed(draft.items) { index, item ->
          ListItem(
            modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(),
            supportingContent = {
              val id = if (item.productId.isNotBlank()) "#${item.productId} · " else ""
              Text("$id${item.qty} × ${Money.format(item.unitPriceCents)}", style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle))
            },
            trailingContent = {
              Row {
                IconButton(onClick = { editingIndex = index }) { Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.cd_edit_item, item.name)) }
                IconButton(onClick = { viewModel.removeItem(index) }) {
                  Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.cd_delete_item, item.name))
                }
              }
            },
          ) {
            Text(
              item.name.ifBlank { stringResource(R.string.editor_unnamed_item) },
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              color = if (item.name.isBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
          }
        }
        item("add") {
          Row(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth()) {
            OutlinedButton(onClick = { adding = true }) {
              Icon(Icons.Outlined.Add, contentDescription = null)
              Spacer(Modifier.width(Spacing.xs))
              Text(stringResource(R.string.add_item))
            }
          }
        }
      }
    }
  }

  if (pickingDate) {
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = state.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
      onDismissRequest = { pickingDate = false },
      confirmButton = {
        TextButton(onClick = {
          pickerState.selectedDateMillis?.let { ms ->
            viewModel.edit { it.copy(date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toString()) }
          }
          pickingDate = false
        }) { Text(stringResource(R.string.action_ok)) }
      },
      dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.action_cancel)) } },
    ) { DatePicker(state = pickerState) }
  }
  editingIndex?.let { index ->
    val item = draft.items.getOrNull(index)
    if (item == null) {
      editingIndex = null
    } else {
      ItemEditDialog(initial = item, onDismiss = { editingIndex = null }, onSave = {
        viewModel.updateItem(index, it)
        editingIndex = null
      })
    }
  }
  if (adding) {
    ItemEditDialog(initial = EditItem(), onDismiss = { adding = false }, onSave = {
      viewModel.addItem(it)
      adding = false
    })
  }
  if (pickingAccount) {
    AccountPickerDialog(
      title = stringResource(R.string.field_account),
      accounts = accounts,
      initial = draft.accountId,
      onDismiss = { pickingAccount = false },
      onPick = { id ->
        pickingAccount = false
        viewModel.edit { it.copy(accountId = id) }
      },
    )
  }
}

/** "Which item was returned?": purchases from this store with checkboxes, newest first. */
@Composable
private fun ReturnPicker(
  candidates: List<ReturnCandidateRow>,
  onMark: (Set<Long>) -> Unit,
  modifier: Modifier = Modifier,
) {
  var picked by rememberSaveable { mutableStateOf(setOf<Long>()) }
  Column(modifier) {
    Text(stringResource(R.string.return_pick_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
    Text(stringResource(R.string.return_pick_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (candidates.isEmpty()) {
      Text(stringResource(R.string.return_pick_none), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = Spacing.sm))
    }
    candidates.take(MAX_PICK_ROWS).forEach { c ->
      val checked = c.itemId in picked
      ListItem(
        modifier =
          Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox) { on ->
            picked = if (on) picked + c.itemId else picked - c.itemId
          },
        leadingContent = { Checkbox(checked = checked, onCheckedChange = null) },
        supportingContent = {
          Text(
            listOf(c.purchaseDate.pretty(), if (c.itemNumber.isNotBlank()) "#${c.itemNumber}" else "", "${c.qty - c.returnedQty}×")
              .filter { it.isNotBlank() }
              .joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
          )
        },
      ) { Text(c.name, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
    Button(onClick = { onMark(picked) }, enabled = picked.isNotEmpty(), modifier = Modifier.padding(top = Spacing.sm)) {
      Text(stringResource(R.string.action_mark_picked_returned))
    }
  }
}

private const val MAX_PICK_ROWS = 60

@Composable
private fun ItemEditDialog(
  initial: EditItem,
  onDismiss: () -> Unit,
  onSave: (EditItem) -> Unit,
) {
  var name by rememberSaveable { mutableStateOf(initial.name) }
  var productId by rememberSaveable { mutableStateOf(initial.productId) }
  var qty by rememberSaveable { mutableStateOf(initial.qty.toString()) }
  var price by rememberSaveable { mutableStateOf(if (initial.unitPriceCents > 0) Money.plain(initial.unitPriceCents) else "") }
  val cents = Money.parseCents(price)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(if (initial.name.isBlank()) R.string.add_item else R.string.edit_item)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        OutlinedTextField(value = name, onValueChange = { name = it.take(200) }, label = { Text(stringResource(R.string.field_item_name)) }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
          value = productId,
          onValueChange = { productId = it.filter { c -> c.isLetterOrDigit() }.take(20) },
          label = { Text(stringResource(R.string.field_product_id)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
          OutlinedTextField(
            value = qty,
            onValueChange = { qty = it.filter(Char::isDigit).take(3) },
            label = { Text(stringResource(R.string.field_qty)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
          )
          OutlinedTextField(
            value = price,
            onValueChange = { price = it.take(10) },
            label = { Text(stringResource(R.string.field_price_paid)) },
            singleLine = true,
            isError = price.isNotBlank() && cents == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1.5f),
          )
        }
        initial.currentPriceCents?.let {
          Text(stringResource(R.string.editor_current_price, Money.format(it)), style = MaterialTheme.typography.bodySmall)
        }
      }
    },
    confirmButton = {
      TextButton(
        enabled = name.isNotBlank() && cents != null && cents > 0,
        onClick = {
          onSave(initial.copy(name = name.trim(), productId = productId, qty = qty.toIntOrNull()?.coerceAtLeast(1) ?: 1, unitPriceCents = cents ?: 0))
        },
      ) { Text(stringResource(R.string.action_save)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
