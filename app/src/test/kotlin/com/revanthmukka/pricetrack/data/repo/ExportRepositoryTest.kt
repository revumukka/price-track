package com.revanthmukka.pricetrack.data.repo

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.db.ReceiptEntity
import com.revanthmukka.pricetrack.data.db.ReceiptItemEntity
import com.revanthmukka.pricetrack.domain.export.ExportCodec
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

/** Export for Price Track: every receipt, item and account lands in the shared file format (synthetic data). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ExportRepositoryTest {
  private val db =
    Room
      .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
      .allowMainThreadQueries()
      .build()

  @After fun close() = db.close()

  @Test
  fun `export contains accounts receipts and items and reads back`() =
    runTest {
      db.accountDao().insert(AccountEntity(1, "Primary", 0, MembershipRole.PRIMARY, 0, createdAt = Instant.EPOCH))
      db.accountDao().insert(AccountEntity(2, "Household", 1, MembershipRole.HOUSEHOLD, 1, createdAt = Instant.EPOCH))
      val id =
        db.receiptDao().insertReceipt(
          ReceiptEntity(
            barcode = "21134300501862412011",
            purchaseDate = LocalDate.of(2026, 12, 12),
            warehouseName = "MAIN STREET",
            warehouseNumber = "1001",
            channel = "warehouse",
            source = "costco_sync",
            subtotalCents = 6598,
            totalCents = 6993,
            dedupKey = "barcode:21134300501862412011",
            createdAt = Instant.EPOCH,
            accountId = 2,
            alsoSeenIn = "1",
          ),
        )
      db.receiptDao().insertItems(
        listOf(
          ReceiptItemEntity(receiptId = id, itemNumber = "1648200", description = "HUGGIES PLUS SZ4", qty = 1, unitPriceCents = 4699, instantSavingsCents = 0, netUnitCents = 4699, expiresOn = LocalDate.of(2027, 1, 11)),
          ReceiptItemEntity(receiptId = id, itemNumber = "1004161", description = "KS MAPLE SYRUP", qty = 2, unitPriceCents = 1099, instantSavingsCents = 200, netUnitCents = 899, expiresOn = LocalDate.of(2027, 1, 11)),
        ),
      )
      val clock = Clock.fixed(Instant.parse("2026-12-23T20:00:00Z"), ZoneOffset.UTC)
      val bundle = ExportRepository(db, clock).buildBundle()

      assertEquals(listOf("Primary", "Household"), bundle.accounts.map { it.label })
      val purchase = bundle.purchases.single()
      assertEquals("costco", purchase.store)
      assertEquals(2L, purchase.accountId)
      assertEquals("21134300501862412011", purchase.orderId)
      assertEquals("2026-12-12", purchase.purchaseDate)
      assertEquals(listOf(1L), purchase.alsoSeenIn)
      assertEquals(listOf("1648200", "1004161"), purchase.items.map { it.productId })
      assertEquals(899L, purchase.items[1].netUnitCents)
      assertEquals("2026-12-23T20:00:00Z", bundle.exportedAt)
      assertEquals(bundle, ExportCodec.decode(ExportCodec.encode(bundle)))
    }
}
