package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.ui.AppNavigationShell
import com.revanthmukka.pricetrack.ui.TopLevel
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentGrid
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsUiState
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

/** Multi-account UI: "Bought with" chips, per-account totals and account filter chips at compact and expanded sizes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class AccountsLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)
  private val primary = AccountEntity(1, "Primary", 0, MembershipRole.PRIMARY, 0, createdAt = Instant.EPOCH)
  private val household = AccountEntity(2, "Household", 1, MembershipRole.HOUSEHOLD, 1, createdAt = Instant.EPOCH)
  private val accounts = listOf(primary, household)

  private fun row(
    id: Long,
    desc: String,
    off: Long,
    accountId: Long,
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
    receiptId = id,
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
    accountId = accountId,
  )

  private val rows = listOf(row(1, "HUGGIES PLUS SZ4", 1000, 1), row(2, "KS MAPLE SYRUP", 300, 2), row(3, "TIDE PODS", 600, 2))

  private fun state(filter: Long?): AdjustmentsUiState {
    val shown = if (filter == null) rows else rows.filter { it.accountId == filter }
    return AdjustmentsUiState(
      loading = false,
      rows = shown,
      summary = AdjustmentRepository.summarize(shown, today, 5),
      today = today,
      receiptCount = 3,
      accounts = accounts,
      accountFilter = filter,
      perAccount = if (filter == null) listOf(primary to 1000L, household to 900L) else emptyList(),
    )
  }

  private fun setContent() {
    compose.setContent {
      var filter by remember { mutableStateOf<Long?>(null) }
      PriceTrackTheme(darkTheme = false) {
        AppNavigationShell(selected = TopLevel.ADJUSTMENTS, showNavigation = true, onSelect = {}) {
          AdjustmentGrid(state(filter), Modifier.fillMaxSize(), true, {}, {}, {}, {}, {}, {}, onAccountFilter = { filter = it })
        }
      }
    }
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun compact_cover_screen_shows_bought_with_chips_and_filters() {
    setContent()
    compose.onNodeWithText("All accounts").assertIsDisplayed().assertIsSelected()
    compose.onNodeWithText("Household $9.00").assertIsDisplayed()
    compose.onAllNodesWithContentDescription("Bought with Primary").onFirst().assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/accounts-compact.png")

    // Filter to Household: only its two items remain and the total follows.
    compose.onNodeWithText("Household").performClick()
    compose.onNodeWithText("KS MAPLE SYRUP").assertIsDisplayed()
    assertEquals(0, compose.onAllNodesWithContentDescription("Bought with Primary").fetchSemanticsNodes().size)
    compose.onNodeWithText("TIDE PODS").assertIsDisplayed()
    assertEquals(0, compose.onAllNodesWithText("HUGGIES PLUS SZ4").fetchSemanticsNodes().size)
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun expanded_inner_screen_keeps_chips_on_side_by_side_cards() {
    setContent()
    val first = compose.onNodeWithText("HUGGIES PLUS SZ4").getUnclippedBoundsInRoot()
    val second = compose.onNodeWithText("KS MAPLE SYRUP").getUnclippedBoundsInRoot()
    assertEquals("cards should share a row on the inner screen", first.top, second.top)
    val chips = compose.onAllNodesWithContentDescription("Bought with Household").fetchSemanticsNodes()
    assertEquals(2, chips.size)
    assertTrue(compose.onNodeWithText("All accounts").getUnclippedBoundsInRoot().let { it.right > it.left })
    compose.onRoot().captureRoboImage("../docs/screenshots/accounts-expanded.png")
  }
}
