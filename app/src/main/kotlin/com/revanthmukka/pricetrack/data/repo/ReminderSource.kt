package com.revanthmukka.pricetrack.data.repo

import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.OpenItemRow
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Open purchase items for deadline reminders, and which reminder each has already had. */
@Singleton
class ReminderSource
  @Inject
  constructor(
    private val db: AppDatabase,
  ) {
    suspend fun openItems(today: LocalDate): List<OpenItemRow> = db.receiptDao().openItems(today)

    suspend fun setReminded(
      itemId: Long,
      daysLeft: Int,
    ) = db.receiptDao().setReminded(itemId, daysLeft)
  }
