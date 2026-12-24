package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.returns.ReturnAllocation
import com.revanthmukka.pricetrack.domain.returns.ReturnCandidate
import com.revanthmukka.pricetrack.domain.returns.ReturnMatcher
import com.revanthmukka.pricetrack.domain.returns.ReturnRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Synthetic purchases and returns only. */
class ReturnMatcherTest {
  private val returnDay = LocalDate.of(2026, 12, 20)

  private fun candidate(
    id: Long,
    itemNumber: String = "1234567",
    name: String = "SAMPLE AIR FRYER 6QT",
    qty: Int = 1,
    returned: Int = 0,
    date: LocalDate = LocalDate.of(2026, 12, 1),
    store: String = "costco",
    account: Long? = null,
    orderId: String = "",
  ) = ReturnCandidate(id, store, account, itemNumber, name, qty, returned, date, orderId)

  private fun request(
    itemNumber: String = "1234567",
    name: String = "",
    qty: Int = 1,
    account: Long? = null,
    orderId: String = "",
    store: String = "costco",
  ) = ReturnRequest(store, returnDay, itemNumber, name, qty, account, orderId)

  @Test
  fun `exact item number match`() {
    val result = ReturnMatcher.allocate(request(), listOf(candidate(1), candidate(2, itemNumber = "7654321")))
    assertEquals(listOf(ReturnAllocation(1, 1)), result)
  }

  @Test
  fun `item numbers match ignoring leading zeros and punctuation`() {
    val result = ReturnMatcher.allocate(request(itemNumber = "001234567"), listOf(candidate(1, itemNumber = "1234567")))
    assertEquals(listOf(ReturnAllocation(1, 1)), result)
  }

  @Test
  fun `earliest purchase first`() {
    val later = candidate(1, date = LocalDate.of(2026, 12, 10))
    val earlier = candidate(2, date = LocalDate.of(2026, 11, 2))
    assertEquals(listOf(ReturnAllocation(2, 1)), ReturnMatcher.allocate(request(), listOf(later, earlier)))
  }

  @Test
  fun `quantity spills across two purchases`() {
    val first = candidate(1, qty = 2, date = LocalDate.of(2026, 11, 1))
    val second = candidate(2, qty = 3, date = LocalDate.of(2026, 11, 15))
    val result = ReturnMatcher.allocate(request(qty = 4), listOf(second, first))
    assertEquals(listOf(ReturnAllocation(1, 2), ReturnAllocation(2, 2)), result)
  }

  @Test
  fun `partial quantity when not enough units were bought`() {
    val result = ReturnMatcher.allocate(request(qty = 5), listOf(candidate(1, qty = 2), candidate(2, qty = 1, returned = 0)))
    assertEquals(listOf(ReturnAllocation(1, 2), ReturnAllocation(2, 1)), result)
    assertEquals(3, result.sumOf { it.qty })
  }

  @Test
  fun `same member is preferred even when another member bought earlier`() {
    val otherMember = candidate(1, account = 20L, date = LocalDate.of(2026, 10, 1))
    val sameMember = candidate(2, account = 10L, date = LocalDate.of(2026, 12, 1))
    assertEquals(listOf(ReturnAllocation(2, 1)), ReturnMatcher.allocate(request(account = 10L), listOf(otherMember, sameMember)))
    // Unknown member on the purchases: everything stays eligible.
    assertEquals(listOf(ReturnAllocation(1, 1)), ReturnMatcher.allocate(request(account = 99L), listOf(otherMember, sameMember)))
  }

  @Test
  fun `order id restricts to that order ignoring case and spaces`() {
    val a = candidate(1, date = LocalDate.of(2026, 11, 1), orderId = "BBY01-111122223333")
    val b = candidate(2, date = LocalDate.of(2026, 12, 1), orderId = "bby01-999988887777")
    val result = ReturnMatcher.allocate(request(orderId = " bby01 - 999988887777 "), listOf(a, b))
    assertEquals(listOf(ReturnAllocation(2, 1)), result)
    // An order id that matches nothing does not block the match.
    assertEquals(listOf(ReturnAllocation(1, 1)), ReturnMatcher.allocate(request(orderId = "NOPE-1"), listOf(a, b)))
  }

  @Test
  fun `name match when the return has no item number`() {
    val fryer = candidate(1, itemNumber = "", name = "Fryco Air Fryer, 6 Quart")
    val kettle = candidate(2, itemNumber = "", name = "Kettlex Electric Kettle")
    val exact = candidate(3, itemNumber = "", name = "Kettlex Electric Kettle", date = LocalDate.of(2026, 12, 2))
    assertEquals(listOf(ReturnAllocation(1, 1)), ReturnMatcher.allocate(request(itemNumber = "", name = "AIR FRYER BASKET STYLE"), listOf(kettle, fryer)))
    assertEquals(listOf(ReturnAllocation(2, 1)), ReturnMatcher.allocate(request(itemNumber = "", name = "kettlex electric kettle"), listOf(fryer, kettle)))
    // Only generic words in common: no match.
    assertTrue(ReturnMatcher.allocate(request(itemNumber = "", name = "Large Pack"), listOf(exact)).isEmpty())
  }

  @Test
  fun `purchases after the return date are ignored`() {
    val after = candidate(1, date = returnDay.plusDays(1))
    val sameDay = candidate(2, date = returnDay)
    assertEquals(listOf(ReturnAllocation(2, 1)), ReturnMatcher.allocate(request(), listOf(after, sameDay)))
    assertTrue(ReturnMatcher.allocate(request(), listOf(after)).isEmpty())
  }

  @Test
  fun `other stores are ignored`() {
    val sams = candidate(1, store = "samsclub", date = LocalDate.of(2026, 10, 1))
    val costco = candidate(2)
    assertEquals(listOf(ReturnAllocation(2, 1)), ReturnMatcher.allocate(request(), listOf(sams, costco)))
  }

  @Test
  fun `fully returned items are skipped`() {
    val done = candidate(1, qty = 2, returned = 2, date = LocalDate.of(2026, 10, 1))
    val half = candidate(2, qty = 2, returned = 1, date = LocalDate.of(2026, 11, 1))
    val fresh = candidate(3, qty = 1, date = LocalDate.of(2026, 12, 1))
    val result = ReturnMatcher.allocate(request(qty = 2), listOf(done, half, fresh))
    assertEquals(listOf(ReturnAllocation(2, 1), ReturnAllocation(3, 1)), result)
  }
}
