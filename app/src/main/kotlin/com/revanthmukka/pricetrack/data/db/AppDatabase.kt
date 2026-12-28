package com.revanthmukka.pricetrack.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.time.Instant
import java.time.LocalDate

class Converters {
  @TypeConverter
  fun localDateToString(value: LocalDate?): String? = value?.toString()

  @TypeConverter
  fun stringToLocalDate(value: String?): LocalDate? = value?.let(LocalDate::parse)

  @TypeConverter
  fun instantToLong(value: Instant?): Long? = value?.toEpochMilli()

  @TypeConverter
  fun longToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)
}

@Database(
  entities = [
    ReceiptEntity::class,
    ReceiptItemEntity::class,
    DealEntity::class,
    AdjustmentEntity::class,
    CouponPageEntity::class,
    AccountEntity::class,
    StoreOverrideEntity::class,
    UnreadRefundEntity::class,
    AppliedRefundEntity::class,
    CategoryOverrideEntity::class,
    ItemInfoEntity::class,
    PersonEntity::class,
    SkippedReceiptEntity::class,
  ],
  version = 10,
  exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
  abstract fun receiptDao(): ReceiptDao

  abstract fun dealDao(): DealDao

  abstract fun adjustmentDao(): AdjustmentDao

  abstract fun accountDao(): AccountDao

  abstract fun storeDao(): StoreDao

  abstract fun categoryDao(): CategoryDao

  abstract fun itemInfoDao(): ItemInfoDao

  abstract fun insightsDao(): InsightsDao

  abstract fun personDao(): PersonDao

  companion object {
    const val NAME = "price-track.db"

    /** Explicit migrations only (no destructive fallback). */
    val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10)

    /** Inserts the default "Primary" Costco account (id 1). */
    fun insertDefaultAccount(db: SupportSQLiteDatabase) {
      db.execSQL(
        "INSERT OR IGNORE INTO store_accounts (id, store, label, colorIndex, role, sortOrder, membershipNumber, lastSyncAt, " +
          "lastSyncOk, lastSyncMessage, lastReminderAt, createdAt, webProfileName, status) " +
          "VALUES (1, 'costco', 'Primary', 0, 'PRIMARY', 0, '', NULL, 1, '', NULL, ?, 'Default', 'CARD_ONLY')",
        arrayOf<Any>(System.currentTimeMillis()),
      )
    }
  }
}

/**
 * Price Track 2.1 -> 2.2: returns (returnedQty, returnedAt, returnSource on items), a reason for
 * closed suggestions, and regular/final prices on deals. Columns are added in place; nothing is
 * rebuilt or dropped.
 */
val MIGRATION_1_2 =
  object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `returnedQty` INTEGER NOT NULL DEFAULT 0")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `returnedAt` INTEGER")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `returnSource` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `adjustments` ADD COLUMN `resolvedReason` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `deals` ADD COLUMN `regularPriceCents` INTEGER")
      db.execSQL("ALTER TABLE `deals` ADD COLUMN `finalPriceCents` INTEGER")
    }
  }

/**
 * Price Track 2.2 -> 2.3.1: claimed price adjustments and refunds to review on items, a shelf price
 * on deals, and the coupon parser version per scanned page (so pages read before YOUR COST parsing
 * are read again once). Columns are added in place; nothing is rebuilt or dropped.
 */
val MIGRATION_2_3 =
  object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `claimedAt` INTEGER")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `claimedCents` INTEGER")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `claimSource` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `reviewRefundCents` INTEGER")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `reviewRefundQty` INTEGER NOT NULL DEFAULT 0")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `reviewRefundSource` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `deals` ADD COLUMN `shelfPriceCents` INTEGER")
      db.execSQL("ALTER TABLE `coupon_pages` ADD COLUMN `parserVersion` INTEGER NOT NULL DEFAULT 1")
    }
  }

/** Price Track 2.3.2: costco.com prices on deals ("Get prices from Costco.com"). Columns added in place. */
val MIGRATION_3_4 =
  object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE `deals` ADD COLUMN `onlinePriceCents` INTEGER")
      db.execSQL("ALTER TABLE `deals` ADD COLUMN `onlineFinalCents` INTEGER")
      db.execSQL("ALTER TABLE `deals` ADD COLUMN `onlineUrl` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `deals` ADD COLUMN `onlineCheckedAt` INTEGER")
      db.execSQL("ALTER TABLE `deals` ADD COLUMN `onlineStatus` TEXT NOT NULL DEFAULT ''")
    }
  }

/**
 * Price Track 2.3.5: unread refund receipts per member, the "Not yet" answer on suggestions, and a
 * ledger of applied refund lines. One-time repair: refund receipts saved by 2.3.3 without amounts kept
 * their lines as $0 purchases; those rows (never claimed or returned) are removed so the next sync can
 * read the real refund lines.
 */
val MIGRATION_4_5 =
  object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `unread_refunds` (`accountId` INTEGER NOT NULL, `barcode` TEXT NOT NULL, " +
          "`refundDate` TEXT NOT NULL, `seenAt` INTEGER NOT NULL, PRIMARY KEY(`accountId`, `barcode`))",
      )
      db.execSQL("ALTER TABLE `adjustments` ADD COLUMN `claimCheckAck` TEXT")
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `applied_refunds` (`refundKey` TEXT NOT NULL, `appliedAt` INTEGER NOT NULL, PRIMARY KEY(`refundKey`))",
      )
      val bogus =
        "SELECT id FROM receipt_items WHERE unitPriceCents = 0 AND claimedAt IS NULL AND returnedQty = 0 " +
          "AND receiptId IN (SELECT id FROM receipts WHERE channel = 'refund')"
      db.execSQL("DELETE FROM adjustments WHERE receiptItemId IN ($bogus)")
      db.execSQL("DELETE FROM receipt_items WHERE id IN ($bogus)")
    }
  }

/**
 * Price Track 2.5.0: full Costco history (how far back each member's import reached), department and
 * fuel fields on receipt lines (for Insights and gas), and the user's category per item number.
 * Columns and a table are added in place; nothing is rebuilt or dropped.
 */
val MIGRATION_5_6 =
  object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE `accounts` ADD COLUMN `historyFrom` TEXT")
      db.execSQL("ALTER TABLE `accounts` ADD COLUMN `historyComplete` INTEGER NOT NULL DEFAULT 0")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `department` INTEGER")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `fuelQuantity` REAL")
      db.execSQL("ALTER TABLE `receipt_items` ADD COLUMN `fuelPriceMilli` INTEGER")
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `category_overrides` (`itemNumber` TEXT NOT NULL, `category` TEXT NOT NULL, " +
          "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`itemNumber`))",
      )
    }
  }

/** Price Track 2.5.2: readable names and automatic categories per item number (item_info). A table is added; nothing is dropped. */
val MIGRATION_6_7 =
  object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `item_info` (`itemNumber` TEXT NOT NULL, `store` TEXT NOT NULL DEFAULT 'costco', " +
          "`readableName` TEXT NOT NULL DEFAULT '', `category` TEXT NOT NULL DEFAULT '', `categorySource` TEXT NOT NULL DEFAULT '', " +
          "`confidence` REAL NOT NULL DEFAULT 0, `costcoName` TEXT NOT NULL DEFAULT '', `costcoBreadcrumb` TEXT NOT NULL DEFAULT '', " +
          "`lookupStatus` TEXT NOT NULL DEFAULT '', `lookedUpAt` INTEGER, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`itemNumber`))",
      )
    }
  }

/**
 * Price Track 2.6.0: store accounts. The members table becomes store_accounts (same ids, so every
 * receipt, suggestion, refund and widget setting keeps pointing at the right row), with an owner,
 * barcode format, the WebView profile name each sign-in already uses, and a status. Each distinct
 * member name becomes a person with the same color. Skipped trips from the review step get a table.
 * Nothing is dropped.
 */
val MIGRATION_7_8 =
  object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE `accounts` RENAME TO `store_accounts`")
      db.execSQL("ALTER TABLE `store_accounts` ADD COLUMN `ownerPersonId` INTEGER")
      db.execSQL("ALTER TABLE `store_accounts` ADD COLUMN `barcodeFormat` TEXT NOT NULL DEFAULT 'CODE_128'")
      db.execSQL("ALTER TABLE `store_accounts` ADD COLUMN `webProfileName` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `store_accounts` ADD COLUMN `status` TEXT NOT NULL DEFAULT ''")
      // Same rule AccountSessions has always used: id 1 is WebView's default profile, others "acct-<id>".
      db.execSQL("UPDATE store_accounts SET webProfileName = CASE WHEN id = 1 THEN 'Default' ELSE 'acct-' || id END")
      db.execSQL(
        "UPDATE store_accounts SET status = CASE WHEN lastSyncAt IS NULL THEN 'CARD_ONLY' " +
          "WHEN lastSyncOk = 1 THEN 'CONNECTED' ELSE 'NEEDS_SIGN_IN' END",
      )
      db.execSQL(
        "CREATE TABLE IF NOT EXISTS `people` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `colorIndex` INTEGER NOT NULL)",
      )
      db.execSQL(
        "INSERT INTO people (name, colorIndex) SELECT trim(a.label), a.colorIndex FROM store_accounts a " +
          "WHERE a.id = (SELECT b.id FROM store_accounts b WHERE lower(trim(b.label)) = lower(trim(a.label)) ORDER BY b.sortOrder, b.id LIMIT 1) " +
          "ORDER BY a.sortOrder, a.id",
      )
      db.execSQL(
        "UPDATE store_accounts SET ownerPersonId = (SELECT p.id FROM people p WHERE lower(p.name) = lower(trim(store_accounts.label)) ORDER BY p.id LIMIT 1)",
      )
      db.execSQL("CREATE TABLE IF NOT EXISTS `skipped_receipts` (`dedupKey` TEXT NOT NULL, `skippedAt` INTEGER NOT NULL, PRIMARY KEY(`dedupKey`))")
    }
  }

/** Price Track 2.6.2: on-device AI category per item (item_info). Columns added in place. */
val MIGRATION_8_9 =
  object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE `item_info` ADD COLUMN `aiCategory` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `item_info` ADD COLUMN `aiConfidence` REAL NOT NULL DEFAULT 0")
    }
  }

/** Price Track 2.6.4: on-device AI names, subcategories and input fingerprints per item (item_info). Columns added in place. */
val MIGRATION_9_10 =
  object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE `item_info` ADD COLUMN `aiName` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `item_info` ADD COLUMN `aiSubcategory` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `item_info` ADD COLUMN `aiInputHash` TEXT NOT NULL DEFAULT ''")
    }
  }
