package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.MemberDraft
import com.revanthmukka.pricetrack.ui.card.BarcodePage
import com.revanthmukka.pricetrack.ui.deals.DealCard
import com.revanthmukka.pricetrack.ui.members.MemberWizard
import com.revanthmukka.pricetrack.ui.receipts.ReceiptBarcode
import com.revanthmukka.pricetrack.ui.settings.MemberCard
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

/**
 * 2.2.0: the member wizard at phone, Fold cover and 320x400 pop-up sizes, the "Show card" barcode,
 * the receipt barcode and deals with final prices (all numbers are obviously fake).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class MembersLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val saved = mutableListOf<MemberDraft>()
  private val connected = mutableListOf<Long>()

  private fun setWizard(existing: AccountEntity? = null) {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) {
          MemberWizard(
            existing = existing,
            memberCount = 1,
            costcoConnected = false,
            onSave = { draft ->
              saved += draft
              42L
            },
            onConnectCostco = { connected += it },
            onAddAnother = {},
            onClose = {},
          )
        }
      }
    }
  }

  /** Walks the whole flow: name chip, a Costco-looking number, Costco sign-in step, done. */
  private fun walkThrough(shots: String?) {
    compose.onNodeWithText("Who shops with this card?").assertIsDisplayed()
    compose.onNodeWithText("Next").assertIsNotEnabled()
    compose.onNodeWithText("Partner").performClick()
    compose.onNodeWithText("Next").assertIsEnabled()
    shots?.let { compose.onRoot().captureRoboImage("../docs/screenshots/pricetrack-wizard-$it-1.png") }
    compose.onNodeWithText("Next").performClick()

    compose.onNodeWithText("Membership number (optional)").assertIsDisplayed()
    compose.onNodeWithText("Scan your card").assertIsDisplayed()
    compose.onNodeWithText("Membership number").performTextInput("111122223333")
    compose.onNodeWithText("Looks like a Costco card").assertIsDisplayed()
    shots?.let { compose.onRoot().captureRoboImage("../docs/screenshots/pricetrack-wizard-$it-2.png") }
    compose.onNodeWithText("Next").performClick()

    compose.onNodeWithText("Sign in to Costco for Partner").assertIsDisplayed()
    compose.onNodeWithText("Skip for now").assertIsDisplayed()
    shots?.let { compose.onRoot().captureRoboImage("../docs/screenshots/pricetrack-wizard-$it-3.png") }
    compose.onNodeWithText("Skip for now").performClick()

    compose.onNodeWithText("Partner is set up").assertIsDisplayed()
    compose.onNodeWithText("Add another member").assertIsDisplayed()
    assertEquals(listOf(MemberDraft("Partner", MembershipRole.HOUSEHOLD, 1, "111122223333", StoreIds.COSTCO)), saved)
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun wizard_phone() {
    setWizard()
    walkThrough("compact")
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun wizard_fold_cover_screen() {
    setWizard()
    walkThrough(null)
  }

  @Test
  @Config(qualifiers = "w320dp-h400dp-xhdpi")
  fun wizard_small_popup_window() {
    setWizard()
    walkThrough("popup")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun unknown_number_asks_for_the_store_and_skips_costco() {
    setWizard()
    compose.onNodeWithText("Name").performTextInput("Roommate Sam")
    compose.onNodeWithText("Next").performClick()
    compose.onNodeWithText("Membership number").performTextInput("98765")
    compose.onNodeWithText("Next").performClick()
    compose.onNodeWithText("Which store is this card for?").assertIsDisplayed()
    compose.onNodeWithText("Target").performClick()
    compose.onNodeWithText("Roommate Sam is set up").assertIsDisplayed()
    assertEquals(StoreIds.TARGET, saved.single().store)
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun settings_member_card_masks_the_number() {
    val me = AccountEntity(1, "Me", 0, MembershipRole.PRIMARY, 0, membershipNumber = "111122223333", createdAt = Instant.EPOCH)
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) {
          Column(Modifier.padding(Spacing.lg)) {
            MemberCard(me, costcoConnected = false, canMoveUp = false, canMoveDown = true, canRemove = true, {}, {}, {}, {}, {}, {})
          }
        }
      }
    }
    compose.onNodeWithText("Costco · \u2022\u2022\u2022\u2022 3333").assertIsDisplayed()
    compose.onNodeWithText("Costco sign-in: Not connected").assertIsDisplayed()
    compose.onNodeWithText("Show card").assertIsDisplayed()
    assertEquals(0, compose.onAllNodes(androidx.compose.ui.test.hasText("111122223333")).fetchSemanticsNodes().size)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun show_card_barcode_page() {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        BarcodePage(
          value = "111122223333",
          title = "Partner",
          subtitle = "Costco",
          note = "If the register can't scan this, use the store's official app or your physical card.",
        )
      }
    }
    compose.onNodeWithText("1111 2222 3333").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/pricetrack-card.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun receipt_barcode_and_deals_with_final_prices() {
    val today = LocalDate.of(2026, 12, 18)

    fun deal(
      id: Long,
      name: String,
      off: Long,
      regular: Long?,
      final: Long?,
    ) = DealEntity(
      id = id,
      itemNumber = "12345$id",
      itemName = name,
      source = "coupon_book",
      promoType = PromoType.AMOUNT_OFF,
      discountCents = off,
      promoPriceCents = null,
      promoStart = today.minusDays(3),
      promoEnd = today.plusDays(20),
      quantityLimit = if (id == 1L) 2 else null,
      sourceUrl = "",
      notes = "",
      matchMode = MatchMode.EXACT,
      matchKeywords = "",
      dedupKey = "d$id",
      fetchedAt = Instant.EPOCH,
      regularPriceCents = regular,
      finalPriceCents = final,
    )
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) {
          Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            ReceiptBarcode(value = "21000100000002612100001", label = "Receipt barcode", onClick = {})
            DealCard(deal(1, "Sample Stand Mixer", 5000, 34999, 29999), today, paidUnitCents = null, onDelete = {}, onOpen = {})
            DealCard(deal(2, "Sample Paper Towels", 400, null, null), today, paidUnitCents = 2399, onDelete = {}, onOpen = {})
            DealCard(deal(3, "Sample Olive Oil", 300, null, null), today, paidUnitCents = null, onDelete = {}, onOpen = {})
          }
        }
      }
    }
    compose.onNodeWithText("Receipt barcode").assertIsDisplayed()
    compose.onNodeWithText("Final $299.99").assertIsDisplayed()
    compose.onNodeWithText("Final about $19.99").assertIsDisplayed()
    // No book price and never bought: "$3.00 off" with a way to add the shelf price.
    compose.onNodeWithText("Add price").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/pricetrack-deals-final-prices.png")
  }
}
