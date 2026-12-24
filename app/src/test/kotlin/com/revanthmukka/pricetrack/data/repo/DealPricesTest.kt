package com.revanthmukka.pricetrack.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.CouponPageEntity
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.PromoType
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Coupon pages read by an older parser are read again; costco.com lookups are cached for a week (synthetic data). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DealPricesTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val clock = Clock.fixed(Instant.parse("2026-12-24T12:00:00Z"), ZoneOffset.UTC)
  private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
  private val deals = DealRepository(db, MatchingEngine(db, SettingsRepository(context), clock), clock)
  private val post = "https://example.invalid/costco-january-2027-coupon-book/"

  @After fun close() = db.close()

  private fun page(
    url: String,
    version: Int,
  ) = CouponPageEntity(
    pageUrl = url,
    postUrl = post,
    postTitle = "Sample book",
    promoStart = LocalDate.of(2026, 12, 21),
    promoEnd = LocalDate.of(2027, 1, 18),
    source = "coupon_book",
    ocrText = "",
    dealsExtracted = 1,
    scannedAt = Instant.EPOCH,
    parserVersion = version,
  )

  private fun deal(
    item: String,
    end: LocalDate = LocalDate.of(2027, 1, 18),
  ) = NewDeal(
    itemNumber = item,
    itemName = "Sample item $item",
    source = "coupon_book",
    promoType = PromoType.AMOUNT_OFF,
    discountCents = 200,
    promoPriceCents = null,
    promoStart = LocalDate.of(2026, 12, 21),
    promoEnd = end,
    quantityLimit = null,
    sourceUrl = "https://example.invalid/p1.jpg",
    notes = "",
    matchMode = MatchMode.EXACT,
  )

  @Test
  fun `pages read before 2_3_1 count as unscanned until read again`() =
    runTest {
      // As after the 2.2 -> 2.3.1 migration: every cached page is parser version 1.
      deals.savePage(page("https://example.invalid/p1.jpg", 1), emptyList())
      deals.savePage(page("https://example.invalid/p2.jpg", 1), emptyList())
      assertTrue(deals.scannedPages(post).isEmpty())
      // Reading a page again stores the current version, so it is cached from then on.
      deals.savePage(page("https://example.invalid/p1.jpg", CouponPageVersions.CURRENT), listOf(deal("1896208")))
      assertEquals(setOf("https://example.invalid/p1.jpg"), deals.scannedPages(post))
    }

  @Test
  fun `deals needing a costco dot com price, cached for a week`() =
    runTest {
      deals.saveDeals(listOf(deal("1896208"), deal("3610583"), deal("1111111", end = LocalDate.of(2026, 12, 1))))
      val today = LocalDate.now(clock)
      val all = deals.needingOnlinePrice(today)
      // The expired deal is left out.
      assertEquals(listOf("1896208", "3610583"), all.map { it.itemNumber })
      deals.saveOnlinePrice(all.first().id, 1499, 1299, "https://www.costco.com/p", found = true)
      deals.saveOnlinePrice(all.last().id, null, null, "https://www.costco.com/s?keyword=3610583", found = false)
      // Looked up today: neither is asked again this week...
      assertTrue(deals.needingOnlinePrice(today).isEmpty())
      // ...unless the user asks for that deal.
      assertEquals(1, deals.needingOnlinePrice(today, setOf(all.last().id)).size)
      val saved = db.dealDao().get(all.first().id)!!
      assertEquals(1499L, saved.onlinePriceCents)
      assertEquals(1299L, saved.onlineFinalCents)
      assertEquals("found", saved.onlineStatus)
    }
}
