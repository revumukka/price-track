package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.match.MatchDeal
import com.revanthmukka.pricetrack.domain.match.MatchItem
import com.revanthmukka.pricetrack.domain.match.Matcher
import com.revanthmukka.pricetrack.domain.purchase.PurchaseDraft
import com.revanthmukka.pricetrack.domain.purchase.PurchaseItemDraft
import com.revanthmukka.pricetrack.domain.purchase.PurchaseKeys
import com.revanthmukka.pricetrack.domain.store.ClaimWindows
import com.revanthmukka.pricetrack.domain.store.PolicyTable
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Multi-store purchases: de-duplication keys, store-scoped matching and price-drop savings. */
class PurchasesTest {
  private val day = LocalDate.of(2026, 12, 1)
  private val item = PurchaseItemDraft(name = "Wireless Earbuds", productId = "6505727", idType = "sku", qty = 1, unitPriceCents = 12999)

  @Test
  fun `same order id is one purchase whatever the spacing or case`() {
    val a = PurchaseDraft(StoreIds.BEST_BUY, day, listOf(item), orderId = "BBY01-806123456789")
    val b = a.copy(orderId = " bby01-806123456789 ", items = listOf(item.copy(name = "Earbuds")))
    assertEquals(PurchaseKeys.dedupKey(a), PurchaseKeys.dedupKey(b))
    // Same order number at another store is a different purchase.
    assertNotEquals(PurchaseKeys.dedupKey(a), PurchaseKeys.dedupKey(a.copy(store = StoreIds.TARGET)))
  }

  @Test
  fun `without an order id the date and items decide`() {
    val a = PurchaseDraft(StoreIds.TARGET, day, listOf(item.copy(productId = "54191097", idType = "tcin")))
    assertEquals(PurchaseKeys.dedupKey(a), PurchaseKeys.dedupKey(a.copy()))
    assertNotEquals(PurchaseKeys.dedupKey(a), PurchaseKeys.dedupKey(a.copy(purchaseDate = day.plusDays(1))))
    assertNotEquals(PurchaseKeys.dedupKey(a), PurchaseKeys.dedupKey(a.copy(items = listOf(item.copy(unitPriceCents = 999)))))
  }

  @Test
  fun `item keys use the product id when known and the name otherwise`() {
    assertEquals("id:6505727", PurchaseKeys.itemKey(" 6505727 ", "anything"))
    assertEquals("name:kirkland paper towels 12 pk", PurchaseKeys.itemKey("", "Kirkland Paper-Towels, 12 pk"))
  }

  private fun matchItem(
    id: Long,
    store: String,
    number: String,
    paid: Long,
    qty: Int = 1,
  ) = MatchItem(id, number, "Item $number", qty, paid, 0, day, ClaimWindows.deadline(PolicyTable.builtIn()[store], day), store)

  private fun priceDeal(
    id: Long,
    store: String,
    number: String,
    price: Long,
    start: LocalDate = day.plusDays(3),
  ) = MatchDeal(id, number, "Price check", PromoType.FIXED_PRICE, null, price, start, null, null, MatchMode.EXACT, emptySet(), store)

  @Test
  fun `a price drop at one store never touches another store's purchase with the same id`() {
    val items = listOf(matchItem(1, StoreIds.TARGET, "123456", 2999), matchItem(2, StoreIds.WALMART, "123456", 2999))
    val plan = Matcher.plan(items, listOf(priceDeal(10, StoreIds.TARGET, "123456", 2499)), emptyList(), day.plusDays(4), 1)
    assertEquals(listOf(1L), plan.upserts.map { it.itemId })
    assertEquals(500L, plan.upserts.single().savings.totalCents)
  }

  @Test
  fun `price check savings are paid minus current price times quantity`() {
    val items = listOf(matchItem(1, StoreIds.HOME_DEPOT, "312345678", 4998, qty = 2))
    val plan = Matcher.plan(items, listOf(priceDeal(10, StoreIds.HOME_DEPOT, "312345678", 3998)), emptyList(), day.plusDays(4), 1)
    assertEquals(1000L, plan.upserts.single().savings.perUnitCents)
    assertEquals(2000L, plan.upserts.single().savings.totalCents)
    assertEquals(AdjustmentStatus.ELIGIBLE, plan.upserts.single().status)
  }

  @Test
  fun `no savings when the price went up or the drop came after the window`() {
    val items = listOf(matchItem(1, StoreIds.TARGET, "54191097", 1999))
    assertTrue(Matcher.plan(items, listOf(priceDeal(10, StoreIds.TARGET, "54191097", 2499)), emptyList(), day.plusDays(4), 1).upserts.isEmpty())
    // Bought December 1: the holiday rule allows claims until December 24; a drop first seen on December 31 doesn't count.
    assertTrue(Matcher.plan(items, listOf(priceDeal(10, StoreIds.TARGET, "54191097", 999, day.plusDays(30))), emptyList(), day.plusDays(30), 1).upserts.isEmpty())
  }
}
