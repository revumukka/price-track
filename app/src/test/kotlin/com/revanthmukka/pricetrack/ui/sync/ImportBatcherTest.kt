package com.revanthmukka.pricetrack.ui.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.MatchingEngine
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.data.repo.ReturnsRepository
import com.revanthmukka.pricetrack.data.repo.StoreRepository
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.receipt.HistoryPlanner
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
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

/** A long sync is saved in batches and resumes where it stopped (synthetic receipts). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class ImportBatcherTest {
  private val context = ApplicationProvider.getApplicationContext<Context>()
  private val clock = Clock.fixed(Instant.parse("2026-12-28T12:00:00Z"), ZoneOffset.UTC)
  private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
  private val settings = SettingsRepository(context)
  private val matching = MatchingEngine(db, settings, clock)
  private val receipts = ReceiptRepository(db, StoreRepository(db, matching), ReturnsRepository(db, matching, clock), matching, clock)
  private val accounts = AccountRepository(db, matching, com.revanthmukka.pricetrack.data.repo.AccountSessions(context), settings, clock)

  @Before fun setUp() =
    runTest {
      db.accountDao().insert(AccountEntity(1, label = "Me", colorIndex = 0, role = MembershipRole.PRIMARY, sortOrder = 0, createdAt = Instant.EPOCH))
    }

  @After fun close() = db.close()

  private fun receipt(n: Int): JsonElement =
    Json.parseToJsonElement(
      """{"transactionBarcode": "2100010000000${2600000000 + n}", "transactionDate": "${LocalDate.of(2026, 12, 1).minusDays(n.toLong() * 7)}",
          "warehouseNumber": "1001", "itemArray": [{"itemNumber": "${1100000 + n}", "itemDescription01": "SAMPLE $n", "unit": 1, "amount": 9.99}]}""",
    )

  @Test
  fun `receipts are saved every 20 and a stopped import resumes`() =
    runTest {
      // First full import: stopped after 25 receipts arrived (two batches posted by the page).
      val first = ImportBatcher(receipts, 1)
      first.add((1..15).map { receipt(it) })
      assertEquals(0, db.receiptDao().allWithItems().size) // not yet 20
      first.add((16..25).map { receipt(it) })
      assertEquals(25, db.receiptDao().allWithItems().size) // saved as it goes, before the end
      val summary = first.finish()
      assertEquals(25, summary.imported)
      // The next sync is still a full one (history not complete) and skips everything saved with prices.
      val plan = receipts.syncPlan(1)
      assertEquals(HistoryPlanner.FULL, plan.plan.mode)
      assertEquals(25, plan.known.size)
      assertTrue(plan.known.contains("21000100000002600000001"))
      // It finishes: the rest arrives, nothing is duplicated, and later syncs are incremental.
      val second = ImportBatcher(receipts, 1)
      second.add((26..40).map { receipt(it) })
      assertEquals(15, second.finish().imported)
      accounts.recordHistory(1, LocalDate.of(2026, 1, 1), complete = true)
      val next = receipts.syncPlan(1)
      assertEquals(HistoryPlanner.INCREMENTAL, next.plan.mode)
      assertEquals("2026-10-20", next.plan.since) // last receipt (Nov 24) minus 35 days
      assertEquals(40, db.receiptDao().allWithItems().size)
      assertEquals(LocalDate.of(2026, 1, 1), db.accountDao().get(1)!!.historyFrom)
    }

  @Test
  fun `gas receipts close their claim window on the purchase day`() =
    runTest {
      val gas =
        Json.parseToJsonElement(
          """{"receiptType": "Gas Station", "transactionBarcode": "31000300000002612110009", "transactionDate": "2026-12-11", "warehouseNumber": "1001",
              "itemArray": [{"itemNumber": "300", "itemDescription01": "REGULAR", "unit": 1, "amount": 41.25, "fuelUnitQuantity": 12.5, "itemUnitPriceAmount": 3.299}]}""",
        )
      val b = ImportBatcher(receipts, 1)
      b.add(listOf(gas))
      b.finish()
      val saved = db.receiptDao().allWithItems().single()
      assertEquals("gas", saved.receipt.channel)
      val line = saved.items.single()
      assertEquals(LocalDate.of(2026, 12, 11), line.expiresOn)
      assertEquals(3299L, line.fuelPriceMilli)
      assertEquals(12.5, line.fuelQuantity!!, 0.001)
    }
}
