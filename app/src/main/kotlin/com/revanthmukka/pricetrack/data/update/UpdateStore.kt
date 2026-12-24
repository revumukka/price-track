package com.revanthmukka.pricetrack.data.update

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** What the updater remembers between runs. The cached JSON lets an unchanged (304) response cost nothing. */
data class UpdatePrefs(
  val autoCheck: Boolean = true,
  val wifiOnly: Boolean = false,
  val lastCheckedAt: Instant? = null,
  val backoffUntil: Instant? = null,
  val etag: String = "",
  val releaseJson: String = "",
  val skippedVersion: String? = null,
  val dismissedVersion: String? = null,
  val notifiedVersion: String? = null,
  val explainedInstallPermission: Boolean = false,
  /** Download, verify and install new versions on their own (default on). */
  val autoInstall: Boolean = true,
  /** versionCode seen on the last open, for "Updated to 2.4.2" once after an update. 0 = never opened. */
  val lastSeenVersionCode: Long = 0,
  /** For Copy update diagnostics. */
  val lastEtagHit: String = "",
  val lastError: String = "",
  val lastInstallNeededUserAction: Boolean = false,
  /** The last install was started by Price Track's own updater (so the next open can say "Updated"). */
  val installedByUpdater: Boolean = false,
)

@Singleton
class UpdateStore
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    private val prefs get() = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val flow: StateFlow<UpdatePrefs> = state.asStateFlow()

    fun current(): UpdatePrefs = state.value

    fun update(transform: (UpdatePrefs) -> UpdatePrefs) {
      synchronized(this) {
        val next = transform(state.value)
        write(next)
        state.value = next
      }
    }

    private fun read(): UpdatePrefs {
      val p = prefs
      return UpdatePrefs(
        autoCheck = p.getBoolean(K_AUTO, true),
        wifiOnly = p.getBoolean(K_WIFI, false),
        lastCheckedAt = p.getLong(K_LAST, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli),
        backoffUntil = p.getLong(K_BACKOFF, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli),
        etag = p.getString(K_ETAG, "").orEmpty(),
        releaseJson = p.getString(K_JSON, "").orEmpty(),
        skippedVersion = p.getString(K_SKIPPED, null),
        dismissedVersion = p.getString(K_DISMISSED, null),
        notifiedVersion = p.getString(K_NOTIFIED, null),
        explainedInstallPermission = p.getBoolean(K_EXPLAINED, false),
        autoInstall = p.getBoolean(K_AUTO_INSTALL, true),
        lastSeenVersionCode = p.getLong(K_SEEN, 0),
        lastEtagHit = p.getString(K_ETAG_HIT, "").orEmpty(),
        lastError = p.getString(K_ERROR, "").orEmpty(),
        lastInstallNeededUserAction = p.getBoolean(K_USER_ACTION, false),
        installedByUpdater = p.getBoolean(K_BY_UPDATER, false),
      )
    }

    private fun write(u: UpdatePrefs) {
      prefs.edit {
        putBoolean(K_AUTO, u.autoCheck)
        putBoolean(K_WIFI, u.wifiOnly)
        putLong(K_LAST, u.lastCheckedAt?.toEpochMilli() ?: 0)
        putLong(K_BACKOFF, u.backoffUntil?.toEpochMilli() ?: 0)
        putString(K_ETAG, u.etag)
        putString(K_JSON, u.releaseJson)
        putString(K_SKIPPED, u.skippedVersion)
        putString(K_DISMISSED, u.dismissedVersion)
        putString(K_NOTIFIED, u.notifiedVersion)
        putBoolean(K_EXPLAINED, u.explainedInstallPermission)
        putBoolean(K_AUTO_INSTALL, u.autoInstall)
        putLong(K_SEEN, u.lastSeenVersionCode)
        putString(K_ETAG_HIT, u.lastEtagHit)
        putString(K_ERROR, u.lastError)
        putBoolean(K_USER_ACTION, u.lastInstallNeededUserAction)
        putBoolean(K_BY_UPDATER, u.installedByUpdater)
      }
    }

    private companion object {
      const val NAME = "app_updates"
      const val K_AUTO = "auto_check"
      const val K_WIFI = "wifi_only"
      const val K_LAST = "last_checked"
      const val K_BACKOFF = "backoff_until"
      const val K_ETAG = "etag"
      const val K_JSON = "release_json"
      const val K_SKIPPED = "skipped_version"
      const val K_DISMISSED = "dismissed_version"
      const val K_NOTIFIED = "notified_version"
      const val K_EXPLAINED = "explained_install_permission"
      const val K_AUTO_INSTALL = "auto_install"
      const val K_SEEN = "last_seen_version_code"
      const val K_ETAG_HIT = "last_etag_hit"
      const val K_ERROR = "last_error"
      const val K_USER_ACTION = "last_install_needed_user_action"
      const val K_BY_UPDATER = "installed_by_updater"
    }
  }
