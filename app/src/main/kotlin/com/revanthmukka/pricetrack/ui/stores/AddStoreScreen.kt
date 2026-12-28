package com.revanthmukka.pricetrack.ui.stores

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.PersonEntity
import com.revanthmukka.pricetrack.data.db.ReviewReceiptRow
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.store.AddStep
import com.revanthmukka.pricetrack.domain.store.AddStoreState
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.StoreImport
import com.revanthmukka.pricetrack.domain.store.StorePicker
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.card.BarcodeImage
import com.revanthmukka.pricetrack.ui.common.StoreArtwork
import com.revanthmukka.pricetrack.ui.common.StoreIcon
import com.revanthmukka.pricetrack.ui.theme.Spacing

private val FlowMaxWidth = 560.dp

/** Store name for a tile or title ("Other card" for [StorePicker.OTHER]). */
@Composable
fun storeName(store: String?): String =
  when (store) {
    null -> ""
    StorePicker.OTHER -> stringResource(R.string.add_other_card)
    else -> Stores.displayName(store)
  }

/** The full-screen "Add a store" flow for every entry point. [onOpenSignIn] opens the store's website for an account. */
@Composable
fun AddStoreScreen(
  onClose: () -> Unit,
  onOpenSignIn: (store: String, accountId: Long) -> Unit,
  viewModel: AddStoreViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val people by viewModel.people.collectAsStateWithLifecycle()
  val review by viewModel.review.collectAsStateWithLifecycle()
  val unchecked by viewModel.unchecked.collectAsStateWithLifecycle()
  val doneName by viewModel.doneName.collectAsStateWithLifecycle()
  val context = LocalContext.current
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResumed() }
  LaunchedEffect(state.step) { viewModel.openIfNeeded(onOpenSignIn) }
  val scan: () -> Unit = {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS).enableAutoZoom().build()
    GmsBarcodeScanning
      .getClient(context, options)
      .startScan()
      .addOnSuccessListener { code -> code.rawValue?.let { viewModel.scanned(it, barcodeFormatName(code.format)) } }
  }
  var hasCardAlready by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(state.step, state.accountId) { if (state.step == AddStep.DONE) hasCardAlready = viewModel.accountHasCard() }
  BackHandler { if (!viewModel.back()) onClose() }
  AddStoreContent(
    state = state,
    people = people,
    review = review,
    unchecked = unchecked,
    doneName = doneName,
    doneHasCard = hasCardAlready,
    actions =
      AddStoreActions(
        onClose = onClose,
        onBack = { if (!viewModel.back()) onClose() },
        onPick = viewModel::pick,
        onScan = scan,
        onConfirmScan = viewModel::confirmScan,
        onChooseImport = viewModel::chooseImport,
        onChooseCard = viewModel::chooseCard,
        onContinueToSite = { viewModel.continueToSignIn(onOpenSignIn) },
        onReopenSite = { state.accountId?.let { onOpenSignIn(state.store ?: StoreIds.COSTCO, it) } },
        onToggleTrip = viewModel::toggle,
        onImport = viewModel::importReviewed,
        onEnterNumber = viewModel::enterNumber,
        onTyped = viewModel::typed,
        onPreviewNext = viewModel::previewNext,
        onSaveCard = viewModel::saveCard,
        onAddCard = viewModel::addCardForThisAccount,
        onAddAnother = viewModel::addAnother,
      ),
  )
}

/** Everything the flow's steps can do (the screen wires it to the ViewModel; tests pass no-ops). */
data class AddStoreActions(
  val onClose: () -> Unit = {},
  val onBack: () -> Unit = {},
  val onPick: (String) -> Unit = {},
  val onScan: () -> Unit = {},
  val onConfirmScan: (Boolean) -> Unit = {},
  val onChooseImport: () -> Unit = {},
  val onChooseCard: () -> Unit = {},
  val onContinueToSite: () -> Unit = {},
  val onReopenSite: () -> Unit = {},
  val onToggleTrip: (Long) -> Unit = {},
  val onImport: () -> Unit = {},
  val onEnterNumber: () -> Unit = {},
  val onTyped: (String) -> Unit = {},
  val onPreviewNext: () -> Unit = {},
  val onSaveCard: (personId: Long?, personName: String, cardName: String) -> Unit = { _, _, _ -> },
  val onAddCard: () -> Unit = {},
  val onAddAnother: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddStoreContent(
  state: AddStoreState,
  people: List<PersonEntity>,
  review: List<ReviewReceiptRow>,
  unchecked: Set<Long>,
  doneName: String,
  doneHasCard: Boolean,
  actions: AddStoreActions,
) {
  // "Whose card?" choices live here so the bottom button can save them.
  var personId by rememberSaveable(state.step) { mutableStateOf(state.ownerPersonId) }
  var personName by rememberSaveable(state.step) { mutableStateOf("") }
  var cardName by rememberSaveable(state.step) { mutableStateOf("") }
  var typed by rememberSaveable(state.step) { mutableStateOf("") }
  var learnMore by rememberSaveable { mutableStateOf(false) }
  val store = storeName(state.store)
  Scaffold(
    topBar = {
      Column {
        TopAppBar(
          title = { Text(stringResource(R.string.add_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
          navigationIcon = {
            if (state.isFirstStep) {
              IconButton(onClick = actions.onClose) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close)) }
            } else {
              IconButton(onClick = actions.onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
            }
          },
        )
        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
      }
    },
    bottomBar = {
      val primary = primaryButton(state, review, unchecked, typed, personId, personName, cardName, actions)
      if (primary != null) {
        Surface(tonalElevation = 2.dp) {
          Box(Modifier.fillMaxWidth().padding(Spacing.lg).imePadding(), contentAlignment = Alignment.Center) {
            Column(Modifier.widthIn(max = FlowMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
              Button(onClick = primary.second, enabled = primary.third, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(primary.first, textAlign = TextAlign.Center)
              }
              SecondaryButtons(state, doneHasCard, actions)
            }
          }
        }
      }
    },
  ) { padding ->
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
      AnimatedContent(targetState = state.step, label = "add-store-step") { step ->
        if (step == AddStep.PICK) {
          PickStep(state, actions, Modifier.widthIn(max = FlowMaxWidth))
        } else {
          Column(
            Modifier
              .fillMaxSize()
              .verticalScroll(rememberScrollState())
              .padding(horizontal = Spacing.xl, vertical = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Column(Modifier.widthIn(max = FlowMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
              when (step) {
                AddStep.PICK -> Unit
                AddStep.SCAN_CONFIRM -> ScanConfirmStep(state, actions)
                AddStep.WHAT -> WhatStep(state, store, actions)
                AddStep.TRUST -> TrustStep(state, onLearnMore = { learnMore = true })
                AddStep.SIGN_IN -> SignInStep(state, store)
                AddStep.REVIEW -> ReviewStep(review, unchecked, actions)
                AddStep.CARD_SCAN -> CardScanStep(state, actions)
                AddStep.CARD_ENTER -> CardEnterStep(typed, onTyped = { typed = it.filter(Char::isDigit).take(AddStoreState.MAX_DIGITS) })
                AddStep.CARD_PREVIEW -> CardPreviewStep(state, store)
                AddStep.WHOSE ->
                  WhoseStep(
                    state = state,
                    people = people,
                    personId = personId,
                    personName = personName,
                    cardName = cardName,
                    onPerson = {
                      personId = it
                      personName = ""
                    },
                    onPersonName = {
                      personName = it.take(40)
                      personId = null
                    },
                    onCardName = { cardName = it.take(40) },
                  )
                AddStep.DONE -> DoneStep(state, doneName, doneHasCard)
              }
            }
          }
        }
      }
    }
  }
  if (learnMore) {
    ModalBottomSheet(onDismissRequest = { learnMore = false }) {
      Column(Modifier.padding(horizontal = Spacing.xl).padding(bottom = Spacing.xl), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        Text(stringResource(R.string.add_learn_more), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.add_learn_more_body), style = MaterialTheme.typography.bodyMedium)
      }
    }
  }
}

/** Label, action and enabled state of the bottom button for each step (null = no bottom button). */
@Composable
private fun primaryButton(
  state: AddStoreState,
  review: List<ReviewReceiptRow>,
  unchecked: Set<Long>,
  typed: String,
  personId: Long?,
  personName: String,
  cardName: String,
  actions: AddStoreActions,
): Triple<String, () -> Unit, Boolean>? =
  when (state.step) {
    AddStep.TRUST -> Triple(stringResource(R.string.add_continue_to, StoreImport.site(state.store)), actions.onContinueToSite, true)
    AddStep.SIGN_IN -> Triple(stringResource(R.string.add_continue_to, StoreImport.site(state.store)), actions.onReopenSite, true)
    AddStep.REVIEW -> {
      val n = review.count { it.id !in unchecked }
      Triple(pluralStringResource(R.plurals.add_review_import, n, n), actions.onImport, true)
    }
    AddStep.CARD_SCAN -> Triple(stringResource(R.string.add_scan_again), actions.onScan, true)
    AddStep.CARD_ENTER -> Triple(stringResource(R.string.action_next), { actions.onTyped(typed) }, typed.length >= AddStoreState.MIN_DIGITS)
    AddStep.CARD_PREVIEW -> Triple(stringResource(R.string.add_looks_right), actions.onPreviewNext, true)
    AddStep.WHOSE ->
      Triple(
        stringResource(R.string.add_save_card),
        { actions.onSaveCard(personId, personName, cardName) },
        state.store != StorePicker.OTHER || cardName.isNotBlank(),
      )
    AddStep.DONE -> Triple(stringResource(R.string.action_done), actions.onClose, true)
    AddStep.PICK, AddStep.SCAN_CONFIRM, AddStep.WHAT -> null
  }

@Composable
private fun SecondaryButtons(
  state: AddStoreState,
  doneHasCard: Boolean,
  actions: AddStoreActions,
) {
  when (state.step) {
    AddStep.CARD_SCAN ->
      TextButton(onClick = actions.onEnterNumber, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.add_enter_number)) }
    AddStep.DONE -> {
      if (state.importing && !doneHasCard && state.number.isEmpty()) {
        OutlinedButton(onClick = actions.onAddCard, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.add_done_add_card)) }
      }
      if (state.store != StorePicker.OTHER) {
        TextButton(onClick = actions.onAddAnother, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.add_done_another)) }
      }
    }
    else -> Unit
  }
}

@Composable
private fun StepTitle(text: String) {
  Text(
    text,
    style = MaterialTheme.typography.headlineSmall,
    modifier =
      Modifier.semantics {
        heading()
        liveRegion = LiveRegionMode.Polite
      },
  )
}

@Composable
private fun StepBody(text: String) {
  Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun PickStep(
  state: AddStoreState,
  actions: AddStoreActions,
  modifier: Modifier = Modifier,
) {
  var query by rememberSaveable { mutableStateOf("") }
  val names = StorePicker.TILES.associateWith { storeName(it) }
  val tiles = StorePicker.filter(query) { names[it].orEmpty() }
  LazyVerticalGrid(
    columns = GridCells.Adaptive(minSize = 148.dp),
    modifier = modifier.fillMaxSize(),
    contentPadding = androidx.compose.foundation.layout.PaddingValues(Spacing.lg),
    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
    verticalArrangement = Arrangement.spacedBy(Spacing.md),
  ) {
    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
      Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
        StepTitle(stringResource(R.string.add_pick_title))
        OutlinedTextField(
          value = query,
          onValueChange = { query = it.take(40) },
          leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
          label = { Text(stringResource(R.string.add_search)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        if (state.number.isNotEmpty()) {
          StepBody(stringResource(R.string.add_confirm_unknown))
        }
      }
    }
    items(tiles, key = { it }) { id ->
      val name = names[id].orEmpty()
      val selected = state.store == id
      val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
      ElevatedCard(
        onClick = { actions.onPick(id) },
        modifier =
          Modifier
            .fillMaxWidth()
            .heightIn(min = 112.dp)
            .then(
              if (selected) Modifier.border(2.dp, StoreArtwork.art(id).accentFor(dark), RoundedCornerShape(12.dp)) else Modifier,
            ),
      ) {
        Column(Modifier.fillMaxWidth().padding(Spacing.md), horizontalAlignment = Alignment.CenterHorizontally) {
          // The name is read below, so the tile itself stays silent for TalkBack.
          StoreIcon(id, size = 56.dp, name = "")
          Spacer(Modifier.height(Spacing.sm))
          Text(name, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
      }
    }
    item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
      OutlinedButton(onClick = actions.onScan, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
        Spacer(Modifier.width(Spacing.sm))
        Text(stringResource(R.string.add_scan_instead))
      }
    }
  }
}

/** Two-letter badge, kept for callers outside the store tiles. */
@Composable
fun Monogram(
  letters: String,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = RoundedCornerShape(12.dp),
    color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    modifier = modifier.size(48.dp),
  ) {
    Box(contentAlignment = Alignment.Center) { Text(letters, style = MaterialTheme.typography.titleMedium, maxLines = 1) }
  }
}

@Composable
private fun ScanConfirmStep(
  state: AddStoreState,
  actions: AddStoreActions,
) {
  val guess = state.guessedStore
  StepTitle(if (guess != null) stringResource(R.string.add_confirm_title, storeName(guess)) else stringResource(R.string.add_confirm_unknown))
  Text(com.revanthmukka.pricetrack.domain.store.MembershipCards.mask(state.number), style = MaterialTheme.typography.titleMedium)
  if (guess != null) {
    Button(onClick = { actions.onConfirmScan(true) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.add_confirm_yes)) }
  }
  OutlinedButton(onClick = { actions.onConfirmScan(false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.add_confirm_no)) }
}

@Composable
private fun WhatStep(
  state: AddStoreState,
  store: String,
  actions: AddStoreActions,
) {
  StepTitle(stringResource(R.string.add_what_title))
  val supported = state.importSupported
  OptionCard(
    title = stringResource(R.string.add_what_import),
    body = if (supported) stringResource(R.string.add_what_import_body, StoreImport.site(state.store)) else stringResource(R.string.add_coming_soon),
    badge = if (supported) stringResource(R.string.add_recommended) else null,
    enabled = supported,
    onClick = actions.onChooseImport,
  )
  OptionCard(
    title = stringResource(R.string.add_what_card),
    body = stringResource(R.string.add_what_card_body),
    badge = null,
    enabled = true,
    onClick = actions.onChooseCard,
  )
  if (store.isNotEmpty()) {
    Text(store, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

@Composable
private fun OptionCard(
  title: String,
  body: String,
  badge: String?,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  OutlinedCard(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        if (badge != null) {
          Text(badge, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
      }
      Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
  }
}

@Composable
private fun TrustStep(
  state: AddStoreState,
  onLearnMore: () -> Unit,
) {
  StepTitle(stringResource(R.string.add_trust_title))
  listOf(R.string.add_trust_reads, R.string.add_trust_password, R.string.add_trust_disconnect).forEach { line ->
    Row(verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(Spacing.md))
      Text(stringResource(line), style = MaterialTheme.typography.bodyLarge)
    }
  }
  if (state.store == StoreIds.COSTCO || state.store == StoreIds.SAMS_CLUB) {
    StepBody(stringResource(R.string.add_trust_member))
  }
  TextButton(onClick = onLearnMore, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.add_learn_more)) }
}

@Composable
private fun SignInStep(
  state: AddStoreState,
  store: String,
) {
  StepTitle(stringResource(R.string.add_signin_title, store))
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(Icons.Outlined.Lock, contentDescription = null)
    Spacer(Modifier.width(Spacing.sm))
    Text(StoreImport.site(state.store), style = MaterialTheme.typography.titleMedium)
  }
  StepBody(stringResource(R.string.add_signin_body))
}

@Composable
private fun ReviewStep(
  review: List<ReviewReceiptRow>,
  unchecked: Set<Long>,
  actions: AddStoreActions,
) {
  if (review.isEmpty()) {
    StepTitle(stringResource(R.string.add_review_none))
    return
  }
  StepTitle(pluralStringResource(R.plurals.add_review_title, review.size, review.size))
  StepBody(stringResource(R.string.add_review_hint))
  val dates = java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.US)
  review.forEach { r ->
    val checked = r.id !in unchecked
    Row(
      Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .toggleable(value = checked, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { actions.onToggleTrip(r.id) }),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Checkbox(checked = checked, onCheckedChange = null)
      Spacer(Modifier.width(Spacing.sm))
      Column(Modifier.weight(1f)) {
        Text(r.purchaseDate.format(dates), style = MaterialTheme.typography.bodyLarge)
        Text(r.warehouseName.ifBlank { r.channel }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
      }
      r.totalCents?.let { Text(Money.format(it), style = MaterialTheme.typography.bodyLarge) }
    }
  }
}

@Composable
private fun CardScanStep(
  state: AddStoreState,
  actions: AddStoreActions,
) {
  // The camera opens right away; the buttons below are for a second try or typing it.
  LaunchedEffect(Unit) { actions.onScan() }
  StepTitle(stringResource(R.string.add_scan_title))
  StepBody(stringResource(R.string.add_scan_body))
  if (state.store != null) Text(storeName(state.store), style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun CardEnterStep(
  typed: String,
  onTyped: (String) -> Unit,
) {
  StepTitle(stringResource(R.string.add_number_title))
  OutlinedTextField(
    value = typed,
    onValueChange = onTyped,
    label = { Text(stringResource(R.string.add_number_field)) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    modifier = Modifier.fillMaxWidth(),
  )
}

@Composable
private fun CardPreviewStep(
  state: AddStoreState,
  store: String,
) {
  StepTitle(stringResource(R.string.add_preview_title))
  Surface(color = androidx.compose.ui.graphics.Color.White, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg), horizontalAlignment = Alignment.CenterHorizontally) {
      Text(store, style = MaterialTheme.typography.titleMedium, color = androidx.compose.ui.graphics.Color.Black)
      Spacer(Modifier.height(Spacing.md))
      BarcodeImage(state.number, Modifier.fillMaxWidth().height(96.dp))
      Spacer(Modifier.height(Spacing.sm))
      Text(state.number, style = MaterialTheme.typography.titleMedium, color = androidx.compose.ui.graphics.Color.Black)
    }
  }
}

@Composable
private fun WhoseStep(
  state: AddStoreState,
  people: List<PersonEntity>,
  personId: Long?,
  personName: String,
  cardName: String,
  onPerson: (Long?) -> Unit,
  onPersonName: (String) -> Unit,
  onCardName: (String) -> Unit,
) {
  if (state.store == StorePicker.OTHER) {
    OutlinedTextField(value = cardName, onValueChange = onCardName, label = { Text(stringResource(R.string.add_card_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
  }
  StepTitle(stringResource(R.string.add_whose_title))
  StepBody(stringResource(R.string.add_whose_body))
  FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
    people.forEach { p ->
      FilterChip(selected = personId == p.id, onClick = { onPerson(if (personId == p.id) null else p.id) }, label = { Text(p.name, maxLines = 1) }, modifier = Modifier.heightIn(min = 48.dp))
    }
  }
  OutlinedTextField(value = personName, onValueChange = onPersonName, label = { Text(stringResource(R.string.add_person_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun DoneStep(
  state: AddStoreState,
  doneName: String,
  doneHasCard: Boolean,
) {
  val name = doneName.ifBlank { storeName(state.store) }
  StepTitle(stringResource(R.string.add_done_title, name))
  val next =
    when {
      !state.importing -> if (state.number.isNotEmpty()) R.string.add_done_card else R.string.add_done_card_only
      state.store == StoreIds.SAMS_CLUB -> R.string.add_done_sams
      else -> R.string.add_done_costco
    }
  StepBody(stringResource(next))
  if (doneHasCard && state.importing) StepBody(stringResource(R.string.add_done_card))
}

/** ML Kit barcode format constant as a stable name for store_accounts.barcodeFormat. */
fun barcodeFormatName(format: Int): String =
  when (format) {
    Barcode.FORMAT_CODE_128 -> "CODE_128"
    Barcode.FORMAT_CODE_39 -> "CODE_39"
    Barcode.FORMAT_CODE_93 -> "CODE_93"
    Barcode.FORMAT_CODABAR -> "CODABAR"
    Barcode.FORMAT_EAN_13 -> "EAN_13"
    Barcode.FORMAT_EAN_8 -> "EAN_8"
    Barcode.FORMAT_ITF -> "ITF"
    Barcode.FORMAT_UPC_A -> "UPC_A"
    Barcode.FORMAT_UPC_E -> "UPC_E"
    Barcode.FORMAT_QR_CODE -> "QR_CODE"
    Barcode.FORMAT_PDF417 -> "PDF417"
    Barcode.FORMAT_AZTEC -> "AZTEC"
    Barcode.FORMAT_DATA_MATRIX -> "DATA_MATRIX"
    else -> "CODE_128"
  }
