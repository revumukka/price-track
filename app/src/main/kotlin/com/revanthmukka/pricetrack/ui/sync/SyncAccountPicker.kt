package com.revanthmukka.pricetrack.ui.sync

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.theme.Spacing
import java.time.ZoneId

/** "Sync from Costco": pick one account, or walk through all of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncAccountPicker(
  accounts: List<AccountEntity>,
  onPick: (accountId: Long?) -> Unit,
  onDismiss: () -> Unit,
) {
  val state = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
    Column(Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().navigationBarsPadding().padding(bottom = Spacing.lg)) {
      Text(
        stringResource(R.string.sync_pick_title),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.sm).semantics { heading() },
      )
      ListItem(
        leadingContent = { Icon(Icons.Outlined.CloudSync, contentDescription = null) },
        supportingContent = { Text(pluralStringResource(R.plurals.sync_all_help, accounts.size, accounts.size)) },
        modifier = Modifier.clickable(role = Role.Button) { onPick(null) },
      ) { Text(stringResource(R.string.sync_all_accounts)) }
      HorizontalDivider()
      accounts.forEach { a ->
        val last = a.lastSyncAt?.atZone(ZoneId.systemDefault())?.toLocalDate()
        ListItem(
          leadingContent = { AccountAvatar(a, size = 36.dp) },
          supportingContent = {
            Text(
              listOfNotNull(
                a.role?.label,
                if (last != null) stringResource(R.string.last_synced_on, last.compact()) else stringResource(R.string.never_synced),
              ).joinToString(" · "),
            )
          },
          modifier = Modifier.clickable(role = Role.Button) { onPick(a.id) },
        ) { Text(a.label) }
      }
    }
  }
}
