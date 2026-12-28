package com.revanthmukka.pricetrack.ui.insights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.CategorizationReport
import com.revanthmukka.pricetrack.ui.theme.Spacing
import java.util.Locale

@Composable
fun originLabel(kind: CategoryOriginKind): String =
  stringResource(
    when (kind) {
      CategoryOriginKind.COSTCO -> R.string.categories_from_costco
      CategoryOriginKind.AI -> R.string.categories_from_ai
      CategoryOriginKind.YOU -> R.string.categories_from_you
      CategoryOriginKind.LEARNED -> R.string.categories_from_learned
      CategoryOriginKind.RULES -> R.string.categories_from_rules
    },
  )

@Composable
fun confidenceLabel(level: ConfidenceLevel): String =
  stringResource(
    when (level) {
      ConfidenceLevel.LOW -> R.string.categories_confidence_low
      ConfidenceLevel.MEDIUM -> R.string.categories_confidence_medium
      ConfidenceLevel.HIGH -> R.string.categories_confidence_high
    },
  )

/** "Category from: Costco.com · Confidence: High" (item detail). */
@Composable
fun OriginLine(
  origin: CategoryOrigin?,
  modifier: Modifier = Modifier,
) {
  if (origin == null) return
  Text(
    stringResource(R.string.categories_origin, originLabel(origin.kind), confidenceLabel(origin.level)),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = modifier,
  )
}

/** "Costco.com · High confidence" (drill-down rows), led by the category in Review. */
@Composable
fun ShortOriginLine(
  origin: CategoryOrigin?,
  category: String? = null,
) {
  val parts =
    listOfNotNull(
      category,
      origin?.let { stringResource(R.string.categories_origin_short, originLabel(it.kind), confidenceLabel(it.level)) },
    )
  if (parts.isEmpty()) return
  Text(
    parts.joinToString(" · "),
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 2,
    overflow = TextOverflow.Ellipsis,
  )
}

/** Stateless consent card; [downloading] 0..1 replaces the buttons with progress. */
@Composable
fun AiConsentCard(
  visible: Boolean,
  downloading: Float?,
  onEnable: () -> Unit,
  onDismiss: () -> Unit,
  modifier: Modifier = Modifier,
) {
  if (!visible) return
  OutlinedCard(modifier.fillMaxWidth()) {
    Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
      Text(stringResource(R.string.categories_ai_prompt), style = MaterialTheme.typography.bodyMedium)
      if (downloading != null) {
        val pct = (downloading.coerceIn(0f, 1f) * 100).toInt()
        Text(stringResource(R.string.categories_ai_downloading, pct), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LinearProgressIndicator(progress = { downloading.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
      } else {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm, androidx.compose.ui.Alignment.End)) {
          TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.categories_ai_not_now)) }
          FilledTonalButton(onClick = onEnable, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.categories_ai_turn_on)) }
        }
      }
    }
  }
}

/** Source mix with display labels: legacy AI and Nano read as On-device AI, the decoders as Rules. */
@Composable
private fun sourceRows(mix: Map<String, Int>): List<Pair<String, Int>> {
  val labels = CategoryOriginKind.entries.associateWith { originLabel(it) }
  return mix.entries
    .groupBy { (k, _) -> originKind(k)?.let { labels.getValue(it) } ?: Categories.NEEDS_REVIEW }
    .map { (label, list) -> label to list.sumOf { it.value } }
    .sortedByDescending { it.second }
}

/** Renders a [CategorizationReport]; Copy hands its plain text to [onCopy]. */
@Composable
fun CategorizationReportDialog(
  report: CategorizationReport,
  onCopy: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  val rows = sourceRows(report.sourceMix)
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.categories_report)) },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(stringResource(R.string.categories_report_sources), style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
        rows.forEach { (label, n) ->
          Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(n.toString(), style = MaterialTheme.typography.bodyMedium)
          }
        }
        Text(
          stringResource(R.string.categories_report_unknown, String.format(Locale.US, "%.1f%%", report.unknownPct)),
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.padding(top = Spacing.sm),
        )
        Text(
          stringResource(R.string.categories_report_confidence, confidenceLabel(ConfidenceLevel.of(report.avgConfidence)), String.format(Locale.US, "%.2f", report.avgConfidence)),
          style = MaterialTheme.typography.bodyMedium,
        )
        if (report.lowest.isNotEmpty()) {
          Text(stringResource(R.string.categories_report_lowest), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Spacing.sm).semantics { heading() })
          report.lowest.forEach { (name, c) ->
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
              Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
              Text(String.format(Locale.US, "%.2f", c), style = MaterialTheme.typography.bodyMedium)
            }
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = { onCopy(report.toText()) }) { Text(stringResource(R.string.categories_report_copy)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
  )
}
