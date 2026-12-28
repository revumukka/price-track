package com.revanthmukka.pricetrack.ui.insights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.PurchaseLine
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.common.pretty
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing

/** One item: category (with Change category), price chart, every purchase and the deals seen for it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ItemDetailSheet(
  item: ItemDetail,
  accountsById: Map<Long, AccountEntity>,
  showMembers: Boolean,
  onDismiss: () -> Unit,
  onPickCategory: (String, Boolean) -> Unit,
  onResetCategory: () -> Unit,
) {
  ModalBottomSheet(onDismissRequest = onDismiss) {
    ItemDetailContent(item, accountsById, showMembers, onPickCategory, onResetCategory)
  }
}

/** Sheet body (also used by the layout tests). */
@Composable
fun ItemDetailContent(
  item: ItemDetail,
  accountsById: Map<Long, AccountEntity>,
  showMembers: Boolean,
  onPickCategory: (String, Boolean) -> Unit,
  onResetCategory: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var editing by rememberSaveable { mutableStateOf(false) }
  var shown by rememberSaveable(item.key.id) { mutableIntStateOf(10) }
  LazyColumn(
    modifier.fillMaxWidth(),
    contentPadding = androidx.compose.foundation.layout.PaddingValues(start = Spacing.xl, end = Spacing.xl, bottom = Spacing.xl),
    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
  ) {
    item(key = "title") {
      Column {
        Text(item.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        ReceiptText(item.name, item.description)
        val number = item.itemNumber.takeIf { it.isNotBlank() }?.let { "#$it · " }.orEmpty()
        Text(number + Stores.displayName(item.key.store), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    item(key = "category") {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
          Text(stringResource(R.string.insights_category), style = MaterialTheme.typography.labelLarge)
          Text(item.category, style = MaterialTheme.typography.bodyLarge)
          OriginLine(item.origin)
        }
        OutlinedButton(onClick = { editing = true }) { Text(stringResource(R.string.insights_change_category)) }
      }
    }
    if (item.prices.size >= 2) {
      item(key = "chart") {
        val low = item.prices.minOf { it.unitCents }
        val summary =
          stringResource(R.string.insights_price_summary, Money.format(item.prices.first().unitCents), Money.format(item.prices.last().unitCents), Money.format(low))
        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = summary }) {
          Text(stringResource(R.string.insights_price_chart), style = MaterialTheme.typography.titleMedium)
          Sparkline(item.prices, MaterialTheme.colorScheme.primary, Modifier.fillMaxWidth().height(96.dp).padding(vertical = Spacing.sm))
          Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
    }
    item(key = "purchases-title") {
      Text(stringResource(R.string.insights_purchases), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.sm).semantics { heading() })
    }
    items(item.purchases.take(shown), key = { "p${it.lineId}" }) { p -> PurchaseRow(p, if (showMembers) accountsById[p.accountId] else null) }
    if (item.purchases.size > shown) item(key = "more") { ShowMore(item.purchases.size, shown) { shown += 20 } }
    item(key = "deals-title") {
      Text(stringResource(R.string.insights_deals), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = Spacing.sm).semantics { heading() })
    }
    if (item.deals.isEmpty()) {
      item(key = "no-deals") {
        Text(stringResource(R.string.insights_no_deals), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      }
    }
    items(item.deals, key = { "d${it.id}" }) { DealRow(it) }
  }
  if (editing) {
    CategoryDialog(
      item = item,
      onDismiss = { editing = false },
      onPick = { category, whole ->
        onPickCategory(category, whole)
        editing = false
      },
      onReset = {
        onResetCategory()
        editing = false
      },
    )
  }
}

@Composable
internal fun PurchaseRow(
  p: PurchaseLine,
  account: AccountEntity?,
) {
  Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
    HorizontalDivider(Modifier.padding(bottom = Spacing.sm))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(p.date.pretty(), style = MaterialTheme.typography.bodyLarge)
        val where = if (p.online) stringResource(R.string.insights_online) else p.warehouseName.ifBlank { Stores.displayName(p.store) }
        Text(
          listOfNotNull(where, account?.label).joinToString(" · "),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.width(Spacing.sm))
      Column(horizontalAlignment = Alignment.End) {
        Text(Money.format(p.totalCents), style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle))
        Text(
          stringResource(R.string.insights_qty_at, p.qty.toString(), Money.format(p.netUnitCents)),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun DealRow(deal: DealEntity) {
  Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
    HorizontalDivider(Modifier.padding(bottom = Spacing.sm))
    Text(deal.itemName, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    val dates = deal.promoEnd?.let { stringResource(R.string.insights_range, deal.promoStart.pretty(), it.pretty()) } ?: deal.promoStart.pretty()
    val price =
      (deal.finalPriceCents ?: deal.promoPriceCents)?.let { Money.format(it) }
        ?: deal.discountCents?.let { stringResource(R.string.insights_deal_off, Money.format(it)) }
    Text(listOfNotNull(dates, price).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
  }
}

/** Pick a category for the item number; with a department, optionally for the whole department ("dept:17"). */
@Composable
fun CategoryDialog(
  item: ItemDetail,
  onDismiss: () -> Unit,
  onPick: (String, Boolean) -> Unit,
  onReset: () -> Unit,
) {
  // Needs review is a state, not a pick: start with nothing chosen.
  var chosen by rememberSaveable(item.key.id) { mutableStateOf(item.category.takeIf { it != Categories.NEEDS_REVIEW }.orEmpty()) }
  var whole by rememberSaveable(item.key.id) { mutableStateOf(false) }
  val options = (Categories.ALL + listOfNotNull(item.category.takeIf { it !in Categories.ALL && it != Categories.NEEDS_REVIEW })).distinct()
  val windowHeight = LocalWindowInfo.current.containerSize.height
  val maxHeight = with(LocalDensity.current) { (windowHeight * 0.45f).toDp() }.coerceAtLeast(160.dp)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.insights_change_category)) },
    text = {
      Column {
        Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        LazyColumn(Modifier.heightIn(max = maxHeight).padding(top = Spacing.sm)) {
          items(options, key = { it }) { c ->
            Row(
              Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .selectable(selected = chosen == c, role = Role.RadioButton, onClick = { chosen = c }),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              RadioButton(selected = chosen == c, onClick = null)
              Spacer(Modifier.width(Spacing.sm))
              Text(c, style = MaterialTheme.typography.bodyLarge)
            }
          }
        }
        item.department?.let { dept ->
          Row(
            Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .toggleable(value = whole, role = Role.Checkbox, onValueChange = { whole = it }),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Checkbox(checked = whole, onCheckedChange = null)
            Spacer(Modifier.width(Spacing.sm))
            Text(stringResource(R.string.insights_whole_department, Categories.department(dept)), style = MaterialTheme.typography.bodyMedium)
          }
        }
      }
    },
    confirmButton = { TextButton(enabled = chosen.isNotBlank(), onClick = { onPick(chosen, whole) }) { Text(stringResource(R.string.action_save)) } },
    dismissButton = {
      Row {
        if (item.overridden) TextButton(onClick = onReset) { Text(stringResource(R.string.insights_reset_category)) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
      }
    },
  )
}

/** The original receipt text ("KS ULF MLK"), small, under a readable name; nothing when they match. */
@Composable
internal fun ReceiptText(
  name: String,
  description: String,
  modifier: Modifier = Modifier,
) {
  val receipt = description.trim()
  if (receipt.isEmpty() || receipt.equals(name.trim(), ignoreCase = true)) return
  Text(receipt, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
}
