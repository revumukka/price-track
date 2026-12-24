package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.repo.OnlineStatus
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.ui.deals.CostcoPricesPausedLine
import com.revanthmukka.pricetrack.ui.deals.DealCard
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import com.revanthmukka.pricetrack.ui.theme.Spacing
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/** The deal price block while costco.com is checked, found (online or warehouse), and not found, on a compact screen. Synthetic data. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class DealPriceStatesTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 24)

  private fun deal(
    id: Long,
    name: String,
    online: Long? = null,
    status: String = "",
  ) = DealEntity(
    id = id,
    itemNumber = "${7000000 + id}",
    itemName = name,
    source = "coupon_book",
    promoType = PromoType.AMOUNT_OFF,
    discountCents = 200,
    promoPriceCents = null,
    promoStart = today.minusDays(3),
    promoEnd = today.plusDays(20),
    quantityLimit = null,
    sourceUrl = "",
    notes = "",
    matchMode = MatchMode.EXACT,
    matchKeywords = "",
    dedupKey = "d$id",
    fetchedAt = Instant.EPOCH,
    onlinePriceCents = online,
    onlineFinalCents = online?.minus(200),
    onlineCheckedAt = if (status.isEmpty()) null else Instant.EPOCH,
    onlineStatus = status,
  )

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun price_block_states_compact() {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) {
          Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            DealCard(deal(1, "Sample Cotton Swabs"), today, paidUnitCents = null, onDelete = {}, onOpen = {}, lookingUp = true)
            DealCard(deal(2, "Sample Paper Towels", online = 1999, status = OnlineStatus.FOUND), today, paidUnitCents = null, onDelete = {}, onOpen = {})
            DealCard(deal(3, "Sample Olive Oil", online = 1249, status = OnlineStatus.WAREHOUSE), today, paidUnitCents = null, onDelete = {}, onOpen = {})
            DealCard(deal(4, "Sample Trail Mix", status = OnlineStatus.NOT_FOUND), today, paidUnitCents = null, onDelete = {}, onOpen = {})
          }
        }
      }
    }
    // Looking up: the discount with a quiet "Getting price…", no Add price yet.
    compose.onNodeWithText("Getting price\u2026").assertIsDisplayed()
    // Found on costco.com: final price with the online price under it.
    compose.onNodeWithText("Final $17.99").assertIsDisplayed()
    compose.onNodeWithText("Costco.com $19.99, $2.00 off").assertIsDisplayed()
    // Warehouse price from the site's own product data.
    compose.onNodeWithText("Final $10.49").assertIsDisplayed()
    compose.onNodeWithText("Warehouse $12.49, $2.00 off").assertIsDisplayed()
    // Not on costco.com: just the discount and Add price (only once: the looking-up card has none).
    compose.onNodeWithText("Add price").assertIsDisplayed()
    assertEquals(1, compose.onAllNodes(androidx.compose.ui.test.hasText("Add price")).fetchSemanticsNodes().size)
    assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasText("Find on Costco.com")).fetchSemanticsNodes().size)
    compose.onRoot().captureRoboImage()
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun paused_line_opens_the_visible_page() {
    var taps = 0
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface { CostcoPricesPausedLine(onClick = { taps++ }) }
      }
    }
    compose.onNodeWithText("Costco.com prices paused. Tap to continue").assertIsDisplayed().performClick()
    assertEquals(1, taps)
  }
}
