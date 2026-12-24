package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.claims.ClaimChannel
import com.revanthmukka.pricetrack.domain.store.PolicyTable
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.AppNavigationShell
import com.revanthmukka.pricetrack.ui.TopLevel
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentGrid
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsUiState
import com.revanthmukka.pricetrack.ui.adjustments.ClaimChecklistSheet
import com.revanthmukka.pricetrack.ui.adjustments.GridExtras
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/** One visit per warehouse, the counter checklist and the Costco.com path. Synthetic data. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class ClaimGroupsLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)
  private val policies = PolicyTable.builtIn().all().associateBy { it.storeId }
  private val members =
    listOf(
      AccountEntity(1, label = "Me", colorIndex = 0, role = MembershipRole.PRIMARY, sortOrder = 0, createdAt = Instant.EPOCH),
      AccountEntity(2, label = "Sam", colorIndex = 1, role = MembershipRole.HOUSEHOLD, sortOrder = 1, createdAt = Instant.EPOCH),
    )

  private fun row(
    id: Long,
    desc: String,
    paid: Long,
    now: Long,
    warehouse: String,
    number: String,
    account: Long = 1,
    channel: String = "warehouse",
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
    itemNumber = "${2000000 + id}",
    description = desc,
    qty = 1,
    unitPriceCents = paid,
    instantSavingsCents = 0,
    netUnitCents = paid,
    expiresOn = today.plusDays(10 + id),
    receiptId = id / 2,
    purchaseDate = today.minusDays(6),
    warehouseName = warehouse,
    warehouseNumber = number,
    dealTitle = desc,
    dealSource = DealSources.COUPON_BOOK,
    sourceUrl = "",
    quantityLimit = null,
    promoStart = today.minusDays(1),
    promoEnd = today.plusDays(20),
    promoType = PromoType.AMOUNT_OFF,
    discountCents = paid - now,
    promoPriceCents = null,
    accountId = account,
    store = StoreIds.COSTCO,
    receiptBarcode = "2100010000000261217000$id",
    receiptChannel = channel,
  )

  private val rows =
    listOf(
      row(1, "Sample Jeans", 1799, 1399, "SAMPLE NORTH", "1227"),
      row(2, "Sample Towels", 2499, 1999, "SAMPLE NORTH", "1227", account = 2),
      row(3, "Sample Coffee", 1899, 1499, "SAMPLE SOUTH", "1001"),
      row(4, "Sample Vacuum", 19999, 16999, "Costco.com (Online)", "", channel = "online"),
    )

  private fun state() =
    AdjustmentsUiState(
      loading = false,
      rows = rows,
      summary = AdjustmentRepository.summarize(rows, today, 5),
      today = today,
      receiptCount = 3,
      stores = policies,
      storesPresent = listOf(StoreIds.COSTCO),
      accounts = members,
    )

  private var opened: String? = null

  private fun setGrid() {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        AppNavigationShell(selected = TopLevel.ADJUSTMENTS, showNavigation = true, onSelect = {}) {
          AdjustmentGrid(state(), Modifier.fillMaxSize(), true, {}, {}, {}, {}, {}, {}, extra = GridExtras(onOpenGroup = { opened = it }))
        }
      }
    }
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun compact_cover_screen_groups_by_warehouse() {
    setGrid()
    compose.onNodeWithText("SAMPLE NORTH #1227").assertIsDisplayed()
    compose.onNodeWithText("2 items, $9.00").assertIsDisplayed()
    compose.onAllNodesWithText("Counter checklist").onFirst().performClick()
    assertEquals(state().groups.first().key, opened)
    compose.onAllNodes(hasScrollToIndexAction()).onFirst().performScrollToNode(hasText("Costco.com orders"))
    compose.onNodeWithText("Claim online").assertIsDisplayed()
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/claim-groups-compact.png")
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun expanded_inner_screen_keeps_group_headers_full_width() {
    setGrid()
    compose.onNodeWithText("SAMPLE SOUTH #1001").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/claim-groups-expanded.png")
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun counter_checklist_lists_cards_receipts_and_items() {
    val group = state().groups.first { it.channel == ClaimChannel.WAREHOUSE && it.warehouseNumber == "1227" }
    var claimed = emptyList<Long>()
    var card = -1L
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        ClaimChecklistSheet(
          group = group,
          accountsById = members.associateBy { it.id },
          onShowCard = { card = it },
          onShowBarcode = { _, _, _ -> },
          onCopy = {},
          onOpenUrl = {},
          onMarkClaimed = { claimed = it.map { r -> r.id } },
          onDismiss = {},
        )
      }
    }
    compose.onNodeWithText("Ask for $9.00").assertIsDisplayed()
    compose.onAllNodesWithText("Show card").onFirst().performClick()
    assertEquals(1L, card)
    compose.onNodeWithText("Paid $17.99, now $13.99, save $4.00").assertExists()
    // Uncheck the jeans: only the towels are claimed.
    compose.onNodeWithText("#2000001 Sample Jeans").performClick()
    compose.onNodeWithText("Ask for $5.00").assertExists()
    compose.onNodeWithText("Mark checked as claimed").performScrollTo().performClick()
    assertEquals(listOf(2L), claimed)
  }
}
