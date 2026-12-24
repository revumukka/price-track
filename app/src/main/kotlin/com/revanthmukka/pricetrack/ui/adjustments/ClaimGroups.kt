package com.revanthmukka.pricetrack.ui.adjustments

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.isReady
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.claims.ClaimChannel
import com.revanthmukka.pricetrack.domain.claims.ClaimGroup
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.common.AccountAvatar
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing

/** Costco's customer service site, where Costco.com orders get price adjustments (form or chat). */
const val COSTCO_ONLINE_HELP_URL = "https://customerservice.costco.com/"

@Composable
fun groupTitle(group: ClaimGroup<AdjustmentRow>): String =
  when (group.channel) {
    ClaimChannel.ONLINE -> stringResource(R.string.group_costco_online)
    ClaimChannel.STORE -> Stores.displayName(group.store)
    ClaimChannel.WAREHOUSE -> warehouseLabel(group.warehouseName, group.warehouseNumber).ifBlank { Stores.displayName(group.store) }
  }

/** "S Indianapolis #1227: 3 items, $18.00" with the one-visit action. */
@Composable
fun ClaimGroupHeader(
  group: ClaimGroup<AdjustmentRow>,
  onOpen: () -> Unit,
  modifier: Modifier = Modifier,
) {
  FlowRow(
    modifier = modifier.fillMaxWidth().padding(top = Spacing.sm),
    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    itemVerticalAlignment = Alignment.CenterVertically,
  ) {
    Column(Modifier.weight(1f).semantics(mergeDescendants = true) { heading() }) {
      Text(groupTitle(group), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Text(
        pluralStringResource(R.plurals.group_items, group.readyCount, group.readyCount, Money.format(group.totalCents)),
        style = MaterialTheme.typography.bodyMedium.merge(MoneyTextStyle),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    if (group.readyCount > 0 && group.channel != ClaimChannel.STORE) {
      OutlinedButton(onClick = onOpen, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(
          stringResource(if (group.channel == ClaimChannel.ONLINE) R.string.action_claim_online else R.string.action_counter_checklist),
          maxLines = 1,
        )
      }
    }
  }
}

/**
 * One visit's checklist: what to bring (member cards, receipt barcodes), each item with paid vs now,
 * and the total to ask for. Costco.com orders get the online path instead of the counter.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClaimChecklistSheet(
  group: ClaimGroup<AdjustmentRow>,
  accountsById: Map<Long, AccountEntity>,
  onShowCard: (Long) -> Unit,
  onShowBarcode: (value: String, title: String, subtitle: String) -> Unit,
  onCopy: (String) -> Unit,
  onOpenUrl: (String) -> Unit,
  onMarkClaimed: (List<AdjustmentRow>) -> Unit,
  onDismiss: () -> Unit,
) {
  val online = group.channel == ClaimChannel.ONLINE
  val ready = group.items.filter { it.isReady }
  var checked by rememberSaveable(group.key) { mutableStateOf(ready.map { it.id }.toSet().toList()) }
  ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(
      Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = Spacing.xl)
        .padding(bottom = Spacing.xl),
      verticalArrangement = Arrangement.spacedBy(Spacing.md),
    ) {
      Text(
        stringResource(if (online) R.string.claim_online_title else R.string.checklist_title),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() },
      )
      Text(groupTitle(group), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      Text(
        stringResource(R.string.ask_for, Money.format(ready.filter { it.id in checked }.sumOf { it.totalSavingsCents })),
        style = MaterialTheme.typography.headlineSmall.merge(MoneyTextStyle),
        color = com.revanthmukka.pricetrack.ui.theme.AppTheme.extended.savings,
      )
      if (online) {
        Text(stringResource(R.string.online_claim_hint), style = MaterialTheme.typography.bodyMedium)
      }
      Text(stringResource(if (online) R.string.checklist_have else R.string.checklist_bring), style = MaterialTheme.typography.titleSmall)
      if (!online) {
        group.accountIds.forEach { id ->
          val member = accountsById[id]
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (member != null) {
              AccountAvatar(member, size = 24.dp)
              Spacer(Modifier.width(Spacing.sm))
            }
            Text(
              member?.label ?: stringResource(R.string.member_card),
              style = MaterialTheme.typography.bodyLarge,
              modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { onShowCard(id) }) {
              Icon(Icons.Outlined.CreditCard, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(Spacing.xs))
              Text(stringResource(R.string.action_show_card), maxLines = 1)
            }
          }
        }
      }
      val receipts = group.items.filter { it.receiptBarcode.isNotBlank() }.distinctBy { it.receiptId }
      val barcodeTitle = stringResource(if (online) R.string.order_number else R.string.receipt_barcode)
      receipts.forEach { r ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(
            stringResource(R.string.receipt_on, r.purchaseDate.compact()),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
          )
          if (online) {
            TextButton(onClick = { onCopy(r.receiptBarcode) }) {
              Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(Spacing.xs))
              Text(stringResource(R.string.action_copy_order), maxLines = 1)
            }
          } else {
            TextButton(onClick = { onShowBarcode(r.receiptBarcode, barcodeTitle, r.purchaseDate.compact()) }) {
              Icon(Icons.Outlined.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(Spacing.xs))
              Text(barcodeTitle, maxLines = 1)
            }
          }
        }
      }
      HorizontalDivider()
      Text(stringResource(R.string.checklist_items), style = MaterialTheme.typography.titleSmall)
      ready.forEach { row ->
        val isChecked = row.id in checked
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .clickable(role = Role.Checkbox) { checked = if (isChecked) checked - row.id else checked + row.id },
        ) {
          Checkbox(checked = isChecked, onCheckedChange = null)
          Spacer(Modifier.width(Spacing.sm))
          Column(Modifier.weight(1f)) {
            Text("#${row.itemNumber} ${row.description}", style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (accountsById.size > 1) {
              accountsById[row.accountId]?.let {
                Text(stringResource(R.string.bought_with_name, it.label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
              }
            }
            Text(
              row.estimatedSaleCents?.let {
                stringResource(R.string.checklist_line, Money.format(row.netUnitCents), Money.format(it), Money.format(row.totalSavingsCents))
              } ?: stringResource(R.string.checklist_line_off, Money.format(row.netUnitCents), Money.format(row.totalSavingsCents)),
              style = MaterialTheme.typography.bodyMedium.merge(MoneyTextStyle),
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
      if (online) {
        OutlinedButton(onClick = { onOpenUrl(COSTCO_ONLINE_HELP_URL) }, modifier = Modifier.fillMaxWidth()) {
          Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(Spacing.xs))
          Text(stringResource(R.string.action_open_costco_help))
        }
      }
      Button(
        onClick = { onMarkClaimed(ready.filter { it.id in checked }) },
        enabled = checked.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
      ) { Text(stringResource(R.string.action_mark_checked_claimed)) }
    }
  }
}

/** What the app can't see, in one short line behind a tap. */
@Composable
fun CoverageNote(modifier: Modifier = Modifier) {
  var open by rememberSaveable { mutableStateOf(false) }
  Column(modifier.fillMaxWidth()) {
    TextButton(onClick = { open = !open }) {
      Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(Modifier.width(Spacing.xs))
      Text(stringResource(R.string.coverage_title), maxLines = 1)
    }
    if (open) {
      Text(
        stringResource(R.string.coverage_body),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.md),
      )
    }
  }
}
