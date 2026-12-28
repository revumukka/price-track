package com.revanthmukka.pricetrack.ui.insights

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.ItemKey
import com.revanthmukka.pricetrack.ui.common.compact
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing

enum class CategorySort { RECENT, SPEND, OFTEN }

/** Items in one category, sorted and searched (pure, for tests). */
fun List<CategoryItem>.sortedAndSearched(
  sort: CategorySort,
  query: String,
): List<CategoryItem> {
  val q = query.trim()
  val found =
    if (q.isEmpty()) {
      this
    } else {
      filter { it.name.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true) || it.itemNumber.contains(q) }
    }
  return when (sort) {
    CategorySort.RECENT -> found.sortedWith(compareByDescending<CategoryItem> { it.last }.thenByDescending { it.cents })
    CategorySort.SPEND -> found.sortedWith(compareByDescending<CategoryItem> { it.cents }.thenBy { it.name })
    CategorySort.OFTEN -> found.sortedWith(compareByDescending<CategoryItem> { it.trips }.thenByDescending { it.qty }.thenByDescending { it.cents })
  }
}

private fun CategoryItem.rowKey(): String = "${key.store}/${key.id}"

/** Tap a category in Insights: a tall sheet with its items. Tapping an item opens its detail sheet on top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategorySheet(
  detail: CategoryDetail,
  accountsById: Map<Long, AccountEntity>,
  showMembers: Boolean,
  onDismiss: () -> Unit,
  onOpenItem: (ItemKey) -> Unit,
  onMove: (List<String>, String) -> Unit,
  onAccept: (Map<String, String>) -> Unit = {},
) {
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    CategoryContent(detail, accountsById, showMembers, onOpenItem, onMove, onAccept)
  }
}

/**
 * Sheet body (also used by the layout tests): total and count for the filters, search, sort,
 * every item with its purchases a tap away, and long press to select items and move them.
 */
@Composable
fun CategoryContent(
  detail: CategoryDetail,
  accountsById: Map<Long, AccountEntity>,
  showMembers: Boolean,
  onOpenItem: (ItemKey) -> Unit,
  onMove: (List<String>, String) -> Unit,
  onAccept: (Map<String, String>) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var query by rememberSaveable(detail.category) { mutableStateOf("") }
  var sort by rememberSaveable { mutableStateOf(CategorySort.SPEND) }
  var selected by rememberSaveable(detail.category) { mutableStateOf(listOf<String>()) }
  var expanded by rememberSaveable(detail.category) { mutableStateOf(listOf<String>()) }
  var moving by rememberSaveable { mutableStateOf(false) }
  val shown = remember(detail, sort, query) { detail.items.sortedAndSearched(sort, query) }
  // Moved items leave the category, and their selection with them.
  val byKey = remember(detail) { detail.items.associateBy { it.rowKey() } }
  val chosen = selected.filter { it in byKey }
  Column(modifier.fillMaxWidth()) {
    if (chosen.isNotEmpty()) {
      SelectionBar(chosen.size, onMove = { moving = true }, onClear = { selected = emptyList() })
    }
    LazyColumn(
      Modifier.weight(1f, fill = false).fillMaxWidth(),
      contentPadding = PaddingValues(start = Spacing.xl, end = Spacing.xl, bottom = Spacing.xl),
      verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
      item(key = "title") { CategoryHeader(detail) }
      val suggested = detail.items.filter { it.suggestion != null }
      if (suggested.isNotEmpty()) {
        item(key = "review") { ReviewBar(suggested.size) { onAccept(suggested.associate { it.itemNumber to it.suggestion!! }) } }
      }
      item(key = "search") {
        OutlinedTextField(
          value = query,
          onValueChange = { query = it },
          label = { Text(stringResource(R.string.categories_search)) },
          leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
      }
      item(key = "sort") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
          CategorySort.entries.forEach { s ->
            FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(sortLabel(s)) })
          }
        }
      }
      if (shown.isEmpty()) {
        item(key = "none") {
          Text(stringResource(R.string.categories_no_match), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
      }
      items(shown, key = { it.rowKey() }) { item ->
        val k = item.rowKey()
        val selecting = chosen.isNotEmpty()
        val toggle = { selected = if (k in chosen) chosen - k else chosen + k }
        CategoryItemRow(
          item = item,
          review = detail.category == REVIEW_QUEUE,
          selecting = selecting,
          isSelected = k in chosen,
          isExpanded = k in expanded,
          accountsById = accountsById,
          showMembers = showMembers,
          onClick = { if (selecting) toggle() else onOpenItem(item.key) },
          // Only item numbers can carry a category choice.
          onLongClick = if (item.itemNumber.isNotBlank()) toggle else null,
          onToggleExpand = { expanded = if (k in expanded) expanded - k else expanded + k },
          onAcceptSuggestion = { s -> onAccept(mapOf(item.itemNumber to s)) },
        )
      }
    }
  }
  if (moving) {
    MoveCategoryDialog(
      count = chosen.size,
      current = detail.category,
      onDismiss = { moving = false },
      onPick = { category ->
        onMove(chosen.mapNotNull { byKey[it]?.itemNumber }, category)
        selected = emptyList()
        moving = false
      },
    )
  }
}

@Composable
private fun sortLabel(sort: CategorySort): String =
  stringResource(
    when (sort) {
      CategorySort.RECENT -> R.string.categories_sort_recent
      CategorySort.SPEND -> R.string.categories_sort_spend
      CategorySort.OFTEN -> R.string.categories_sort_often
    },
  )

@Composable
private fun CategoryHeader(detail: CategoryDetail) {
  Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
    val title = if (detail.category == REVIEW_QUEUE) stringResource(R.string.categories_review_title) else detail.category
    Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
    Text(Money.format(detail.cents), style = MaterialTheme.typography.headlineSmall.merge(MoneyTextStyle))
    Text(
      stringResource(
        R.string.categories_caption,
        pluralStringResource(R.plurals.insights_units, detail.qty, detail.qty),
        pluralStringResource(R.plurals.categories_products, detail.items.size, detail.items.size),
      ),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

/** Review Other: how many items have a suggestion, and Accept all. */
@Composable
private fun ReviewBar(
  count: Int,
  onAcceptAll: () -> Unit,
) {
  FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(
      pluralStringResource(R.plurals.categories_review, count, count),
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.align(Alignment.CenterVertically),
    )
    FilledTonalButton(onClick = onAcceptAll) { Text(stringResource(R.string.categories_accept_all)) }
  }
}

@Composable
private fun SelectionBar(
  count: Int,
  onMove: () -> Unit,
  onClear: () -> Unit,
) {
  Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
    IconButton(onClick = onClear) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.categories_clear_selection)) }
    Text(pluralStringResource(R.plurals.categories_selected, count, count), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
    TextButton(onClick = onMove) { Text(stringResource(R.string.categories_move)) }
  }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryItemRow(
  item: CategoryItem,
  review: Boolean,
  selecting: Boolean,
  isSelected: Boolean,
  isExpanded: Boolean,
  accountsById: Map<Long, AccountEntity>,
  showMembers: Boolean,
  onClick: () -> Unit,
  onLongClick: (() -> Unit)?,
  onToggleExpand: () -> Unit,
  onAcceptSuggestion: (String) -> Unit = {},
) {
  Column(Modifier.fillMaxWidth()) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Row(
        Modifier
          .weight(1f)
          .clip(MaterialTheme.shapes.small)
          .combinedClickable(onLongClickLabel = stringResource(R.string.categories_select), onLongClick = onLongClick, onClick = onClick)
          .semantics(mergeDescendants = true) { if (selecting) selected = isSelected }
          .heightIn(min = 48.dp)
          .padding(vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (selecting) {
          Checkbox(checked = isSelected, onCheckedChange = null)
          Spacer(Modifier.width(Spacing.sm))
        }
        Column(Modifier.weight(1f)) {
          Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
          ReceiptText(item.name, item.description)
          ShortOriginLine(item.origin, item.category.takeIf { review })
          Text(
            stringResource(
              R.string.categories_item_line,
              pluralStringResource(R.plurals.insights_units, item.qty, item.qty),
              pluralStringResource(R.plurals.savings_trips, item.trips, item.trips),
              item.last.compact(),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Spacer(Modifier.width(Spacing.sm))
        Text(Money.format(item.cents), style = MaterialTheme.typography.bodyLarge.merge(MoneyTextStyle))
      }
      IconButton(onClick = onToggleExpand) {
        Icon(
          if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
          contentDescription = stringResource(if (isExpanded) R.string.categories_hide_purchases else R.string.categories_show_purchases),
        )
      }
    }
    item.suggestion?.let { s ->
      AssistChip(
        onClick = { onAcceptSuggestion(s) },
        label = { Text(stringResource(if (s == item.category) R.string.categories_keep else R.string.categories_suggestion, s)) },
        leadingIcon = { Icon(Icons.Outlined.Check, contentDescription = null) },
        modifier = Modifier.heightIn(min = 48.dp),
      )
    }
    AnimatedVisibility(isExpanded) {
      Column(Modifier.padding(start = Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        item.purchases.forEach { p -> PurchaseRow(p, if (showMembers) accountsById[p.accountId] else null) }
      }
    }
  }
}

/** Pick the category the selected items move to. */
@Composable
internal fun MoveCategoryDialog(
  count: Int,
  current: String,
  onDismiss: () -> Unit,
  onPick: (String) -> Unit,
) {
  var chosen by rememberSaveable { mutableStateOf("") }
  val options = Categories.ALL.filter { it != current }
  val windowHeight = LocalWindowInfo.current.containerSize.height
  val maxHeight = with(LocalDensity.current) { (windowHeight * 0.45f).toDp() }.coerceAtLeast(160.dp)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.categories_move_title)) },
    text = {
      Column {
        Text(pluralStringResource(R.plurals.categories_selected, count, count), style = MaterialTheme.typography.bodyMedium)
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
      }
    },
    confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { onPick(chosen) }) { Text(stringResource(R.string.categories_move_confirm)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
  )
}
