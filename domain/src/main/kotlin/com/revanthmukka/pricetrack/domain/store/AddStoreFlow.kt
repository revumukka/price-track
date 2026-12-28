package com.revanthmukka.pricetrack.domain.store

import kotlinx.serialization.Serializable

/** Steps of the one "Add a store" flow (onboarding, Stores +, "Connect <store>" links, Fix). */
enum class AddStep {
  PICK,
  SCAN_CONFIRM,
  WHAT,
  TRUST,
  SIGN_IN,
  REVIEW,
  CARD_SCAN,
  CARD_ENTER,
  CARD_PREVIEW,
  WHOSE,
  DONE,
}

/** Stores whose purchase history this release can import by signing in to their website. */
object StoreImport {
  private val SUPPORTED = setOf(StoreIds.COSTCO, StoreIds.SAMS_CLUB)

  fun supported(store: String?): Boolean = store in SUPPORTED

  /** Website shown on the trust step's button ("Continue to samsclub.com"). */
  fun site(store: String?): String =
    when (store) {
      StoreIds.SAMS_CLUB -> "samsclub.com"
      StoreIds.COSTCO -> "costco.com"
      else -> ""
    }
}

/** Store tiles on the pick step, in order. [OTHER] is "Other card". */
object StorePicker {
  const val OTHER = "other"
  val TILES: List<String> =
    listOf(StoreIds.COSTCO, StoreIds.SAMS_CLUB, StoreIds.BEST_BUY, StoreIds.TARGET, StoreIds.HOME_DEPOT, StoreIds.WALMART, StoreIds.AMAZON, OTHER)

  /** Two-letter badge (no logos): "CO", "SC", "BB"... */
  fun monogram(
    store: String,
    displayName: String,
  ): String =
    when (store) {
      StoreIds.COSTCO -> "CO"
      StoreIds.SAMS_CLUB -> "SC"
      StoreIds.BEST_BUY -> "BB"
      StoreIds.TARGET -> "TG"
      StoreIds.HOME_DEPOT -> "HD"
      StoreIds.WALMART -> "WM"
      StoreIds.AMAZON -> "AZ"
      else -> {
        val words = displayName.split(' ', '-').map { it.substringBefore('\'') }.filter { it.isNotBlank() && it.first().isLetterOrDigit() }
        when {
          words.size >= 2 -> "${words[0].first()}${words[1].first()}"
          words.size == 1 -> words[0].take(2)
          else -> "?"
        }.uppercase()
      }
    }

  /** Tiles matching the search text (by name), keeping order. */
  fun filter(
    query: String,
    name: (String) -> String,
  ): List<String> {
    val q = query.trim()
    return if (q.isEmpty()) TILES else TILES.filter { name(it).contains(q, ignoreCase = true) }
  }
}

/**
 * Where the add flow is, saved across rotation, fold/unfold and process death. Pure: every action
 * returns the next state, so the whole flow is unit tested.
 *
 * [accountId] is the store account being filled in (created on the trust or whose step, reused by
 * Fix so a store is never duplicated). [startedAt] marks which trips the review step lists.
 */
@Serializable
data class AddStoreState(
  val step: AddStep = AddStep.PICK,
  val store: String? = null,
  val number: String = "",
  val barcodeFormat: String = "CODE_128",
  val guessedStore: String? = null,
  val accountId: Long? = null,
  val ownerPersonId: Long? = null,
  val importing: Boolean = false,
  /** Started from a store-specific link or Fix: back from the first step closes instead of showing the picker. */
  val skippedPicker: Boolean = false,
  val fix: Boolean = false,
  /** "Just add a card": after the store, straight to the camera. */
  val cardOnly: Boolean = false,
  val startedAt: Long = 0,
) {
  val importSupported: Boolean get() = StoreImport.supported(store)

  /** Determinate progress for the top bar, 0..1. */
  val progress: Float
    get() {
      val path = if (importing) IMPORT_PATH else CARD_PATH
      val index =
        path.indexOf(
          when (step) {
            AddStep.SCAN_CONFIRM -> AddStep.PICK
            AddStep.CARD_ENTER -> AddStep.CARD_SCAN
            else -> step
          },
        )
      return if (index < 0) 0f else (index + 1f) / path.size
    }

  /** Step 1 shows a close (X); later steps show back. */
  val isFirstStep: Boolean
    get() =
      step == AddStep.PICK ||
        (skippedPicker && step == AddStep.WHAT) ||
        (fix && step == AddStep.SIGN_IN) ||
        step == AddStep.DONE

  fun pick(store: String): AddStoreState =
    if (cardOnly) {
      copy(step = if (number.isNotEmpty()) AddStep.CARD_PREVIEW else AddStep.CARD_SCAN, store = store, guessedStore = null)
    } else {
      copy(step = AddStep.WHAT, store = store, guessedStore = null)
    }

  /** A card scanned from the pick step: guess the store and always ask to confirm. */
  fun scanned(
    rawNumber: String,
    format: String,
  ): AddStoreState {
    val digits = MembershipCards.normalize(rawNumber).take(MAX_DIGITS)
    if (digits.length < MIN_DIGITS) return this
    val guess = MembershipCards.detectStore(digits)
    return when (step) {
      AddStep.CARD_SCAN, AddStep.CARD_ENTER -> copy(step = AddStep.CARD_PREVIEW, number = digits, barcodeFormat = format)
      else -> copy(step = AddStep.SCAN_CONFIRM, number = digits, barcodeFormat = format, guessedStore = guess)
    }
  }

  /** "Looks like a Sam's Club card. Right?" Yes keeps the store; No (or no guess) goes to the picker with the number kept. */
  fun confirmScan(yes: Boolean): AddStoreState =
    if (yes && guessedStore != null) {
      copy(step = if (cardOnly) AddStep.CARD_PREVIEW else AddStep.WHAT, store = guessedStore, guessedStore = null)
    } else {
      copy(step = AddStep.PICK, guessedStore = null)
    }

  fun chooseImport(): AddStoreState = if (importSupported) copy(step = AddStep.TRUST, importing = true) else this

  fun chooseCard(): AddStoreState = copy(step = if (number.isNotEmpty()) AddStep.CARD_PREVIEW else AddStep.CARD_SCAN, importing = false)

  fun enterNumber(): AddStoreState = copy(step = AddStep.CARD_ENTER)

  fun typed(rawNumber: String): AddStoreState {
    val digits = MembershipCards.normalize(rawNumber).take(MAX_DIGITS)
    return if (digits.length < MIN_DIGITS) this else copy(step = AddStep.CARD_PREVIEW, number = digits, barcodeFormat = "CODE_128")
  }

  fun previewNext(): AddStoreState = copy(step = AddStep.WHOSE)

  /** The trust step's Continue: the account exists now ([id]), the store's website opens. */
  fun signIn(id: Long): AddStoreState = copy(step = AddStep.SIGN_IN, accountId = id)

  /** Back from the website: [finished] when the import ran, else the trust step again. */
  fun signInResult(finished: Boolean): AddStoreState =
    if (finished) copy(step = AddStep.REVIEW) else copy(step = if (fix) AddStep.DONE else AddStep.TRUST)

  fun reviewed(): AddStoreState = copy(step = AddStep.DONE)

  fun saved(
    id: Long,
    owner: Long?,
  ): AddStoreState = copy(step = AddStep.DONE, accountId = id, ownerPersonId = owner)

  /** Back: the previous step, or null to close the flow. */
  fun back(): AddStoreState? =
    when (step) {
      AddStep.PICK, AddStep.DONE -> null
      AddStep.SCAN_CONFIRM -> copy(step = AddStep.PICK, guessedStore = null)
      AddStep.WHAT -> if (skippedPicker) null else copy(step = AddStep.PICK, store = null)
      AddStep.TRUST -> copy(step = AddStep.WHAT, importing = false)
      AddStep.SIGN_IN -> if (fix) null else copy(step = AddStep.TRUST)
      AddStep.REVIEW -> copy(step = AddStep.DONE)
      AddStep.CARD_SCAN -> copy(step = if (cardOnly) AddStep.PICK else AddStep.WHAT)
      AddStep.CARD_ENTER -> copy(step = AddStep.CARD_SCAN)
      AddStep.CARD_PREVIEW -> copy(step = AddStep.CARD_SCAN)
      AddStep.WHOSE -> copy(step = AddStep.CARD_PREVIEW)
    }

  /** "Add another member": the same store again, fresh. */
  fun addAnother(now: Long): AddStoreState = start(store, now)

  companion object {
    const val MIN_DIGITS = 6
    const val MAX_DIGITS = 20
    private val IMPORT_PATH = listOf(AddStep.PICK, AddStep.WHAT, AddStep.TRUST, AddStep.SIGN_IN, AddStep.REVIEW, AddStep.DONE)
    private val CARD_PATH = listOf(AddStep.PICK, AddStep.WHAT, AddStep.CARD_SCAN, AddStep.CARD_PREVIEW, AddStep.WHOSE, AddStep.DONE)

    /** A new flow: [store] set skips the picker ("Connect Sam's Club"). */
    fun start(
      store: String?,
      now: Long,
    ): AddStoreState =
      if (store.isNullOrBlank()) {
        AddStoreState(startedAt = now)
      } else {
        AddStoreState(step = AddStep.WHAT, store = store, skippedPicker = true, startedAt = now)
      }

    /** Fix: reopen the same account's website; never a new account. */
    fun fix(
      accountId: Long,
      store: String,
      now: Long,
    ): AddStoreState =
      AddStoreState(step = AddStep.SIGN_IN, store = store, accountId = accountId, importing = true, skippedPicker = true, fix = true, startedAt = now)

    /** "Just add a card": the picker, then straight to the camera. */
    fun cardOnly(now: Long): AddStoreState = AddStoreState(startedAt = now, cardOnly = true)
  }
}
