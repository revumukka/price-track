package com.revanthmukka.pricetrack.ui.settings

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.BuildConfig
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.repo.ExportRepository
import com.revanthmukka.pricetrack.data.repo.ImportRepository
import com.revanthmukka.pricetrack.data.repo.StoreRepository
import com.revanthmukka.pricetrack.data.repo.StoreSetup
import com.revanthmukka.pricetrack.data.settings.AppSettings
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.export.ExportCodec
import com.revanthmukka.pricetrack.ui.AccountsViewModel
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import com.revanthmukka.pricetrack.ui.theme.Spacing
import com.revanthmukka.pricetrack.ui.update.UpdateEvent
import com.revanthmukka.pricetrack.ui.update.UpdateViewModel
import com.revanthmukka.pricetrack.work.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel
  @Inject
  constructor(
    private val repo: SettingsRepository,
    private val scheduler: SyncScheduler,
    private val exporter: ExportRepository,
    private val importer: ImportRepository,
    private val stores: StoreRepository,
    private val documents: DocumentReader,
  ) : ViewModel() {
    val setups: StateFlow<List<StoreSetup>> = stores.observeSetups().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setWindow(
      store: String,
      days: Int?,
    ) {
      viewModelScope.launch { stores.setWindowDays(store, days) }
    }

    fun setTier(
      store: String,
      tier: String?,
    ) {
      viewModelScope.launch { stores.setTier(store, tier) }
    }

    fun setEnabled(
      store: String,
      enabled: Boolean,
    ) {
      viewModelScope.launch { stores.setEnabled(store, enabled) }
    }

    /** Imports a Price Track export file (also written by Costco Price Watch 1.2.0). */
    fun importFrom(uri: Uri) {
      viewModelScope.launch {
        val result = runCatching { importer.importJson(documents.readText(uri)) }
        messages.send(result.fold(onSuccess = { it.message }, onFailure = { "Import failed: ${it.message ?: it.javaClass.simpleName}" }))
      }
    }

    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow = messages.receiveAsFlow()

    /** Writes the Price Track export file to [uri] (picked by the user with the system file picker). */
    fun exportTo(uri: Uri) {
      viewModelScope.launch {
        val result =
          runCatching {
            val bundle = exporter.buildBundle()
            documents.writeText(uri, ExportCodec.encode(bundle))
            bundle
          }
        messages.send(
          result.fold(
            onSuccess = { "Exported ${it.purchases.size} purchases." },
            onFailure = { "Export failed: ${it.message ?: it.javaClass.simpleName}" },
          ),
        )
      }
    }

    val settings: StateFlow<AppSettings?> = repo.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun update(transform: (AppSettings) -> AppSettings) {
      viewModelScope.launch {
        repo.update(transform)
        scheduler.applySettings()
      }
    }
  }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
  snackbar: SnackbarHostState,
  onOpenWizard: (Long) -> Unit = {},
  onShowCard: (Long) -> Unit = {},
  onConnectCostco: (Long) -> Unit = {},
  onOpenUpdate: () -> Unit = {},
  viewModel: SettingsViewModel = hiltViewModel(),
  accountsViewModel: AccountsViewModel = hiltViewModel(),
  updateViewModel: UpdateViewModel = hiltViewModel(),
  refreshVm: com.revanthmukka.pricetrack.ui.sync.RefreshViewModel = hiltViewModel(),
) {
  val s by viewModel.settings.collectAsStateWithLifecycle()
  val update by updateViewModel.state.collectAsStateWithLifecycle()
  val refreshing by refreshVm.refreshing.collectAsStateWithLifecycle()
  val resources = androidx.compose.ui.platform.LocalResources.current
  val clipboard = androidx.compose.ui.platform.LocalClipboard.current
  val scope = androidx.compose.runtime.rememberCoroutineScope()
  val copiedText = stringResource(R.string.update_diagnostics_copied)
  val upToDate = stringResource(R.string.update_up_to_date)
  val blockedText = stringResource(R.string.update_blocked, "%s")
  LaunchedEffect(updateViewModel) {
    updateViewModel.eventFlow.collect { e ->
      when (e) {
        UpdateEvent.OpenSheet -> onOpenUpdate()
        is UpdateEvent.Message -> snackbar.showSnackbar(e.text)
      }
    }
  }
  LaunchedEffect(accountsViewModel) { accountsViewModel.messageFlow.collect { snackbar.showSnackbar(it) } }
  LaunchedEffect(viewModel) { viewModel.messageFlow.collect { snackbar.showSnackbar(it) } }
  val exportLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
      if (uri != null) viewModel.exportTo(uri)
    }
  val importLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importFrom(uri)
    }
  val setups by viewModel.setups.collectAsStateWithLifecycle()
  var editingStore by rememberSaveable { mutableStateOf<String?>(null) }
  val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
  val permission =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      viewModel.update { it.copy(notifications = granted) }
    }
  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_settings)) }) },
  ) { padding ->
    val current = s ?: return@Scaffold
    com.revanthmukka.pricetrack.ui.common.RefreshableBox(
      refreshing = refreshing,
      onRefresh = { refreshVm.refresh(com.revanthmukka.pricetrack.domain.refresh.RefreshScope.SETTINGS) },
      modifier = Modifier.fillMaxSize().padding(padding),
    ) {
      Column(
        Modifier
          .fillMaxSize()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Column(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth()) {
          Section(stringResource(R.string.settings_members))
          MembersSection(accountsViewModel, snackbar, onOpenWizard = onOpenWizard, onShowCard = onShowCard, onConnectCostco = onConnectCostco)
          Spacer(Modifier.height(Spacing.sm))
          Text(stringResource(R.string.costco_session_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

          Section(stringResource(R.string.settings_stores))
          Text(stringResource(R.string.stores_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          setups.forEach { setup -> StoreRow(setup, onClick = { editingStore = setup.id }) }

          Section(stringResource(R.string.settings_prices))
          SwitchSetting(
            title = stringResource(R.string.setting_price_checks),
            summary = stringResource(R.string.setting_price_checks_help),
            checked = current.priceChecks,
            onChange = { v -> viewModel.update { it.copy(priceChecks = v) } },
          )
          BestBuyKeySetting(current.bestBuyApiKey, onCommit = { key -> viewModel.update { it.copy(bestBuyApiKey = key) } }, onHowTo = {
            runCatching { uriHandler.openUri("https://developer.bestbuy.com/") }
          })

          Section(stringResource(R.string.settings_matching))
          NumberSetting(
            label = stringResource(R.string.setting_min_savings),
            help = stringResource(R.string.setting_min_savings_help),
            value = Money.plain(current.minSavingsCents),
            decimal = true,
            onCommit = { v -> Money.parseCents(v)?.let { c -> viewModel.update { it.copy(minSavingsCents = c) } } },
          )
          NumberSetting(
            label = stringResource(R.string.setting_expiring),
            help = stringResource(R.string.setting_expiring_help),
            value = current.expiringSoonDays.toString(),
            onCommit = { v -> v.toIntOrNull()?.let { n -> viewModel.update { it.copy(expiringSoonDays = n) } } },
          )
          NumberSetting(
            label = stringResource(R.string.setting_lookback),
            help = stringResource(R.string.setting_lookback_help),
            value = current.receiptLookbackMonths.toString(),
            onCommit = { v -> v.toIntOrNull()?.let { n -> viewModel.update { it.copy(receiptLookbackMonths = n) } } },
          )

          Section(stringResource(R.string.settings_sync))
          SwitchSetting(
            title = stringResource(R.string.setting_background_sync),
            summary = stringResource(R.string.setting_background_sync_help),
            checked = current.backgroundSync,
            onChange = { v -> viewModel.update { it.copy(backgroundSync = v) } },
          )
          if (current.backgroundSync) {
            Text(stringResource(R.string.setting_interval), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = Spacing.sm))
            val choices = AppSettings.SYNC_INTERVAL_CHOICES
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
              choices.forEachIndexed { i, hours ->
                SegmentedButton(
                  selected = current.syncIntervalHours == hours,
                  onClick = { viewModel.update { it.copy(syncIntervalHours = hours) } },
                  shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                ) { Text(stringResource(R.string.every_hours, hours)) }
              }
            }
          }
          SwitchSetting(
            title = stringResource(R.string.setting_notifications),
            summary = stringResource(R.string.setting_notifications_help),
            checked = current.notifications,
            onChange = { v ->
              if (v && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
              } else {
                viewModel.update { it.copy(notifications = v) }
              }
            },
          )

          Section(stringResource(R.string.settings_appearance))
          SwitchSetting(
            title = stringResource(R.string.setting_dynamic_color),
            summary = stringResource(R.string.setting_dynamic_color_help),
            checked = current.dynamicColor,
            enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
            onChange = { v -> viewModel.update { it.copy(dynamicColor = v) } },
          )

          Section(stringResource(R.string.settings_data))
          Text(stringResource(R.string.export_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Spacer(Modifier.height(Spacing.sm))
          Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            OutlinedButton(onClick = { exportLauncher.launch("price-track-export-${java.time.LocalDate.now()}.json") }) {
              Text(stringResource(R.string.action_export_data))
            }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
              Text(stringResource(R.string.action_import_data))
            }
          }

          Section(stringResource(R.string.settings_about_updates))
          Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE), style = MaterialTheme.typography.bodyMedium)
          // One line: up to date / downloading 45% / ready / failed, with the one action that fits.
          val status = com.revanthmukka.pricetrack.ui.update.updateStatusOf(update, java.time.Instant.now())
          Text(
            com.revanthmukka.pricetrack.ui.update.updateStatusText(resources, status),
            style = MaterialTheme.typography.bodyMedium,
            color = if (status is com.revanthmukka.pricetrack.ui.update.UpdateStatus.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(Spacing.sm))
          androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
          ) {
            OutlinedButton(onClick = { updateViewModel.checkNow(upToDate) { time -> blockedText.replace("%s", time) } }) {
              Text(stringResource(R.string.update_check_now))
            }
            val release = update.release
            when (status) {
              is com.revanthmukka.pricetrack.ui.update.UpdateStatus.Ready ->
                androidx.compose.material3.Button(onClick = updateViewModel::installReady) { Text(stringResource(R.string.action_install_now)) }
              is com.revanthmukka.pricetrack.ui.update.UpdateStatus.Failed ->
                if (release != null && update.available) {
                  androidx.compose.material3.Button(onClick = { updateViewModel.update() }) { Text(stringResource(R.string.action_retry)) }
                }
              else ->
                if (update.available && release != null) {
                  androidx.compose.material3.Button(onClick = onOpenUpdate) { Text(stringResource(R.string.update_to, release.version.toString())) }
                }
            }
          }
          SwitchSetting(
            title = stringResource(R.string.update_auto),
            summary = stringResource(R.string.update_auto_help),
            checked = update.prefs.autoCheck,
            onChange = updateViewModel::setAutoCheck,
          )
          SwitchSetting(
            title = stringResource(R.string.update_auto_install),
            summary = stringResource(R.string.update_auto_install_help),
            checked = update.prefs.autoInstall,
            onChange = updateViewModel::setAutoInstall,
          )
          SwitchSetting(
            title = stringResource(R.string.update_wifi_only),
            summary = stringResource(R.string.update_wifi_only_help),
            checked = update.prefs.wifiOnly,
            onChange = updateViewModel::setWifiOnly,
          )
          androidx.compose.material3.TextButton(
            onClick = {
              val text = updateViewModel.diagnostics()
              scope.launch {
                clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("Update diagnostics", text)))
                snackbar.showSnackbar(copiedText)
              }
            },
          ) { Text(stringResource(R.string.update_copy_diagnostics)) }
          Spacer(Modifier.height(Spacing.sm))
          var privacyMore by rememberSaveable { mutableStateOf(false) }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.about_privacy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = { privacyMore = !privacyMore }) {
              Text(stringResource(if (privacyMore) R.string.show_less else R.string.learn_more))
            }
          }
          if (privacyMore) {
            Text(stringResource(R.string.privacy_details), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          }
          Spacer(Modifier.height(Spacing.sm))
          Text(stringResource(R.string.disclaimer), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
          Spacer(Modifier.height(Spacing.xxl))
        }
      }
    }
  }
  editingStore?.let { id ->
    val setup = setups.firstOrNull { it.id == id }
    if (setup == null) {
      editingStore = null
    } else {
      StoreSettingsDialog(
        setup = setup,
        onDismiss = { editingStore = null },
        onEnabled = { viewModel.setEnabled(id, it) },
        onWindow = { viewModel.setWindow(id, it) },
        onTier = { viewModel.setTier(id, it) },
        onPolicyPage = { runCatching { uriHandler.openUri(setup.policy.sourceUrl) } },
      )
    }
  }
}

@Composable
private fun Section(title: String) {
  Column {
    Spacer(Modifier.height(Spacing.xl))
    Text(
      title,
      style = MaterialTheme.typography.titleSmall,
      color = MaterialTheme.colorScheme.primary,
      modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(Spacing.sm))
    HorizontalDivider()
  }
}

@Composable
private fun SwitchSetting(
  title: String,
  summary: String,
  checked: Boolean,
  onChange: (Boolean) -> Unit,
  enabled: Boolean = true,
) {
  ListItem(
    supportingContent = { Text(summary) },
    trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
    modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
  ) { Text(title) }
}

@Composable
private fun NumberSetting(
  label: String,
  help: String,
  value: String,
  onCommit: (String) -> Unit,
  decimal: Boolean = false,
) {
  var text by rememberSaveable(value) { mutableStateOf(value) }
  Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = Spacing.xs)) {
    OutlinedTextField(
      value = text,
      onValueChange = {
        text = it
        onCommit(it)
      },
      label = { Text(label) },
      supportingText = { Text(help) },
      singleLine = true,
      keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
      modifier = Modifier.fillMaxWidth(),
    )
  }
}
