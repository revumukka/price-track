package com.revanthmukka.pricetrack.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Proves a Price Track 2.0/2.1 database (schema 1) upgrades to 2.2 (schema 2) without losing
 * anything: purchases, items, deals, suggestions and members survive, the new return and price
 * columns get their defaults, and Room validates the result against the exported 2.json.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class MigrationTest {
  @get:Rule
  val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

  private val name = "migration-test.db"

  @Test
  fun v1_data_survives_upgrade_to_v2() {
    helper.createDatabase(name, 1).use { db ->
      db.execSQL(
        "INSERT INTO accounts (id, label, colorIndex, role, sortOrder, membershipNumber, lastSyncAt, lastSyncOk, lastSyncMessage, " +
          "lastReminderAt, createdAt, store) VALUES (1, 'Me', 0, 'PRIMARY', 0, '111122223333', NULL, 1, '', NULL, 1764600000000, 'costco')",
      )
      db.execSQL(
        "INSERT INTO accounts (id, label, colorIndex, role, sortOrder, membershipNumber, lastSyncAt, lastSyncOk, lastSyncMessage, " +
          "lastReminderAt, createdAt, store) VALUES (2, 'Partner', 1, 'HOUSEHOLD', 1, '', NULL, 1, '', NULL, 1764600000000, 'target')",
      )
      db.execSQL(
        "INSERT INTO receipts (id, store, barcode, purchaseDate, warehouseName, warehouseNumber, channel, source, subtotalCents, " +
          "totalCents, dedupKey, createdAt, accountId, alsoSeenIn, membershipNumber) VALUES (7, 'costco', '21000100000002612010001', " +
          "'2026-12-01', 'SAMPLE TOWN', '1001', 'warehouse', 'costco_sync', 4598, 4875, 'bc:21000100000002612010001', 1764600000000, 1, '', '')",
      )
      db.execSQL(
        "INSERT INTO receipt_items (id, receiptId, itemNumber, description, qty, unitPriceCents, instantSavingsCents, netUnitCents, " +
          "expiresOn, idType, upc, productUrl, lastPriceCents, lastPriceAt, priceStatus, needsTapCheck, remindedAtDaysLeft) VALUES " +
          "(70, 7, '1234567', 'SAMPLE DIAPERS SZ4', 2, 4599, 0, 4599, '2026-12-31', 'costco_item', '', '', NULL, NULL, '', 0, NULL)",
      )
      db.execSQL(
        "INSERT INTO deals (id, store, itemNumber, itemName, source, promoType, discountCents, promoPriceCents, promoStart, promoEnd, " +
          "quantityLimit, sourceUrl, notes, matchMode, matchKeywords, dedupKey, fetchedAt, ocrText) VALUES (3, 'costco', '1234567', " +
          "'Sample Diapers', 'coupon_book', 'AMOUNT_OFF', 1000, NULL, '2026-12-01', '2026-12-28', NULL, '', '', 'EXACT', '', 'd3', " +
          "1764600000000, '')",
      )
      db.execSQL(
        "INSERT INTO adjustments (id, receiptItemId, dealId, savingsPerUnitCents, totalSavingsCents, estimatedSaleCents, status, " +
          "matchType, supersededById, actualRefundCents, resolvedAt, createdAt, updatedAt) VALUES (5, 70, 3, 1000, 2000, 3599, " +
          "'ELIGIBLE', 'EXACT', NULL, NULL, NULL, 1764600000000, 1764600000000)",
      )
    }

    val db = helper.runMigrationsAndValidate(name, 2, true, MIGRATION_1_2)

    db.query("SELECT qty, returnedQty, returnedAt, returnSource FROM receipt_items WHERE id = 70").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(2, c.getInt(0))
      assertEquals(0, c.getInt(1))
      assertTrue(c.isNull(2))
      assertEquals("", c.getString(3))
    }
    db.query("SELECT status, totalSavingsCents, resolvedReason FROM adjustments WHERE id = 5").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("ELIGIBLE", c.getString(0))
      assertEquals(2000L, c.getLong(1))
      assertEquals("", c.getString(2))
    }
    db.query("SELECT discountCents, regularPriceCents, finalPriceCents FROM deals WHERE id = 3").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1000L, c.getLong(0))
      assertTrue(c.isNull(1))
      assertTrue(c.isNull(2))
    }
    db.query("SELECT id, label, membershipNumber, store FROM accounts ORDER BY id").use { c ->
      assertEquals(2, c.count)
      c.moveToFirst()
      assertEquals("Me", c.getString(1))
      assertEquals("111122223333", c.getString(2))
      c.moveToNext()
      assertEquals("target", c.getString(3))
    }
    db.query("SELECT accountId, totalCents FROM receipts WHERE id = 7").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1L, c.getLong(0))
      assertEquals(4875L, c.getLong(1))
    }
  }
}
