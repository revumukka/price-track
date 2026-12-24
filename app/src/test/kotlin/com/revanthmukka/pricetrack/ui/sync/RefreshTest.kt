package com.revanthmukka.pricetrack.ui.sync

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.domain.refresh.MemberOutcome
import com.revanthmukka.pricetrack.domain.refresh.RefreshSummary
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsBody
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsUiState
import com.revanthmukka.pricetrack.ui.common.REFRESH_TEST_TAG
import com.revanthmukka.pricetrack.ui.common.RefreshableBox
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pull to refresh: what the user is told afterwards, expired sessions, and the indicator at several sizes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class RefreshTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun `an expired session asks that member to sign in and the rest is still summed up`() {
    val events =
      refreshEvents(
        listOf(
          MemberOutcome.Synced(1, imported = 1, updated = 2, claimed = 1),
          MemberOutcome.SignInNeeded(2),
          MemberOutcome.Challenge(3),
          MemberOutcome.Challenge(4),
        ),
        mapOf(1L to "Me", 2L to "Sam"),
      )
    assertEquals(
      listOf(
        RefreshEvent.Summary(RefreshSummary(receipts = 3, movedToHistory = 1)),
        RefreshEvent.SignInNeeded(2, "Sam"),
        RefreshEvent.Challenge(3),
      ),
      events,
    )
    assertEquals(listOf(RefreshEvent.SignInNeeded(2, "Sam")), refreshEvents(listOf(MemberOutcome.SignInNeeded(2)), mapOf(2L to "Sam")))
  }

  @Test
  fun `the hidden page knows a sign-in page from Orders and Purchases`() {
    assertEquals("signin", hiddenPageKind("https://signin.costco.com/tenant/oauth2/v2.0/authorize?x=1"))
    assertEquals("signin", hiddenPageKind("https://www.costco.com/LogonForm"))
    assertEquals("costco", hiddenPageKind(BridgeProtocol.ORDERS_URL))
    assertEquals("other", hiddenPageKind("https://example.com/"))
    assertEquals("other", hiddenPageKind(null))
  }

  private var pulls = 0

  private fun setList(refreshing: Boolean) {
    var busy by mutableStateOf(refreshing)
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        RefreshableBox(refreshing = busy, onRefresh = {
          pulls++
          busy = true
        }, modifier = Modifier.fillMaxSize()) {
          LazyColumn(Modifier.fillMaxSize()) { items(30) { Text("Sample row $it") } }
        }
      }
    }
  }

  private fun refreshAction() = compose.onNodeWithTag(REFRESH_TEST_TAG).fetchSemanticsNode().config[SemanticsActions.CustomActions].single()

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun compact_cover_screen_pull_refreshes_once() {
    setList(refreshing = false)
    compose.onNodeWithTag(REFRESH_TEST_TAG).performTouchInput { swipeDown() }
    compose.waitForIdle()
    assertEquals(1, pulls)
    // While it runs, TalkBack hears "Refreshing" and another pull or action does nothing.
    compose.onNodeWithTag(REFRESH_TEST_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Refreshing"))
    compose.onNodeWithTag(REFRESH_TEST_TAG).performTouchInput { swipeDown() }
    compose.runOnIdle { refreshAction().action() }
    assertEquals(1, pulls)
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/refresh-compact.png")
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-mdpi")
  fun pop_up_window_offers_the_refresh_action() {
    setList(refreshing = false)
    assertEquals("Refresh", refreshAction().label)
    compose.runOnIdle { refreshAction().action() }
    assertEquals(1, pulls)
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun expanded_inner_screen_shows_the_indicator_while_refreshing() {
    setList(refreshing = true)
    compose.onNodeWithTag(REFRESH_TEST_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Refreshing"))
    compose.onRoot().captureRoboImage("../docs/screenshots/refresh-expanded.png")
  }

  private fun setHome(state: AdjustmentsUiState) {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        RefreshableBox(refreshing = false, onRefresh = { pulls++ }, modifier = Modifier.fillMaxSize()) {
          AdjustmentsBody(state, tabletop = false, onCopy = {}, onAdjust = {}, onDismiss = {}, onOpenUrl = {}, onOpenSync = {}, onOpenDeals = {})
        }
      }
    }
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun pulling_on_the_home_empty_state_refreshes() {
    setHome(AdjustmentsUiState(loading = false, receiptCount = 3))
    compose.onNodeWithText("No price drops yet", substring = true).assertExists()
    compose.onNodeWithTag(REFRESH_TEST_TAG).performTouchInput { swipeDown() }
    compose.waitForIdle()
    assertEquals(1, pulls)
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-mdpi")
  fun pulling_while_home_is_loading_refreshes() {
    setHome(AdjustmentsUiState(loading = true))
    compose.onNodeWithTag(REFRESH_TEST_TAG).performTouchInput { swipeDown() }
    compose.waitForIdle()
    assertEquals(1, pulls)
  }
}
