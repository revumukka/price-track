package com.revanthmukka.pricetrack.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.ui.theme.Spacing
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/** Hardware-keyboard shortcuts, dispatched from the activity to whichever screen is showing. */
enum class Shortcut { REFRESH, SEARCH, NEW, IMPORT, TAB_1, TAB_2, TAB_3, TAB_4, TAB_5 }

class KeyboardShortcuts {
  private val flow = MutableSharedFlow<Shortcut>(extraBufferCapacity = 8)
  val events: SharedFlow<Shortcut> = flow

  /** Returns true when some screen is listening, so the key event counts as handled. */
  fun dispatch(shortcut: Shortcut): Boolean = flow.subscriptionCount.value > 0 && flow.tryEmit(shortcut)
}

val LocalShortcuts = compositionLocalOf { KeyboardShortcuts() }

/** Layout for card grids that keeps cards off a separating vertical hinge (Fold in book posture). */
data class HingeAwareGrid(
  val cells: GridCells,
  val horizontalArrangement: Arrangement.Horizontal,
  val contentPadding: PaddingValues,
  val modifier: Modifier,
)

@Composable
fun rememberHingeAwareGrid(
  minCellWidth: Dp = Spacing.cardMinWidth,
  padding: Dp = Spacing.lg,
  bottomPadding: Dp = padding,
): HingeAwareGrid {
  val hinge =
    currentWindowAdaptiveInfoV2()
      .windowPosture.hingeList
      .firstOrNull { it.isVertical && (it.isSeparating || it.isOccluding) }
  var bounds by remember { mutableStateOf<Rect?>(null) }
  val density = LocalDensity.current
  val track = Modifier.onGloballyPositioned { bounds = it.boundsInWindow() }
  val default =
    HingeAwareGrid(
      GridCells.Adaptive(minCellWidth),
      Arrangement.spacedBy(Spacing.md),
      PaddingValues(start = padding, end = padding, top = padding, bottom = bottomPadding),
      track,
    )
  val area = bounds ?: return default
  if (hinge == null) return default
  val h = hinge.bounds
  if (h.right <= area.left || h.left >= area.right) return default
  with(density) {
    val gap = (h.width.toDp() + padding * 2)
    val hingeCenter = (h.center.x - area.left).toDp()
    val width = area.width.toDp()
    val column = minOf(hingeCenter - gap / 2 - padding, width - hingeCenter - gap / 2 - padding)
    if (column < 160.dp) return default
    val start = hingeCenter - gap / 2 - column
    val end = width - hingeCenter - gap / 2 - column
    return HingeAwareGrid(
      GridCells.Fixed(2),
      Arrangement.spacedBy(gap),
      PaddingValues(start = start, end = end, top = padding, bottom = bottomPadding),
      track,
    )
  }
}
