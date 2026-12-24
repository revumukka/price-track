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
  ],
  version = 4,
  exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
  abstract fun receiptDao(): ReceiptDao

  abstract fun dealDao(): DealDao

  abstract fun adjustmentDao(): AdjustmentDao

  abstract fun accountDao(): AccountDao

  abstract fun storeDao(): StoreDao

  companion object {
    const val NAME = "price-track.db"

    /** Explicit migrations only (no destructive fallback). */
    val MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)

    /** Inserts the default "Primary" Costco account (id 1). */
    fun insertDefaultAccount(db: SupportSQLiteDatabase) {
      db.execSQL(
        "INSERT OR IGNORE INTO accounts (id, store, label, colorIndex, role, sortOrder, membershipNumber, lastSyncAt, " +
          "lastSyncOk, lastSyncMessage, lastReminderAt, createdAt) VALUES (1, 'costco', 'Primary', 0, 'PRIMARY', 0, '', NULL, 1, '', NULL, ?)",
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
