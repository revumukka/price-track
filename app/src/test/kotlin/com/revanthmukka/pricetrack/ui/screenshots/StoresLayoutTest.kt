package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.material3.SnackbarHostState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.MemberReceiptCount
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.db.PersonEntity
import com.revanthmukka.pricetrack.data.db.ReviewReceiptRow
import com.revanthmukka.pricetrack.domain.store.AddStoreState
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.StorePicker
import com.revanthmukka.pricetrack.ui.stores.AddStoreActions
import com.revanthmukka.pricetrack.ui.stores.AddStoreContent
import com.revanthmukka.pricetrack.ui.stores.StoresActions
import com.revanthmukka.pricetrack.ui.stores.StoresContent
import com.revanthmukka.pricetrack.ui.stores.storeRows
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

/** 2.6.0: the Stores tab and the "Add a store" flow at phone, Fold cover, inner screen and 320x400 pop-up sizes (fake data). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class StoresLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val now = Instant.parse("2026-12-28T10:00:00Z")
  private val accounts =
    listOf(
      AccountEntity(1, "Me", 0, MembershipRole.PRIMARY, 0, membershipNumber = "111122223333", lastSyncAt = now, createdAt = Instant.EPOCH, ownerPersonId = 1, status = "CONNECTED"),
      AccountEntity(2, "Sam", 3, MembershipRole.HOUSEHOLD, 1, lastSyncAt = now, lastSyncOk = false, createdAt = Instant.EPOCH, ownerPersonId = 2, status = "NEEDS_YOU", store = StoreIds.SAMS_CLUB),
      AccountEntity(3, "Me", 0, null, 2, membershipNumber = "4455667788", createdAt = Instant.EPOCH, ownerPersonId = 1, status = "CARD_ONLY", store = StoreIds.TARGET),
    )
  private val people = mapOf(1L to "Me", 2L to "Sam")
  private val counts = mapOf(1L to MemberReceiptCount(1, 312, LocalDate.of(2024, 3, 2)))
  private val fixed = mutableListOf<Long>()

  private fun setStores(list: List<AccountEntity> = accounts) {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        StoresContent(
          rows = storeRows(list, people, counts, emptySet()),
          suggestions = emptyMap(),
          sharedSessionNote = false,
          snackbar = SnackbarHostState(),
          actions = StoresActions(onFix = { fixed += it.id }),
        )
      }
    }
  }

  private fun stores(name: String) {
    setStores()
    compose.onNodeWithText("Sam's Club needs attention.").assertIsDisplayed()
    compose.onNodeWithText("Needs you").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/stores-$name.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun stores_compact() {
    stores("compact")
    compose.onNodeWithText("Card •••• 7788").assertIsDisplayed()
    assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasText("111122223333")).fetchSemanticsNodes().size)
    compose.onAllNodes(androidx.compose.ui.test.hasText("Fix"))[0].performClick()
    assertEquals(listOf(2L), fixed)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun stores_cover() = stores("cover")

  @Test
  @Config(qualifiers = "w841dp-h701dp-xxhdpi")
  fun stores_expanded() = stores("expanded")

  @Test
  @Config(qualifiers = "w320dp-h400dp-xhdpi")
  fun stores_popup() {
    setStores()
    compose.onNodeWithText("Stores").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/stores-popup.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun stores_empty_offers_add_and_card() {
    setStores(emptyList())
    compose.onNodeWithText("Add a store").assertIsDisplayed()
    compose.onNodeWithText("Just add a card").assertIsDisplayed()
  }

  private var flowState: androidx.compose.runtime.MutableState<Pair<AddStoreState, List<ReviewReceiptRow>>>? = null

  /** Sets the content once, then swaps the state (a compose rule can set content only once per test). */
  private fun setFlow(
    state: AddStoreState,
    review: List<ReviewReceiptRow> = emptyList(),
  ) {
    flowState?.let {
      it.value = state to review
      compose.waitForIdle()
      return
    }
    val holder = androidx.compose.runtime.mutableStateOf(state to review)
    flowState = holder
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        AddStoreContent(
          state = holder.value.first,
          people = listOf(PersonEntity(1, "Me", 0), PersonEntity(2, "Sam", 3)),
          review = holder.value.second,
          unchecked = emptySet(),
          doneName = "Sam's Club",
          doneHasCard = false,
          actions = AddStoreActions(),
        )
      }
    }
  }

  private fun flow(name: String) {
    setFlow(AddStoreState.start(null, 0))
    compose.onNodeWithText("Pick a store").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/add-store-pick-$name.png")
    setFlow(AddStoreState.start(StoreIds.SAMS_CLUB, 0).chooseImport())
    compose.onNodeWithText("Continue to samsclub.com").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/add-store-trust-$name.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun flow_compact() = flow("compact")

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun flow_cover() = flow("cover")

  @Test
  @Config(qualifiers = "w320dp-h400dp-xhdpi")
  fun flow_popup() = flow("popup")

  @Test
  @Config(qualifiers = "w841dp-h701dp-xxhdpi")
  fun flow_expanded() = flow("expanded")

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun what_step_marks_unsupported_import_coming_soon() {
    setFlow(AddStoreState.start(StoreIds.TARGET, 0))
    compose.onNodeWithText("Coming soon").assertIsDisplayed()
    compose.onNodeWithText("Import receipts").assertIsDisplayed()
    setFlow(AddStoreState.start(StoreIds.COSTCO, 0))
    compose.onNodeWithText("Recommended").assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun review_whose_and_done() {
    val trips =
      listOf(
        ReviewReceiptRow(1, LocalDate.of(2026, 12, 20), "SAMPLE CLUB", 4210, "warehouse"),
        ReviewReceiptRow(2, LocalDate.of(2026, 12, 2), "SAMPLE CLUB", 1899, "warehouse"),
      )
    setFlow(AddStoreState.start(StoreIds.SAMS_CLUB, 0).chooseImport().signIn(5).signInResult(true), trips)
    compose.onNodeWithText("Found 2 trips").assertIsDisplayed()
    compose.onNodeWithText("Import 2 trips").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/add-store-review.png")
    setFlow(AddStoreState.start(StorePicker.OTHER, 0).chooseCard().typed("998877665544").previewNext())
    compose.onNodeWithText("Whose card?").assertIsDisplayed()
    compose.onNodeWithText("Save card").assertIsNotEnabled()
    setFlow(AddStoreState.start(StoreIds.SAMS_CLUB, 0).chooseImport().signIn(5).signInResult(true).reviewed())
    compose.onNodeWithText("Sam's Club is set up").assertIsDisplayed()
    compose.onNodeWithText("Add card").assertIsDisplayed()
    compose.onNodeWithText("Add another member").assertIsDisplayed()
  }

  @Test fun every_store_has_its_own_art() {
    (StoreIds.ALL + StorePicker.OTHER).forEach { id ->
      assertEquals(true, com.revanthmukka.pricetrack.ui.common.StoreArtwork.byStore[id]?.glyph != null)
    }
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi-night")
  fun picker_dark() {
    compose.setContent {
      PriceTrackTheme(darkTheme = true) {
        AddStoreContent(
          state = AddStoreState.start(null, 0).copy(store = StoreIds.SAMS_CLUB),
          people = emptyList(),
          review = emptyList(),
          unchecked = emptySet(),
          doneName = "",
          doneHasCard = false,
          actions = AddStoreActions(),
        )
      }
    }
    compose.onNodeWithText("Pick a store").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/add-store-pick-dark.png")
  }
}
