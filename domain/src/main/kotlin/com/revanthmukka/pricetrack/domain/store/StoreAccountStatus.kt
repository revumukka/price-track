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

/** The status chip on a Stores row. */
enum class StoreChip { CONNECTED, SYNCING, NEEDS_SIGN_IN, NEEDS_YOU, CARD_ONLY, SITE_CHANGED }

object StoreChips {
  /**
   * The chip for one store account: Syncing while a sync runs; Card only for stores without a
   * sign-in import; else the saved status, or (older rows without a status) one derived from the last sync.
   */
  fun chip(
    store: String,
    savedStatus: String,
    everSynced: Boolean,
    lastSyncOk: Boolean,
    syncing: Boolean,
  ): StoreChip {
    if (!StoreImport.supported(store)) return StoreChip.CARD_ONLY
    if (syncing) return StoreChip.SYNCING
    return when (StoreAccountStatus.of(savedStatus)) {
      StoreAccountStatus.CONNECTED -> StoreChip.CONNECTED
      StoreAccountStatus.NEEDS_SIGN_IN -> StoreChip.NEEDS_SIGN_IN
      StoreAccountStatus.NEEDS_YOU -> StoreChip.NEEDS_YOU
      StoreAccountStatus.SITE_CHANGED -> StoreChip.SITE_CHANGED
      StoreAccountStatus.CARD_ONLY -> StoreChip.CARD_ONLY
      null ->
        when {
          !everSynced -> StoreChip.CARD_ONLY
          lastSyncOk -> StoreChip.CONNECTED
          else -> StoreChip.NEEDS_SIGN_IN
        }
    }
  }

  fun needsAttention(chip: StoreChip): Boolean = chip == StoreChip.NEEDS_SIGN_IN || chip == StoreChip.NEEDS_YOU || chip == StoreChip.SITE_CHANGED
}
