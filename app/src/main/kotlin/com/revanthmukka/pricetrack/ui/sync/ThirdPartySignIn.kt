package com.revanthmukka.pricetrack.ui.sync

/**
 * "Sign in with Google / Apple" does not work for store sign-ins inside the app's WebView (and the
 * store accounts here use email and password), so those pages are never opened in a store WebView.
 * Pass [blocks] to createCostcoWebView's interceptNavigation and tell the user to use email and
 * password for this store instead.
 */
object ThirdPartySignIn {
  private val HOSTS = listOf("accounts.google.com", "appleid.apple.com")

  fun blocks(host: String?): Boolean {
    val h = host?.lowercase()?.trimEnd('.') ?: return false
    return HOSTS.any { h == it || h.endsWith(".$it") }
  }
}
