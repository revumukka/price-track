package com.revanthmukka.pricetrack.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.repo.RemoveReceipts
import com.revanthmukka.pricetrack.ui.AccountsViewModel
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.AccountEditDialog
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.theme.Spacing
import java.time.ZoneId

/** Settings section that lists Costco accounts with add, edit, reorder, sign out and remove. */
@Composable
fun AccountsSection(
  viewModel: AccountsViewModel,
  modifier: Modifier = Modifier,
) {
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  var adding by rememberSaveable { mutableStateOf(false) }
  var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
  var removingId by rememberSaveable { mutableStateOf<Long?>(null) }

  Column(modifier) {
    Text(
      stringResource(R.string.accounts_help),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!viewModel.isolatedSessions && accounts.size > 1) {
      Spacer(Modifier.height(Spacing.xs))
      Text(
        stringResource(R.string.sync_shared_session_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    accounts.forEachIndexed { index, account ->
      AccountRow(
        account = account,
        canMoveUp = index > 0,
        canMoveDown = index < accounts.lastIndex,
        canRemove = accounts.size > 1,
        onEdit = { editingId = account.id },
        onMove = { viewModel.move(account.id, it) },
        onSignOut = { viewModel.signOut(account) },
        onRemove = { removingId = account.id },
      )
    }
    Spacer(Modifier.height(Spacing.xs))
    OutlinedButton(onClick = { adding = true }) {
      Icon(Icons.Outlined.PersonAdd, contentDescription = null)
      Spacer(Modifier.width(Spacing.sm))
      Text(stringResource(R.string.action_add_account))
    }
  }

  if (adding) {
    AccountEditDialog(
      existing = null,
      defaultColor = accounts.size,
      onDismiss = { adding = false },
      onSave = { label, role, color, card ->
        adding = false
        viewModel.add(label, role, color, card)
      },
    )
  }
  editingId?.let { id ->
    val account = accounts.firstOrNull { it.id == id }
    if (account == null) {
      editingId = null
    } else {
      AccountEditDialog(
        existing = account,
        onDismiss = { editingId = null },
        onSave = { label, role, color, card ->
          editingId = null
          viewModel.update(account.copy(label = label, role = role, colorIndex = color, membershipNumber = card))
        },
      )
    }
  }
  removingId?.let { id ->
    val account = accounts.firstOrNull { it.id == id }
    val other = accounts.firstOrNull { it.id != id }
    if (account == null || other == null) {
      removingId = null
    } else {
      RemoveAccountDialog(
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

@Composable
private fun AccountRow(
  account: AccountEntity,
  canMoveUp: Boolean,
  canMoveDown: Boolean,
  canRemove: Boolean,
  onEdit: () -> Unit,
  onMove: (Int) -> Unit,
  onSignOut: () -> Unit,
  onRemove: () -> Unit,
) {
  var menu by rememberSaveable { mutableStateOf(false) }
  val synced =
    account.lastSyncAt?.let { stringResource(R.string.last_synced_on, it.atZone(ZoneId.systemDefault()).toLocalDate().compact()) }
      ?: stringResource(R.string.never_synced)
  ListItem(
    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
    leadingContent = { AccountAvatar(account, size = 40.dp) },
    supportingContent = { Text(listOfNotNull(account.role?.label, synced).joinToString(" · ")) },
    trailingContent = {
      IconButton(onClick = { menu = true }) {
        Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.cd_account_actions, account.label))
      }
      DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
        DropdownMenuItem(text = { Text(stringResource(R.string.action_edit)) }, onClick = {
          menu = false
          onEdit()
        })
        if (canMoveUp) {
          DropdownMenuItem(text = { Text(stringResource(R.string.action_move_up)) }, onClick = {
            menu = false
            onMove(-1)
          })
        }
        if (canMoveDown) {
          DropdownMenuItem(text = { Text(stringResource(R.string.action_move_down)) }, onClick = {
            menu = false
            onMove(1)
          })
        }
        DropdownMenuItem(text = { Text(stringResource(R.string.action_sign_out)) }, onClick = {
          menu = false
          onSignOut()
        })
        if (canRemove) {
          DropdownMenuItem(text = { Text(stringResource(R.string.action_remove)) }, onClick = {
            menu = false
            onRemove()
          })
        }
      }
    },
  ) { Text(account.label, style = MaterialTheme.typography.titleMedium) }
}

@Composable
private fun RemoveAccountDialog(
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
          TextButton(onClick = { onRemove(RemoveReceipts.MoveTo(keepUnder.id)) }) {
            Text(stringResource(R.string.remove_move_to, keepUnder.label))
          }
          TextButton(onClick = { onRemove(RemoveReceipts.Delete) }) {
            Text(stringResource(R.string.remove_delete), color = MaterialTheme.colorScheme.error)
          }
        } else if (n == 0) {
          Text(stringResource(R.string.remove_account_empty, account.label))
        }
      }
    },
    confirmButton = {
      if (n == 0) {
        TextButton(onClick = { onRemove(RemoveReceipts.Delete) }) { Text(stringResource(R.string.action_remove)) }
      }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
