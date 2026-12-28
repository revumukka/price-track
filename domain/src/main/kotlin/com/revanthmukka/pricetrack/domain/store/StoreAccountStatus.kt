package com.revanthmukka.pricetrack.domain.store

/**
 * Saved status of one store account (a store sign-in and/or card). "Syncing" is not saved: it is
 * shown while a sync runs. Stored by [name] in store_accounts.status.
 */
enum class StoreAccountStatus {
  /** The last sync worked. */
  CONNECTED,

  /** Signed out, or the site asked for the password again. */
  NEEDS_SIGN_IN,

  /** The site showed a human check (press and hold, captcha, queue): the user must continue it. */
  NEEDS_YOU,

  /** No sign-in: just a card (barcode) for this store. */
  CARD_ONLY,

  /** Signed in, but the site's pages or data changed and the import could not read them. */
  SITE_CHANGED,
  ;

  /** Statuses that put the store in the "needs attention" banner. */
  val needsAttention: Boolean get() = this == NEEDS_SIGN_IN || this == NEEDS_YOU || this == SITE_CHANGED

  companion object {
    fun of(raw: String?): StoreAccountStatus? = entries.firstOrNull { it.name == raw }
  }
}
