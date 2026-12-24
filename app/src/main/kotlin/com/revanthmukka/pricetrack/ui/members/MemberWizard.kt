package com.revanthmukka.pricetrack.ui.members

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.repo.AccountPalette
import com.revanthmukka.pricetrack.domain.store.MembershipCards
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.MemberDraft
import com.revanthmukka.pricetrack.ui.common.accountColor
import com.revanthmukka.pricetrack.ui.theme.Spacing
import kotlinx.coroutines.launch

/** The wizard's steps; only the ones that apply are shown (store only when the number doesn't tell, Costco only for Costco). */
enum class WizardStep { NAME, NUMBER, STORE, COSTCO, DONE }

private val WizardMaxWidth = 560.dp

/** The untouched "Primary" member a fresh install starts with: the wizard fills it in instead of adding a second one. */
fun AccountEntity.isUntouchedDefault(): Boolean =
  id == AccountEntity.DEFAULT_ID && label == "Primary" && membershipNumber.isBlank() && lastSyncAt == null

/** Full-screen member wizard, the same in onboarding, Home and Settings. */
@Composable
fun MemberWizardDialog(
  existing: AccountEntity?,
  memberCount: Int,
  costcoConnected: Boolean,
  onSave: suspend (MemberDraft) -> Long,
  onConnectCostco: (Long) -> Unit,
  onAddAnother: () -> Unit,
  onClose: () -> Unit,
) {
  Dialog(
    onDismissRequest = onClose,
    properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
  ) {
    // Edge-to-edge dialog window: status and navigation bar icons follow the theme like the main window.
    val view = LocalView.current
    val lightBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f
    SideEffect {
      (view.parent as? DialogWindowProvider)?.window?.let { window ->
        WindowCompat.getInsetsController(window, view).apply {
          isAppearanceLightStatusBars = lightBars
          isAppearanceLightNavigationBars = lightBars
        }
      }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
      MemberWizard(
        existing = existing,
        memberCount = memberCount,
        costcoConnected = costcoConnected,
        onSave = onSave,
        onConnectCostco = onConnectCostco,
        onAddAnother = onAddAnother,
        onClose = onClose,
        modifier = Modifier.safeDrawingPadding().imePadding(),
      )
    }
  }
}

/**
 * Plain-language steps: who shops with this card, the membership number (typed or scanned, which
 * usually tells the store), which store when it doesn't, and an optional Costco sign-in.
 */
@Composable
fun MemberWizard(
  existing: AccountEntity?,
  memberCount: Int,
  costcoConnected: Boolean,
  onSave: suspend (MemberDraft) -> Long,
  onConnectCostco: (Long) -> Unit,
  onAddAnother: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
  initialStep: WizardStep = WizardStep.NAME,
) {
  // Decided once: saving fills in the default member, which must not flip the title to "Edit member".
  val fresh by rememberSaveable { mutableStateOf(existing == null || existing.isUntouchedDefault()) }
  var step by rememberSaveable { mutableStateOf(initialStep) }
  var name by rememberSaveable { mutableStateOf(if (existing == null || existing.isUntouchedDefault()) "" else existing.label) }
  var number by rememberSaveable { mutableStateOf(existing?.membershipNumber.orEmpty()) }
  var store by rememberSaveable { mutableStateOf(existing?.store) }
  var role by rememberSaveable {
    mutableStateOf(existing?.role ?: if (memberCount == 0) MembershipRole.PRIMARY else MembershipRole.HOUSEHOLD)
  }
  var color by rememberSaveable { mutableIntStateOf(existing?.colorIndex ?: (memberCount % AccountPalette.SIZE)) }
  var moreOptions by rememberSaveable { mutableStateOf(false) }
  var savedId by rememberSaveable { mutableStateOf(existing?.id) }
  var saving by rememberSaveable { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val context = LocalContext.current
  val detected = MembershipCards.detectStore(number)
  val shownName = name.trim().ifEmpty { existing?.label.orEmpty() }

  fun save() {
    val chosenStore = store ?: StoreIds.COSTCO
    saving = true
    scope.launch {
      val id = onSave(MemberDraft(name.trim(), role, color, MembershipCards.normalize(number), chosenStore))
      savedId = id
      saving = false
      step = if (chosenStore == StoreIds.COSTCO && !costcoConnected) WizardStep.COSTCO else WizardStep.DONE
    }
  }

  fun back() {
    step =
      when (step) {
        WizardStep.NAME, WizardStep.DONE -> return onClose()
        WizardStep.NUMBER -> WizardStep.NAME
        WizardStep.STORE -> WizardStep.NUMBER
        WizardStep.COSTCO -> return onClose()
      }
  }
  BackHandler(enabled = step != WizardStep.DONE) { back() }

  val scan: () -> Unit = {
    val options =
      GmsBarcodeScannerOptions
        .Builder()
        .setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
        .enableAutoZoom()
        .build()
    GmsBarcodeScanning
      .getClient(context, options)
      .startScan()
      .addOnSuccessListener { code ->
        code.rawValue
          ?.filter(Char::isDigit)
          ?.takeIf { it.length >= 6 }
          ?.let {
            number = it.take(20)
            MembershipCards.detectStore(it)?.let { s -> store = s }
          }
      }
  }

  Column(modifier.fillMaxSize()) {
    // Top row: close or back, and where you are.
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
      if (step == WizardStep.NAME || step == WizardStep.DONE || step == WizardStep.COSTCO) {
        IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close)) }
      } else {
        IconButton(onClick = { back() }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
      }
      Text(
        stringResource(if (fresh) R.string.wiz_add_title else R.string.wiz_edit_title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.weight(1f),
        maxLines = 1,
      )
      val index =
        when (step) {
          WizardStep.NAME -> 1
          WizardStep.NUMBER -> 2
          WizardStep.STORE, WizardStep.COSTCO -> 3
          WizardStep.DONE -> 0
        }
      if (index > 0) {
        Text(
          stringResource(R.string.wiz_step_of, index, 3),
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(end = Spacing.md),
        )
      }
    }
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
      AnimatedContent(targetState = step, label = "wizard-step") { current ->
        Column(
          Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.xl, vertical = Spacing.md),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Column(Modifier.widthIn(max = WizardMaxWidth).fillMaxWidth()) {
            when (current) {
              WizardStep.NAME ->
                NameStep(
                  name = name,
                  onName = { name = it.take(40) },
                  role = role,
                  onRole = { role = it },
                  color = color,
                  onColor = { color = it },
                  moreOptions = moreOptions,
                  onMoreOptions = { moreOptions = it },
                  onNext = { if (name.isNotBlank()) step = WizardStep.NUMBER },
                )
              WizardStep.NUMBER -> NumberStep(number, onNumber = { number = it.filter(Char::isDigit).take(20) }, detected = detected, onScan = scan)
              WizardStep.STORE ->
                StoreStep(selected = store, onPick = {
                  store = it
                  save()
                })
              WizardStep.COSTCO -> CostcoStep()
              WizardStep.DONE -> DoneStep(shownName, color)
            }
          }
        }
      }
    }
    // Bottom actions, never wider than the content.
    Box(Modifier.fillMaxWidth().padding(Spacing.lg), contentAlignment = Alignment.Center) {
      Column(Modifier.widthIn(max = WizardMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        when (step) {
          WizardStep.NAME ->
            Button(onClick = { step = WizardStep.NUMBER }, enabled = name.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
              Text(stringResource(R.string.action_next))
            }
          WizardStep.NUMBER ->
            Button(
              onClick = {
                if (detected != null) {
                  store = detected
                  save()
                } else {
                  step = WizardStep.STORE
                }
              },
              enabled = !saving,
              modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(if (number.isBlank()) R.string.wiz_skip else R.string.action_next)) }
          WizardStep.STORE -> Unit
          WizardStep.COSTCO -> {
            Button(onClick = { savedId?.let(onConnectCostco) }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
              Text(stringResource(R.string.wiz_costco_connect, shownName), textAlign = TextAlign.Center)
            }
            TextButton(onClick = { step = WizardStep.DONE }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.wiz_skip)) }
          }
          WizardStep.DONE -> {
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.action_done)) }
            OutlinedButton(onClick = onAddAnother, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.wiz_add_another)) }
          }
        }
      }
    }
  }
}

@Composable
private fun StepTitle(text: String) {
  Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
  Spacer(Modifier.height(Spacing.sm))
}

@Composable
private fun NameStep(
  name: String,
  onName: (String) -> Unit,
  role: MembershipRole,
  onRole: (MembershipRole) -> Unit,
  color: Int,
  onColor: (Int) -> Unit,
  moreOptions: Boolean,
  onMoreOptions: (Boolean) -> Unit,
  onNext: () -> Unit,
) {
  StepTitle(stringResource(R.string.wiz_who_title))
  Text(stringResource(R.string.accounts_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  Spacer(Modifier.height(Spacing.lg))
  OutlinedTextField(
    value = name,
    onValueChange = onName,
    label = { Text(stringResource(R.string.wiz_name)) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
    keyboardActions = KeyboardActions(onNext = { onNext() }),
    modifier = Modifier.fillMaxWidth(),
  )
  Spacer(Modifier.height(Spacing.sm))
  val chips = listOf(R.string.wiz_chip_me, R.string.wiz_chip_spouse, R.string.wiz_chip_partner, R.string.wiz_chip_parent, R.string.wiz_chip_roommate)
  FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
    chips.forEach { res ->
      val label = stringResource(res)
      FilterChip(selected = name == label, onClick = { onName(label) }, label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp))
    }
  }
  Spacer(Modifier.height(Spacing.md))
  TextButton(onClick = { onMoreOptions(!moreOptions) }) {
    Icon(if (moreOptions) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
    Spacer(Modifier.width(Spacing.xs))
    Text(stringResource(if (moreOptions) R.string.wiz_fewer_options else R.string.wiz_more_options))
  }
  if (moreOptions) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
      SegmentedButton(
        selected = role == MembershipRole.PRIMARY,
        onClick = { onRole(MembershipRole.PRIMARY) },
        shape = SegmentedButtonDefaults.itemShape(0, 2),
      ) { Text(stringResource(R.string.wiz_main_card), maxLines = 1) }
      SegmentedButton(
        selected = role != MembershipRole.PRIMARY,
        onClick = { onRole(MembershipRole.HOUSEHOLD) },
        shape = SegmentedButtonDefaults.itemShape(1, 2),
      ) { Text(stringResource(R.string.wiz_household_card), maxLines = 1) }
    }
    Spacer(Modifier.height(Spacing.md))
    Text(stringResource(R.string.account_color), style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(Spacing.xs))
    ColorChoices(color, onColor)
  }
}

@Composable
fun ColorChoices(
  selected: Int,
  onSelect: (Int) -> Unit,
) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
    repeat(AccountPalette.SIZE) { i ->
      val isSelected = selected == i
      val label = stringResource(R.string.account_color_n, i + 1)
      Box(
        modifier =
          Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(accountColor(i))
            .clickable(role = Role.RadioButton, onClickLabel = label) { onSelect(i) }
            .semantics {
              contentDescription = label
              this.selected = isSelected
            },
        contentAlignment = Alignment.Center,
      ) {
        if (isSelected) Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White)
      }
    }
  }
}

@Composable
private fun NumberStep(
  number: String,
  onNumber: (String) -> Unit,
  detected: String?,
  onScan: () -> Unit,
) {
  StepTitle(stringResource(R.string.wiz_number_title))
  Text(stringResource(R.string.wiz_number_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
  Spacer(Modifier.height(Spacing.lg))
  OutlinedTextField(
    value = number,
    onValueChange = onNumber,
    label = { Text(stringResource(R.string.wiz_number)) },
    placeholder = { Text("111122223333") },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
    supportingText = detected?.let { { Text(stringResource(R.string.wiz_detected, Stores.displayName(it))) } },
    modifier = Modifier.fillMaxWidth(),
  )
  Spacer(Modifier.height(Spacing.sm))
  OutlinedButton(onClick = onScan, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
    Icon(Icons.Outlined.QrCodeScanner, contentDescription = null)
    Spacer(Modifier.width(Spacing.sm))
    Text(stringResource(R.string.wiz_scan_card))
  }
}

@Composable
private fun StoreStep(
  selected: String?,
  onPick: (String) -> Unit,
) {
  StepTitle(stringResource(R.string.wiz_store_title))
  Spacer(Modifier.height(Spacing.sm))
  Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
    Stores.ALL.forEach { s ->
      val chosen = s.id == selected
      OutlinedButton(
        onClick = { onPick(s.id) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
      ) {
        if (chosen) {
          Icon(Icons.Outlined.Check, contentDescription = null)
          Spacer(Modifier.width(Spacing.sm))
        }
        Text(s.displayName, style = MaterialTheme.typography.titleMedium)
      }
    }
  }
}

@Composable
private fun CostcoStep() {
  StepTitle(stringResource(R.string.wiz_costco_title))
  Text(stringResource(R.string.wiz_costco_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DoneStep(
  name: String,
  color: Int,
) {
  Column(Modifier.fillMaxWidth().padding(top = Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
    Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = accountColor(color), modifier = Modifier.size(72.dp))
    Spacer(Modifier.height(Spacing.lg))
    // "Me is set up" reads oddly; the Me chip gets "You're set up".
    val me = stringResource(R.string.wiz_chip_me)
    Text(
      if (name.equals(me, ignoreCase = true)) stringResource(R.string.wiz_done_title_me) else stringResource(R.string.wiz_done_title, name),
      style = MaterialTheme.typography.headlineSmall,
      textAlign = TextAlign.Center,
      modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(Spacing.sm))
    Text(
      stringResource(R.string.wiz_done_body),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}
