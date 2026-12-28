package com.revanthmukka.pricetrack.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.repo.RemoveReceipts
import com.revanthmukka.pricetrack.domain.store.MembershipCards
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.AccountsViewModel
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.members.WIZARD_NEW
import com.revanthmukka.pricetrack.ui.theme.Spacing

/** Settings > Members: one simple card per person with Show card, Edit, Costco sign-in and Remove. */
@Composable
fun MembersSection(
  viewModel: AccountsViewModel,
  snackbar: SnackbarHostState,
  onOpenWizard: (Long) -> Unit,
  onShowCard: (Long) -> Unit,
  onConnectCostco: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val accounts by viewModel.accounts.collectAsStateWithLifecycle()
  val suggestions by viewModel.cardSuggestions.collectAsStateWithLifecycle()
  val counts by viewModel.receiptCounts.collectAsStateWithLifecycle()
  var removingId by rememberSaveable { mutableStateOf<Long?>(null) }
  val resources = LocalResources.current
  LaunchedEffect(viewModel, resources) {
    viewModel.removalFlow.collect { r ->
      val result =
        snackbar.showSnackbar(
          resources.getString(R.string.member_removed, r.label),
          actionLabel = resources.getString(R.string.action_undo),
          duration = SnackbarDuration.Short,
        )
      if (result == SnackbarResult.ActionPerformed) viewModel.undoRemove(r.id)
    }
  }

  Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
    Text(
      stringResource(R.string.accounts_help),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (!viewModel.isolatedSessions && accounts.count { it.store == StoreIds.COSTCO } > 1) {
      Text(
        stringResource(R.string.sync_shared_session_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    accounts.forEach { a ->
      suggestions[a.id]?.let { number ->
        CardSuggestion(
          member = a,
          number = number,
          onSave = { viewModel.acceptCardSuggestion(a.id, number) },
          onDismiss = { viewModel.dismissCardSuggestion(a.id) },
        )
      }
    }
    accounts.forEachIndexed { index, a ->
      MemberCard(
        member = a,
        costcoConnected = viewModel.isCostcoConnected(a),
        canMoveUp = index > 0,
        canMoveDown = index < accounts.lastIndex,
        canRemove = accounts.size > 1,
        onShowCard = { onShowCard(a.id) },
        onEdit = { onOpenWizard(a.id) },
        onConnect = { onConnectCostco(a.id) },
        onMove = { viewModel.move(a.id, it) },
        onSignOut = { viewModel.signOut(a) },
        onRemove = { removingId = a.id },
        receipts = counts[a.id],
        onReimport = {
          viewModel.reimportHistory(a.id)
          onConnectCostco(a.id)
        },
      )
    }
    OutlinedButton(onClick = { onOpenWizard(WIZARD_NEW) }, modifier = Modifier.heightIn(min = 48.dp)) {
      Icon(Icons.Outlined.PersonAdd, contentDescription = null)
      Spacer(Modifier.width(Spacing.sm))
      Text(stringResource(R.string.action_add_account))
    }
  }

  removingId?.let { id ->
    val account = accounts.firstOrNull { it.id == id }
    val other = accounts.firstOrNull { it.id != id }
    if (account == null || other == null) {
      removingId = null
    } else {
      RemoveMemberDialog(
        member = account,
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
internal fun MemberCard(
  member: AccountEntity,
  costcoConnected: Boolean,
  canMoveUp: Boolean,
  canMoveDown: Boolean,
  canRemove: Boolean,
  onShowCard: () -> Unit,
  onEdit: () -> Unit,
  onConnect: () -> Unit,
  onMove: (Int) -> Unit,
  onSignOut: () -> Unit,
  onRemove: () -> Unit,
  receipts: com.revanthmukka.pricetrack.data.db.MemberReceiptCount? = null,
  onReimport: () -> Unit = {},
) {
  var menu by rememberSaveable { mutableStateOf(false) }
  val hasNumber = MembershipCards.normalize(member.membershipNumber).length >= MIN_CARD_DIGITS
  OutlinedCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        AccountAvatar(member, size = 40.dp)
        Spacer(Modifier.width(Spacing.md))
        Column(Modifier.weight(1f)) {
          Text(member.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(
            listOf(
              Stores.displayName(member.store),
              if (member.membershipNumber.isNotBlank()) MembershipCards.mask(member.membershipNumber) else stringResource(R.string.member_no_number),
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (canMoveUp || canMoveDown || member.store == StoreIds.COSTCO) {
          IconButton(onClick = { menu = true }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.cd_account_actions, member.label))
          }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
          if (member.store == StoreIds.COSTCO) {
            DropdownMenuItem(text = { Text(stringResource(R.string.action_reimport_history)) }, onClick = {
              menu = false
              onReimport()
            })
          }
          if (member.store == StoreIds.COSTCO && costcoConnected) {
            DropdownMenuItem(text = { Text(stringResource(R.string.action_sign_out)) }, onClick = {
              menu = false
              onSignOut()
            })
          }
        }
      }
      if (member.store == StoreIds.COSTCO) {
        Spacer(Modifier.height(Spacing.sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            stringResource(if (costcoConnected) R.string.member_costco_connected else R.string.member_costco_not_connected),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
          )
          if (!costcoConnected) TextButton(onClick = onConnect, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_connect)) }
        }
        if (receipts != null && receipts.count > 0) {
          val since = receipts.since?.format(java.time.format.DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.US)).orEmpty()
          Text(
            if (since.isEmpty()) {
              pluralStringResource(R.plurals.member_receipts, receipts.count, receipts.count)
            } else {
              pluralStringResource(R.plurals.member_receipts_since, receipts.count, receipts.count, since)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      Spacer(Modifier.height(Spacing.sm))
      FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        if (hasNumber) {
          OutlinedButton(onClick = onShowCard, modifier = Modifier.heightIn(min = 48.dp)) {
            Icon(Icons.Outlined.CreditCard, contentDescription = null)
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.action_show_card))
          }
        }
        TextButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_edit)) }
        if (canRemove) {
          TextButton(onClick = onRemove, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_remove)) }
        }
      }
    }
  }
}

/** Card numbers shorter than this are partial (older versions asked for the last 4 digits) and can't be shown as a barcode. */
const val MIN_CARD_DIGITS = 6

@Composable
private fun CardSuggestion(
  member: AccountEntity,
  number: String,
  onSave: () -> Unit,
  onDismiss: () -> Unit,
) {
  OutlinedCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg)) {
      Text(stringResource(R.string.card_suggest_title, member.label), style = MaterialTheme.typography.titleSmall)
      Text(
        stringResource(R.string.card_suggest_body, MembershipCards.mask(number)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_no_thanks)) }
        TextButton(onClick = onSave) { Text(stringResource(R.string.action_save)) }
      }
    }
  }
}

@Composable
private fun RemoveMemberDialog(
  member: AccountEntity,
  keepUnder: AccountEntity,
  count: suspend () -> Int,
  onDismiss: () -> Unit,
  onRemove: (RemoveReceipts) -> Unit,
) {
  var receipts by rememberSaveable { mutableStateOf<Int?>(null) }
  LaunchedEffect(member.id) { receipts = count() }
  val n = receipts
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.remove_account_title, member.label)) },
    text = {
      Column {
        if (n != null && n > 0) {
          Text(pluralStringResource(R.plurals.remove_account_body, n, member.label, n))
          Spacer(Modifier.height(Spacing.sm))
          TextButton(onClick = { onRemove(RemoveReceipts.MoveTo(keepUnder.id)) }) {
            Text(stringResource(R.string.remove_move_to, keepUnder.label))
          }
          TextButton(onClick = { onRemove(RemoveReceipts.Delete) }) {
            Text(stringResource(R.string.remove_delete), color = MaterialTheme.colorScheme.error)
          }
        } else if (n == 0) {
          Text(stringResource(R.string.remove_account_empty, member.label))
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
