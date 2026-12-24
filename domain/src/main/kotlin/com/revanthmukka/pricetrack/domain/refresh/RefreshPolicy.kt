package com.revanthmukka.pricetrack.domain.refresh

import java.time.Duration
import java.time.Instant

/** What a pull-to-refresh refreshes. */
enum class RefreshScope { DEALS, HOME, PURCHASES, HISTORY, RECEIPT, SETTINGS }

/** A pull by the user, or an automatic refresh the app started itself. */
enum class RefreshSource { PULL, AUTO }

/** A Costco member, as far as a hidden receipt sync is concerned. */
data class MemberRefreshInfo(
  val id: Long,
  /** Synced successfully before, so its costco.com session may still be valid. */
  val connected: Boolean,
  val lastHiddenStartedAt: Instant? = null,
  val lastHiddenFinishedAt: Instant? = null,
)

/** The steps one refresh runs, in order. */
data class RefreshPlan(
  val dealSync: Boolean,
  val priceLookup: Boolean,
  val recompute: Boolean,
  /** Members whose receipts sync in the hidden page, receipts first on Purchases. */
  val receiptMembers: List<Long>,
  /** Ask GitHub for a newer Price Track (Home and Settings). */
  val updateCheck: Boolean = false,
)

/** How one member's hidden receipt sync ended. */
sealed interface MemberOutcome {
  val memberId: Long

  data class Synced(
    override val memberId: Long,
    val imported: Int,
    val updated: Int,
    val claimed: Int,
  ) : MemberOutcome

  /** The costco.com session expired: the user signs in on the visible page. */
  data class SignInNeeded(
    override val memberId: Long,
  ) : MemberOutcome

  /** A challenge, queue or wall: stopped, never answered. */
  data class Challenge(
    override val memberId: Long,
  ) : MemberOutcome

  data class Failed(
    override val memberId: Long,
  ) : MemberOutcome
}

/** Counts for the one-line summary after a refresh ("Updated 3 receipts. Moved 1 to History."). */
data class RefreshSummary(
  val receipts: Int,
  val movedToHistory: Int,
)

object RefreshPolicy {
  /** A member's hidden receipt sync runs at most this often, unless the user pulls again after it finished. */
  val HIDDEN_RECEIPT_COOLDOWN: Duration = Duration.ofMinutes(10)

  /** Null when a refresh is already running: the pull is ignored (the indicator already shows). */
  fun plan(
    scope: RefreshScope,
    members: List<MemberRefreshInfo>,
    now: Instant,
    running: Boolean,
    source: RefreshSource = RefreshSource.PULL,
    onlyMember: Long? = null,
  ): RefreshPlan? {
    if (running) return null
    val due = { m: MemberRefreshInfo -> memberDue(m, now, source) }
    return when (scope) {
      RefreshScope.DEALS -> RefreshPlan(dealSync = true, priceLookup = true, recompute = true, receiptMembers = emptyList())
      RefreshScope.HOME, RefreshScope.PURCHASES ->
        RefreshPlan(
          dealSync = true,
          priceLookup = false,
          recompute = true,
          receiptMembers = members.filter(due).map { it.id },
          updateCheck = scope == RefreshScope.HOME,
        )
      RefreshScope.SETTINGS -> RefreshPlan(dealSync = false, priceLookup = false, recompute = false, receiptMembers = emptyList(), updateCheck = true)
      RefreshScope.HISTORY -> RefreshPlan(dealSync = false, priceLookup = false, recompute = true, receiptMembers = emptyList())
      RefreshScope.RECEIPT ->
        RefreshPlan(
          dealSync = false,
          priceLookup = false,
          recompute = true,
          receiptMembers = members.filter { it.id == onlyMember }.filter(due).map { it.id },
        )
    }
  }

  /**
   * A connected member syncs when it never ran, ran over [HIDDEN_RECEIPT_COOLDOWN] ago, or (for a pull)
   * when the last run already finished: pulling again after it finishes always runs it again.
   */
  fun memberDue(
    m: MemberRefreshInfo,
    now: Instant,
    source: RefreshSource,
  ): Boolean {
    if (!m.connected) return false
    val started = m.lastHiddenStartedAt ?: return true
    if (Duration.between(started, now) >= HIDDEN_RECEIPT_COOLDOWN) return true
    val finished = m.lastHiddenFinishedAt ?: return false // still running
    return source == RefreshSource.PULL && !finished.isBefore(started) && now.isAfter(finished)
  }

  /** Null when no member synced (nothing to sum up). */
  fun summary(outcomes: List<MemberOutcome>): RefreshSummary? {
    val synced = outcomes.filterIsInstance<MemberOutcome.Synced>()
    if (synced.isEmpty()) return null
    return RefreshSummary(synced.sumOf { it.imported + it.updated }, synced.sumOf { it.claimed })
  }
}
