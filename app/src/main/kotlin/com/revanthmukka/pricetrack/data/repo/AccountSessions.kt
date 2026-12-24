package com.revanthmukka.pricetrack.data.repo

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.core.content.edit
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.revanthmukka.pricetrack.data.db.AccountEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One isolated costco.com session per account using the WebView Multi-Profile API (separate cookies,
 * localStorage and cache per profile, so every member can stay signed in). On WebView builds without
 * MULTI_PROFILE there is one shared session: it is cleared whenever the user switches accounts.
 */
@Singleton
class AccountSessions
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Each branch below checks the feature inline (not via this property) so Lint can verify the guard.
    val isolated: Boolean get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** Account whose cookies currently live in the shared (non-isolated) session, if any. */
    @Volatile private var sharedSessionOwner: Long? = null

    /** Account whose cookies are in the shared session (only meaningful when not [isolated]). */
    val sharedOwner: Long? get() = sharedSessionOwner

    private companion object {
      const val PREFS = "webview_profiles"
      const val KEY_PENDING = "pending_delete"
    }

    /**
     * The Primary account (id 1) keeps WebView's default profile, so a costco.com sign-in from
     * 1.0.x survives the upgrade. Every other account gets its own isolated profile "acct-<id>".
     */
    fun profileName(accountId: Long): String =
      if (accountId == AccountEntity.DEFAULT_ID) Profile.DEFAULT_PROFILE_NAME else "acct-$accountId"

    /**
     * Attaches [webView] to the account's session. Must be called right after the WebView is
     * created, before it loads anything. Returns true when the shared session was cleared.
     */
    fun attach(
      webView: WebView,
      accountId: Long,
    ): Boolean {
      if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        ProfileStore.getInstance().getOrCreateProfile(profileName(accountId))
        WebViewCompat.setProfile(webView, profileName(accountId))
        return false
      }
      val previous = sharedSessionOwner
      sharedSessionOwner = accountId
      if (previous != null && previous != accountId) {
        clearShared()
        return true
      }
      return false
    }

    fun cookieManager(accountId: Long): CookieManager =
      if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        ProfileStore.getInstance().getOrCreateProfile(profileName(accountId)).cookieManager
      } else {
        CookieManager.getInstance()
      }

    /** Signs the account out: clears its cookies and web storage (only its own when isolated). */
    fun clear(accountId: Long) {
      if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        val profile = ProfileStore.getInstance().getProfile(profileName(accountId)) ?: return
        profile.cookieManager.removeAllCookies(null)
        profile.cookieManager.flush()
        profile.webStorage.deleteAllData()
      } else if (sharedSessionOwner == null || sharedSessionOwner == accountId) {
        clearShared()
        sharedSessionOwner = null
      }
    }

    /**
     * Deletes the account's profile entirely (signed out or removed). Safe to call when no WebView uses
     * it. The default profile (Primary) cannot be deleted, so it is cleared instead.
     */
    fun delete(accountId: Long) {
      if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        runCatching { clear(accountId) }
        val name = profileName(accountId)
        if (name == Profile.DEFAULT_PROFILE_NAME) return
        // WebView refuses to delete a profile that was used in this process. Its cookies and storage
        // are already cleared; the empty profile is deleted on the next app start instead.
        val deleted = runCatching { ProfileStore.getInstance().deleteProfile(name) }.getOrDefault(false)
        if (!deleted) prefs.edit { putStringSet(KEY_PENDING, pending() + name) }
      } else {
        clear(accountId)
      }
    }

    private fun pending(): Set<String> = prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty()

    /**
     * Deletes profiles whose deletion was deferred. Call on the main thread at app start, before any
     * WebView exists. Does nothing (and does not load WebView) when nothing is pending.
     */
    fun purgePendingDeletes() {
      val names = pending()
      if (names.isEmpty() || !WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
      val store = ProfileStore.getInstance()
      val left = names.filterNot { name -> runCatching { store.deleteProfile(name) || store.getProfile(name) == null }.getOrDefault(false) }
      prefs.edit { putStringSet(KEY_PENDING, left.toSet()) }
    }

    private fun clearShared() {
      CookieManager.getInstance().removeAllCookies(null)
      CookieManager.getInstance().flush()
      WebStorage.getInstance().deleteAllData()
    }
  }
