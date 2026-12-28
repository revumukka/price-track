package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.ItemInfoEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.repo.RecategorizeProgress
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.InsightsFilter
import com.revanthmukka.pricetrack.domain.insights.ItemKey
import com.revanthmukka.pricetrack.domain.insights.PurchaseLine
import com.revanthmukka.pricetrack.ui.insights.CategoryContent
import com.revanthmukka.pricetrack.ui.insights.CategoryDetail
import com.revanthmukka.pricetrack.ui.insights.CategorySort
import com.revanthmukka.pricetrack.ui.insights.InsightsActions
import com.revanthmukka.pricetrack.ui.insights.InsightsContent
import com.revanthmukka.pricetrack.ui.insights.InsightsUiState
import com.revanthmukka.pricetrack.ui.insights.categoryDetail
import com.revanthmukka.pricetrack.ui.insights.insightsState
import com.revanthmukka.pricetrack.ui.insights.sliceAt
import com.revanthmukka.pricetrack.ui.insights.sortedAndSearched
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

/** 2.5.2 readable names in Insights and the category drill-down (every purchase is made up). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class CategoryLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)
  private val me = AccountEntity(1, "Me", 0, MembershipRole.PRIMARY, 0, createdAt = Instant.EPOCH)
  private val partner = AccountEntity(2, "Partner", 1, MembershipRole.HOUSEHOLD, 1, createdAt = Instant.EPOCH)
  private var id = 1L

  private fun line(
    item: String,
    desc: String,
    daysAgo: Long,
    net: Long,
    receipt: Long,
    qty: Int = 1,
    account: Long = 1,
  ) = PurchaseLine(id++, receipt, today.minusDays(daysAgo), "costco", "warehouse", "SAMPLE TOWN", "1", account, item, desc, qty, net, 0, net)

  private val lines: List<PurchaseLine> =
    listOf(
      line("2001", "KS ULF MLK", 2, 1099, 10, qty = 2),
      line("2001", "KS ULF MLK", 20, 1049, 11),
      line("2001", "KS ULF MLK", 40, 1049, 12, account = 2),
      line("2002", "KS SHRD CHS", 20, 1299, 11),
      line("2003", "KS 24CT EGGS", 5, 899, 13),
      line("2004", "KS PAPER TWL", 2, 2199, 10),
      line("2005", "EXAMPLE TV 55IN", 9, 29999, 14),
    )

  private val info = mapOf("2005" to ItemInfoEntity(itemNumber = "2005", readableName = "Example Smart TV 55 in", updatedAt = Instant.EPOCH))

  private fun dairy(): CategoryDetail = categoryDetail(Categories.DAIRY, lines, emptyMap(), info, listOf(me, partner), InsightsFilter(), today)

  @Composable
  private fun Category(
    detail: CategoryDetail = dairy(),
    onOpen: (ItemKey) -> Unit = {},
    onMove: (List<String>, String) -> Unit = { _, _ -> },
  ) {
    PriceTrackTheme(darkTheme = false) {
      Surface(Modifier.fillMaxSize()) { CategoryContent(detail, mapOf(1L to me, 2L to partner), true, onOpen, onMove, {}) }
    }
  }

  private fun insights(progress: RecategorizeProgress? = null): InsightsUiState =
    insightsState(lines, emptyMap(), emptyList(), listOf(me, partner), InsightsFilter(), today, info).copy(progress = progress)

  @Test
  fun category_detail_matches_the_donut_and_decodes_names() {
    val d = dairy()
    val slice = insights().stats!!.categories.first { it.key == Categories.DAIRY }
    assertEquals(slice.cents, d.cents)
    assertEquals(slice.count, d.qty)
    assertEquals(listOf("2001", "2002", "2003"), d.items.map { it.itemNumber })
    assertEquals("Kirkland Signature Ultra Filtered Milk", d.items.first().name)
    assertEquals(3, d.items.first().trips)
    assertEquals(listOf("2001", "2003", "2002"), d.items.sortedAndSearched(CategorySort.RECENT, "").map { it.itemNumber })
    assertEquals(listOf("2001"), d.items.sortedAndSearched(CategorySort.OFTEN, "").take(1).map { it.itemNumber })
    assertEquals(listOf("2002"), d.items.sortedAndSearched(CategorySort.SPEND, "chs").map { it.itemNumber })
    // An override moves an item out of the category.
    val moved = categoryDetail(Categories.DAIRY, lines, mapOf("2002" to Categories.PANTRY), info, listOf(me), InsightsFilter(), today)
    assertEquals(listOf("2001", "2003"), moved.items.map { it.itemNumber })
    // Donut taps: slices start at 12 o'clock and run clockwise.
    assertEquals(0, sliceAt(10f, 0f, listOf(1L, 1L), 2f))
    assertEquals(1, sliceAt(-10f, 0f, listOf(1L, 1L), 2f))
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun insights_show_readable_names_and_progress() {
    var opened: String? = null
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) { InsightsContent(insights(RecategorizeProgress(120, 450)), InsightsActions(onOpenCategory = { opened = it })) }
      }
    }
    compose.onNodeWithText("Improving categories… 120/450").assertIsDisplayed()
    compose.onNodeWithText("Top items").performScrollTo()
    // item_info's name wins; otherwise the decoder's; the receipt text stays underneath.
    compose.onNodeWithText("Example Smart TV 55 in").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("EXAMPLE TV 55IN").assertIsDisplayed()
    compose.onNodeWithText("Kirkland Signature Paper Towel").performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("KS PAPER TWL").assertIsDisplayed()
    compose.onAllNodesWithText("Kirkland Signature Ultra Filtered Milk")[0].performScrollTo().assertIsDisplayed()
    compose.onNodeWithText(Categories.DAIRY).performScrollTo().performClick()
    assertEquals(Categories.DAIRY, opened)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun cover_screen_lists_items_and_moves_a_selection() {
    var opened: ItemKey? = null
    var moved: Pair<List<String>, String>? = null
    compose.setContent { Category(onOpen = { opened = it }, onMove = { n, c -> moved = n to c }) }
    compose.onNodeWithText(Categories.DAIRY).assertIsDisplayed()
    compose.onNodeWithText("$64.94").assertIsDisplayed()
    compose.onNodeWithText("6 items · 3 products").assertIsDisplayed()
    compose.onNodeWithText("Kirkland Signature Ultra Filtered Milk").assertIsDisplayed()
    compose.onNodeWithText("KS ULF MLK").assertIsDisplayed()
    compose.onNodeWithText("Most spent").assertIsSelected()
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/category-compact.png")
    // Every purchase of the milk, with the member.
    compose.onAllNodesWithContentDescription("Show purchases")[0].performClick()
    compose.onNodeWithText("Partner", substring = true).assertExists()
    compose.onNodeWithText("Kirkland Signature Ultra Filtered Milk").performClick()
    assertEquals(ItemKey("costco", "2001"), opened)
    // Long press selects; tap adds; move applies to both item numbers.
    compose.onNodeWithText("Kirkland Signature Ultra Filtered Milk").performTouchInput { longClick() }
    compose.onNodeWithText("1 selected").assertIsDisplayed()
    compose.onNodeWithText("Kirkland Signature Eggs, 24 ct").performClick()
    compose.onNodeWithText("2 selected").assertIsDisplayed()
    compose.onNodeWithText("Move to category…").performClick()
    compose.onNodeWithText(Categories.PANTRY).performScrollTo().performClick()
    compose.onNodeWithText("Move").performClick()
    assertEquals(listOf("2001", "2003") to Categories.PANTRY, moved)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun search_and_sort_change_the_list() {
    compose.setContent { Category() }
    compose.onNodeWithText("Most often").performClick()
    compose.onNodeWithText("Most often").assertIsSelected()
    val milk = compose.onNodeWithText("KS ULF MLK").getUnclippedBoundsInRoot()
    val cheese = compose.onNodeWithText("KS SHRD CHS").getUnclippedBoundsInRoot()
    assertTrue("most often puts the milk first", milk.top < cheese.top)
    compose.onNode(hasSetTextAction()).performTextInput("egg")
    compose.onNodeWithText("KS 24CT EGGS").assertIsDisplayed()
    compose.onNodeWithText("KS ULF MLK").assertDoesNotExist()
    compose.onNode(hasSetTextAction()).performTextInput("zzz")
    compose.onNodeWithText("No items match.").assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun review_other_suggests_and_accepts_categories() {
    val other =
      listOf(
        line("3001", "KS ORG WH MK", 3, 699, 20),
        line("3002", "ZORBLAX QWV", 4, 1500, 21),
        line("3003", "MYSTERY THING", 6, 2500, 22),
      )
    // The user once put the milk in Other; the mystery item gets an outside (AI) suggestion.
    val detail =
      categoryDetail(
        Categories.OTHER,
        other,
        mapOf("3001" to Categories.OTHER, "3003" to Categories.OTHER),
        emptyMap(),
        listOf(me),
        InsightsFilter(),
        today,
        suggestions = mapOf("3003" to Categories.HOUSEHOLD),
      )
    assertEquals(mapOf("3001" to Categories.DAIRY, "3003" to Categories.HOUSEHOLD), detail.items.filter { it.suggestion != null }.associate { it.itemNumber to it.suggestion })
    val accepted = mutableListOf<Map<String, String>>()
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) { CategoryContent(detail, mapOf(1L to me), false, {}, { _, _ -> }, { accepted += it }) }
      }
    }
    compose.onNodeWithText("2 items have a better fit").assertIsDisplayed()
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/category-review-other.png")
    compose.onNodeWithText("Move to Dairy & Eggs").performClick()
    assertEquals(mapOf("3001" to Categories.DAIRY), accepted.last())
    compose.onNodeWithText("Accept all").performClick()
    assertEquals(mapOf("3001" to Categories.DAIRY, "3003" to Categories.HOUSEHOLD), accepted.last())
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun expanded_inner_screen_shows_the_category() {
    compose.setContent { Category() }
    compose.onNodeWithText(Categories.DAIRY).assertIsDisplayed()
    compose.onNodeWithText("Kirkland Signature Shredded Cheese").assertIsDisplayed()
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/category-expanded.png")
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-xhdpi")
  fun pop_up_window_fits_and_scrolls() {
    compose.setContent { Category() }
    val root = compose.onRoot().getUnclippedBoundsInRoot()
    val total = compose.onNodeWithText("$64.94").getUnclippedBoundsInRoot()
    assertTrue("total fits the pop-up width", total.right <= root.right)
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/category-popup.png")
    compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("KS 24CT EGGS"))
    compose.onNodeWithText("KS 24CT EGGS").assertIsDisplayed()
  }
}
