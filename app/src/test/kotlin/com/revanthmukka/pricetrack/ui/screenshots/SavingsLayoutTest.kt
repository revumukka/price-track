package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.domain.savings.ClaimRecord
import com.revanthmukka.pricetrack.domain.savings.SavingsStats
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.AppNavigationShell
import com.revanthmukka.pricetrack.ui.TopLevel
import com.revanthmukka.pricetrack.ui.savings.SavingsContent
import com.revanthmukka.pricetrack.ui.savings.SavingsUiState
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/** 2.4.0 Savings screen at Fold cover, pop-up, inner screen and 200% font sizes (all numbers are fake). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class SavingsLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)
  private val me = AccountEntity(1, "Me", 0, MembershipRole.PRIMARY, 0, createdAt = Instant.EPOCH)
  private val partner = AccountEntity(2, "Partner", 1, MembershipRole.HOUSEHOLD, 1, createdAt = Instant.EPOCH)

  private fun claim(
    cents: Long,
    date: LocalDate,
    name: String,
    store: String = StoreIds.COSTCO,
    account: Long = 1,
    warehouse: String = "1001",
  ) = ClaimRecord(cents, date, store, account, warehouse, name)

  private val claims =
    listOf(
      claim(4000, LocalDate.of(2026, 11, 28), "SAMPLE TV 55 IN"),
      claim(1500, LocalDate.of(2026, 11, 28), "TEST PAPER TOWELS 12 PK"),
      claim(800, LocalDate.of(2026, 9, 3), "DEMO COFFEE BEANS 2 LB", account = 2),
      claim(2500, LocalDate.of(2026, 6, 14), "EXAMPLE EARBUDS", store = StoreIds.BEST_BUY, warehouse = ""),
      claim(600, LocalDate.of(2026, 2, 9), "PLACEHOLDER BLENDER", store = StoreIds.TARGET, account = 2, warehouse = ""),
      claim(1200, LocalDate.of(2025, 12, 30), "MOCK STAND MIXER"),
    )

  private val state = SavingsUiState(SavingsStats.of(claims, today), listOf(me, partner))

  @Composable
  private fun Content(s: SavingsUiState = state) {
    PriceTrackTheme(darkTheme = false) {
      Surface(Modifier.fillMaxSize()) { SavingsContent(s, Modifier.fillMaxSize()) }
    }
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun fold_cover_screen_stacks_totals_chart_and_breakdowns() {
    compose.setContent { Content() }
    compose.onNodeWithText("Recovered, all time").assertIsDisplayed()
    compose.onNodeWithContentDescription("$106.00").assertIsDisplayed()
    compose.onNodeWithText("This year").assertIsDisplayed()
    compose.onNodeWithText("Value per trip").assertIsDisplayed()
    // 5 trips: Nov 28 at 1001 (2 claims), Sep 3, Jun 14 online, Feb 9 online, Dec 30 last year.
    compose.onNodeWithText("5 trips").assertIsDisplayed()
    compose.onNodeWithText("$21.20").assertIsDisplayed()
    val chart = compose.onNodeWithContentDescription("Best month November 2026, $55.00", substring = true).getUnclippedBoundsInRoot()
    val best = compose.onNodeWithText("Best claims").getUnclippedBoundsInRoot()
    assertTrue("best claims should sit below the chart on the cover screen", best.top > chart.bottom)
    compose.onRoot().captureRoboImage("../docs/screenshots/savings-compact.png")
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun chart_has_a_text_list_for_talkback() {
    compose.setContent { Content() }
    compose.onNodeWithContentDescription("Savings by month, last 12 months. Total $94.00.", substring = true).assertExists()
    compose.onNodeWithText("Show as list").performClick()
    compose.onNodeWithText("Hide list").assertExists()
    compose.onNodeWithText("November 2026").assertExists()
    compose.onNodeWithText("January 2026").assertExists()
    // 12 months only: last December is outside the chart.
    assertEquals(0, compose.onAllNodesWithText("December 2025").fetchSemanticsNodes().size)
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-xhdpi")
  fun small_popup_window_scrolls_to_every_section() {
    compose.setContent { Content() }
    compose.onNodeWithText("Recovered, all time").assertIsDisplayed()
    listOf("Last 12 months", "Best claims", "SAMPLE TV 55 IN", "By store", "Best Buy", "By member", "Partner").forEach {
      compose.onNodeWithText(it).performScrollTo().assertIsDisplayed()
    }
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun fold_inner_screen_uses_two_columns() {
    compose.setContent { Content() }
    val chart = compose.onNodeWithText("Last 12 months").getUnclippedBoundsInRoot()
    val best = compose.onNodeWithText("Best claims").getUnclippedBoundsInRoot()
    assertTrue("best claims should be in the right column, was $best vs $chart", best.left > chart.right)
    assertTrue("columns should both start near the top", best.top < chart.top)
    compose.onRoot().captureRoboImage("../docs/screenshots/savings-expanded.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun forced_wide_desktop_size_caps_the_content_width() {
    compose.setContent {
      DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(1600.dp, 900.dp))) { Content() }
    }
    val root = compose.onRoot().getUnclippedBoundsInRoot()
    val totals = compose.onNodeWithText("Recovered, all time").getUnclippedBoundsInRoot()
    val best = compose.onNodeWithText("Best claims").getUnclippedBoundsInRoot()
    // Capped at 1080 dp of 1600: about 19% margin each side instead of 2.5%.
    assertTrue("content should be centered, not hugging the left edge: $totals in $root", totals.left > (root.right - root.left) * 0.12f)
    assertTrue(best.left > totals.right)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun font_scale_200_percent_wraps_instead_of_clipping() {
    compose.setContent {
      DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(2f)) { Content() }
    }
    val root = compose.onRoot().getUnclippedBoundsInRoot()
    listOf("Recovered, all time", "Value per trip", "5 trips", "Last 12 months", "Best claims", "By member").forEach {
      val node = compose.onNodeWithText(it).performScrollTo()
      node.assertIsDisplayed()
      val bounds = node.getUnclippedBoundsInRoot()
      assertTrue("$it runs off the right edge: $bounds", bounds.right <= root.right)
    }
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/savings-font200.png")
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun nothing_claimed_shows_the_empty_state() {
    compose.setContent { Content(SavingsUiState(SavingsStats.of(emptyList(), today), listOf(me))) }
    compose.onNodeWithText("No savings yet").assertIsDisplayed()
    assertEquals(0, compose.onAllNodesWithText("Best claims").fetchSemanticsNodes().size)
  }

  @Composable
  private fun Shell() {
    PriceTrackTheme(darkTheme = false) {
      AppNavigationShell(selected = null, showNavigation = true, onSelect = {}, savingsSelected = true, onSelectSavings = {}) {
        SavingsContent(state, Modifier.fillMaxSize())
      }
    }
  }

  @Test
  @Config(qualifiers = "w700dp-h841dp-xhdpi")
  fun rail_lists_savings_as_a_destination_on_medium_windows() {
    compose.setContent { Shell() }
    val label = compose.onAllNodesWithText("Savings")[0].getUnclippedBoundsInRoot()
    assertTrue("Savings should be in the rail, was $label", label.left < 120.dp)
    compose.onAllNodesWithText("History")[0].assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun cover_screen_bottom_bar_keeps_five_tabs() {
    compose.setContent { Shell() }
    compose.onAllNodesWithText("History")[0].assertIsDisplayed()
    assertEquals(0, compose.onAllNodesWithText("Savings").fetchSemanticsNodes().size)
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-xhdpi")
  fun shell_on_tiny_popup_hides_the_savings_tab() {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        AppNavigationShell(selected = TopLevel.HISTORY, showNavigation = true, onSelect = {}, onSelectSavings = {}) {}
      }
    }
    assertEquals(0, compose.onAllNodesWithText("Savings").fetchSemanticsNodes().size)
  }
}
