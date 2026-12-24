package com.revanthmukka.pricetrack.domain.update

import java.time.Duration
import java.time.Instant

/** What asks for an update check. */
enum class CheckTrigger { APP_RESUME, PULL_REFRESH, BACKGROUND, MANUAL }

/** When to ask GitHub for the latest release. Pure so the timing rules are unit tested. */
object UpdateSchedule {
  /** Opening or returning to the app checks when the last check is older than this (ETag makes it cheap). */
  val RESUME_MIN_AGE: Duration = Duration.ofMinutes(15)

  /** A pull to refresh checks again unless it just did. */
  val PULL_MIN_AGE: Duration = Duration.ofMinutes(1)

  /** The background worker's period. */
  val BACKGROUND_INTERVAL: Duration = Duration.ofHours(6)

  fun shouldCheck(
    trigger: CheckTrigger,
    autoCheck: Boolean,
    lastChecked: Instant?,
    backoffUntil: Instant?,
    now: Instant,
  ): Boolean {
    // A manual check always asks (it reports the rate-limit wait itself).
    if (trigger == CheckTrigger.MANUAL) return true
    if (!autoCheck) return false
    if (backoffUntil != null && now.isBefore(backoffUntil)) return false
    val minAge =
      when (trigger) {
        CheckTrigger.APP_RESUME -> RESUME_MIN_AGE
        CheckTrigger.PULL_REFRESH -> PULL_MIN_AGE
        else -> Duration.ZERO // the worker's own period spaces background checks
      }
    return lastChecked == null || Duration.between(lastChecked, now) >= minAge
  }
}

/** Whether to download a found update on its own. */
enum class AutoStep { NONE, WAIT_FOR_WIFI, DOWNLOAD }

/** What to do with a downloaded and verified update. */
sealed interface InstallRoute {
  /** The app is open: never interrupt; a small "Update ready, Restart" banner waits for the user. */
  data object WaitForBackground : InstallRoute

  /**
   * Commit the install session now. [expectSilent] when Android 12+ lets Price Track update itself
   * without asking (it's the installer of record). If Android still asks, the confirmation goes into
   * a notification ("Tap to install") instead of popping up.
   */
  data class InstallNow(
    val expectSilent: Boolean,
  ) : InstallRoute

  /** "Install unknown apps" isn't allowed yet: a notification opens the app to ask once. */
  data object NotifyNeedsPermission : InstallRoute
}

/** What happens when Android says an install needs the user's confirmation. */
enum class ConfirmRoute { SHOW_NOW, NOTIFY }

data class AutoInstallInput(
  val autoInstall: Boolean,
  val wifiOnly: Boolean,
  val onUnmetered: Boolean,
  /** A newer release that wasn't skipped. */
  val offered: Boolean,
  val installerIsSelf: Boolean,
  val sdkInt: Int,
  val canRequestInstalls: Boolean,
  val appInForeground: Boolean,
)

/** The automatic update decision tree. Pure, so every branch is unit tested. */
object AutoInstallPolicy {
  /** Android 12 (S): USER_ACTION_NOT_REQUIRED works for the installer of record. */
  private const val SILENT_MIN_SDK = 31

  fun beforeDownload(i: AutoInstallInput): AutoStep =
    when {
      !i.autoInstall || !i.offered -> AutoStep.NONE
      i.wifiOnly && !i.onUnmetered -> AutoStep.WAIT_FOR_WIFI
      else -> AutoStep.DOWNLOAD
    }

  fun afterVerified(i: AutoInstallInput): InstallRoute =
    when {
      i.appInForeground -> InstallRoute.WaitForBackground
      !i.canRequestInstalls -> InstallRoute.NotifyNeedsPermission
      else -> InstallRoute.InstallNow(expectSilent = i.installerIsSelf && i.sdkInt >= SILENT_MIN_SDK)
    }

  /** An automatic install never pops a dialog over whatever the user is doing. */
  fun onUserActionRequired(automatic: Boolean): ConfirmRoute = if (automatic) ConfirmRoute.NOTIFY else ConfirmRoute.SHOW_NOW
}
