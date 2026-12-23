package com.revanthmukka.pricetrack.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.repo.StoreSetup
import com.revanthmukka.pricetrack.domain.store.AdjustmentKind
import com.revanthmukka.pricetrack.ui.theme.Spacing

/** One store in Settings: name, window and whether it is on. */
@Composable
internal fun StoreRow(
  setup: StoreSetup,
  onClick: () -> Unit,
) {
  val p = setup.policy
  val window =
    if (p.kind == AdjustmentKind.RETURN_AND_REBUY) {
      pluralStringResource(R.plurals.store_rebuy_days, setup.windowDays, setup.windowDays)
    } else {
      pluralStringResource(R.plurals.store_window_days, setup.windowDays, setup.windowDays)
    }
  ListItem(
    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
    modifier = Modifier.clickable(role = Role.Button, onClick = onClick),
    supportingContent = { Text(if (setup.enabled) window else stringResource(R.string.store_off)) },
    trailingContent = { Text(stringResource(R.string.action_edit), color = MaterialTheme.colorScheme.primary) },
  ) { Text(p.displayName) }
}

/** Per-store overrides: on/off, window length or membership tier, and the policy source. */
@Composable
internal fun StoreSettingsDialog(
  setup: StoreSetup,
  onDismiss: () -> Unit,
  onEnabled: (Boolean) -> Unit,
  onWindow: (Int?) -> Unit,
  onTier: (String?) -> Unit,
  onPolicyPage: () -> Unit,
) {
  val p = setup.policy
  var days by rememberSaveable(setup.id) { mutableStateOf(setup.override.windowDays?.toString().orEmpty()) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(p.displayName) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(stringResource(R.string.store_track), modifier = Modifier.weight(1f))
          Switch(checked = setup.enabled, onCheckedChange = onEnabled)
        }
        if (p.tiers.isNotEmpty()) {
          Text(stringResource(R.string.store_tier), style = MaterialTheme.typography.labelLarge)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            p.tiers.forEach { t ->
              FilterChip(selected = (setup.override.tierId ?: p.tiers.first().id) == t.id, onClick = { onTier(t.id) }, label = { Text(t.label) })
            }
          }
        }
        OutlinedTextField(
          value = days,
          onValueChange = { days = it.filter(Char::isDigit).take(3) },
          label = { Text(stringResource(R.string.store_window_override)) },
          supportingText = { Text(pluralStringResource(R.plurals.store_window_override_help, p.windowDays, p.windowDays)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          modifier = Modifier.fillMaxWidth(),
        )
        if (p.windowNote.isNotBlank()) Text(p.windowNote, style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.policy_checked, p.lastVerified), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = onPolicyPage) { Text(stringResource(R.string.action_store_policy)) }
      }
    },
    confirmButton = {
      TextButton(onClick = {
        onWindow(days.toIntOrNull())
        onDismiss()
      }) { Text(stringResource(R.string.action_save)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}

/** Optional Best Buy developer key; stored only on this phone. */
@Composable
internal fun BestBuyKeySetting(
  key: String,
  onCommit: (String) -> Unit,
  onHowTo: () -> Unit,
) {
  var text by rememberSaveable(key) { mutableStateOf(key) }
  Column(Modifier.padding(vertical = Spacing.xs)) {
    OutlinedTextField(
      value = text,
      onValueChange = {
        text = it.trim().take(64)
        onCommit(text)
      },
      label = { Text(stringResource(R.string.bestbuy_key)) },
      supportingText = { Text(stringResource(R.string.bestbuy_key_help)) },
      singleLine = true,
      visualTransformation = PasswordVisualTransformation(),
      modifier = Modifier.fillMaxWidth(),
    )
    TextButton(onClick = onHowTo) { Text(stringResource(R.string.bestbuy_key_howto)) }
  }
}
