package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.InsightsFilter
import com.revanthmukka.pricetrack.domain.insights.ItemKey
import com.revanthmukka.pricetrack.domain.insights.Period
import com.revanthmukka.pricetrack.domain.insights.PeriodKind
import com.revanthmukka.pricetrack.domain.insights.PurchaseLine
import com.revanthmukka.pricetrack.domain.savings.ClaimRecord
import com.revanthmukka.pricetrack.ui.common.REFRESH_TEST_TAG
import com.revanthmukka.pricetrack.ui.common.RefreshableBox
import com.revanthmukka.pricetrack.ui.history.HistoryTabs
import com.revanthmukka.pricetrack.ui.history.TAB_INSIGHTS
import com.revanthmukka.pricetrack.ui.insights.InsightsActions
import com.revanthmukka.pricetrack.ui.insights.InsightsContent
import com.revanthmukka.pricetrack.ui.insights.InsightsUiState
import com.revanthmukka.pricetrack.ui.insights.ItemDetailContent
import com.revanthmukka.pricetrack.ui.insights.insightsState
import com.revanthmukka.pricetrack.ui.insights.itemDetail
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

/** 2.5.0 History > Insights at Fold cover, inner screen, pop-up and empty states (every purchase is made up). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class InsightsLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)
  private val me = AccountEntity(1, "Me", 0, MembershipRole.PRIMARY, 0, createdAt = Instant.EPOCH)
  private val partner = AccountEntity(2, "Partner", 1, MembershipRole.HOUSEHOLD, 1, createdAt = Instant.EPOCH)
  private var id = 1L

  private fun line(
    item: String,
    desc: String,
    date: LocalDate,
    net: Long,
    receipt: Long,
    qty: Int = 1,
    account: Long = 1,
    channel: String = "warehouse",
    warehouse: String = "SAMPLE TOWN",
    instant: Long = 0,
    gallons: Double? = null,
    priceMilli: Long? = null,
  ) = PurchaseLine(
    id++,
    receipt,
    date,
    "costco",
    channel,
    warehouse,
    "1",
    account,
    item,
    desc,
    qty,
    net + instant,
    instant,
    net,
    fuelQuantity = gallons,
    fuelPriceMilli = priceMilli,
  )

  private val lines: List<PurchaseLine> =
    buildList {
      // Six monthly trips: towels creep up in price, bananas and milk every time.
      (0..5).forEach { m ->
        val d = today.minusDays(34L * m)
        val r = 100L + m
        add(line("1001", "KS PAPER TWL", d, 1999 + 100L * (5 - m), r, instant = if (m == 2) 300 else 0))
        add(line("1002", "ORG BANANAS", d, 199, r, qty = 2, account = if (m % 2 == 0) 1 else 2, warehouse = if (m % 2 == 0) "SAMPLE TOWN" else "TEST CITY"))
        add(line("1003", "KS 2% MILK", d, 389 - 10L * m, r))
      }
      add(line("1004", "ROTISSERIE CHKN", today.minusDays(3), 499, 200))
      add(line("1005", "EXAMPLE TV 55IN", today.minusDays(40), 29999, 201, channel = "online"))
      add(line("1006", "KS DOG FOOD", today.minusDays(10), 4499, 202, account = 2, warehouse = "TEST CITY"))
      add(line("", "UNLEADED", today.minusDays(5), 4152, 300, channel = "gas", gallons = 12.0, priceMilli = 3_459))
      add(line("", "UNLEADED", today.minusDays(20), 3600, 301, channel = "gas", gallons = 10.0, priceMilli = 3_599))
    }

  private val claims = listOf(ClaimRecord(400, today.minusDays(8), "costco", 1, "1", "KS PAPER TWL"))

  private fun state(
    period: PeriodKind = PeriodKind.THREE_MONTHS,
    source: List<PurchaseLine> = lines,
  ): InsightsUiState = insightsState(source, mapOf("1006" to Categories.PET), claims, listOf(me, partner), InsightsFilter(period = Period(period)), today)

  @Composable
  private fun Content(
    s: InsightsUiState = state(),
    actions: InsightsActions = InsightsActions(),
  ) {
    PriceTrackTheme(darkTheme = false) {
      Surface(Modifier.fillMaxSize()) { InsightsContent(s, actions, Modifier.fillMaxSize()) }
    }
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun cover_screen_stacks_totals_categories_and_gas() {
    compose.setContent { Content() }
    compose.onNodeWithText("Spent").assertIsDisplayed()
    compose.onNodeWithText("3 months").assertIsSelected()
    compose.onNodeWithText("Plus $77.52 on gas").assertIsDisplayed()
    val totals = compose.onNodeWithText("Spent").getUnclippedBoundsInRoot()
    val categories = compose.onNodeWithText("Categories").getUnclippedBoundsInRoot()
    assertTrue("categories sit under the totals on the cover screen", categories.top > totals.bottom)
    // The donut has a spoken summary and the list beside it is the text version.
    compose.onNodeWithContentDescription("Spending by category. Biggest:", substring = true).assertExists()
    compose.onRoot().captureRoboImage("../docs/screenshots/insights-compact.png")
    compose.onNodeWithText("Gas").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("$3.523").assertExists() // (12 x 3.459 + 10 x 3.599) / 22 = 3.5226
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun trend_and_repeat_items_have_text_for_talkback() {
    compose.setContent { Content(state(PeriodKind.ALL_TIME)) }
    compose.onNodeWithContentDescription("Spending by month, last 12 months.", substring = true).assertExists()
    compose.onNodeWithText("Biggest price increases").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Buying rhythm").performScrollTo().assertIsDisplayed()
    // Six trips 34 days apart (towels, bananas and milk): the next one is 34 days after today.
    assertEquals(3, compose.onAllNodesWithText("About every 34 days, next around Jan 26").fetchSemanticsNodes().size)
  }

  @Test
  @Config(qualifiers = "w700dp-h841dp-xhdpi")
  fun medium_inner_screen_uses_two_columns() {
    compose.setContent { Content() }
    val totals = compose.onNodeWithText("Spent").getUnclippedBoundsInRoot()
    val top = compose.onNodeWithText("Top items").getUnclippedBoundsInRoot()
    assertTrue("items sit in the second column", top.left > totals.right)
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/insights-medium.png")
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun expanded_inner_screen_uses_two_columns() {
    compose.setContent { Content() }
    val totals = compose.onNodeWithText("Spent").getUnclippedBoundsInRoot()
    val top = compose.onNodeWithText("Top items").getUnclippedBoundsInRoot()
    assertTrue("items sit in the second column", top.left > totals.right)
    compose.onRoot().captureRoboImage("../docs/screenshots/insights-expanded.png")
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-xhdpi")
  fun pop_up_window_fits_and_scrolls() {
    compose.setContent { Content() }
    compose.onNodeWithText("Spent").assertIsDisplayed()
    val root = compose.onRoot().getUnclippedBoundsInRoot()
    val totals = compose.onNodeWithText("Spent").getUnclippedBoundsInRoot()
    assertTrue("totals fit the pop-up width", totals.right <= root.right)
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/insights-popup.png")
    compose.onNodeWithText("Top items").performScrollTo().assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun empty_and_loading_states_still_pull_to_refresh() {
    var pulls = 0
    var s by mutableStateOf(state(source = emptyList()))
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        RefreshableBox(refreshing = false, onRefresh = { pulls++ }, modifier = Modifier.fillMaxSize()) { InsightsContent(s, InsightsActions()) }
      }
    }
    compose.onNodeWithText("Nothing to chart yet").assertIsDisplayed()
    compose.onNodeWithTag(REFRESH_TEST_TAG).performTouchInput { swipeDown() }
    compose.waitForIdle()
    assertEquals(1, pulls)
    s = InsightsUiState()
    compose.waitForIdle()
    compose.onNodeWithTag(REFRESH_TEST_TAG).performTouchInput { swipeDown() }
    compose.waitForIdle()
    assertEquals(2, pulls)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun filtered_out_period_says_so() {
    compose.setContent { Content(state(source = lines.map { it.copy(date = it.date.minusYears(3)) })) }
    compose.onNodeWithText("No purchases here").assertIsDisplayed()
    compose.onNodeWithText("All time").assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun tap_opens_an_item_and_long_press_changes_its_category() {
    var opened: ItemKey? = null
    var edited: ItemKey? = null
    compose.setContent { Content(actions = InsightsActions(onOpenItem = { opened = it }, onEditCategory = { edited = it })) }
    compose.onNodeWithText("Top items").performScrollTo()
    compose.onNodeWithText("EXAMPLE TV 55IN").performScrollTo().performClick()
    assertEquals(ItemKey("costco", "1005"), opened)
    compose.onNodeWithText("EXAMPLE TV 55IN").performTouchInput { longClick() }
    assertEquals(ItemKey("costco", "1005"), edited)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun history_tabs_switch_to_insights() {
    var selected = -1
    compose.setContent {
      var tab by remember { mutableIntStateOf(0) }
      PriceTrackTheme(darkTheme = false) { HistoryTabs(tab, onSelect = { tab = it }) }
      selected = tab
    }
    compose.onNodeWithText("History").assertIsSelected()
    compose.onNodeWithText("Insights").performClick()
    compose.onNodeWithText("Insights").assertIsSelected()
    assertEquals(TAB_INSIGHTS, selected)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun item_detail_lists_purchases_price_and_category() {
    val detail = itemDetail(ItemKey("costco", "1001"), lines, emptyMap(), emptyList())!!
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) { ItemDetailContent(detail, mapOf(1L to me, 2L to partner), true, { _, _ -> }, {}) }
      }
    }
    compose.onNodeWithText("Paper Goods").assertIsDisplayed()
    compose.onNodeWithText("Change category").assertIsDisplayed()
    compose.onNodeWithText("Price per unit").assertIsDisplayed()
    compose.onNodeWithText("Dec 23, 2026").assertExists()
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/insights-item.png")
    compose.onNodeWithText("Change category").performClick()
    compose.onNodeWithText("Produce").assertIsDisplayed()
    assertEquals(6, detail.purchases.size)
    assertTrue(detail.prices.first().unitCents < detail.prices.last().unitCents)
  }
}
