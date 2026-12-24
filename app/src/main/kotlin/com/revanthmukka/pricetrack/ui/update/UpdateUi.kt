package com.revanthmukka.pricetrack.ui.update

import android.content.Intent
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.update.CheckOutcome
import com.revanthmukka.pricetrack.data.update.UpdatePhase
import com.revanthmukka.pricetrack.data.update.UpdateRepository
import com.revanthmukka.pricetrack.data.update.UpdateUiState
import com.revanthmukka.pricetrack.domain.update.CheckTrigger
import com.revanthmukka.pricetrack.domain.update.MarkdownLite
import com.revanthmukka.pricetrack.ui.theme.Spacing
import com.revanthmukka.pricetrack.work.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

/** What a manual "Check for updates" found, for a snackbar or opening the sheet. */
sealed interface UpdateEvent {
  data object OpenSheet : UpdateEvent

  data class Message(
    val text: String,
  ) : UpdateEvent
}

@HiltViewModel
class UpdateViewModel
  @Inject
  constructor(
    private val repo: UpdateRepository,
    private val scheduler: SyncScheduler,
  ) : ViewModel() {
    val state: StateFlow<UpdateUiState> = repo.state

    private val events = Channel<UpdateEvent>(Channel.BUFFERED)
    val eventFlow = events.receiveAsFlow()

    fun checkNow(
      upToDate: String,
      blocked: (String) -> String,
    ) {
      viewModelScope.launch {
        when (val outcome = repo.check()) {
          is CheckOutcome.Available -> events.send(if (repo.offers(outcome.release)) UpdateEvent.OpenSheet else UpdateEvent.Message(upToDate))
          CheckOutcome.UpToDate -> events.send(UpdateEvent.Message(upToDate))
          is CheckOutcome.Blocked ->
            events.send(
              UpdateEvent.Message(blocked(outcome.until.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)))),
            )
          is CheckOutcome.Failed -> events.send(UpdateEvent.Message(outcome.message))
        }
      }
    }

    fun update(allowMetered: Boolean = false) = repo.startUpdate(allowMetered)

    fun cancel() = repo.cancel()

    fun later() {
      repo.dismissBanner()
      repo.resetPhase()
    }

    fun skip() = repo.skipVersion()

    fun dismissBanner() = repo.dismissBanner()

    fun permissionExplained() = repo.markInstallPermissionExplained()

    fun continueInstall() = repo.continueInstall()

    fun setAutoCheck(on: Boolean) {
      repo.setAutoCheck(on)
      scheduler.applyUpdateSchedule()
    }

    fun setWifiOnly(on: Boolean) {
      repo.setWifiOnly(on)
      scheduler.applyUpdateSchedule()
    }

    fun setAutoInstall(on: Boolean) = repo.setAutoInstall(on)

    /** "Restart" on the ready banner, "Install now" in Settings. */
    fun installReady() = repo.installReady()

    /** An activity started: check if due (15 min) and update on its own if allowed. */
    fun onStart() {
      repo.setForeground(true)
      repo.checkIfDue(CheckTrigger.APP_RESUME)
    }

    /** Going to the background: a ready update installs now. */
    fun onStop() = repo.setForeground(false)

    /** Home or Settings pulled to refresh. */
    fun onPull() = repo.checkIfDue(CheckTrigger.PULL_REFRESH)

    fun diagnostics(): String = repo.diagnostics()

    /** "Updated to 2.4.2" once on the first open after an update. */
    fun consumeUpdatedVersion(): String? = repo.consumeUpdatedVersion()

    fun notesForCurrent(): String? = repo.notesForCurrent()
  }

/** What Settings says about updates, one short line. */
sealed interface UpdateStatus {
  data class UpToDate(
    val version: String,
    val checkedMinutesAgo: Long?,
  ) : UpdateStatus

  data object Checking : UpdateStatus

  data class Available(
    val version: String,
  ) : UpdateStatus

  data class Downloading(
    val version: String,
    val percent: Int,
  ) : UpdateStatus

  data class Verifying(
    val version: String,
  ) : UpdateStatus

  data class Ready(
    val version: String,
  ) : UpdateStatus

  data class Installing(
    val version: String,
  ) : UpdateStatus

  data class NeedsPermission(
    val version: String,
  ) : UpdateStatus

  data class Failed(
    val reason: String,
  ) : UpdateStatus
}

fun updateStatusOf(
  state: UpdateUiState,
  now: java.time.Instant,
): UpdateStatus {
  val next = state.release?.version?.toString().orEmpty()
  return when (val p = state.phase) {
    UpdatePhase.Checking -> UpdateStatus.Checking
    is UpdatePhase.Downloading -> UpdateStatus.Downloading(next, (p.fraction * 100).toInt())
    UpdatePhase.Verifying -> UpdateStatus.Verifying(next)
    is UpdatePhase.Ready -> UpdateStatus.Ready(p.version.ifBlank { next })
    UpdatePhase.Installing -> UpdateStatus.Installing(next)
    UpdatePhase.NeedsInstallPermission -> UpdateStatus.NeedsPermission(next)
    is UpdatePhase.Failed -> UpdateStatus.Failed(p.message)
    UpdatePhase.Idle, UpdatePhase.ConfirmMetered ->
      if (state.available && next.isNotBlank()) {
        UpdateStatus.Available(next)
      } else {
        UpdateStatus.UpToDate(state.currentVersion, state.prefs.lastCheckedAt?.let { java.time.Duration.between(it, now).toMinutes().coerceAtLeast(0) })
      }
  }
}

/** "checked 2 min ago", "3 h ago", "2 d ago", "just now". */
fun agoText(
  res: android.content.res.Resources,
  minutes: Long,
): String =
  when {
    minutes < 1 -> res.getString(R.string.ago_just_now)
    minutes < MINUTES_PER_HOUR -> res.getQuantityString(R.plurals.ago_minutes, minutes.toInt(), minutes.toInt())
    minutes < MINUTES_PER_DAY -> (minutes / MINUTES_PER_HOUR).toInt().let { res.getQuantityString(R.plurals.ago_hours, it, it) }
    else -> (minutes / MINUTES_PER_DAY).toInt().let { res.getQuantityString(R.plurals.ago_days, it, it) }
  }

fun updateStatusText(
  res: android.content.res.Resources,
  status: UpdateStatus,
): String =
  when (status) {
    is UpdateStatus.UpToDate ->
      status.checkedMinutesAgo?.let { res.getString(R.string.update_status_up_to_date, status.version, agoText(res, it)) }
        ?: res.getString(R.string.update_status_up_to_date_never, status.version)
    UpdateStatus.Checking -> res.getString(R.string.update_status_checking)
    is UpdateStatus.Available -> res.getString(R.string.update_status_available, status.version)
    is UpdateStatus.Downloading -> res.getString(R.string.update_status_downloading, status.version, status.percent)
    is UpdateStatus.Verifying -> res.getString(R.string.update_status_verifying, status.version)
    is UpdateStatus.Ready -> res.getString(R.string.update_status_ready, status.version)
    is UpdateStatus.Installing -> res.getString(R.string.update_status_installing, status.version)
    is UpdateStatus.NeedsPermission -> res.getString(R.string.update_status_permission, status.version)
    is UpdateStatus.Failed -> res.getString(R.string.update_status_failed, status.reason.trimEnd('.'))
  }

private const val MINUTES_PER_HOUR = 60L
private const val MINUTES_PER_DAY = 1_440L

/** Home: a verified update waits for the user ("Update ready", Restart); never a dialog. */
@Composable
fun UpdateReadyBanner(
  version: String,
  onRestart: () -> Unit,
  modifier: Modifier = Modifier,
) {
  OutlinedCard(modifier.fillMaxWidth()) {
    Row(Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Outlined.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(Spacing.md))
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.update_ready_title), style = MaterialTheme.typography.titleSmall)
        Text(version, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Button(onClick = onRestart, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_restart)) }
    }
  }
}

/** "What's new" after an update: this version's release notes. */
@Composable
fun WhatsNewDialog(
  version: String,
  notes: String?,
  onDismiss: () -> Unit,
) {
  androidx.compose.material3.AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.whats_new_title, version)) },
    text = {
      Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
        ReleaseNotes(notes.orEmpty())
      }
    },
    confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
  )
}

/** Home banner: "Price Track 2.3.1 is available" with a way in and a way to dismiss it. */
@Composable
fun UpdateBanner(
  version: String,
  onOpen: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  OutlinedCard(modifier.fillMaxWidth()) {
    Row(Modifier.padding(start = Spacing.lg, top = Spacing.sm, bottom = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
      Icon(Icons.Outlined.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      Spacer(Modifier.width(Spacing.md))
      Column(Modifier.weight(1f)) {
        Text(stringResource(R.string.update_available_title, version), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.update_banner_action)) }
      }
      IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.cd_dismiss_update)) }
    }
  }
}

/** The update sheet as a modal bottom sheet (cover screen, inner screen and pop-up windows alike). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateSheet(
  state: UpdateUiState,
  onUpdate: (allowMetered: Boolean) -> Unit,
  onCancel: () -> Unit,
  onLater: () -> Unit,
  onSkip: () -> Unit,
  onContinueInstall: () -> Unit,
  onPermissionExplained: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
    UpdateSheetContent(state, onUpdate, onCancel, onLater, onSkip, onContinueInstall, onPermissionExplained)
  }
}

/** Version, release notes and the steps of an update: download with progress, verification, install. */
@Composable
fun UpdateSheetContent(
  state: UpdateUiState,
  onUpdate: (allowMetered: Boolean) -> Unit,
  onCancel: () -> Unit,
  onLater: () -> Unit,
  onSkip: () -> Unit,
  onContinueInstall: () -> Unit,
  onPermissionExplained: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val release = state.release ?: return
  val context = LocalContext.current
  // Back from "Install unknown apps": continue with the file that was already verified.
  LifecycleResumeEffect(state.phase) {
    if (state.phase == UpdatePhase.NeedsInstallPermission && context.packageManager.canRequestPackageInstalls()) onContinueInstall()
    onPauseOrDispose {}
  }
  Column(
    modifier
      .fillMaxWidth()
      .navigationBarsPadding()
      .padding(horizontal = Spacing.xl)
      .padding(bottom = Spacing.lg),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
      Text(
        stringResource(R.string.update_available_title, release.version.toString()),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() },
      )
      Text(
        stringResource(R.string.update_sheet_current, state.currentVersion),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Spacer(Modifier.height(Spacing.md))
      Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
        ReleaseNotes(release.notes)
      }
      Spacer(Modifier.height(Spacing.lg))
      when (val phase = state.phase) {
        is UpdatePhase.Downloading -> {
          LinearProgressIndicator(progress = { phase.fraction }, modifier = Modifier.fillMaxWidth())
          Spacer(Modifier.height(Spacing.xs))
          Text(
            stringResource(R.string.update_downloading, Formatter.formatShortFileSize(context, phase.bytes), Formatter.formatShortFileSize(context, phase.total)),
            style = MaterialTheme.typography.bodyMedium,
          )
          TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
        UpdatePhase.Verifying, UpdatePhase.Checking -> {
          LinearProgressIndicator(Modifier.fillMaxWidth())
          Text(stringResource(R.string.update_verifying), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = Spacing.xs))
        }
        UpdatePhase.ConfirmMetered -> {
          Text(stringResource(R.string.update_metered, Formatter.formatShortFileSize(context, release.apk.sizeBytes)), style = MaterialTheme.typography.bodyMedium)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Button(onClick = { onUpdate(true) }) { Text(stringResource(R.string.update_download_anyway)) }
            TextButton(onClick = onLater) { Text(stringResource(R.string.update_wait_wifi)) }
          }
        }
        UpdatePhase.NeedsInstallPermission -> {
          Text(stringResource(R.string.update_permission_title), style = MaterialTheme.typography.titleSmall)
          Text(stringResource(R.string.update_permission_body), style = MaterialTheme.typography.bodyMedium)
          Button(
            onClick = {
              onPermissionExplained()
              runCatching {
                context.startActivity(
                  Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
                )
              }
            },
            modifier = Modifier.padding(top = Spacing.sm),
          ) { Text(stringResource(R.string.update_open_settings)) }
        }
        UpdatePhase.Installing -> Text(stringResource(R.string.update_installing), style = MaterialTheme.typography.bodyMedium)
        UpdatePhase.Idle, is UpdatePhase.Failed, is UpdatePhase.Ready -> {
          if (phase is UpdatePhase.Failed) {
            Text(phase.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(Spacing.sm))
          }
          Button(onClick = { onUpdate(false) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.update_now)) }
          Spacer(Modifier.height(Spacing.xs))
          FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onLater, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.update_later)) }
            TextButton(onClick = onSkip, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.update_skip)) }
          }
        }
      }
    }
  }
}

@Composable
private fun ReleaseNotes(markdown: String) {
  val blocks = MarkdownLite.parse(markdown)
  if (blocks.isEmpty()) {
    Text(stringResource(R.string.update_no_notes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    return
  }
  Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
    blocks.forEach { b ->
      when (b) {
        is MarkdownLite.Block.Heading ->
          Text(
            b.text,
            style = if (b.level <= 1) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = Spacing.sm).semantics { heading() },
          )
        is MarkdownLite.Block.Bullet ->
          Row {
            Text("\u2022", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(Spacing.lg))
            Text(b.text, style = MaterialTheme.typography.bodyMedium)
          }
        is MarkdownLite.Block.Paragraph -> Text(b.text, style = MaterialTheme.typography.bodyMedium)
      }
    }
  }
}
