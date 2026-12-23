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
  version = 1,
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

    /** Price Track 2.0 starts a fresh database (new app id); future schema changes add migrations here. */
    val MIGRATIONS = emptyArray<Migration>()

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
