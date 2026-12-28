package com.revanthmukka.pricetrack.domain.price

import java.time.Duration
import java.time.Instant

/**
 * When the hidden Sam's Club Instant Savings lookup runs: foreground only, about [PER_SESSION]
 * items per app session spaced [SPACING_MS] apart, each item at most once a week, and nothing for
 * [PAUSE] after any human check.
 */
object SamsSavingsPolicy {
  const val PER_SESSION = 10
  const val SPACING_MS = 2_500L
  val CACHE: Duration = Duration.ofDays(7)
  val PAUSE: Duration = Duration.ofHours(24)

  /** The items to look up now, in the given order (newest purchases first). */
  fun plan(
    items: List<String>,
    lastChecked: (String) -> Instant?,
    now: Instant,
    pausedUntil: Instant?,
    foreground: Boolean,
    doneThisSession: Int,
  ): List<String> {
    if (!foreground || (pausedUntil != null && pausedUntil.isAfter(now))) return emptyList()
    val room = (PER_SESSION - doneThisSession).coerceAtLeast(0)
    return items
      .distinct()
      .filter { item -> lastChecked(item)?.let { now.isBefore(it.plus(CACHE)) } != true }
      .take(room)
  }

  fun pausedUntilAfterChallenge(now: Instant): Instant = now.plus(PAUSE)
}
