package com.revanthmukka.pricetrack.domain.refresh

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RefreshPolicyTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun member(
    id: Long,
    connected: Boolean = true,
    startedMinAgo: Long? = null,
    finishedMinAgo: Long? = null,
  ) = MemberRefreshInfo(
    id,
    connected,
    startedMinAgo?.let { now.minusSeconds(it * 60) },
    finishedMinAgo?.let { now.minusSeconds(it * 60) },
  )

  @Test
  fun `a pull while a refresh runs is ignored`() {
    assertNull(RefreshPolicy.plan(RefreshScope.HOME, listOf(member(1)), now, running = true))
  }

  @Test
  fun `each screen runs its own steps`() {
    val members = listOf(member(1), member(2, connected = false))
    val deals = RefreshPolicy.plan(RefreshScope.DEALS, members, now, false)!!
    assertTrue(deals.dealSync && deals.priceLookup && deals.recompute)
    assertEquals(emptyList<Long>(), deals.receiptMembers)
    val home = RefreshPolicy.plan(RefreshScope.HOME, members, now, false)!!
    assertTrue(home.dealSync && home.recompute && !home.priceLookup)
    // Only members that were connected before: never a sign-in prompt for someone who never signed in.
    assertEquals(listOf(1L), home.receiptMembers)
    assertEquals(listOf(1L), RefreshPolicy.plan(RefreshScope.PURCHASES, members, now, false)!!.receiptMembers)
    val history = RefreshPolicy.plan(RefreshScope.HISTORY, members, now, false)!!
    assertTrue(history.recompute && !history.dealSync && history.receiptMembers.isEmpty())
    val receipt = RefreshPolicy.plan(RefreshScope.RECEIPT, listOf(member(1), member(3)), now, false, onlyMember = 3)!!
    assertEquals(listOf(3L), receipt.receiptMembers)
    assertFalse(receipt.dealSync)
    // Home and Settings also check for a newer Price Track.
    assertTrue(home.updateCheck)
    assertFalse(RefreshPolicy.plan(RefreshScope.PURCHASES, members, now, false)!!.updateCheck)
    val settings = RefreshPolicy.plan(RefreshScope.SETTINGS, members, now, false)!!
    assertTrue(settings.updateCheck && !settings.dealSync && settings.receiptMembers.isEmpty())
  }

  @Test
  fun `hidden receipt sync runs once per 10 minutes unless pulled again after it finished`() {
    // Ran 4 minutes ago and finished 3 minutes ago: an automatic refresh waits, a new pull runs.
    val recent = member(1, startedMinAgo = 4, finishedMinAgo = 3)
    assertFalse(RefreshPolicy.memberDue(recent, now, RefreshSource.AUTO))
    assertTrue(RefreshPolicy.memberDue(recent, now, RefreshSource.PULL))
    // Still running (started, not finished): never twice at once.
    assertFalse(RefreshPolicy.memberDue(member(1, startedMinAgo = 2), now, RefreshSource.PULL))
    // Over 10 minutes: due either way; never ran: due.
    assertTrue(RefreshPolicy.memberDue(member(1, startedMinAgo = 11, finishedMinAgo = 10), now, RefreshSource.AUTO))
    assertTrue(RefreshPolicy.memberDue(member(1), now, RefreshSource.AUTO))
    assertFalse(RefreshPolicy.memberDue(member(1, connected = false), now, RefreshSource.PULL))
    val auto = RefreshPolicy.plan(RefreshScope.HOME, listOf(recent, member(2)), now, false, RefreshSource.AUTO)!!
    assertEquals(listOf(2L), auto.receiptMembers)
  }

  @Test
  fun `summary adds up synced members and skips the rest`() {
    val outcomes =
      listOf(
        MemberOutcome.Synced(1, imported = 2, updated = 1, claimed = 1),
        MemberOutcome.SignInNeeded(2),
        MemberOutcome.Synced(3, imported = 0, updated = 0, claimed = 0),
        MemberOutcome.Challenge(4),
      )
    assertEquals(RefreshSummary(receipts = 3, movedToHistory = 1), RefreshPolicy.summary(outcomes))
    assertNull(RefreshPolicy.summary(listOf(MemberOutcome.SignInNeeded(2), MemberOutcome.Failed(5))))
  }
}
