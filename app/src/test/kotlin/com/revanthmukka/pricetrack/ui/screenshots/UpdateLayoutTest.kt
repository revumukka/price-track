package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.data.update.UpdatePhase
import com.revanthmukka.pricetrack.data.update.UpdateUiState
import com.revanthmukka.pricetrack.domain.update.ReleaseParser
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import com.revanthmukka.pricetrack.ui.update.UpdateBanner
import com.revanthmukka.pricetrack.ui.update.UpdateSheetContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** In-app update banner and sheet at compact (cover screen) and expanded (inner screen) sizes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class UpdateLayoutTest {
  @get:Rule val compose = createComposeRule()

  private val release =
    ReleaseParser.parse(
      """
      {"tag_name": "v2.3.1", "name": "Price Track 2.3.1", "draft": false, "prerelease": false,
       "html_url": "https://github.com/revumukka/price-track/releases/tag/v2.3.1",
       "body": "Faster sync and fixes.\n\n## New\n\n- Updates install **inside the app**\n- Show card remembers the last member\n\n## How to update\n\n1. Tap Update now.",
       "assets": [{"name": "price-track-2.3.1.apk", "size": 31812931,
         "digest": "sha256:a3f1c2d4e5b60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00",
         "browser_download_url": "https://github.com/revumukka/price-track/releases/download/v2.3.1/price-track-2.3.1.apk"}]}
      """.trimIndent(),
    )!!

  private fun setSheet(phase: UpdatePhase) {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) {
          UpdateSheetContent(
            state = UpdateUiState(currentVersion = "2.3.0", release = release, available = true, showBanner = true, phase = phase),
            onUpdate = {},
            onCancel = {},
            onLater = {},
            onSkip = {},
            onContinueInstall = {},
            onPermissionExplained = {},
          )
        }
      }
    }
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun banner_on_cover_screen() {
    var opened = 0
    var dismissed = 0
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface(Modifier.fillMaxSize()) {
          Column { UpdateBanner("2.3.1", onOpen = { opened++ }, onDismiss = { dismissed++ }) }
        }
      }
    }
    compose.onNodeWithText("Price Track 2.3.1 is available").assertIsDisplayed()
    compose.onNodeWithText("See what's new").performClick()
    compose.onNodeWithContentDescription("Dismiss update notice").performClick()
    assertEquals(1, opened)
    assertEquals(1, dismissed)
  }

  @Test
  @Config(qualifiers = "w344dp-h882dp-xxhdpi")
  fun sheet_compact_shows_notes_and_choices() {
    setSheet(UpdatePhase.Idle)
    compose.onNodeWithText("You have 2.3.0").assertIsDisplayed()
    compose.onNodeWithText("Updates install inside the app").assertIsDisplayed()
    compose.onNodeWithText("Update now").assertIsDisplayed()
    compose.onNodeWithText("Later").assertIsDisplayed()
    compose.onNodeWithText("Skip this version").assertIsDisplayed()
    compose.onRoot().captureRoboImage("../docs/screenshots/pricetrack-update-sheet.png")
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun sheet_expanded_shows_download_progress_with_cancel() {
    setSheet(UpdatePhase.Downloading(12_000_000, 31_812_931))
    compose.onNodeWithText("Cancel").assertIsDisplayed()
    compose.onNodeWithText("Downloading", substring = true).assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun sheet_explains_the_install_permission_and_errors() {
    setSheet(UpdatePhase.NeedsInstallPermission)
    compose.onNodeWithText("Allow Price Track to install updates").assertIsDisplayed()
    compose.onNodeWithText("Open settings").assertIsDisplayed()
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun sheet_shows_a_rejected_download() {
    setSheet(UpdatePhase.Failed("The download is signed with a different key than this app. It was deleted."))
    compose.onNodeWithText("signed with a different key", substring = true).assertIsDisplayed()
    compose.onNodeWithText("Update now").assertIsDisplayed()
  }
}
