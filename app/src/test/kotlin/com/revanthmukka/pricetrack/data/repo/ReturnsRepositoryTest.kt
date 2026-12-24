package com.revanthmukka.pricetrack.data.repo

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.export.ExportCodec
import com.revanthmukka.pricetrack.domain.store.StoreIds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Returned items never get suggestions: Costco refund receipts, partial returns, manual returns and undo (synthetic data). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ReturnsRepositoryTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val clock = Clock.fixed(Instant.parse("2026-12-18T12:00:00Z"), ZoneOffset.UTC)
  private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
  private val settings = SettingsRepository(context)
  private val matching = MatchingEngine(db, settings, clock)
  private val stores = StoreRepository(db, matching)
  private val returns = ReturnsRepository(db, matching, clock)
  private val receipts = ReceiptRepository(db, stores, returns, matching, clock)

  @Before fun setUp() =
    runTest {
      db.accountDao().insert(AccountEntity(1, label = "Primary", colorIndex = 0, role = MembershipRole.PRIMARY, sortOrder = 0, createdAt = Instant.EPOCH))
      // $5 off the towels (7654321) and $10 off the air fryer (1234567) all month.
      for ((item, name, off) in listOf(Triple("7654321", "SAMPLE TOWELS", 500L), Triple("1234567", "SAMPLE AIR FRYER", 1000L))) {
        db.dealDao().insert(
          DealEntity(
            itemNumber = item,
            itemName = name,
            source = "manual",
            promoType = PromoType.AMOUNT_OFF,
            discountCents = off,
            promoPriceCents = null,
            promoStart = LocalDate.of(2026, 12, 1),
            promoEnd = LocalDate.of(2026, 12, 31),
            quantityLimit = null,
            sourceUrl = "",
            notes = "",
            matchMode = MatchMode.EXACT,
            matchKeywords = "",
            dedupKey = "manual|$item",
            fetchedAt = Instant.EPOCH,
          ),
        )
      }
    }

  @After fun close() = db.close()

  private val purchase =
    """
    [{"warehouseNumber": "1001", "warehouseName": "SAMPLE TOWN", "transactionDate": "2026-12-10",
      "transactionBarcode": "21000100000002612100001", "total": 141.97,
      "itemArray": [
        {"itemNumber": "7654321", "itemDescription01": "SAMPLE TOWELS", "unit": 4, "amount": 51.96},
        {"itemNumber": "1234567", "itemDescription01": "SAMPLE AIR FRYER", "unit": 1, "amount": 89.99}
      ]}]
    """.trimIndent()

  private fun refund(
    item: String,
    name: String,
    units: Int,
    amount: String,
  ) = """
    {"data": {"receiptsWithCounts": {"receipts": [{
      "warehouseName": "SAMPLE TOWN", "warehouseNumber": 1001, "documentType": "Refund",
      "transactionDateTime": "2026-12-15T11:05:00", "transactionBarcode": "2100010000000261215000$units",
      "total": -$amount,
      "itemArray": [{"itemNumber": "$item", "itemDescription01": "$name", "unit": -$units, "amount": -$amount}]
    }]}}}
    """.trimIndent()

  private suspend fun openSavings(): Map<String, Long> = db.adjustmentDao().observeOpen().first().associate { it.itemNumber to it.totalSavingsCents }

  @Test
  fun `refund receipt marks the original purchase returned and closes its suggestion`() =
    runTest {
      receipts.importJson(purchase, "test")
      assertEquals(mapOf("7654321" to 2000L, "1234567" to 1000L), openSavings())

      val summary = receipts.importJson(refund("1234567", "SAMPLE AIR FRYER", 1, "89.99"), "test")
      assertEquals(1, summary.returned)
      val fryer = db.receiptDao().allWithItems().flatMap { it.items }.single { it.itemNumber == "1234567" && it.qty == 1 }
      assertEquals(1, fryer.returnedQty)
      assertTrue(fryer.returnSource.startsWith("costco:"))
      // The air fryer is gone from Home; the towels stay.
      assertEquals(mapOf("7654321" to 2000L), openSavings())
      val closed = db.adjustmentDao().allLite().single { it.receiptItemId == fryer.id }
      assertEquals(AdjustmentStatus.DISMISSED, closed.status)
      // The refund receipt itself is kept (with its barcode for the returns desk), not dropped.
      assertEquals(2, db.receiptDao().allWithItems().size)
      // Importing the same refund again changes nothing.
      assertEquals(0, receipts.importJson(refund("1234567", "SAMPLE AIR FRYER", 1, "89.99"), "test").returned)
    }

  @Test
  fun `partial return counts only the units kept`() =
    runTest {
      receipts.importJson(purchase, "test")
      receipts.importJson(refund("7654321", "SAMPLE TOWELS", 1, "12.99"), "test")
      val towels = db.receiptDao().allWithItems().flatMap { it.items }.single { it.itemNumber == "7654321" }
      assertEquals(1, towels.returnedQty)
      // $5 off on the 3 towels still at home.
      assertEquals(1500L, openSavings()["7654321"])
    }

  private fun refundLine(
    barcode: String,
    item: String,
    desc: String,
    units: Int,
    amount: String,
  ) = """
    [{"warehouseName": "SAMPLE TOWN", "warehouseNumber": "1001", "documentType": "Refund",
      "transactionDate": "2026-12-16", "transactionBarcode": "$barcode", "total": -$amount,
      "itemArray": [{"itemNumber": "$item", "itemDescription01": "$desc", "unit": -$units, "amount": -$amount}]}]
    """.trimIndent()

  @Test
  fun `a claimed price adjustment moves to history and is not a return`() =
    runTest {
      receipts.importJson(purchase, "test")
      // $10.00 back on the air fryer, which had an open $10 suggestion: claimed at the counter.
      val summary = receipts.importJson(refundLine("21000100000002612160101", "1234567", "SAMPLE AIR FRYER", 1, "10.00"), "test")
      assertEquals(1, summary.claimed)
      assertEquals(0, summary.returned)
      val fryer = db.receiptDao().allWithItems().flatMap { it.items }.single { it.itemNumber == "1234567" && it.qty == 1 }
      assertEquals(0, fryer.returnedQty)
      assertEquals(1000L, fryer.claimedCents)
      assertTrue(fryer.claimSource.startsWith("detected:"))
      assertEquals(setOf("7654321"), openSavings().keys)
      val history = db.adjustmentDao().observeHistory().first().single { it.receiptItemId == fryer.id }
      assertEquals(AdjustmentStatus.ADJUSTED, history.status)
      assertEquals(1000L, history.actualRefundCents)
      assertEquals("detected", history.resolvedReason)
      // A deal sync later never suggests it again.
      matching.recompute()
      assertEquals(setOf("7654321"), openSavings().keys)
    }

  @Test
  fun `a price adjustment line by its words, and a full refund is still a return`() =
    runTest {
      receipts.importJson(purchase, "test")
      val pa = receipts.importJson(refundLine("21000100000002612160102", "7654321", "PRICE ADJ SAMPLE TOWELS", 4, "20.00"), "test")
      assertEquals(1, pa.claimed)
      val ret = receipts.importJson(refundLine("21000100000002612160103", "1234567", "SAMPLE AIR FRYER", 1, "89.99"), "test")
      assertEquals(1, ret.returned)
      assertEquals(0, ret.claimed)
      assertTrue(openSavings().isEmpty())
    }

  @Test
  fun `an unclear partial refund asks the user`() =
    runTest {
      // No open suggestion for this item (no deal), and $3 back on a $12.99 towel: unclear.
      db.dealDao().all().filter { it.itemNumber == "7654321" }.forEach { db.dealDao().delete(it.id) }
      receipts.importJson(purchase, "test")
      val r = receipts.importJson(refundLine("21000100000002612160104", "7654321", "SAMPLE TOWELS", 1, "3.00"), "test")
      assertEquals(1, r.review)
      val towels = db.receiptDao().allWithItems().flatMap { it.items }.single { it.itemNumber == "7654321" }
      assertEquals(300L, towels.reviewRefundCents)
      assertEquals(0, towels.returnedQty)
      // The user says it was a return.
      returns.reviewAsReturn(towels.id)
      val after = db.receiptDao().item(towels.id)!!
      assertEquals(1, after.returnedQty)
      assertEquals(null, after.reviewRefundCents)
    }

  private fun laterReceipt(
    barcode: String,
    lines: String,
  ) = """
    [{"warehouseName": "SAMPLE TOWN", "warehouseNumber": "1001", "transactionDate": "2026-12-17",
      "transactionBarcode": "$barcode", "total": 1.00, "itemArray": [$lines]}]
    """.trimIndent()

  @Test
  fun `a counter adjustment on an ordinary later receipt, with no keywords, is claimed`() =
    runTest {
      receipts.importJson(purchase, "test")
      // A normal receipt with another purchase and -$10.00 for the air fryer (its open saving).
      val s =
        receipts.importJson(
          laterReceipt(
            "21000100000002612170201",
            """{"itemNumber": "5555555", "itemDescription01": "SAMPLE BREAD", "unit": 1, "amount": 4.99},
               {"itemNumber": "1234567", "itemDescription01": "SAMPLE AIR FRYER", "unit": -1, "amount": -10.00}""",
          ),
          "test",
        )
      assertEquals(1, s.claimed)
      assertEquals(1, s.refundReceipts)
      assertTrue(s.message.contains("Moved 1 claimed item to History"))
      assertEquals(setOf("7654321"), openSavings().keys)
      val line = s.refundDiagnostics.lines.single()
      assertEquals("567", line.itemTail)
      assertEquals("adjustment", line.result)
      assertTrue(line.openSuggestion)
    }

  @Test
  fun `the difference for several units matches the per unit saving`() =
    runTest {
      receipts.importJson(purchase, "test")
      // $5 off per towel, $10 back with one line: two towels' worth.
      val s = receipts.importJson(laterReceipt("21000100000002612170202", """{"itemNumber": "7654321", "itemDescription01": "SAMPLE TOWELS", "unit": -1, "amount": -10.00}"""), "test")
      assertEquals(1, s.claimed)
      assertEquals(0, s.returned)
    }

  @Test
  fun `a credit without an item number is matched only when one suggestion fits`() =
    runTest {
      receipts.importJson(purchase, "test")
      // $10: the air fryer ($10) and two towels ($5 x 2) both fit, so nothing is guessed.
      val ambiguous = receipts.importJson(laterReceipt("21000100000002612170203", """{"itemDescription01": "PA", "unit": -1, "amount": -10.00}"""), "test")
      assertEquals(0, ambiguous.claimed)
      assertEquals("unmatched", ambiguous.refundDiagnostics.lines.single().result)
      // $15: only three towels ($5 x 3) fit.
      val single = receipts.importJson(laterReceipt("21000100000002612170204", """{"itemDescription01": "PA", "unit": -1, "amount": -15.00}"""), "test")
      assertEquals(1, single.claimed)
      assertEquals(setOf("1234567"), openSavings().keys)
    }

  @Test
  fun `a refund document with a positive line equal to the saving is a claimed adjustment`() =
    runTest {
      receipts.importJson(purchase, "test")
      val refund =
        """
        [{"warehouseNumber": "1001", "transactionDate": "2026-12-17", "transactionBarcode": "21000100000002612170301",
          "receiptType": "In-Warehouse", "documentType": "WarehouseReceiptDetail", "transactionType": "Refund", "total": 10.00,
          "itemArray": [{"itemNumber": "1234567", "itemDescription01": "SAMPLE AIR FRYER", "unit": 1, "amount": 10.00}]},
         {"warehouseNumber": "1001", "transactionDate": "2026-12-16", "transactionBarcode": "21000100000002612160302",
          "receiptType": "In-Warehouse", "documentType": "WarehouseReceiptDetail", "transactionType": "Refund", "total": -3.00}]
        """.trimIndent()
      val s = receipts.importJson(refund, "test")
      assertEquals(1, s.claimed)
      assertEquals(1, s.unreadRefunds)
      assertTrue(s.message, s.message.contains("Couldn't read 1 refund receipt"))
      assertEquals(setOf("7654321"), openSavings().keys)
    }

  @Test
  fun `a sync without refunds says so`() =
    runTest {
      val s = receipts.importJson(purchase, "test")
      assertEquals(0, s.refundReceipts)
      assertTrue(s.message.contains("No refunds found."))
      assertEquals(mapOf("/////" to 1).size, s.refundDiagnostics.documentTypes.size)
    }

  @Test
  fun `manual return and undo`() =
    runTest {
      receipts.importJson(purchase, "test")
      val fryer = db.receiptDao().allWithItems().flatMap { it.items }.single { it.itemNumber == "1234567" }
      returns.markReturned(fryer.id)
      assertEquals(setOf("7654321"), openSavings().keys)
      returns.undoReturn(fryer.id)
      assertEquals(0, db.receiptDao().item(fryer.id)!!.returnedQty)
      assertEquals(mapOf("7654321" to 2000L, "1234567" to 1000L), openSavings())
    }

  @Test
  fun `returned items survive export and import`() =
    runTest {
      receipts.importJson(purchase, "test")
      val fryer = db.receiptDao().allWithItems().flatMap { it.items }.single { it.itemNumber == "1234567" }
      returns.markReturned(fryer.id)
      val text = ExportCodec.encode(ExportRepository(db, clock).buildBundle())
      assertTrue(text.contains("\"returnedQty\": 1"))

      val other = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
      try {
        other.accountDao().insert(AccountEntity(1, label = "Primary", colorIndex = 0, role = MembershipRole.PRIMARY, sortOrder = 0, createdAt = Instant.EPOCH))
        val otherMatching = MatchingEngine(other, settings, clock)
        ImportRepository(other, StoreRepository(other, otherMatching), otherMatching, clock).importJson(text)
        val imported = other.receiptDao().allWithItems().flatMap { it.items }.single { it.itemNumber == "1234567" }
        assertEquals(1, imported.returnedQty)
        assertEquals(ReturnsRepository.SOURCE_MANUAL, imported.returnSource)
        assertEquals(StoreIds.COSTCO, other.receiptDao().allWithItems().single().receipt.store)
      } finally {
        other.close()
      }
    }
}
