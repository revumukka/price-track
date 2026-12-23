package com.revanthmukka.pricetrack.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ImageSearch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.ui.theme.Spacing

/** Full coupon text (as read by OCR) plus a link to the original scan. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CouponSheet(
  title: String,
  details: String,
  ocrText: String,
  sourceUrl: String,
  onOpenUrl: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val state = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
    Column(
      Modifier
        .widthIn(max = Spacing.contentMaxWidth)
        .fillMaxWidth()
        .padding(horizontal = Spacing.xl)
        .padding(bottom = Spacing.xl)
        .navigationBarsPadding()
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
      Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
      Text(details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
      if (ocrText.isNotBlank()) {
        Text(stringResource(R.string.coupon_text_label), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = Spacing.sm))
        SelectionContainer { Text(ocrText, style = MaterialTheme.typography.bodyMedium) }
        Text(
          stringResource(R.string.coupon_text_help),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      if (sourceUrl.isNotBlank()) {
        Spacer(Modifier.size(Spacing.xs))
        FilledTonalButton(onClick = { onOpenUrl(sourceUrl) }) {
          Icon(Icons.Outlined.ImageSearch, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(Spacing.xs))
          Text(stringResource(R.string.action_open_scan))
        }
      }
    }
  }
}
