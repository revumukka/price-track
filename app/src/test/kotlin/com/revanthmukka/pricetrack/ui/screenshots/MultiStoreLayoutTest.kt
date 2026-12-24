package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.store.PolicyTable
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.AppNavigationShell
import com.revanthmukka.pricetrack.ui.TopLevel
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentGrid
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsUiState
import com.revanthmukka.pricetrack.ui.adjustments.GridExtras
import com.revanthmukka.pricetrack.ui.adjustments.HowToClaimSheet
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

/** Several stores on the home screen at compact (cover), medium and expanded (inner screen) sizes. Synthetic data. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class MultiStoreLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)
  private val policies = PolicyTable.builtIn().all().associateBy { it.storeId }

  private fun row(
    id: Long,
    store: String,
    desc: String,
    paid: Long,
    now: Long,
    expiresInDays: Long,
  ) = AdjustmentRow(
    id = id,
    receiptItemId = id,
    dealId = id,
    savingsPerUnitCents = paid - now,
    totalSavingsCents = paid - now,
    estimatedSaleCents = now,
    status = AdjustmentStatus.ELIGIBLE,
    matchType = MatchType.EXACT,
    supersededById = null,
    actualRefundCents = null,
    resolvedAt = null,
    itemNumber = "${5000000 + id}",
    description = desc,
    qty = 1,
    unitPriceCents = paid,
    instantSavingsCents = 0,
    netUnitCents = paid,
    expiresOn = today.plusDays(expiresInDays),
    receiptId = id,
    purchaseDate = today.minusDays(6),
    warehouseName = "",
    warehouseNumber = "",
    dealTitle = desc,
    dealSource = DealSources.PRICE_CHECK,
    sourceUrl = "https://example.com/p/$id",
    quantityLimit = null,
    promoStart = today.minusDays(1),
    promoEnd = null,
    promoType = PromoType.FIXED_PRICE,
    discountCents = null,
    promoPriceCents = now,
    store = store,
  )

  private val rows =
    listOf(
      row(1, StoreIds.BEST_BUY, "Wireless Noise Cancelling Earbuds", 19999, 14999, 9),
      // Same store as the earbuds: one group, so the two cards share a row on the inner screen.
      row(2, StoreIds.BEST_BUY, "Stand Mixer 5 Qt", 29999, 24999, 2),
      row(3, StoreIds.WALMART, "Air Fryer 6 Qt", 8999, 6999, 70),
    )

  private fun state() =
    AdjustmentsUiState(
      loading = false,
      rows = rows,
      summary = AdjustmentRepository.summarize(rows, today, 5),
      today = today,
      receiptCount = 3,
      stores = policies,
      storesPresent = listOf(StoreIds.BEST_BUY, StoreIds.TARGET, StoreIds.WALMART),
      needsCheck = 2,
    )

  private var opened = false

  private fun setContent() {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        AppNavigationShell(selected = TopLevel.ADJUSTMENTS, showNavigation = true, onSelect = {}) {
          AdjustmentGrid(state(), Modifier.fillMaxSize(), true, {}, {}, {}, {}, {}, {}, extra = GridExtras(onOpenCheckQueue = { opened = true }))
        }
      }
    }
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun compact_cover_screen_shows_store_chips_check_queue_and_rebuy_wording() {
    setContent()
    compose.onNodeWithText("All stores").assertIsDisplayed()
    compose.onNodeWithText("2 prices to check").assertIsDisplayed().performClick()
    assertTrue(opened)
    compose.onAllNodesWithText("Best Buy").onFirst().assertIsDisplayed()
    compose.onAllNodesWithText("Save $50.00").onFirst().assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/multistore-compact.png")
  }

  @Test
  @Config(qualifiers = "w700dp-h841dp-xhdpi")
  fun medium_window_keeps_cards_readable() {
    setContent()
    compose.onNodeWithText("Stand Mixer 5 Qt").assertIsDisplayed()
    assertTrue(compose.onAllNodesWithText("How to claim").fetchSemanticsNodes().isNotEmpty())
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun expanded_inner_screen_lays_stores_side_by_side() {
    setContent()
    val first = compose.onNodeWithText("Wireless Noise Cancelling Earbuds").getUnclippedBoundsInRoot()
    val second = compose.onNodeWithText("Stand Mixer 5 Qt").getUnclippedBoundsInRoot()
    assertEquals("cards should share a row on the inner screen", first.top, second.top)
    // Walmart never adjusts prices: the card offers return and rebuy instead.
    compose.onNodeWithText("Rebuy saves $20.00").assertExists()
    compose.onRoot().captureRoboImage("../docs/screenshots/multistore-expanded.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun how_to_claim_sheet_shows_target_rules() {
    compose.setContent { PriceTrackTheme(darkTheme = false) { HowToClaimSheet(policies.getValue(StoreIds.TARGET), onOpenUrl = {}, onDismiss = {}) } }
    compose.onNodeWithText("How to claim at Target").assertIsDisplayed()
    compose.onNodeWithText("Exclusions").assertExists()
  }
}
