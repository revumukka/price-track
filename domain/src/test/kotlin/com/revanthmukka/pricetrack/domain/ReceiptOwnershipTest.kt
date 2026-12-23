package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.account.AccountIdentity
import com.revanthmukka.pricetrack.domain.account.OwnershipDecision
import com.revanthmukka.pricetrack.domain.account.ReceiptOwnership
import com.revanthmukka.pricetrack.domain.account.StoredReceiptOwner
import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReceiptOwnershipTest {
  private val primary = AccountIdentity(1, "111122223333")
  private val household = AccountIdentity(2, "444455556666")
  private val unknownCards = mapOf(1L to AccountIdentity(1, ""), 2L to AccountIdentity(2, ""))
  private val knownCards = mapOf(1L to primary, 2L to household)

  @Test
  fun `new receipt is inserted for the importing account`() {
    assertEquals(OwnershipDecision.Insert(2), ReceiptOwnership.decide(null, household, "", knownCards))
  }

  @Test
  fun `same account re-import is a duplicate`() {
    val stored = StoredReceiptOwner(10, 1, emptySet())
    assertEquals(OwnershipDecision.Duplicate, ReceiptOwnership.decide(stored, primary, "", knownCards))
  }

  @Test
  fun `first importer keeps the receipt when cards are unknown and the other login is recorded`() {
    val stored = StoredReceiptOwner(10, 1, emptySet())
    val decision = ReceiptOwnership.decide(stored, AccountIdentity(2, ""), "", unknownCards)
    assertEquals(OwnershipDecision.Merge(10, 1, setOf(2)), decision)
    // Seeing it again from the same second login changes nothing
    val again = ReceiptOwnership.decide(StoredReceiptOwner(10, 1, setOf(2)), AccountIdentity(2, ""), "", unknownCards)
    assertEquals(OwnershipDecision.Duplicate, again)
  }

  @Test
  fun `matching membership card moves ownership to the right member`() {
    val stored = StoredReceiptOwner(10, 1, emptySet())
    val decision = ReceiptOwnership.decide(stored, household, "444455556666", knownCards)
    assertEquals(OwnershipDecision.Merge(10, 2, setOf(1)), decision)
  }

  @Test
  fun `card owned by the stored account keeps it`() {
    val stored = StoredReceiptOwner(10, 1, emptySet())
    val decision = ReceiptOwnership.decide(stored, household, "111122223333", knownCards)
    assertEquals(OwnershipDecision.Merge(10, 1, setOf(2)), decision)
  }

  @Test
  fun `card numbers match on the last digits a user typed`() {
    assertTrue(ReceiptOwnership.cardsMatch("111122223333", "3333"))
    assertTrue(ReceiptOwnership.cardsMatch("1111 2222 3333", "111122223333"))
    assertFalse(ReceiptOwnership.cardsMatch("111122223333", "4444"))
    assertFalse(ReceiptOwnership.cardsMatch("", "3333"))
    assertFalse(ReceiptOwnership.cardsMatch("111122223333", "33"))
  }

  @Test
  fun `seen list round trips`() {
    assertEquals(setOf(2L, 3L), ReceiptOwnership.decodeSeen(ReceiptOwnership.encodeSeen(setOf(3, 2))))
    assertTrue(ReceiptOwnership.decodeSeen("").isEmpty())
  }

  @Test
  fun `parser reads the membership card from the receipt payload`() {
    val raw =
      """{"transactionDate":"2026-12-02","transactionBarcode":"21000100000002612020002","membershipNumber":"444455556666",
        "itemArray":[{"itemNumber":"1234567","amount":5}]}"""
    val receipt = ReceiptJsonParser.parse(raw, LocalDate.of(2026, 12, 23)).receipts.single()
    assertEquals("444455556666", receipt.membershipNumber)
    assertEquals("bc:21000100000002612020002", receipt.dedupKey)
  }
}
