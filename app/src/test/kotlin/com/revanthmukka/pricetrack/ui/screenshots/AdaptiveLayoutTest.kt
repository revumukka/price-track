package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.ui.AppNavigationShell
import com.revanthmukka.pricetrack.ui.TopLevel
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentGrid
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsBody
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsUiState
import com.revanthmukka.pricetrack.ui.onboarding.OnboardingScreen
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Adaptive layout checks at compact (Fold cover / split screen), tiny (pop-up view), medium and
 * expanded (Fold inner screen) and large (desktop window) sizes, plus state restoration.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class AdaptiveLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)

  private fun row(
    id: Long,
    desc: String,
    off: Long,
  ) = AdjustmentRow(
    id = id,
    receiptItemId = id,
    dealId = id,
    savingsPerUnitCents = off,
    totalSavingsCents = off,
    estimatedSaleCents = 2000 - off,
    status = AdjustmentStatus.ELIGIBLE,
    matchType = MatchType.EXACT,
    supersededById = null,
    actualRefundCents = null,
    resolvedAt = null,
    itemNumber = "16482$id",
    description = desc,
    qty = 1,
    unitPriceCents = 2000,
    instantSavingsCents = 0,
    netUnitCents = 2000,
    expiresOn = today.plusDays(id * 4),
    receiptId = 1,
    purchaseDate = today.minusDays(10),
    warehouseName = "MAIN STREET",
    warehouseNumber = "1001",
    dealTitle = desc,
    dealSource = DealSources.COUPON_BOOK,
    sourceUrl = "",
    quantityLimit = null,
    promoStart = today.minusDays(3),
    promoEnd = today.plusDays(20),
    promoType = PromoType.AMOUNT_OFF,
    discountCents = off,
    promoPriceCents = null,
  )

  private val rows = listOf(row(1, "HUGGIES PLUS SZ4", 1000), row(2, "KS MAPLE SYRUP", 300), row(3, "TIDE PODS", 600))
  private val state =
    AdjustmentsUiState(
      loading = false,
      rows = rows,
      summary = AdjustmentRepository.summarize(rows, today, 5),
      today = today,
      receiptCount = 3,
    )

  @Composable
  private fun Shell() {
    PriceTrackTheme(darkTheme = false) {
      AppNavigationShell(selected = TopLevel.ADJUSTMENTS, showNavigation = true, onSelect = {}) {
        AdjustmentGrid(state, Modifier.fillMaxSize(), true, {}, {}, {}, {}, {}, {})
      }
    }
  }

  private fun labelBounds() = compose.onAllNodesWithText("Deals").onFirst().getUnclippedBoundsInRoot()

  private fun rootBounds() = compose.onRoot().getUnclippedBoundsInRoot()

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun compact_window_uses_bottom_navigation_bar() {
    compose.setContent { Shell() }
    val label = labelBounds()
    assertTrue("nav label should sit at the bottom, was $label", label.top > rootBounds().bottom * 0.8f)
    compose.onRoot().captureRoboImage("../docs/screenshots/shell-compact.png")
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-mdpi")
  fun tiny_popup_window_stays_usable() {
    compose.setContent { Shell() }
    compose.onNodeWithText("Ready to claim").assertIsDisplayed()
    compose.onAllNodesWithText("Adjustments").onFirst().assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w700dp-h841dp-xhdpi")
  fun medium_window_uses_navigation_rail() {
    compose.setContent { Shell() }
    val label = labelBounds()
    assertTrue("rail label should be on the left edge, was $label", label.left < 120.dp && label.top < rootBounds().bottom * 0.8f)
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun expanded_fold_inner_screen_uses_rail_and_multi_column_grid() {
    compose.setContent { Shell() }
    val label = labelBounds()
    assertTrue(label.left < 120.dp)
    val first = compose.onNodeWithText("HUGGIES PLUS SZ4").getUnclippedBoundsInRoot()
    val second = compose.onNodeWithText("KS MAPLE SYRUP").getUnclippedBoundsInRoot()
    assertEquals("cards should share a row on the inner screen", first.top, second.top)
    compose.onRoot().captureRoboImage("../docs/screenshots/shell-expanded.png")
  }

  @Test
  @Config(qualifiers = "w1280dp-h800dp-mdpi")
  fun large_desktop_window_uses_permanent_drawer() {
    compose.setContent { Shell() }
    val label = labelBounds()
    // Drawer labels sit beside their icons, well inside a 360 dp sheet, starting near the top.
    assertTrue("drawer label expected near the top-left, was $label", label.left < 360.dp && label.top < 400.dp)
    compose.onRoot().captureRoboImage("../docs/screenshots/shell-large.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun forced_expanded_size_lays_cards_side_by_side() {
    compose.setContent {
      DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(900.dp, 700.dp))) {
        PriceTrackTheme(darkTheme = false) {
          AdjustmentGrid(state, Modifier.fillMaxSize(), true, {}, {}, {}, {}, {}, {})
        }
      }
    }
    val first = compose.onNodeWithText("HUGGIES PLUS SZ4").getUnclippedBoundsInRoot()
    val second = compose.onNodeWithText("KS MAPLE SYRUP").getUnclippedBoundsInRoot()
    assertEquals(first.top, second.top)
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun forced_compact_size_stacks_cards() {
    compose.setContent {
      DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(360.dp, 2000.dp))) {
        PriceTrackTheme(darkTheme = false) {
          AdjustmentGrid(state, Modifier.fillMaxSize(), true, {}, {}, {}, {}, {}, {})
        }
      }
    }
    val first = compose.onNodeWithText("HUGGIES PLUS SZ4").getUnclippedBoundsInRoot()
    val second = compose.onNodeWithText("KS MAPLE SYRUP").getUnclippedBoundsInRoot()
    assertTrue(second.top > first.bottom)
  }

  @Test
  @Config(qualifiers = "w884dp-h673dp-xhdpi")
  fun tabletop_posture_puts_total_above_the_hinge_and_list_below() {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        AdjustmentsBody(state, tabletop = true, {}, {}, {}, {}, {}, {})
      }
    }
    val root = rootBounds()
    val total = compose.onNodeWithText("Ready to claim").getUnclippedBoundsInRoot()
    val firstCard = compose.onNodeWithText("HUGGIES PLUS SZ4").getUnclippedBoundsInRoot()
    assertTrue("total should be in the top half", total.bottom < root.bottom / 2)
    assertTrue("cards should start in the bottom half", firstCard.top > root.bottom / 2)
    compose.onRoot().captureRoboImage("../docs/screenshots/tabletop.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun onboarding_progress_survives_activity_recreation() {
    val restoration = StateRestorationTester(compose)
    restoration.setContent { PriceTrackTheme { OnboardingScreen(onFinish = {}, onNotificationsChoice = {}) } }
    compose.onNodeWithText("Next").performClick()
    compose.waitForIdle()
    compose.onNodeWithText("Connect your Costco receipts").assertIsDisplayed()
    restoration.emulateSavedInstanceStateRestore()
    compose.onNodeWithText("Connect your Costco receipts").assertIsDisplayed()
  }
}
