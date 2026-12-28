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

  @Test
  fun v2_data_survives_upgrade_to_v3() {
    helper.createDatabase(name, 2).use { db ->
      db.execSQL(
        "INSERT INTO accounts (id, label, colorIndex, role, sortOrder, membershipNumber, lastSyncAt, lastSyncOk, lastSyncMessage, " +
          "lastReminderAt, createdAt, store) VALUES (1, 'Me', 0, 'PRIMARY', 0, '111122223333', NULL, 1, '', NULL, 1764600000000, 'costco')",
      )
      db.execSQL(
        "INSERT INTO receipts (id, store, barcode, purchaseDate, warehouseName, warehouseNumber, channel, source, subtotalCents, " +
          "totalCents, dedupKey, createdAt, accountId, alsoSeenIn, membershipNumber) VALUES (7, 'costco', '21000100000002612010001', " +
          "'2026-12-01', 'SAMPLE TOWN', '1001', 'warehouse', 'costco_sync', 4598, 4875, 'bc:21000100000002612010001', 1764600000000, 1, '', '')",
      )
      db.execSQL(
        "INSERT INTO receipt_items (id, receiptId, itemNumber, description, qty, unitPriceCents, instantSavingsCents, netUnitCents, " +
          "expiresOn, idType, upc, productUrl, lastPriceCents, lastPriceAt, priceStatus, needsTapCheck, remindedAtDaysLeft, returnedQty, " +
          "returnedAt, returnSource) VALUES (70, 7, '1234567', 'SAMPLE DIAPERS SZ4', 2, 4599, 0, 4599, '2026-12-31', 'costco_item', '', '', " +
          "NULL, NULL, '', 0, NULL, 1, 1764700000000, 'manual')",
      )
      db.execSQL(
        "INSERT INTO coupon_pages (pageUrl, store, postUrl, postTitle, promoStart, promoEnd, source, ocrText, dealsExtracted, scannedAt) " +
          "VALUES ('https://example.invalid/p1.jpg', 'costco', 'https://example.invalid/post', 'Sample book', '2026-12-01', " +
          "'2026-12-28', 'coupon_book', '', 3, 1764600000000)",
      )
    }

    val db = helper.runMigrationsAndValidate(name, 3, true, MIGRATION_2_3)

    db.query("SELECT returnedQty, returnSource, claimedAt, claimedCents, claimSource, reviewRefundCents, reviewRefundQty FROM receipt_items WHERE id = 70").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
      assertEquals("manual", c.getString(1))
      assertTrue(c.isNull(2))
      assertTrue(c.isNull(3))
      assertEquals("", c.getString(4))
      assertTrue(c.isNull(5))
      assertEquals(0, c.getInt(6))
    }
    // Pages read before 2.3.1 are version 1, so they are read again once.
    db.query("SELECT parserVersion FROM coupon_pages").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
    }
  }

  @Test
  fun v3_deals_get_costco_dot_com_price_columns() {
    helper.createDatabase(name, 3).use { db ->
      db.execSQL(
        "INSERT INTO deals (id, store, itemNumber, itemName, source, promoType, discountCents, promoPriceCents, promoStart, promoEnd, " +
          "quantityLimit, sourceUrl, notes, matchMode, matchKeywords, dedupKey, fetchedAt, ocrText, regularPriceCents, finalPriceCents, " +
          "shelfPriceCents) VALUES (3, 'costco', '1896208', 'Sample Swabs', 'coupon_book', 'AMOUNT_OFF', 200, NULL, '2026-12-21', " +
          "'2027-01-18', 3, '', '', 'EXACT', '', 'd3', 1764600000000, '', NULL, NULL, 1599)",
      )
    }
    val db = helper.runMigrationsAndValidate(name, 4, true, MIGRATION_3_4)
    db.query("SELECT shelfPriceCents, onlinePriceCents, onlineFinalCents, onlineUrl, onlineCheckedAt, onlineStatus FROM deals WHERE id = 3").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1599L, c.getLong(0))
      assertTrue(c.isNull(1))
      assertTrue(c.isNull(2))
      assertEquals("", c.getString(3))
      assertTrue(c.isNull(4))
      assertEquals("", c.getString(5))
    }
  }

  @Test
  fun v4_upgrade_adds_refund_tables_and_removes_zero_dollar_refund_lines() {
    helper.createDatabase(name, 4).use { db ->
      db.execSQL(
        "INSERT INTO accounts (id, label, colorIndex, role, sortOrder, membershipNumber, lastSyncAt, lastSyncOk, lastSyncMessage, " +
          "lastReminderAt, createdAt, store) VALUES (1, 'Me', 0, 'PRIMARY', 0, '', NULL, 1, '', NULL, 1764600000000, 'costco')",
      )
      // A refund receipt saved by 2.3.3 without amounts (its line became a $0 purchase), and a normal one.
      for ((id, channel) in listOf(8 to "refund", 9 to "warehouse")) {
        db.execSQL(
          "INSERT INTO receipts (id, barcode, purchaseDate, warehouseName, warehouseNumber, channel, source, subtotalCents, totalCents, " +
            "dedupKey, createdAt) VALUES ($id, '2100010000000261215000$id', '2026-12-15', '', '1001', '$channel', 'costco_sync', NULL, NULL, " +
            "'bc:$id', 1764600000000)",
        )
        db.execSQL(
          "INSERT INTO receipt_items (id, receiptId, itemNumber, description, qty, unitPriceCents, instantSavingsCents, netUnitCents, expiresOn) " +
            "VALUES (${id}0, $id, '1234567', 'Item 1234567', 1, ${if (channel == "refund") 0 else 1299}, 0, ${if (channel == "refund") 0 else 1299}, '2027-01-14')",
        )
      }
    }
    val db = helper.runMigrationsAndValidate(name, 5, true, MIGRATION_4_5)
    db.query("SELECT id FROM receipt_items ORDER BY id").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(90L, c.getLong(0))
      assertTrue(!c.moveToNext())
    }
    db.query("SELECT COUNT(*) FROM receipts").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(2, c.getInt(0))
    }
    db.execSQL("INSERT INTO unread_refunds (accountId, barcode, refundDate, seenAt) VALUES (1, 'x', '2026-12-15', 0)")
    db.execSQL("INSERT INTO applied_refunds (refundKey, appliedAt) VALUES ('costco:x#0', 0)")
    db.query("SELECT claimCheckAck FROM adjustments").use { c -> assertTrue(!c.moveToFirst()) }
  }

  @Test
  fun v5_upgrade_keeps_data_and_adds_history_department_fuel_and_category_overrides() {
    helper.createDatabase(name, 5).use { db ->
      db.execSQL(
        "INSERT INTO accounts (id, label, colorIndex, role, sortOrder, membershipNumber, lastSyncAt, lastSyncOk, lastSyncMessage, " +
          "lastReminderAt, createdAt, store) VALUES (1, 'Me', 0, 'PRIMARY', 0, '', NULL, 1, '', NULL, 1764600000000, 'costco')",
      )
      db.execSQL(
        "INSERT INTO receipts (id, barcode, purchaseDate, warehouseName, warehouseNumber, channel, source, subtotalCents, totalCents, " +
          "dedupKey, createdAt) VALUES (5, '21000100000002612150005', '2026-12-15', 'SAMPLE TOWN', '1001', 'warehouse', 'costco_sync', NULL, NULL, " +
          "'bc:5', 1764600000000)",
      )
      db.execSQL(
        "INSERT INTO receipt_items (id, receiptId, itemNumber, description, qty, unitPriceCents, instantSavingsCents, netUnitCents, expiresOn) " +
          "VALUES (50, 5, '1234567', 'SAMPLE TOWELS', 2, 1299, 0, 1299, '2027-01-14')",
      )
    }
    val db = helper.runMigrationsAndValidate(name, 6, true, MIGRATION_5_6)
    db.query("SELECT qty, unitPriceCents, department, fuelQuantity, fuelPriceMilli FROM receipt_items WHERE id = 50").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(2, c.getInt(0))
      assertEquals(1299L, c.getLong(1))
      assertTrue(c.isNull(2) && c.isNull(3) && c.isNull(4))
    }
    db.query("SELECT historyFrom, historyComplete FROM accounts WHERE id = 1").use { c ->
      assertTrue(c.moveToFirst())
      assertTrue(c.isNull(0))
      assertEquals(0, c.getInt(1))
    }
    db.execSQL("INSERT INTO category_overrides (itemNumber, category, updatedAt) VALUES ('1234567', 'Paper Goods', 0)")
  }

  @Test
  fun v6_upgrade_adds_item_info_and_keeps_overrides() {
    helper.createDatabase(name, 6).use { db ->
      db.execSQL("INSERT INTO category_overrides (itemNumber, category, updatedAt) VALUES ('1234567', 'Paper Goods', 0)")
    }
    val db = helper.runMigrationsAndValidate(name, 7, true, MIGRATION_6_7)
    db.query("SELECT category FROM category_overrides WHERE itemNumber = '1234567'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("Paper Goods", c.getString(0))
    }
    db.execSQL("INSERT INTO item_info (itemNumber, updatedAt) VALUES ('1234567', 0)")
    db.query("SELECT store, readableName, category, categorySource, confidence, lookupStatus, lookedUpAt FROM item_info").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("costco", c.getString(0))
      assertEquals("", c.getString(1))
      assertEquals(0.0, c.getDouble(4), 0.0)
      assertTrue(c.isNull(6))
    }
  }

  @Test
  fun v7_members_become_store_accounts_and_people_with_references_kept() {
    helper.createDatabase(name, 7).use { db ->
      val cols = "id, label, colorIndex, role, sortOrder, membershipNumber, lastSyncAt, lastSyncOk, lastSyncMessage, lastReminderAt, createdAt, store"
      db.execSQL("INSERT INTO accounts ($cols) VALUES (1, 'Me', 0, 'PRIMARY', 0, '111122223333', 1764600000000, 1, 'ok', NULL, 0, 'costco')")
      db.execSQL("INSERT INTO accounts ($cols) VALUES (2, 'Sam', 3, 'HOUSEHOLD', 1, '', 1764600000000, 0, 'Sign in', NULL, 0, 'costco')")
      db.execSQL("INSERT INTO accounts ($cols) VALUES (3, ' me ', 5, NULL, 2, '10100000000000001', NULL, 1, '', NULL, 0, 'samsclub')")
      db.execSQL(
        "INSERT INTO receipts (id, barcode, purchaseDate, warehouseName, warehouseNumber, channel, source, subtotalCents, totalCents, " +
          "dedupKey, createdAt, accountId) VALUES (5, 'b5', '2026-12-15', 'SAMPLE TOWN', '1001', 'warehouse', 'costco_sync', NULL, NULL, 'bc:5', 0, 2)",
      )
      db.execSQL("INSERT INTO unread_refunds (accountId, barcode, refundDate, seenAt) VALUES (2, 'r1', '2026-12-16', 0)")
    }
    val db = helper.runMigrationsAndValidate(name, 8, true, MIGRATION_7_8)
    db.query("SELECT id, label, membershipNumber, webProfileName, status, barcodeFormat, ownerPersonId FROM store_accounts ORDER BY id").use { c ->
      val rows = mutableListOf<List<String?>>()
      while (c.moveToNext()) rows += (0 until 7).map { if (c.isNull(it)) null else c.getString(it) }
      assertEquals(listOf("1", "Me", "111122223333", "Default", "CONNECTED", "CODE_128"), rows[0].take(6))
      assertEquals(listOf("2", "Sam", "", "acct-2", "NEEDS_SIGN_IN", "CODE_128"), rows[1].take(6))
      assertEquals(listOf("3", " me ", "10100000000000001", "acct-3", "CARD_ONLY", "CODE_128"), rows[2].take(6))
      // "Me" and " me " are one person; Sam is another.
      assertEquals(rows[0][6], rows[2][6])
      assertTrue(rows[0][6] != rows[1][6])
    }
    db.query("SELECT name, colorIndex FROM people ORDER BY id").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("Me", c.getString(0))
      assertEquals(0, c.getInt(1))
      assertTrue(c.moveToNext())
      assertEquals("Sam", c.getString(0))
      assertEquals(3, c.getInt(1))
      assertTrue(!c.moveToNext())
    }
    db.query("SELECT accountId FROM receipts WHERE id = 5").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(2L, c.getLong(0))
    }
    db.query("SELECT accountId FROM unread_refunds").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(2L, c.getLong(0))
    }
    db.execSQL("INSERT INTO skipped_receipts (dedupKey, skippedAt) VALUES ('bc:9', 0)")
  }

  @Test
  fun v8_item_info_gets_ai_columns_and_keeps_rows() {
    helper.createDatabase(name, 8).use { db ->
      db.execSQL("INSERT INTO item_info (itemNumber, readableName, category, categorySource, updatedAt) VALUES ('782796', 'Sample water', 'Other', 'OTHER', 0)")
    }
    val db = helper.runMigrationsAndValidate(name, 9, true, MIGRATION_8_9)
    db.query("SELECT readableName, category, aiCategory, aiConfidence FROM item_info WHERE itemNumber = '782796'").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("Sample water", c.getString(0))
      assertEquals("Other", c.getString(1))
      assertEquals("", c.getString(2))
      assertEquals(0.0, c.getDouble(3), 0.0)
    }
  }

  @Test
  fun v9_item_info_gets_ai_name_columns() {
    helper.createDatabase(name, 9).use { db ->
      db.execSQL("INSERT INTO item_info (itemNumber, category, aiCategory, aiConfidence, updatedAt) VALUES ('782796', 'Beverages', 'Beverages', 0.8, 0)")
    }
    val db = helper.runMigrationsAndValidate(name, 10, true, MIGRATION_9_10)
    db.query("SELECT category, aiCategory, aiConfidence, aiName, aiSubcategory, aiInputHash FROM item_info").use { c ->
      assertTrue(c.moveToFirst())
      assertEquals("Beverages", c.getString(1))
      assertEquals(0.8, c.getDouble(2), 0.0)
      assertEquals("", c.getString(3))
      assertEquals("", c.getString(5))
    }
  }
}
