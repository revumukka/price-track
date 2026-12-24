package com.revanthmukka.pricetrack.domain.price

import java.time.Duration
import java.time.Instant

/** A Costco deal that can get its price from costco.com. */
data class PriceCandidate(
  val dealId: Long,
  val itemNumber: String,
  /** Last costco.com lookup (found or not found), or null when never looked up. */
  val checkedAt: Instant?,
  /** costco.com already gave a price for it. */
  val hasPrice: Boolean,
  val discountCents: Long? = null,
)

/** What asked for a costco.com price lookup. */
enum class PriceTrigger {
  /** The app came to the foreground (opened or resumed). */
  APP_FOREGROUND,

  /** The Deals tab was shown. */
  DEALS_SHOWN,

  /** A Costco receipt sync or a deal sync just finished. */
  SYNC_FINISHED,

  /** The user picked "Refresh Costco.com prices". */
  MANUAL_REFRESH,
}

/** The decision for one trigger: the items to look up now, or why nothing runs. */
data class PricePlan(
  val items: List<PriceCandidate>,
  val outcome: Outcome,
) {
  enum class Outcome { RUN, BACKGROUND, BUSY, PAUSED, BATCH_USED, NOTHING_DUE }

  val runs: Boolean get() = outcome == Outcome.RUN
}

/**
 * When the app looks up costco.com prices on its own, in a hidden page of the app's own browser:
 *  - only while the app is in the foreground (never from background work);
 *  - at most [MAX_PER_SESSION] items per foreground session, [SPACING] apart;
 *  - each item at most once a week ([CACHE]), "not on costco.com" included;
 *  - after a challenge, queue, Access Denied or sign-in wall: nothing for [PAUSE], unless the user
 *    continues in the visible page (a lookup that gets through there clears the pause);
 *  - "Refresh Costco.com prices" also retries items without a price that were checked this week,
 *    starts a new batch of up to [MAX_PER_SESSION], and still respects the pause.
 */
object AutoPricePolicy {
  const val MAX_PER_SESSION = 10
  val SPACING: Duration = Duration.ofMillis(2_500)
  val CACHE: Duration = Duration.ofDays(7)
  val PAUSE: Duration = Duration.ofHours(24)

  fun isPaused(
    pausedUntil: Instant?,
    now: Instant,
  ): Boolean = pausedUntil != null && now.isBefore(pausedUntil)

  /** Never looked up, looked up a week ago or more, or (manual refresh) still without a price. */
  fun isDue(
    c: PriceCandidate,
    now: Instant,
    manual: Boolean = false,
  ): Boolean {
    val checked = c.checkedAt ?: return true
    if (!checked.isAfter(now.minus(CACHE))) return true
    return manual && !c.hasPrice
  }

  fun plan(
    candidates: List<PriceCandidate>,
    trigger: PriceTrigger,
    now: Instant,
    foreground: Boolean,
    pausedUntil: Instant?,
    lookedUpThisSession: Int,
    busy: Boolean = false,
  ): PricePlan {
    val manual = trigger == PriceTrigger.MANUAL_REFRESH
    val outcome =
      when {
        !foreground -> PricePlan.Outcome.BACKGROUND
        busy -> PricePlan.Outcome.BUSY
        isPaused(pausedUntil, now) -> PricePlan.Outcome.PAUSED
        !manual && lookedUpThisSession >= MAX_PER_SESSION -> PricePlan.Outcome.BATCH_USED
        else -> null
      }
    if (outcome != null) return PricePlan(emptyList(), outcome)
    val budget = if (manual) MAX_PER_SESSION else MAX_PER_SESSION - lookedUpThisSession
    val due =
      candidates
        .filter { isDue(it, now, manual) }
        .distinctBy { it.dealId }
        // Never looked up first, then the ones still without a price, then the oldest lookups.
        .sortedWith(compareBy<PriceCandidate>({ it.checkedAt != null }, { it.hasPrice }, { it.checkedAt ?: Instant.MIN }))
        .take(budget)
    return PricePlan(due, if (due.isEmpty()) PricePlan.Outcome.NOTHING_DUE else PricePlan.Outcome.RUN)
  }

  /** Wait before the item at [index] of a batch: none for the first, [SPACING] for the rest. */
  fun delayBefore(index: Int): Duration = if (index <= 0) Duration.ZERO else SPACING

  /** A challenge pauses automatic lookups for [PAUSE]. */
  fun pausedUntilAfterChallenge(now: Instant): Instant = now.plus(PAUSE)

  /** In the visible page, a lookup that gets through clears the pause; a challenge there keeps it. */
  fun pausedUntilAfterVisibleLookup(
    pausedUntil: Instant?,
    challenge: Boolean,
  ): Instant? = if (challenge) pausedUntil else null
}
