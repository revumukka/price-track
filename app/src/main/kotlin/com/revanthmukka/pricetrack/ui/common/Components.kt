package com.revanthmukka.pricetrack.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val shortDate = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)
private val compactDate = DateTimeFormatter.ofPattern("MMM d", Locale.US)

fun LocalDate.pretty(): String = format(shortDate)

fun LocalDate.compact(): String = format(compactDate)

/** Money that counts up/down smoothly when the value changes. */
@Composable
fun AnimatedMoney(
  cents: Long,
  style: TextStyle,
  modifier: Modifier = Modifier,
  color: Color = Color.Unspecified,
) {
  val animated by animateIntAsState(
    targetValue = cents.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
    animationSpec = tween(durationMillis = 900),
    label = "money",
  )
  val finalText = Money.format(cents)
  Text(
    text = Money.format(animated.toLong()),
    style = style.merge(MoneyTextStyle),
    color = color,
    modifier = modifier.clearAndSetSemantics { contentDescription = finalText },
  )
}

@Composable
fun EmptyState(
  @DrawableRes illustration: Int,
  title: String,
  body: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
) {
  Column(
    modifier = modifier.fillMaxWidth().padding(Spacing.xl),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Image(
      painter = painterResource(illustration),
      contentDescription = null,
      modifier = Modifier.size(160.dp),
    )
    Spacer(Modifier.height(Spacing.lg))
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Spacer(Modifier.height(Spacing.sm))
    Text(
      body,
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
      modifier = Modifier.widthIn(max = 420.dp),
    )
    if (actionLabel != null && onAction != null) {
      Spacer(Modifier.height(Spacing.lg))
      Button(onClick = onAction) { Text(actionLabel) }
    }
  }
}

/** Small rounded label, e.g. "Limit 2" or "Auto-matched by name, verify". */
@Composable
fun Pill(
  text: String,
  container: Color,
  content: Color,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
) {
  Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.small, modifier = modifier) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.padding(horizontal = Spacing.sm, vertical = Spacing.xs),
    ) {
      if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.size(Spacing.xs))
      }
      Text(text, style = MaterialTheme.typography.labelMedium)
    }
  }
}

@Composable
fun LabeledValue(
  label: String,
  value: String,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyMedium.merge(MoneyTextStyle))
  }
}

/**
 * A short, readable sync summary with the technical details (URLs, HTTP codes) folded behind a
 * Details toggle instead of a raw paragraph.
 */
@Composable
fun SyncStatusText(
  summary: String,
  details: String,
  modifier: Modifier = Modifier,
) {
  var open by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
  Column(modifier) {
    Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (details.isNotBlank()) {
      TextButton(
        onClick = { open = !open },
        contentPadding = PaddingValues(horizontal = 0.dp, vertical = Spacing.xs),
      ) {
        Text(stringResource(if (open) R.string.action_hide_details else R.string.action_details))
      }
      AnimatedVisibility(open) {
        Text(
          details,
          style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}
