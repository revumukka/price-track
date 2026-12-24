package com.revanthmukka.pricetrack.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.revanthmukka.pricetrack.R

/**
 * Swipe down to refresh, the Material 3 way: the standard indicator, a haptic tick when the pull
 * starts a refresh, a "Refresh" accessibility action for TalkBack and switch users, and "Refreshing"
 * read out while it runs. Pulls while [refreshing] are ignored by the caller's state machine; the
 * toolbar refresh button stays for keyboard and mouse users.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefreshableBox(
  refreshing: Boolean,
  onRefresh: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val haptics = LocalHapticFeedback.current
  val label = stringResource(R.string.action_refresh)
  val busy = stringResource(R.string.refreshing)
  PullToRefreshBox(
    isRefreshing = refreshing,
    onRefresh = {
      if (!refreshing) {
        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        onRefresh()
      }
    },
    state = rememberPullToRefreshState(),
    modifier =
      modifier
        .testTag(TEST_TAG)
        .semantics {
          customActions =
            listOf(
              CustomAccessibilityAction(label) {
                if (!refreshing) onRefresh()
                true
              },
            )
          if (refreshing) stateDescription = busy
        },
    content = content,
  )
}

const val REFRESH_TEST_TAG = "refreshable"
private const val TEST_TAG = REFRESH_TEST_TAG

/**
 * Fills the screen and scrolls, so a pull on an empty or loading state still reaches the
 * [RefreshableBox] around it. [content] is centered in the visible height.
 */
@Composable
fun PullableFill(
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  BoxWithConstraints(modifier.fillMaxSize()) {
    val height = maxHeight
    Box(
      Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .heightIn(min = height),
      contentAlignment = Alignment.Center,
      content = content,
    )
  }
}
