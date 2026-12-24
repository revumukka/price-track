package com.revanthmukka.pricetrack.ui.update

import androidx.test.core.app.ApplicationProvider
import com.revanthmukka.pricetrack.data.update.UpdatePhase
import com.revanthmukka.pricetrack.data.update.UpdatePrefs
import com.revanthmukka.pricetrack.data.update.UpdateUiState
import com.revanthmukka.pricetrack.domain.update.ReleaseParser
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** The one-line update status in Settings, for every state. Synthetic release data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UpdateStatusTest {
  private val res = ApplicationProvider.getApplicationContext<android.content.Context>().resources
  private val now = Instant.parse("2026-12-24T12:00:00Z")
  private val release =
    ReleaseParser.parse(
      """
      {"tag_name": "v2.4.3", "name": "Price Track 2.4.3", "body": "- Faster", "draft": false, "prerelease": false,
       "html_url": "https://github.com/revumukka/price-track/releases/tag/v2.4.3",
       "assets": [{"name": "price-track-2.4.3.apk", "size": 1000, "digest": "sha256:${"a".repeat(64)}",
                   "browser_download_url": "https://github.com/revumukka/price-track/releases/download/v2.4.3/price-track-2.4.3.apk"}]}
      """.trimIndent(),
    )!!

  private fun text(state: UpdateUiState) = updateStatusText(res, updateStatusOf(state, now))

  @Test
  fun `up to date says when it last checked`() {
    val checked = UpdateUiState(currentVersion = "2.4.2", prefs = UpdatePrefs(lastCheckedAt = now.minusSeconds(120)))
    assertEquals("You're up to date (2.4.2), checked 2 min ago", text(checked))
    assertEquals("You're up to date (2.4.2), checked just now", text(checked.copy(prefs = UpdatePrefs(lastCheckedAt = now))))
    assertEquals("You're up to date (2.4.2), checked 3 h ago", text(checked.copy(prefs = UpdatePrefs(lastCheckedAt = now.minusSeconds(3 * 3600)))))
    assertEquals("You're up to date (2.4.2)", text(UpdateUiState(currentVersion = "2.4.2")))
  }

  @Test
  fun `each update phase has its own line`() {
    val base = UpdateUiState(currentVersion = "2.4.2", release = release, available = true)
    assertEquals("2.4.3 is available", text(base))
    assertEquals("2.4.3 downloading 45%", text(base.copy(phase = UpdatePhase.Downloading(450, 1000))))
    assertEquals("2.4.3 checking the download", text(base.copy(phase = UpdatePhase.Verifying)))
    assertEquals("2.4.3 ready", text(base.copy(phase = UpdatePhase.Ready("2.4.3"))))
    assertEquals("2.4.3 installing", text(base.copy(phase = UpdatePhase.Installing)))
    assertEquals("2.4.3 needs install permission", text(base.copy(phase = UpdatePhase.NeedsInstallPermission)))
    assertEquals("Update failed: Couldn't reach GitHub", text(base.copy(phase = UpdatePhase.Failed("Couldn't reach GitHub."))))
    assertEquals("Checking for updates…", text(base.copy(phase = UpdatePhase.Checking)))
  }
}
