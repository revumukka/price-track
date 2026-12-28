package com.revanthmukka.pricetrack.data.repo

import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.CategoryOverrideEntity
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.domain.insights.Categories
import com.revanthmukka.pricetrack.domain.insights.PurchaseLine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** Purchases, category choices and deal history for History > Insights. */
@Singleton
class InsightsRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val clock: Clock,
  ) {
    fun observeLines(): Flow<List<PurchaseLine>> = db.insightsDao().observeLines().distinctUntilChanged()

    /** itemNumber (or "dept:17") to category. */
    fun observeOverrides(): Flow<Map<String, String>> =
      db
        .categoryDao()
        .observeAll()
        .map { list -> list.associate { it.itemNumber to it.category } }
        .distinctUntilChanged()

    fun observeDeals(
      itemNumber: String,
      store: String,
    ): Flow<List<DealEntity>> = db.insightsDao().observeDeals(itemNumber, store)

    /** Sticks [category] to the item number, or to the whole department when [department] is set. */
    suspend fun setCategory(
      itemNumber: String,
      category: String,
      department: Int? = null,
    ) {
      val key = department?.let(Categories::departmentKey) ?: itemNumber
      if (key.isBlank() || category.isBlank()) return
      db.categoryDao().upsert(CategoryOverrideEntity(key, category.trim(), clock.instant()))
      // A department name only reaches this item once its own choice is gone.
      if (department != null && itemNumber.isNotBlank()) db.categoryDao().delete(itemNumber)
    }

    /** Back to the automatic category for the item number. */
    suspend fun resetCategory(itemNumber: String) {
      if (itemNumber.isNotBlank()) db.categoryDao().delete(itemNumber)
    }
  }
