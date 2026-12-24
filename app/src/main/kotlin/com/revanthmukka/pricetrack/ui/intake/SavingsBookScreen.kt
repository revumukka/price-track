package com.revanthmukka.pricetrack.ui.intake

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.intake.IntakeInbox
import com.revanthmukka.pricetrack.data.ocr.CouponOcr
import com.revanthmukka.pricetrack.data.repo.DealRepository
import com.revanthmukka.pricetrack.data.repo.NewDeal
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.coupon.SamsInstantSavings
import com.revanthmukka.pricetrack.domain.coupon.SavingsBookDeal
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.SavingsBookRoute
import com.revanthmukka.pricetrack.ui.common.pretty
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import javax.inject.Inject

data class SavingsBookUi(
  val text: String = "",
  val working: Boolean = false,
  val start: LocalDate? = null,
  val end: LocalDate? = null,
  val deals: List<SavingsBookDeal> = emptyList(),
  val included: Set<Int> = emptySet(),
  val parsed: Boolean = false,
) {
  val canSave: Boolean get() = !working && start != null && end != null && !end.isBefore(start) && included.isNotEmpty()
}

/**
 * Sam's Club Instant Savings, brought in by the user: OCR of shared screenshots of the official book,
 * or a pasted list. Price Track never fetches the book itself (it sits behind a bot challenge).
 */
@HiltViewModel
class SavingsBookViewModel
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val ocr: CouponOcr,
    private val deals: DealRepository,
    inbox: IntakeInbox,
    savedState: SavedStateHandle,
    private val clock: Clock,
  ) : ViewModel() {
    private val _state = MutableStateFlow(SavingsBookUi())
    val state: StateFlow<SavingsBookUi> = _state
    private val events = Channel<String>(Channel.BUFFERED)
    val savedFlow = events.receiveAsFlow()

    init {
      if (savedState.toRoute<SavingsBookRoute>().fromShare) {
        inbox.takeBook()?.let {
          _state.update { s -> s.copy(text = it) }
          parse()
        }
      }
    }

    fun setText(text: String) = _state.update { it.copy(text = text.take(MAX_TEXT)) }

    fun setStart(date: LocalDate) = _state.update { it.copy(start = date) }

    fun setEnd(date: LocalDate) = _state.update { it.copy(end = date) }

    fun toggle(index: Int) = _state.update { s -> s.copy(included = if (index in s.included) s.included - index else s.included + index) }

    /** Reads screenshots of book pages on the device and appends their text. */
    fun addScreenshots(uris: List<Uri>) {
      if (uris.isEmpty()) return
      viewModelScope.launch {
        _state.update { it.copy(working = true) }
        try {
          val texts =
            uris.take(MAX_IMAGES).mapNotNull { uri ->
              val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } ?: return@mapNotNull null
              ocr.recognizeText(bytes)
            }
          _state.update { s -> s.copy(text = (s.text + "\n" + texts.joinToString("\n")).trim().take(MAX_TEXT)) }
          parse()
        } finally {
          _state.update { it.copy(working = false) }
        }
      }
    }

    fun parse() {
      val book = SamsInstantSavings.parse(_state.value.text, LocalDate.now(clock))
      _state.update { s ->
        s.copy(
          deals = book.deals,
          included = book.deals.indices.toSet(),
          start = book.range?.start ?: s.start,
          end = book.range?.end ?: s.end,
          parsed = true,
        )
      }
    }

    fun save() {
      val s = _state.value
      val start = s.start ?: return
      val end = s.end ?: return
      if (!s.canSave) return
      viewModelScope.launch {
        _state.update { it.copy(working = true) }
        try {
          val chosen = s.deals.filterIndexed { i, _ -> i in s.included }
          val newDeals =
            chosen.flatMap { d ->
              val from = d.range?.start ?: start
              val to = d.range?.end ?: end
              if (d.itemNumbers.isNotEmpty()) {
                d.itemNumbers.map { n -> deal(d, n, MatchMode.EXACT, from, to) }
              } else {
                listOf(deal(d, "VAR", MatchMode.KEYWORD, from, to))
              }
            }
          val saved = deals.saveDeals(newDeals)
          events.send("Saved $saved Sam's Club Instant Savings offer${if (saved == 1) "" else "s"}.")
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          events.send("Couldn't save: ${e.message ?: e.javaClass.simpleName}")
        } finally {
          _state.update { it.copy(working = false) }
        }
      }
    }

    private fun deal(
      d: SavingsBookDeal,
      number: String,
      mode: MatchMode,
      from: LocalDate,
      to: LocalDate,
    ) = NewDeal(
      itemNumber = number,
      itemName = d.title,
      source = DealSources.INSTANT_SAVINGS,
      promoType = PromoType.AMOUNT_OFF,
      discountCents = d.discountCents,
      promoPriceCents = null,
      promoStart = from,
      promoEnd = to,
      quantityLimit = d.quantityLimit,
      notes = if (mode == MatchMode.KEYWORD) "Instant Savings (items vary, verify)" else "Instant Savings",
      matchMode = mode,
      keywords = d.keywords.toList(),
      store = StoreIds.SAMS_CLUB,
      regularPriceCents = d.regularPriceCents,
      finalPriceCents = d.finalPriceCents,
    )

    private companion object {
      const val MAX_TEXT = 60_000
      const val MAX_IMAGES = 12
    }
  }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavingsBookScreen(
  onBack: () -> Unit,
  onSaved: (String) -> Unit,
  viewModel: SavingsBookViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val snackbar = remember { SnackbarHostState() }
  val uriHandler = LocalUriHandler.current
  var picking by rememberSaveable { mutableStateOf<String?>(null) }
  val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PICK)) { viewModel.addScreenshots(it) }
  LaunchedEffect(viewModel) { viewModel.savedFlow.collect { msg -> if (msg.startsWith("Saved")) onSaved(msg) else snackbar.showSnackbar(msg) } }

  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.book_title)) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) } },
        actions = { TextButton(onClick = viewModel::save, enabled = state.canSave) { Text(stringResource(R.string.action_save)) } },
      )
    },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      if (state.working) LinearProgressIndicator(Modifier.fillMaxWidth())
      LazyColumn(
        contentPadding = PaddingValues(Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
      ) {
        item("intro") {
          Column(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(stringResource(R.string.book_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
              OutlinedButton(onClick = { runCatching { uriHandler.openUri(OFFICIAL_BOOK) } }) {
                Icon(Icons.Outlined.OpenInBrowser, contentDescription = null)
                Spacer(Modifier.width(Spacing.xs))
                Text(stringResource(R.string.book_open_official))
              }
            }
            Button(onClick = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !state.working) {
              Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null)
              Spacer(Modifier.width(Spacing.xs))
              Text(stringResource(R.string.book_add_screenshots))
            }
            OutlinedTextField(
              value = state.text,
              onValueChange = viewModel::setText,
              label = { Text(stringResource(R.string.book_paste_label)) },
              modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp),
            )
            TextButton(onClick = viewModel::parse, enabled = state.text.isNotBlank() && !state.working) { Text(stringResource(R.string.book_read)) }
          }
        }
        if (state.parsed) {
          item("dates") {
            Column(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
              Text(pluralStringResource(R.plurals.book_found, state.deals.size, state.deals.size), style = MaterialTheme.typography.titleSmall)
              Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                OutlinedButton(onClick = { picking = "start" }) {
                  Text(state.start?.let { stringResource(R.string.book_valid_from, it.pretty()) } ?: stringResource(R.string.book_valid_from, "?"))
                }
                OutlinedButton(onClick = { picking = "end" }) {
                  Text(state.end?.let { stringResource(R.string.book_valid_until, it.pretty()) } ?: stringResource(R.string.book_valid_until, "?"))
                }
              }
              if (state.start == null || state.end == null) {
                Text(stringResource(R.string.book_pick_dates), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
              }
            }
          }
          itemsIndexed(state.deals) { i, d ->
            ListItem(
              modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth(),
              leadingContent = { Checkbox(checked = i in state.included, onCheckedChange = { viewModel.toggle(i) }) },
              supportingContent = {
                Text(
                  if (d.itemNumbers.isEmpty()) stringResource(R.string.book_items_vary) else d.itemNumbers.joinToString(", ") { "#$it" },
                  style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle),
                )
              },
              trailingContent = { Text(stringResource(R.string.book_off, Money.format(d.discountCents)), style = MaterialTheme.typography.titleSmall.merge(MoneyTextStyle)) },
            ) { Text(d.title, maxLines = 2, overflow = TextOverflow.Ellipsis) }
          }
        }
      }
    }
  }
  picking?.let { which ->
    val initial = (if (which == "start") state.start else state.end) ?: LocalDate.now()
    val pickerState = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
      onDismissRequest = { picking = null },
      confirmButton = {
        TextButton(onClick = {
          pickerState.selectedDateMillis?.let { ms ->
            val date = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
            if (which == "start") viewModel.setStart(date) else viewModel.setEnd(date)
          }
          picking = null
        }) { Text(stringResource(R.string.action_ok)) }
      },
      dismissButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.action_cancel)) } },
    ) { DatePicker(state = pickerState) }
  }
}

private const val OFFICIAL_BOOK = "https://www.samsclub.com/content/instant-savings-book"
private const val MAX_PICK = 12
