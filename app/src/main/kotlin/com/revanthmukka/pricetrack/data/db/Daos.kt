package com.revanthmukka.pricetrack.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import kotlinx.coroutines.flow.Flow
import java.time.Instant

@Dao
interface ReceiptDao {
  @Query(
    """
    SELECT r.id, r.barcode, r.purchaseDate, r.warehouseName, r.warehouseNumber, r.source,
           r.totalCents, r.subtotalCents,
           COUNT(ri.id) AS itemCount,
           SUM(ri.netUnitCents * ri.qty) AS itemsTotalCents,
           MIN(ri.expiresOn) AS expiresOn, r.accountId, r.alsoSeenIn
    FROM receipts r
    LEFT JOIN receipt_items ri ON ri.receiptId = r.id
    GROUP BY r.id
    ORDER BY r.purchaseDate DESC, r.id DESC
    """,
  )
  fun observeSummaries(): Flow<List<ReceiptSummary>>

  @Transaction
  @Query("SELECT * FROM receipts WHERE id = :id")
  fun observeWithItems(id: Long): Flow<ReceiptWithItems?>

  @Query("SELECT id FROM receipts WHERE dedupKey = :key LIMIT 1")
  suspend fun findIdByDedupKey(key: String): Long?

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertReceipt(receipt: ReceiptEntity): Long

  @Insert
  suspend fun insertItems(items: List<ReceiptItemEntity>)

  @Insert
  suspend fun insertItem(item: ReceiptItemEntity): Long

  @Query("DELETE FROM receipts WHERE id = :id")
  suspend fun deleteReceipt(id: Long)

  @Query("DELETE FROM receipt_items WHERE id = :id")
  suspend fun deleteItem(id: Long)

  @Query(
    """
    SELECT ri.id, ri.itemNumber, ri.description, ri.qty, ri.unitPriceCents, ri.instantSavingsCents,
           r.purchaseDate, ri.expiresOn
    FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId
    """,
  )
  suspend fun matchItems(): List<MatchItemRow>

  @Query("SELECT COUNT(*) FROM receipts")
  fun observeCount(): Flow<Int>

  @Query("SELECT MAX(createdAt) FROM receipts WHERE source = :source")
  suspend fun lastCreatedAt(source: String): Instant?

  @Query("SELECT id, accountId, alsoSeenIn FROM receipts WHERE dedupKey = :key LIMIT 1")
  suspend fun findOwner(key: String): ReceiptOwnerRow?

  @Query("UPDATE receipts SET accountId = :accountId, alsoSeenIn = :alsoSeenIn WHERE id = :id")
  suspend fun updateOwner(
    id: Long,
    accountId: Long,
    alsoSeenIn: String,
  )

  @Query("UPDATE receipts SET accountId = :to WHERE accountId = :from")
  suspend fun moveAccount(
    from: Long,
    to: Long,
  )

  @Query("DELETE FROM receipts WHERE accountId = :accountId")
  suspend fun deleteForAccount(accountId: Long)

  @Query("SELECT COUNT(*) FROM receipts WHERE accountId = :accountId")
  suspend fun countForAccount(accountId: Long): Int

  @Query("SELECT id, accountId, alsoSeenIn FROM receipts WHERE alsoSeenIn != ''")
  suspend fun receiptsSeenElsewhere(): List<ReceiptOwnerRow>

  @Transaction
  @Query("SELECT * FROM receipts ORDER BY purchaseDate, id")
  suspend fun allWithItems(): List<ReceiptWithItems>
}

@Dao
interface AccountDao {
  @Query("SELECT * FROM accounts ORDER BY sortOrder, id")
  fun observeAll(): Flow<List<AccountEntity>>

  @Query("SELECT * FROM accounts ORDER BY sortOrder, id")
  suspend fun all(): List<AccountEntity>

  @Query("SELECT * FROM accounts WHERE id = :id")
  suspend fun get(id: Long): AccountEntity?

  @Insert
  suspend fun insert(account: AccountEntity): Long

  @Update
  suspend fun update(account: AccountEntity)

  @Update
  suspend fun updateAll(accounts: List<AccountEntity>)

  @Query("DELETE FROM accounts WHERE id = :id")
  suspend fun delete(id: Long)

  @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM accounts")
  suspend fun nextSortOrder(): Int
}

@Dao
interface DealDao {
  @Query("SELECT * FROM deals ORDER BY promoEnd IS NULL, promoEnd DESC, itemName COLLATE NOCASE")
  fun observeAll(): Flow<List<DealEntity>>

  @Query("SELECT * FROM deals")
  suspend fun all(): List<DealEntity>

  @Query("SELECT * FROM deals WHERE dedupKey = :key LIMIT 1")
  suspend fun findByDedupKey(key: String): DealEntity?

  @Insert
  suspend fun insert(deal: DealEntity): Long

  @Update
  suspend fun update(deal: DealEntity)

  @Query("DELETE FROM deals WHERE id = :id")
  suspend fun delete(id: Long)

  @Query("SELECT pageUrl FROM coupon_pages WHERE postUrl = :postUrl")
  suspend fun scannedPages(postUrl: String): List<String>

  @Query("SELECT promoStart, promoEnd FROM coupon_pages WHERE postUrl = :postUrl")
  suspend fun pageRanges(postUrl: String): List<PageRangeRow>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertPage(page: CouponPageEntity)

  @Query("SELECT COUNT(*) FROM coupon_pages")
  suspend fun pageCount(): Int
}

@Dao
interface AdjustmentDao {
  @Query(
    """
    SELECT a.id, a.receiptItemId, a.dealId, a.savingsPerUnitCents, a.totalSavingsCents, a.estimatedSaleCents,
           a.status, a.matchType, a.supersededById, a.actualRefundCents, a.resolvedAt,
           ri.itemNumber, ri.description, ri.qty, ri.unitPriceCents, ri.instantSavingsCents, ri.netUnitCents,
           ri.expiresOn, r.id AS receiptId, r.purchaseDate, r.warehouseName, r.warehouseNumber,
           d.itemName AS dealTitle, d.source AS dealSource, d.sourceUrl, d.quantityLimit, d.promoStart,
           d.promoEnd, d.promoType, d.discountCents, d.promoPriceCents, d.ocrText AS dealOcrText, r.accountId
    FROM adjustments a
    JOIN receipt_items ri ON ri.id = a.receiptItemId
    JOIN receipts r ON r.id = ri.receiptId
    JOIN deals d ON d.id = a.dealId
    WHERE a.status IN ('ELIGIBLE', 'UPCOMING')
    """,
  )
  fun observeOpen(): Flow<List<AdjustmentRow>>

  @Query(
    """
    SELECT a.id, a.receiptItemId, a.dealId, a.savingsPerUnitCents, a.totalSavingsCents, a.estimatedSaleCents,
           a.status, a.matchType, a.supersededById, a.actualRefundCents, a.resolvedAt,
           ri.itemNumber, ri.description, ri.qty, ri.unitPriceCents, ri.instantSavingsCents, ri.netUnitCents,
           ri.expiresOn, r.id AS receiptId, r.purchaseDate, r.warehouseName, r.warehouseNumber,
           d.itemName AS dealTitle, d.source AS dealSource, d.sourceUrl, d.quantityLimit, d.promoStart,
           d.promoEnd, d.promoType, d.discountCents, d.promoPriceCents, d.ocrText AS dealOcrText, r.accountId
    FROM adjustments a
    JOIN receipt_items ri ON ri.id = a.receiptItemId
    JOIN receipts r ON r.id = ri.receiptId
    JOIN deals d ON d.id = a.dealId
    WHERE a.status IN ('ADJUSTED', 'DISMISSED') AND a.supersededById IS NULL
    ORDER BY a.resolvedAt DESC
    """,
  )
  fun observeHistory(): Flow<List<AdjustmentRow>>

  @Query("SELECT COALESCE(SUM(actualRefundCents), 0) FROM adjustments WHERE status = 'ADJUSTED'")
  fun observeLifetimeSaved(): Flow<Long>

  @Query("SELECT id, receiptItemId, dealId, status FROM adjustments")
  suspend fun allLite(): List<AdjustmentLite>

  @Query("SELECT * FROM adjustments WHERE id = :id")
  suspend fun get(id: Long): AdjustmentEntity?

  @Insert
  suspend fun insert(entity: AdjustmentEntity): Long

  @Query(
    """
    UPDATE adjustments SET savingsPerUnitCents = :perUnit, totalSavingsCents = :total,
      estimatedSaleCents = :estSale, status = :status, matchType = :matchType, updatedAt = :now
    WHERE id = :id
    """,
  )
  suspend fun updateComputed(
    id: Long,
    perUnit: Long,
    total: Long,
    estSale: Long?,
    status: AdjustmentStatus,
    matchType: com.revanthmukka.pricetrack.domain.MatchType,
    now: Instant,
  )

  @Query("DELETE FROM adjustments WHERE id IN (:ids)")
  suspend fun deleteIds(ids: List<Long>)

  @Query(
    """
    UPDATE adjustments SET status = :status, actualRefundCents = :refund, resolvedAt = :now, updatedAt = :now,
      supersededById = NULL
    WHERE id = :id
    """,
  )
  suspend fun resolve(
    id: Long,
    status: AdjustmentStatus,
    refund: Long?,
    now: Instant,
  )

  /** Auto-dismiss the other open suggestions for the same receipt item. */
  @Query(
    """
    UPDATE adjustments SET status = 'DISMISSED', supersededById = :resolvedId, resolvedAt = :now, updatedAt = :now
    WHERE receiptItemId = :itemId AND id != :resolvedId AND status IN ('ELIGIBLE', 'UPCOMING', 'EXPIRED')
    """,
  )
  suspend fun supersedeSiblings(
    itemId: Long,
    resolvedId: Long,
    now: Instant,
  )

  @Query(
    """
    UPDATE adjustments SET status = 'ELIGIBLE', actualRefundCents = NULL, resolvedAt = NULL,
      supersededById = NULL, updatedAt = :now
    WHERE id = :id OR supersededById = :id
    """,
  )
  suspend fun reopen(
    id: Long,
    now: Instant,
  )

  @Delete
  suspend fun delete(entity: AdjustmentEntity)
}

@Dao
interface StoreDao {
  @Query("SELECT * FROM store_overrides")
  fun observeOverrides(): Flow<List<StoreOverrideEntity>>

  @Query("SELECT * FROM store_overrides")
  suspend fun overrides(): List<StoreOverrideEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(entity: StoreOverrideEntity)
}
