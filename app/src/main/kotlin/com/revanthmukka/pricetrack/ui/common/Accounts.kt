package com.revanthmukka.pricetrack.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.repo.AccountPalette
import com.revanthmukka.pricetrack.ui.theme.Spacing

fun accountColor(index: Int): Color = Color(AccountPalette.color(index))

@Composable
fun AccountAvatar(
  account: AccountEntity,
  modifier: Modifier = Modifier,
  size: Dp = 24.dp,
) {
  Box(
    modifier = modifier.size(size).clip(CircleShape).background(accountColor(account.colorIndex)),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      account.initial,
      color = Color.White,
      style = if (size >= 32.dp) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium,
    )
  }
}

/** "Bought with Household": tells the user which member card to bring to the counter. */
@Composable
fun AccountChip(
  account: AccountEntity,
  modifier: Modifier = Modifier,
  prefix: String? = null,
) {
  val text = if (prefix != null) "$prefix ${account.label}" else account.label
  Surface(
    color = accountColor(account.colorIndex).copy(alpha = 0.14f),
    contentColor = MaterialTheme.colorScheme.onSurface,
    shape = MaterialTheme.shapes.small,
    modifier = modifier.clearAndSetSemantics { contentDescription = text },
  ) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 2.dp, end = Spacing.sm, top = 2.dp, bottom = 2.dp)) {
      AccountAvatar(account, size = 20.dp)
      Spacer(Modifier.width(Spacing.xs))
      Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

/** All / one chip per account. Hidden when there is only one account. */
@Composable
fun AccountFilterRow(
  accounts: List<AccountEntity>,
  selected: Long?,
  onSelect: (Long?) -> Unit,
  modifier: Modifier = Modifier,
) {
  if (accounts.size < 2) return
  Row(
    modifier = modifier.horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
  ) {
    FilterChip(selected = selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(R.string.filter_all_accounts)) })
    accounts.forEach { a ->
      FilterChip(
        selected = selected == a.id,
        onClick = { onSelect(a.id) },
        label = { Text(a.label, maxLines = 1) },
        leadingIcon = { AccountAvatar(a, size = 18.dp) },
      )
    }
  }
}

@Composable
fun AccountPickerDialog(
  title: String,
  accounts: List<AccountEntity>,
  initial: Long?,
  onDismiss: () -> Unit,
  onPick: (Long) -> Unit,
  confirmLabel: String = stringResource(R.string.action_ok),
) {
  var chosen by rememberSaveable { mutableLongStateOf(initial ?: accounts.firstOrNull()?.id ?: AccountEntity.DEFAULT_ID) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Column {
        accounts.forEach { a ->
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
              Modifier
                .fillMaxWidth()
                .selectable(selected = chosen == a.id, role = Role.RadioButton, onClick = { chosen = a.id })
                .padding(vertical = Spacing.sm),
          ) {
            RadioButton(selected = chosen == a.id, onClick = null)
            Spacer(Modifier.width(Spacing.sm))
            AccountAvatar(a)
            Spacer(Modifier.width(Spacing.sm))
            Column {
              Text(a.label, style = MaterialTheme.typography.bodyLarge)
              a.role?.let { Text(it.label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = { onPick(chosen) }) { Text(confirmLabel) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}

/** Add or edit an account: label, membership role, color and (optional) card number for de-duplication. */
@Composable
fun AccountEditDialog(
  existing: AccountEntity?,
  onDismiss: () -> Unit,
  onSave: (label: String, role: MembershipRole?, colorIndex: Int, membershipNumber: String) -> Unit,
  defaultColor: Int = 1,
) {
  var label by rememberSaveable { mutableStateOf(existing?.label ?: "") }
  var role by rememberSaveable { mutableStateOf(existing?.role ?: MembershipRole.HOUSEHOLD) }
  var color by rememberSaveable { mutableIntStateOf(existing?.colorIndex ?: defaultColor) }
  var card by rememberSaveable { mutableStateOf(existing?.membershipNumber ?: "") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(if (existing == null) R.string.account_add_title else R.string.account_edit_title)) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        OutlinedTextField(
          value = label,
          onValueChange = { label = it.take(40) },
          label = { Text(stringResource(R.string.account_label)) },
          placeholder = { Text(stringResource(R.string.account_label_hint)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.account_role), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
          MembershipRole.entries.forEach { r ->
            FilterChip(selected = role == r, onClick = { role = r }, label = { Text(r.label) })
          }
        }
        Text(stringResource(R.string.account_color), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
          repeat(AccountPalette.SIZE) { i ->
            val selected = color == i
            Box(
              modifier =
                Modifier
                  .size(40.dp)
                  .clip(CircleShape)
                  .background(accountColor(i))
                  .clickable(role = Role.RadioButton, onClickLabel = stringResource(R.string.account_color_n, i + 1)) { color = i }
                  .semantics { contentDescription = "Color ${i + 1}" + if (selected) ", selected" else "" },
              contentAlignment = Alignment.Center,
            ) {
              if (selected) Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White)
            }
          }
        }
        OutlinedTextField(
          value = card,
          onValueChange = { card = it.filter(Char::isDigit).take(20) },
          label = { Text(stringResource(R.string.account_card)) },
          supportingText = { Text(stringResource(R.string.account_card_help)) },
          singleLine = true,
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      TextButton(enabled = label.isNotBlank(), onClick = { onSave(label.trim(), role, color, card) }) { Text(stringResource(R.string.action_save)) }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
