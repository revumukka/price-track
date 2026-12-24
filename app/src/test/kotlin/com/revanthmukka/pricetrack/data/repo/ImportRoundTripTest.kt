package com.revanthmukka.pricetrack.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.export.ExportBundle
import com.revanthmukka.pricetrack.domain.export.ExportCodec
import com.revanthmukka.pricetrack.domain.export.ExportItem
import com.revanthmukka.pricetrack.domain.export.ExportPurchase
import com.revanthmukka.pricetrack.domain.export.ExportResolution
import com.revanthmukka.pricetrack.domain.purchase.PurchaseDraft
import com.revanthmukka.pricetrack.domain.purchase.PurchaseItemDraft
import com.revanthmukka.pricetrack.domain.store.StoreIds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Purchases ledger, export and import round trip across stores (synthetic data). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ImportRoundTripTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val clock = Clock.fixed(Instant.parse("2026-12-10T12:00:00Z"), ZoneOffset.UTC)
  private val dbA = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
  private val dbB = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
  private val settings = SettingsRepository(context)

  private fun stack(db: AppDatabase): Triple<ReceiptRepository, ImportRepository, ExportRepository> {
    val matching = MatchingEngine(db, settings, clock)
    val stores = StoreRepository(db, matching)
    return Triple(ReceiptRepository(db, stores, ReturnsRepository(db, matching, clock), matching, clock), ImportRepository(db, stores, matching, clock), ExportRepository(db, clock))
  }

  @After fun close() {
    dbA.close()
    dbB.close()
  }

  @Test
  fun `purchases are deduplicated by store order and product`() =
    runTest {
      val (receipts, _, _) = stack(dbA)
      dbA.accountDao().insert(AccountEntity(1, label = "Primary", colorIndex = 0, role = MembershipRole.PRIMARY, sortOrder = 0, createdAt = Instant.EPOCH))
      val earbuds = PurchaseItemDraft("Wireless Earbuds", "6505727", "sku", 1, 12999)
      val draft = PurchaseDraft(StoreIds.BEST_BUY, LocalDate.of(2026, 12, 1), listOf(earbuds), orderId = "BBY01-806000000001")
      assertEquals(1, receipts.addPurchase(draft).second)
      // Sharing the same confirmation again adds nothing; a shipping update with one more item adds only that item.
      assertEquals(0, receipts.addPurchase(draft).second)
      val cable = PurchaseItemDraft("USB-C Cable 6 ft", "6511111", "sku", 2, 1999)
      assertEquals(1, receipts.addPurchase(draft.copy(items = listOf(earbuds, cable))).second)
      val items = dbA.receiptDao().allWithItems().single().items
      assertEquals(2, items.size)
      // Best Buy standard window: 15 days from December 1.
      assertEquals(LocalDate.of(2026, 12, 16), items.first().expiresOn)
      assertEquals("https://www.bestbuy.com/site/6505727.p?skuId=6505727", items.first().productUrl)
    }

  @Test
  fun `export from one phone imports into another once`() =
    runTest {
      val (receiptsA, _, exportA) = stack(dbA)
      dbA.accountDao().insert(AccountEntity(1, label = "Primary", colorIndex = 0, role = MembershipRole.PRIMARY, sortOrder = 0, createdAt = Instant.EPOCH))
      receiptsA.addPurchase(PurchaseDraft(StoreIds.TARGET, LocalDate.of(2026, 11, 5), listOf(PurchaseItemDraft("Stand Mixer", "54191097", "tcin", 1, 29999)), orderId = "102000000000001"))
      receiptsA.addPurchase(PurchaseDraft(StoreIds.WALMART, LocalDate.of(2026, 12, 2), listOf(PurchaseItemDraft("Air Fryer", "123456789", "itemId", 1, 8999)), orderId = "2000123-45678901"))
      val text = ExportCodec.encode(exportA.buildBundle())

      val (_, importB, _) = stack(dbB)
      dbB.accountDao().insert(AccountEntity(1, label = "Primary", colorIndex = 0, role = MembershipRole.PRIMARY, sortOrder = 0, createdAt = Instant.EPOCH))
      val first = importB.importJson(text)
      assertEquals(2, first.purchases)
      assertEquals(2, first.items)
      assertEquals(0, first.accounts) // "Primary" already exists and is reused
      val second = importB.importJson(text)
      assertEquals(0, second.purchases)
      assertEquals(2, second.skipped)
      val items = dbB.receiptDao().allWithItems().flatMap { r -> r.items.map { r.receipt.store to it } }
      // Deadlines come from the policies on the importing phone: Target holiday rule, Walmart 90 days.
      assertEquals(LocalDate.of(2026, 12, 24), items.first { it.first == StoreIds.TARGET }.second.expiresOn)
      assertEquals(LocalDate.of(2027, 3, 2), items.first { it.first == StoreIds.WALMART }.second.expiresOn)
    }

  @Test
  fun `costco price watch export with claim history imports`() =
    runTest {
      val (_, importB, _) = stack(dbB)
      val bundle =
        ExportBundle(
          exportedAt = "2026-12-23T20:00:00Z",
          app = "Costco Price Watch 1.2.0",
          purchases =
            listOf(
              ExportPurchase(
                store = StoreIds.COSTCO,
                orderId = "21134300501862412011",
                purchaseDate = "2026-12-01",
                items = listOf(ExportItem("1648200", "costco_item", "HUGGIES PLUS SZ4", 1, 4699, 0, 4699)),
              ),
            ),
          history = listOf(ExportResolution(StoreIds.COSTCO, "21134300501862412011", "1648200", "ADJUSTED", 1000, 1000, "2026-12-05T18:00:00Z", "Huggies")),
        )
      val result = importB.import(bundle)
      assertEquals(1, result.purchases)
      assertEquals(1, result.history)
      assertEquals(1000L, dbB.adjustmentDao().observeLifetimeSaved().first())
      // A later Costco sync of the same receipt is recognized by its barcode key.
      assertEquals(1L, dbB.receiptDao().findIdByDedupKey("bc:21134300501862412011"))
    }
}
