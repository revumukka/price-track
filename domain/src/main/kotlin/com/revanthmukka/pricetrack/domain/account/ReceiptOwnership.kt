package com.revanthmukka.pricetrack.domain.account

/** What is already stored for a receipt with the same barcode / transaction identity. */
data class StoredReceiptOwner(
  val receiptId: Long,
  val accountId: Long,
  val alsoSeenIn: Set<Long>,
)

data class AccountIdentity(
  val accountId: Long,
  /** Membership number the user entered or the importer learned for this login (blank if unknown). */
  val membershipNumber: String,
)

sealed interface OwnershipDecision {
  /** New receipt: store it under [accountId]. */
  data class Insert(
    val accountId: Long,
  ) : OwnershipDecision

  /** Same receipt already stored for the same account: nothing to do. */
  data object Duplicate : OwnershipDecision

  /** Same receipt seen from another login: keep one row and record where else it was seen. */
  data class Merge(
    val receiptId: Long,
    val ownerAccountId: Long,
    val alsoSeenIn: Set<Long>,
  ) : OwnershipDecision
}

/**
 * Cross-account de-duplication. A household's receipts can appear under both members' logins,
 * so one receipt must stay one row. The owner is the account whose membership card matches the
 * receipt's card (when both are known); otherwise the first account that imported it keeps it.
 */
object ReceiptOwnership {
  fun decide(
    stored: StoredReceiptOwner?,
    incoming: AccountIdentity,
    receiptMembership: String,
    accounts: Map<Long, AccountIdentity>,
  ): OwnershipDecision {
    if (stored == null) return OwnershipDecision.Insert(incoming.accountId)
    if (stored.accountId == incoming.accountId) return OwnershipDecision.Duplicate

    val storedOwner = accounts[stored.accountId]
    val incomingMatches = cardsMatch(receiptMembership, incoming.membershipNumber)
    val storedMatches = storedOwner != null && cardsMatch(receiptMembership, storedOwner.membershipNumber)
    val owner = if (incomingMatches && !storedMatches) incoming.accountId else stored.accountId
    val seen = (stored.alsoSeenIn + stored.accountId + incoming.accountId) - owner
    if (owner == stored.accountId && seen == stored.alsoSeenIn) return OwnershipDecision.Duplicate
    return OwnershipDecision.Merge(stored.receiptId, owner, seen)
  }

  /**
   * Compares card numbers by digits only. A short value (e.g. the last 4 digits a user typed) matches
   * the end of the full number.
   */
  fun cardsMatch(
    receiptCard: String,
    accountCard: String,
  ): Boolean {
    val a = receiptCard.filter(Char::isDigit)
    val b = accountCard.filter(Char::isDigit)
    if (a.length < 4 || b.length < 4) return false
    return if (a.length >= b.length) a.endsWith(b) else b.endsWith(a)
  }

  fun encodeSeen(ids: Set<Long>): String = ids.sorted().joinToString(",")

  fun decodeSeen(raw: String): Set<Long> = raw.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet()
}
