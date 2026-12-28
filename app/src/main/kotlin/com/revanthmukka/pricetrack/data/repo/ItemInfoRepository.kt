package com.revanthmukka.pricetrack.data.repo

import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.ItemInfoEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** "Improving categories… 120/450". */
data class RecategorizeProgress(
  val done: Int,
  val total: Int,
)

/**
 * Readable names and automatic categories per item number (item_info), filled by the background
 * recategorize pass and by Costco.com lookups. The user's own category stays in category_overrides
 * and always wins when read.
 */
@Singleton
class ItemInfoRepository
  @Inject
  constructor(
    private val db: AppDatabase,
  ) {
    private val _progress = MutableStateFlow<RecategorizeProgress?>(null)

    /** Non-null while categories are being improved in the background. */
    val progress: StateFlow<RecategorizeProgress?> = _progress.asStateFlow()

    fun observeInfo(): Flow<Map<String, ItemInfoEntity>> = db.itemInfoDao().observeAll().map { list -> list.associateBy { it.itemNumber } }

    internal fun setProgress(value: RecategorizeProgress?) {
      _progress.value = value
    }
  }
