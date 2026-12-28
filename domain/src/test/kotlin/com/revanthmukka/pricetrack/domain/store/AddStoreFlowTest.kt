package com.revanthmukka.pricetrack.domain.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddStoreFlowTest {
  private val now = 1_000L

  @Test fun import_path_from_the_picker_to_done() {
    var s = AddStoreState.start(null, now)
    assertEquals(AddStep.PICK, s.step)
    assertTrue(s.isFirstStep)
    s = s.pick(StoreIds.SAMS_CLUB)
    assertEquals(AddStep.WHAT, s.step)
    assertTrue(s.importSupported)
    s = s.chooseImport()
    assertEquals(AddStep.TRUST, s.step)
    s = s.signIn(7)
    assertEquals(AddStep.SIGN_IN, s.step)
    assertEquals(7L, s.accountId)
    s = s.signInResult(finished = true)
    assertEquals(AddStep.REVIEW, s.step)
    s = s.reviewed()
    assertEquals(AddStep.DONE, s.step)
    assertEquals(1f, s.progress)
  }

  @Test fun leaving_the_store_site_early_goes_back_to_the_trust_step() {
    val s = AddStoreState.start(StoreIds.COSTCO, now).chooseImport().signIn(3).signInResult(finished = false)
    assertEquals(AddStep.TRUST, s.step)
    assertEquals(3L, s.accountId)
  }

  @Test fun stores_without_import_cannot_choose_it() {
    val s = AddStoreState.start(null, now).pick(StoreIds.TARGET)
    assertFalse(s.importSupported)
    assertEquals(s, s.chooseImport())
  }

  @Test fun scan_from_the_picker_always_confirms() {
    val scanned = AddStoreState.start(null, now).scanned("1010 0000 0000 0001 2", "CODE_128")
    assertEquals(AddStep.SCAN_CONFIRM, scanned.step)
    assertEquals(StoreIds.SAMS_CLUB, scanned.guessedStore)
    val yes = scanned.confirmScan(true)
    assertEquals(AddStep.WHAT, yes.step)
    assertEquals(StoreIds.SAMS_CLUB, yes.store)
    // Card only then skips the camera: the number is already known.
    assertEquals(AddStep.CARD_PREVIEW, yes.chooseCard().step)
    val no = scanned.confirmScan(false)
    assertEquals(AddStep.PICK, no.step)
    assertEquals("10100000000000012", no.number)
    // Too short to be a card: ignored.
    assertEquals(AddStep.PICK, AddStoreState.start(null, now).scanned("123", "QR_CODE").step)
  }

  @Test fun unknown_number_asks_which_store() {
    val s = AddStoreState.start(null, now).scanned("99887766", "CODE_128")
    assertNull(s.guessedStore)
    assertEquals(AddStep.PICK, s.confirmScan(true).step)
  }

  @Test fun card_only_path() {
    var s = AddStoreState.start(StoreIds.BEST_BUY, now).chooseCard()
    assertEquals(AddStep.CARD_SCAN, s.step)
    s = s.enterNumber()
    assertEquals(AddStep.CARD_ENTER, s.step)
    assertEquals(s, s.typed("12"))
    s = s.typed("4455 6677 8899")
    assertEquals(AddStep.CARD_PREVIEW, s.step)
    s = s.previewNext()
    assertEquals(AddStep.WHOSE, s.step)
    s = s.saved(11, owner = 2)
    assertEquals(AddStep.DONE, s.step)
    assertEquals(2L, s.ownerPersonId)
  }

  @Test fun just_add_a_card_goes_straight_to_the_camera() {
    val s = AddStoreState.cardOnly(now).pick(StoreIds.TARGET)
    assertEquals(AddStep.CARD_SCAN, s.step)
    assertEquals(AddStep.PICK, s.back()!!.step)
    val scanned = AddStoreState.cardOnly(now).scanned("111122223333", "CODE_128").confirmScan(true)
    assertEquals(AddStep.CARD_PREVIEW, scanned.step)
    assertEquals(StoreIds.COSTCO, scanned.store)
  }

  @Test fun deep_link_skips_the_picker_and_back_closes() {
    val s = AddStoreState.start(StoreIds.SAMS_CLUB, now)
    assertEquals(AddStep.WHAT, s.step)
    assertTrue(s.isFirstStep)
    assertNull(s.back())
    assertEquals(AddStep.WHAT, s.chooseImport().back()!!.step)
  }

  @Test fun fix_reuses_the_same_account() {
    val s = AddStoreState.fix(accountId = 4, store = StoreIds.COSTCO, now = now)
    assertEquals(AddStep.SIGN_IN, s.step)
    assertEquals(4L, s.accountId)
    assertTrue(s.isFirstStep)
    assertNull(s.back())
    assertEquals(AddStep.REVIEW, s.signInResult(true).step)
    assertEquals(AddStep.DONE, s.signInResult(false).step)
  }

  @Test fun back_walks_the_steps() {
    val s = AddStoreState.start(null, now).pick(StoreIds.COSTCO).chooseImport()
    assertEquals(AddStep.WHAT, s.back()!!.step)
    assertEquals(AddStep.PICK, s.back()!!.back()!!.step)
    assertNull(AddStoreState.start(null, now).back())
  }

  @Test fun add_another_member_restarts_the_same_store() {
    val done = AddStoreState.start(StoreIds.COSTCO, now).chooseCard().typed("111122223333").previewNext().saved(5, null)
    val again = done.addAnother(2_000)
    assertEquals(AddStep.WHAT, again.step)
    assertEquals(StoreIds.COSTCO, again.store)
    assertNull(again.accountId)
    assertEquals("", again.number)
  }

  @Test fun monograms_and_search() {
    assertEquals("SC", StorePicker.monogram(StoreIds.SAMS_CLUB, "Sam's Club"))
    assertEquals("BW", StorePicker.monogram(StorePicker.OTHER, "BJ's Wholesale"))
    assertEquals("GY", StorePicker.monogram(StorePicker.OTHER, "Gym"))
    assertEquals(listOf(StoreIds.SAMS_CLUB), StorePicker.filter("sam") { if (it == StoreIds.SAMS_CLUB) "Sam's Club" else it })
    assertEquals(StorePicker.TILES, StorePicker.filter("  ") { it })
  }

  @Test fun chips_and_attention() {
    assertEquals(StoreChip.CARD_ONLY, StoreChips.chip(StoreIds.TARGET, "CONNECTED", true, true, false))
    assertEquals(StoreChip.SYNCING, StoreChips.chip(StoreIds.COSTCO, "NEEDS_YOU", true, false, true))
    assertEquals(StoreChip.NEEDS_YOU, StoreChips.chip(StoreIds.SAMS_CLUB, "NEEDS_YOU", true, false, false))
    assertEquals(StoreChip.CARD_ONLY, StoreChips.chip(StoreIds.COSTCO, "", false, true, false))
    assertEquals(StoreChip.CONNECTED, StoreChips.chip(StoreIds.COSTCO, "", true, true, false))
    assertEquals(StoreChip.NEEDS_SIGN_IN, StoreChips.chip(StoreIds.COSTCO, "", true, false, false))
    assertTrue(StoreChips.needsAttention(StoreChip.SITE_CHANGED))
    assertFalse(StoreChips.needsAttention(StoreChip.SYNCING))
  }
}
