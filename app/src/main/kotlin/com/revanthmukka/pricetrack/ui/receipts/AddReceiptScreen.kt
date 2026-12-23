package com.revanthmukka.pricetrack.ui.receipts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.AccountPickerDialog
import com.revanthmukka.pricetrack.ui.common.pretty
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import javax.inject.Inject

@Serializable
private data class DraftItem(
  val itemNumber: String,
  val description: String,
  val qty: Int,
  val unitPriceCents: Long,
  val instantSavingsCents: Long,
)

data class AddReceiptState(
  val date: LocalDate,
  val warehouseName: String = "",
  val warehouseNumber: String = "",
  val barcode: String = "",
  val items: List<ParsedReceiptItem> = emptyList(),
  val saving: Boolean = false,
  /** null = not chosen yet (defaults to the first account). */
  val accountId: Long? = null,
)

sealed interface AddReceiptEvent {
  data object Saved : AddReceiptEvent

  data class Error(
    val message: String,
  ) : AddReceiptEvent
}

@HiltViewModel
class AddReceiptViewModel
  @Inject
  constructor(
    private val repo: ReceiptRepository,
    accountRepo: AccountRepository,
    private val savedState: SavedStateHandle,
    clock: Clock,
  ) : ViewModel() {
    private val json = Json
    private val _state =
      MutableStateFlow(
        AddReceiptState(
          date = savedState.get<String>("date")?.let(LocalDate::parse) ?: LocalDate.now(clock),
          warehouseName = savedState["wh_name"] ?: "",
          warehouseNumber = savedState["wh_number"] ?: "",
          barcode = savedState["barcode"] ?: "",
          accountId = savedState.get<Long>("account"),
          items =
            savedState.get<String>("items")?.let { raw ->
              runCatching { json.decodeFromString<List<DraftItem>>(raw) }.getOrDefault(emptyList()).map {
                ParsedReceiptItem(it.itemNumber, it.description, it.qty, it.unitPriceCents, it.instantSavingsCents)
              }
            } ?: emptyList(),
        ),
      )
    val state: StateFlow<AddReceiptState> = _state
    val accounts: StateFlow<List<AccountEntity>> =
      accountRepo.observeAccounts().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val events = Channel<AddReceiptEvent>(Channel.BUFFERED)
    val eventFlow = events.receiveAsFlow()

    private fun persist(s: AddReceiptState) {
      savedState["date"] = s.date.toString()
      savedState["wh_name"] = s.warehouseName
      savedState["wh_number"] = s.warehouseNumber
      savedState["barcode"] = s.barcode
      savedState["account"] = s.accountId
      savedState["items"] =
        json.encodeToString(
          s.items.map { DraftItem(it.itemNumber, it.description, it.qty, it.unitPriceCents, it.instantSavingsCents) },
        )
    }

    fun edit(transform: (AddReceiptState) -> AddReceiptState) {
      _state.update { transform(it).also(::persist) }
    }

    fun save() {
      val s = _state.value
      if (s.items.isEmpty() || s.saving) return
      edit { it.copy(saving = true) }
      viewModelScope.launch {
        val accountId = s.accountId ?: accounts.value.firstOrNull()?.id ?: AccountEntity.DEFAULT_ID
        val id = repo.addManual(s.date, s.warehouseName, s.warehouseNumber, s.barcode, s.items, accountId)
        edit { it.copy(saving = false) }
        events.send(if (id != null) AddReceiptEvent.Saved else AddReceiptEvent.Error("That receipt is already saved."))
      }
    }
  }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddReceiptScreen(
  onBack: () -> Unit,
  viewModel: AddReceiptViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  var pickingAccount by rememberSaveable { mutableStateOf(false) }
  var pickingDate by rememberSaveable { mutableStateOf(false) }
  var addingItem by rememberSaveable { mutableStateOf(false) }
  val snackbar = remember { SnackbarHostState() }

  LaunchedEffect(viewModel) {
    viewModel.eventFlow.collect {
      when (it) {
        AddReceiptEvent.Saved -> onBack()
        is AddReceiptEvent.Error -> snackbar.showSnackbar(it.message)
      }
    }
  }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.action_add_receipt)) },
        navigationIcon = {
          IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
        },
        actions = {
          TextButton(onClick = viewModel::save, enabled = state.items.isNotEmpty() && !state.saving) {
            Text(stringResource(R.string.action_save))
          }
        },
      )
    },
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding),
      contentPadding = PaddingValues(Spacing.lg),
      verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
      item {
        Column(Modifier.widthIn(max = Spacing.contentMaxWidth)) {
          OutlinedButton(onClick = { pickingDate = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Outlined.CalendarMonth, contentDescription = null)
            Spacer(Modifier.width(Spacing.sm))
            Text(stringResource(R.string.purchase_date_value, state.date.pretty()))
          }
          if (accounts.size > 1) {
            val chosen = accounts.firstOrNull { it.id == state.accountId } ?: accounts.first()
            OutlinedButton(onClick = { pickingAccount = true }, modifier = Modifier.fillMaxWidth()) {
              AccountAvatar(chosen)
              Spacer(Modifier.width(Spacing.sm))
              Text(stringResource(R.string.field_account_value, chosen.label))
            }
          }
          OutlinedTextField(
            value = state.warehouseName,
            onValueChange = { v -> viewModel.edit { it.copy(warehouseName = v) } },
            label = { Text(stringResource(R.string.field_warehouse_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
          Row {
            OutlinedTextField(
              value = state.warehouseNumber,
              onValueChange = { v -> viewModel.edit { it.copy(warehouseNumber = v.filter(Char::isDigit).take(5)) } },
              label = { Text(stringResource(R.string.field_warehouse_number)) },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Spacing.sm))
            OutlinedTextField(
              value = state.barcode,
              onValueChange = { v -> viewModel.edit { it.copy(barcode = v.filter(Char::isLetterOrDigit).take(30)) } },
              label = { Text(stringResource(R.string.field_barcode)) },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier.weight(1.5f),
            )
          }
          Spacer(Modifier.height(Spacing.md))
          Text(stringResource(R.string.label_items), style = MaterialTheme.typography.titleMedium)
        }
      }
      itemsIndexed(state.items) { index, item ->
        ListItem(
          supportingContent = {
            Text(
              "#${item.itemNumber} · ${item.qty} × ${Money.format(item.unitPriceCents)}",
              style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle),
            )
          },
          trailingContent = {
            IconButton(onClick = { viewModel.edit { s -> s.copy(items = s.items.filterIndexed { i, _ -> i != index }) } }) {
              Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.cd_delete_item, item.description))
            }
          },
        ) { Text(item.description.ifBlank { "Item ${item.itemNumber}" }) }
      }
      item {
        Button(onClick = { addingItem = true }) {
          Icon(Icons.Outlined.Add, contentDescription = null)
          Spacer(Modifier.width(Spacing.xs))
          Text(stringResource(R.string.add_item))
        }
      }
    }
  }

  if (pickingDate) {
    val pickerState =
      rememberDatePickerState(initialSelectedDateMillis = state.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
      onDismissRequest = { pickingDate = false },
      confirmButton = {
        TextButton(onClick = {
          pickerState.selectedDateMillis?.let { ms ->
            viewModel.edit { it.copy(date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()) }
          }
          pickingDate = false
        }) { Text(stringResource(R.string.action_ok)) }
      },
      dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.action_cancel)) } },
    ) { DatePicker(state = pickerState) }
  }
  if (pickingAccount) {
    AccountPickerDialog(
      title = stringResource(R.string.field_account),
      accounts = accounts,
      initial = state.accountId,
      onDismiss = { pickingAccount = false },
      onPick = { id ->
        pickingAccount = false
        viewModel.edit { it.copy(accountId = id) }
      },
    )
  }
  if (addingItem) {
    AddItemDialog(onDismiss = { addingItem = false }, onAdd = { item ->
      addingItem = false
      viewModel.edit { it.copy(items = it.items + item) }
    })
  }
}
