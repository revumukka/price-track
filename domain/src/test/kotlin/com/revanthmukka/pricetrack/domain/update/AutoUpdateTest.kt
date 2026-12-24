package com.revanthmukka.pricetrack.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class AutoUpdateTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun minutesAgo(m: Long) = now.minus(Duration.ofMinutes(m))

  @Test
  fun `opening the app checks when the last check is over 15 minutes old`() {
    assertFalse(UpdateSchedule.shouldCheck(CheckTrigger.APP_RESUME, true, minutesAgo(14), null, now))
    assertTrue(UpdateSchedule.shouldCheck(CheckTrigger.APP_RESUME, true, minutesAgo(15), null, now))
    assertTrue(UpdateSchedule.shouldCheck(CheckTrigger.APP_RESUME, true, null, null, now))
    // Automatic checks off: only a manual check asks.
    assertFalse(UpdateSchedule.shouldCheck(CheckTrigger.APP_RESUME, false, null, null, now))
    assertTrue(UpdateSchedule.shouldCheck(CheckTrigger.MANUAL, false, minutesAgo(0), null, now))
  }

  @Test
  fun `a pull checks unless it just did, and the background worker every 6 hours`() {
    assertTrue(UpdateSchedule.shouldCheck(CheckTrigger.PULL_REFRESH, true, minutesAgo(2), null, now))
    assertFalse(UpdateSchedule.shouldCheck(CheckTrigger.PULL_REFRESH, true, now.minusSeconds(20), null, now))
    assertTrue(UpdateSchedule.shouldCheck(CheckTrigger.BACKGROUND, true, minutesAgo(1), null, now))
    assertEquals(Duration.ofHours(6), UpdateSchedule.BACKGROUND_INTERVAL)
  }

  @Test
  fun `the rate limit backoff still holds`() {
    val until = now.plusSeconds(600)
    assertFalse(UpdateSchedule.shouldCheck(CheckTrigger.APP_RESUME, true, minutesAgo(60), until, now))
    assertFalse(UpdateSchedule.shouldCheck(CheckTrigger.PULL_REFRESH, true, minutesAgo(60), until, now))
    assertFalse(UpdateSchedule.shouldCheck(CheckTrigger.BACKGROUND, true, minutesAgo(60), until, now))
  }

  private val base =
    AutoInstallInput(
      autoInstall = true,
      wifiOnly = false,
      onUnmetered = false,
      offered = true,
      installerIsSelf = true,
      sdkInt = 34,
      canRequestInstalls = true,
      appInForeground = false,
    )

  @Test
  fun `downloads on any network by default, waits for wifi only when asked`() {
    assertEquals(AutoStep.DOWNLOAD, AutoInstallPolicy.beforeDownload(base))
    assertEquals(AutoStep.WAIT_FOR_WIFI, AutoInstallPolicy.beforeDownload(base.copy(wifiOnly = true)))
    assertEquals(AutoStep.DOWNLOAD, AutoInstallPolicy.beforeDownload(base.copy(wifiOnly = true, onUnmetered = true)))
    assertEquals(AutoStep.NONE, AutoInstallPolicy.beforeDownload(base.copy(autoInstall = false)))
    assertEquals(AutoStep.NONE, AutoInstallPolicy.beforeDownload(base.copy(offered = false)))
  }

  @Test
  fun `installs silently as installer of record, otherwise through a notification`() {
    assertEquals(InstallRoute.InstallNow(expectSilent = true), AutoInstallPolicy.afterVerified(base))
    // Installed by Komi Store or a browser: Android asks, so the confirmation goes into a notification.
    assertEquals(InstallRoute.InstallNow(expectSilent = false), AutoInstallPolicy.afterVerified(base.copy(installerIsSelf = false)))
    assertEquals(ConfirmRoute.NOTIFY, AutoInstallPolicy.onUserActionRequired(automatic = true))
    assertEquals(ConfirmRoute.SHOW_NOW, AutoInstallPolicy.onUserActionRequired(automatic = false))
    // Before Android 12 there is no silent self-update.
    assertEquals(InstallRoute.InstallNow(expectSilent = false), AutoInstallPolicy.afterVerified(base.copy(sdkInt = 30)))
  }

  @Test
  fun `never interrupts an open app and asks for the install permission by notification`() {
    assertEquals(InstallRoute.WaitForBackground, AutoInstallPolicy.afterVerified(base.copy(appInForeground = true)))
    assertEquals(InstallRoute.NotifyNeedsPermission, AutoInstallPolicy.afterVerified(base.copy(canRequestInstalls = false)))
  }
}
