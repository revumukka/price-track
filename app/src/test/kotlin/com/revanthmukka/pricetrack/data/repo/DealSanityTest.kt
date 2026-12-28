package com.revanthmukka.pricetrack.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.coupon.DealPrice
import com.revanthmukka.pricetrack.domain.coupon.DealPricing
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Misread coupon amounts ("$450.00 off" for $4.50) are fixed in place (synthetic data). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DealSanityTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val clock = Clock.fixed(Instant.parse("2026-12-28T12:00:00Z"), ZoneOffset.UTC)
  private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
  private val deals = DealRepository(db, MatchingEngine(db, SettingsRepository(context), clock), clock)
  private val start = LocalDate.of(2026, 12, 21)
  private val end = LocalDate.of(2027, 1, 18)

  @After fun close() = db.close()

  private fun newDeal(
    cents: Long,
    notes: String = "",
  ) = NewDeal(
    itemNumber = "573015",
    itemName = "Sample pain reliever 360 ct",
    source = "coupon_book",
    promoType = PromoType.AMOUNT_OFF,
    discountCents = cents,
    promoPriceCents = null,
    promoStart = start,
    promoEnd = end,
    quantityLimit = 2,
    sourceUrl = "https://example.invalid/p1.jpg",
    notes = notes,
    matchMode = MatchMode.EXACT,
  )

  private fun stored(
    id: Long,
    cents: Long,
    key: String,
    fetched: Instant,
  ) = DealEntity(
    id = id,
    itemNumber = "573015",
    itemName = "Sample pain reliever 360 ct",
    source = "coupon_book",
    promoType = PromoType.AMOUNT_OFF,
    discountCents = cents,
    promoPriceCents = null,
    promoStart = start,
    promoEnd = end,
    quantityLimit = 2,
    sourceUrl = "https://example.invalid/p1.jpg",
    notes = "",
    matchMode = MatchMode.EXACT,
    matchKeywords = "",
    dedupKey = key,
    fetchedAt = fetched,
  )

  @Test
  fun `a warehouse price arriving later turns 450 dollars off into 4_50 off`() =
    runTest {
      deals.saveDeals(listOf(newDeal(45_000)))
      val id = db.dealDao().all().single().id
      deals.saveOnlinePrice(id, 1999, 0, "https://example.invalid/item", found = true, warehouse = true)
      val d = db.dealDao().get(id)!!
      assertEquals(450L, d.discountCents)
      assertFalse(DealNotes.checkAmount(d.notes))
      val shown = DealPricing.describe(d.promoType, d.discountCents, null, d.regularPriceCents, d.finalPriceCents, null, d.shelfPriceCents, d.onlinePriceCents, d.onlineFinalCents, true)
      assertEquals(DealPrice.FromCostcoCom(1549, 1999, 450, warehouse = true), shown)
    }

  @Test
  fun `a re-read overwrites the amount on the same row`() =
    runTest {
      deals.saveDeals(listOf(newDeal(45_000)))
      val id = db.dealDao().all().single().id
      deals.saveDeals(listOf(newDeal(450).copy(quantityLimit = 5)))
      val all = db.dealDao().all()
      assertEquals(1, all.size)
      assertEquals(id, all.single().id)
      assertEquals(450L, all.single().discountCents)
      assertEquals(5, all.single().quantityLimit)
    }

  @Test
  fun `startup repair merges old duplicate rows and fixes stored amounts`() =
    runTest {
      // As saved by an older version: the old key included the amount, so the corrected re-read added a second row.
      db.dealDao().insert(stored(1, 45_000, "old-key-a", Instant.parse("2026-12-20T00:00:00Z")))
      db.dealDao().insert(stored(2, 450, "old-key-b", Instant.parse("2026-12-27T00:00:00Z")))
      db.dealDao().insert(stored(3, 33_000, "old-key-c", Instant.parse("2026-12-20T00:00:00Z")).copy(itemNumber = "1781395"))
      val prefs = context.getSharedPreferences("deal_repair_test", Context.MODE_PRIVATE)
      deals.repairOnce(prefs)
      val all = db.dealDao().all().sortedBy { it.id }
      assertEquals(listOf(1L, 3L), all.map { it.id })
      assertEquals(450L, all[0].discountCents)
      // No price known yet: the cents reading, flagged for a look.
      assertEquals(330L, all[1].discountCents)
      assertTrue(DealNotes.checkAmount(all[1].notes))
      // A later save of the same deal finds the merged row by the new key.
      deals.saveDeals(listOf(newDeal(450)))
      assertEquals(2, db.dealDao().all().size)
    }
}
