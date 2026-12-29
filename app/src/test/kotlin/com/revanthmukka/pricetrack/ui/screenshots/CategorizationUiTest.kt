package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.ItemInfoEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.CategorizationReport
import com.revanthmukka.pricetrack.domain.insights.InsightsFilter
import com.revanthmukka.pricetrack.domain.insights.ItemKey
import com.revanthmukka.pricetrack.domain.insights.PurchaseLine
import com.revanthmukka.pricetrack.ui.insights.AiConsent
import com.revanthmukka.pricetrack.ui.insights.AiConsentCard
import com.revanthmukka.pricetrack.ui.insights.CategorizationReportDialog
import com.revanthmukka.pricetrack.ui.insights.CategoryContent
import com.revanthmukka.pricetrack.ui.insights.CategoryOriginKind
import com.revanthmukka.pricetrack.ui.insights.ConfidenceLevel
import com.revanthmukka.pricetrack.ui.insights.InsightsActions
import com.revanthmukka.pricetrack.ui.insights.InsightsContent
import com.revanthmukka.pricetrack.ui.insights.ItemDetailContent
import com.revanthmukka.pricetrack.ui.insights.REVIEW_QUEUE
import com.revanthmukka.pricetrack.ui.insights.categoryDetail
import com.revanthmukka.pricetrack.ui.insights.insightsState
import com.revanthmukka.pricetrack.ui.insights.itemDetail
import com.revanthmukka.pricetrack.ui.insights.originKind
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

/** Needs review, category sources, the Review queue, AI consent and the categorization report (made-up data). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class CategorizationUiTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)
  private val me = AccountEntity(1, "Me", 0, MembershipRole.PRIMARY, 0, createdAt = Instant.EPOCH)
  private var id = 1L

  private fun line(
    item: String,
    desc: String,
    daysAgo: Long,
    net: Long,
    receipt: Long,
  ) = PurchaseLine(id++, receipt, today.minusDays(daysAgo), "costco", "warehouse", "SAMPLE TOWN", "1", 1, item, desc, 1, net, 0, net)

  private val lines =
    listOf(
      line("4001", "ZORBLAX QWV", 2, 1500, 1), // nothing known: Needs review
      line("4002", "CHKN BAGEL", 3, 899, 2), // mixed signals: Bakery, low confidence
      line("4003", "QRT BLEND", 4, 2999, 3), // the user's choice
      line("4004", "QQQ ZZZ", 5, 1299, 4), // on-device AI, sure
      line("4005", "KS ULF MLK", 6, 1099, 5), // Costco.com
    )
  private val overrides = mapOf("4003" to Categories.PET)
  private val info =
    mapOf(
      "4004" to ItemInfoEntity(itemNumber = "4004", readableName = "Example Rice Crackers", category = Categories.SNACKS, categorySource = "NANO", confidence = 0.9, updatedAt = Instant.EPOCH),
      "4005" to ItemInfoEntity(itemNumber = "4005", category = Categories.DAIRY, categorySource = "COSTCO", confidence = 0.95, updatedAt = Instant.EPOCH),
    )

  @Composable
  private fun Themed(content: @Composable () -> Unit) {
    PriceTrackTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { content() } }
  }

  @Test
  fun sources_map_to_what_the_user_sees() {
    assertEquals(CategoryOriginKind.COSTCO, originKind("COSTCO"))
    assertEquals(CategoryOriginKind.AI, originKind("NANO"))
    assertEquals(CategoryOriginKind.AI, originKind("AI"))
    assertEquals(CategoryOriginKind.YOU, originKind("OVERRIDE"))
    assertEquals(CategoryOriginKind.LEARNED, originKind("LEARNED"))
    listOf("DECODER_HIGH", "DECODER_LOW", "COUPON").forEach { assertEquals(CategoryOriginKind.RULES, originKind(it)) }
    assertNull(originKind("OTHER"))
    assertEquals(ConfidenceLevel.LOW, ConfidenceLevel.of(0.59))
    assertEquals(ConfidenceLevel.MEDIUM, ConfidenceLevel.of(0.6))
    assertEquals(ConfidenceLevel.HIGH, ConfidenceLevel.of(0.8))
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun insights_shows_needs_review_and_a_review_entry() {
    var reviewed = 0
    val state = insightsState(lines, overrides, emptyList(), listOf(me), InsightsFilter(), today, info)
    assertEquals(2, state.reviewCount)
    assertTrue(state.stats!!.categories.any { it.key == Categories.NEEDS_REVIEW })
    compose.setContent { Themed { InsightsContent(state, InsightsActions(onOpenReview = { reviewed++ })) } }
    compose.onNodeWithText(Categories.NEEDS_REVIEW).performScrollTo().assertIsDisplayed()
    compose.onNodeWithText("Review (2)").performScrollTo().performClick()
    assertEquals(1, reviewed)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun review_queue_lists_unsure_items_with_one_tap_fixes() {
    val detail = categoryDetail(REVIEW_QUEUE, lines, overrides, info, listOf(me), InsightsFilter(), today, suggestions = mapOf("4001" to Categories.HOUSEHOLD))
    assertEquals(listOf("4001", "4002"), detail.items.map { it.itemNumber }.sorted())
    val accepted = mutableListOf<Map<String, String>>()
    compose.setContent { Themed { CategoryContent(detail, mapOf(1L to me), false, {}, { _, _ -> }, { accepted += it }) } }
    compose.onNodeWithText("Review").assertIsDisplayed()
    compose.onNodeWithText("Bakery · Rules · Low confidence").assertIsDisplayed()
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/category-review-queue.png")
    compose.onNodeWithText("Keep Bakery").performClick()
    assertEquals(mapOf("4002" to Categories.BAKERY), accepted.last())
    compose.onNodeWithText("Move to Household").performClick()
    assertEquals(mapOf("4001" to Categories.HOUSEHOLD), accepted.last())
    compose.onNodeWithText("Accept all").performClick()
    assertEquals(mapOf("4001" to Categories.HOUSEHOLD, "4002" to Categories.BAKERY), accepted.last())
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun item_detail_says_where_its_category_came_from() {
    val milk = itemDetail(ItemKey("costco", "4005"), lines, overrides, emptyList(), info)!!
    val mine = itemDetail(ItemKey("costco", "4003"), lines, overrides, emptyList(), info)!!
    val nano = itemDetail(ItemKey("costco", "4004"), lines, overrides, emptyList(), info)!!
    val unknown = itemDetail(ItemKey("costco", "4001"), lines, overrides, emptyList(), info)!!
    assertEquals(CategoryOriginKind.YOU, mine.origin!!.kind)
    assertEquals(CategoryOriginKind.AI, nano.origin!!.kind)
    assertEquals(Categories.NEEDS_REVIEW, unknown.category)
    assertNull(unknown.origin)
    compose.setContent { Themed { ItemDetailContent(milk, mapOf(1L to me), false, { _, _ -> }, {}) } }
    compose.onNodeWithText("Category from: Costco.com · Confidence: High").assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun needs_review_is_never_a_pick_target() {
    val unknown = itemDetail(ItemKey("costco", "4001"), lines, overrides, emptyList(), info)!!
    compose.setContent { Themed { ItemDetailContent(unknown, mapOf(1L to me), false, { _, _ -> }, {}) } }
    compose.onNodeWithText("Change category").performClick()
    compose.onNodeWithText("Produce").assertIsDisplayed()
    // Nothing is chosen yet, so Save waits for a real category.
    compose.onNodeWithText("Save").assertIsNotEnabled()
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-xhdpi")
  fun consent_card_buttons_and_download_progress() {
    var on = 0
    var off = 0
    var downloading: Float? by mutableStateOf(null)
    compose.setContent { Themed { AiConsentCard(visible = true, downloading = downloading, onEnable = { on++ }, onDismiss = { off++ }) } }
    compose.onNodeWithText("Use on-device AI to sort items? Downloads once, stays on your phone.").assertIsDisplayed()
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/ai-consent-popup.png")
    compose.onNodeWithText("Turn on").performClick()
    compose.onNodeWithText("Not now").performClick()
    assertEquals(1, on)
    assertEquals(1, off)
    downloading = 0.4f
    compose.onNodeWithText("Downloading… 40%").assertIsDisplayed()
    compose.onNodeWithText("Turn on").assertDoesNotExist()
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun consent_card_shows_in_insights_when_asked() {
    var on = 0
    val state = insightsState(lines, overrides, emptyList(), listOf(me), InsightsFilter(), today, info).copy(aiConsent = AiConsent())
    compose.setContent { Themed { InsightsContent(state, InsightsActions(onEnableAi = { on++ })) } }
    compose.onNodeWithText("Turn on").performClick()
    assertEquals(1, on)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun report_renders_and_copies() {
    val report =
      CategorizationReport(
        sourceMix = mapOf("COSTCO" to 10, "NANO" to 5, "AI" to 2, "DECODER_LOW" to 3, "OTHER" to 4),
        unknownPct = 12.5,
        avgConfidence = 0.71,
        lowest = listOf("Example Mystery Item" to 0.12, "Example Blend" to 0.3),
      )
    var copied = ""
    compose.setContent { Themed { CategorizationReportDialog(report, onCopy = { copied = it }, onDismiss = {}) } }
    compose.onNodeWithText("Categorization report").assertIsDisplayed()
    compose.onNodeWithText("On-device AI").assertIsDisplayed()
    compose.onNodeWithText("7").assertIsDisplayed() // NANO and the legacy AI read as one source
    compose.onNodeWithText("Needs review: 12.5%").assertIsDisplayed()
    compose.onNodeWithText("Average confidence: Medium (0.71)").assertIsDisplayed()
    compose.onNodeWithText("Example Mystery Item").assertIsDisplayed()
    compose.onRoot().captureRoboImage("build/outputs/roborazzi/categorization-report.png")
    compose.onNodeWithText("Copy").performClick()
    assertTrue(copied, copied.contains("COSTCO: 10") && copied.contains("Needs review: 12.5%") && copied.contains("0.12  Example Mystery Item"))
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun unpriced_trip_counts_its_total_and_says_items_are_waiting() {
    fun pending(
      item: String,
      desc: String,
    ) = PurchaseLine(id++, 50, today.minusDays(1), "samsclub", "warehouse", "SAMPLE TOWN", "1", 1, item, desc, 1, 0, 0, 0, receiptTotalCents = 12_345)
    val sams = listOf(pending("name:A", "KS WTR 40PK"), pending("name:B", "ORG BANANAS"), pending("name:C", "KS PPR TWL"))
    val priced = listOf(line("5001", "KS ULF MLK", 2, 1_099, 51), line("5002", "KS SHRD CHS", 2, 1_299, 51))
    val state = insightsState(sams + priced, emptyMap(), emptyList(), listOf(me), InsightsFilter(), today)
    compose.setContent { Themed { InsightsContent(state, InsightsActions()) } }
    compose.onAllNodesWithText("$147.43")[0].assertIsDisplayed()
    compose.onNodeWithText(Categories.UNPRICED).performScrollTo().assertIsDisplayed()
    compose.onAllNodesWithText("3 items waiting for prices")[0].performScrollTo().assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun report_opens_from_insights() {
    val report = CategorizationReport(mapOf("COSTCO" to 1), 0.0, 0.95, emptyList())
    val state = insightsState(lines, overrides, emptyList(), listOf(me), InsightsFilter(), today, info).copy(report = report)
    compose.setContent { Themed { InsightsContent(state, InsightsActions()) } }
    compose.onNodeWithText("Categorization report").performScrollTo().performClick()
    compose.onNodeWithText("Where categories come from").assertIsDisplayed()
  }
}
