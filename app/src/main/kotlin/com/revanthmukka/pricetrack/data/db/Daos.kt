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
  @Query("DELETE FROM unread_refunds WHERE accountId = :accountId")
  suspend fun clearUnreadRefunds(accountId: Long)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertUnreadRefunds(rows: List<UnreadRefundEntity>)

  @Query("SELECT MAX(refundDate) FROM unread_refunds WHERE accountId = :accountId")
  suspend fun latestUnreadRefund(accountId: Long): java.time.LocalDate?

  @Query("SELECT barcode FROM receipts WHERE barcode IN (:barcodes)")
  suspend fun existingBarcodes(barcodes: List<String>): List<String>

  /** This member's receipts already saved with priced lines (a full import skips them). */
  @Query(
    "SELECT r.barcode FROM receipts r WHERE r.accountId = :accountId AND r.barcode != '' AND " +
      "EXISTS (SELECT 1 FROM receipt_items ri WHERE ri.receiptId = r.id AND ri.unitPriceCents > 0)",
  )
  suspend fun pricedBarcodes(accountId: Long): List<String>

  @Query("SELECT MAX(purchaseDate) FROM receipts WHERE accountId = :accountId AND store = 'costco'")
  suspend fun latestCostcoDate(accountId: Long): java.time.LocalDate?

  @Query("SELECT MAX(purchaseDate) FROM receipts WHERE accountId = :accountId AND store = :store")
  suspend fun latestDate(
    accountId: Long,
    store: String,
  ): java.time.LocalDate?

  /** This account's receipts at [store] that still have $0 lines (prices pending), newest first. */
  @Query(
    "SELECT r.barcode FROM receipts r WHERE r.accountId = :accountId AND r.store = :store AND r.barcode != '' AND " +
      "EXISTS (SELECT 1 FROM receipt_items ri WHERE ri.receiptId = r.id AND ri.unitPriceCents = 0 AND ri.returnedQty < ri.qty) " +
      "ORDER BY r.purchaseDate DESC",
  )
  suspend fun pendingPriceBarcodes(
    accountId: Long,
    store: String,
  ): List<String>

  /** Item numbers of a store's purchases still inside their adjustment window (not fully returned), newest first. */
  @Query(
    "SELECT ri.itemNumber FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId " +
      "WHERE r.store = :store AND ri.expiresOn >= :today AND ri.returnedQty < ri.qty AND ri.itemNumber != '' " +
      "GROUP BY ri.itemNumber ORDER BY MAX(r.purchaseDate) DESC",
  )
  suspend fun openItemNumbers(
    store: String,
    today: java.time.LocalDate,
  ): List<String>

  /** "Receipts: 312 since Mar 2024" per member. */
  @Query("SELECT accountId, COUNT(*) AS count, MIN(purchaseDate) AS since FROM receipts GROUP BY accountId")
  fun observeAccountCounts(): Flow<List<MemberReceiptCount>>

  @Query("SELECT accountId, COUNT(*) AS count, MIN(purchaseDate) AS since FROM receipts WHERE store = 'costco' GROUP BY accountId")
  fun observeCostcoCounts(): Flow<List<MemberReceiptCount>>

  /** Receipts per year and how many have priced lines (diagnostics, counts only). */
  @Query(
    "SELECT substr(purchaseDate, 1, 4) AS year, COUNT(*) AS count, " +
      "SUM(CASE WHEN EXISTS (SELECT 1 FROM receipt_items ri WHERE ri.receiptId = receipts.id AND ri.unitPriceCents > 0) THEN 1 ELSE 0 END) AS withDetails " +
      "FROM receipts WHERE accountId = :accountId AND store = 'costco' GROUP BY year ORDER BY year",
  )
  suspend fun yearStats(accountId: Long): List<YearReceiptStats>

  @Query("SELECT refundKey FROM applied_refunds WHERE refundKey IN (:keys)")
  suspend fun appliedRefundKeys(keys: List<String>): List<String>

  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertAppliedRefunds(rows: List<AppliedRefundEntity>)

  /** Items already touched by a refund receipt (before the ledger existed). */
  @Query("SELECT COUNT(*) FROM receipt_items WHERE returnSource = :origin OR reviewRefundSource = :origin OR claimSource = :detected")
  suspend fun refundOriginUses(
    origin: String,
    detected: String,
  ): Int

  @Update
  suspend fun updateItem(item: ReceiptItemEntity)

  @Query(
    """
    SELECT r.id, r.barcode, r.purchaseDate, r.warehouseName, r.warehouseNumber, r.source,
           r.totalCents, r.subtotalCents,
           COUNT(ri.id) AS itemCount,
           SUM(ri.netUnitCents * ri.qty) AS itemsTotalCents,
           MIN(ri.expiresOn) AS expiresOn, r.accountId, r.alsoSeenIn, r.store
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

  @Query("SELECT * FROM receipts WHERE id = :id")
  suspend fun receipt(id: Long): ReceiptEntity?

  @Query("SELECT id, purchaseDate, warehouseName, totalCents, channel FROM receipts WHERE accountId = :accountId AND createdAt >= :since ORDER BY purchaseDate DESC, id DESC")
  suspend fun createdSince(
    accountId: Long,
    since: Instant,
  ): List<ReviewReceiptRow>

  /** The most paid per unit for each item number (a known price for the deal amount check). */
  @Query("SELECT itemNumber, MAX(unitPriceCents) AS cents FROM receipt_items WHERE unitPriceCents > 0 GROUP BY itemNumber")
  suspend fun maxPaidByItem(): List<ItemPaidRow>

  @Query("SELECT MAX(unitPriceCents) FROM receipt_items WHERE itemNumber = :itemNumber AND unitPriceCents > 0")
  suspend fun maxPaid(itemNumber: String): Long?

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
    SELECT ri.id, ri.itemNumber, ri.description, ri.qty - ri.returnedQty AS qty, ri.unitPriceCents, ri.instantSavingsCents,
           r.purchaseDate, ri.expiresOn, r.store
    FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId
    WHERE ri.returnedQty < ri.qty AND ri.claimedAt IS NULL
    """,
  )
  suspend fun matchItems(): List<MatchItemRow>

  @Query("SELECT COUNT(*) FROM receipts")
  fun observeCount(): Flow<Int>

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

  @Transaction
  @Query("SELECT * FROM receipts ORDER BY purchaseDate, id")
  suspend fun allWithItems(): List<ReceiptWithItems>

  @Query("SELECT ri.id, r.purchaseDate, ri.expiresOn FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId WHERE r.store = :store")
  suspend fun itemDates(store: String): List<ItemDateRow>

  @Query("UPDATE receipt_items SET expiresOn = :expiresOn WHERE id = :id")
  suspend fun setExpiresOn(
    id: Long,
    expiresOn: java.time.LocalDate,
  )

  @Query(
    """
    SELECT ri.id, r.store, ri.itemNumber, ri.idType, ri.upc, ri.productUrl, ri.description, ri.netUnitCents,
           ri.qty - ri.returnedQty AS qty, ri.expiresOn, ri.lastPriceCents, ri.lastPriceAt, ri.priceStatus, ri.needsTapCheck,
           ri.remindedAtDaysLeft, r.purchaseDate
    FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId
    WHERE ri.expiresOn >= :today AND ri.returnedQty < ri.qty AND ri.claimedAt IS NULL
    ORDER BY ri.expiresOn
    """,
  )
  suspend fun openItems(today: java.time.LocalDate): List<OpenItemRow>

  @Query(
    """
    SELECT ri.id, r.store, ri.itemNumber, ri.idType, ri.upc, ri.productUrl, ri.description, ri.netUnitCents,
           ri.qty - ri.returnedQty AS qty, ri.expiresOn, ri.lastPriceCents, ri.lastPriceAt, ri.priceStatus, ri.needsTapCheck,
           ri.remindedAtDaysLeft, r.purchaseDate
    FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId
    WHERE ri.expiresOn >= :today AND ri.needsTapCheck = 1 AND ri.returnedQty < ri.qty AND ri.claimedAt IS NULL
    ORDER BY ri.expiresOn
    """,
  )
  fun observeNeedsCheck(today: java.time.LocalDate): Flow<List<OpenItemRow>>

  @Query(
    """
    SELECT ri.id, r.store, ri.itemNumber, ri.idType, ri.upc, ri.productUrl, ri.description, ri.netUnitCents,
           ri.qty - ri.returnedQty AS qty, ri.expiresOn, ri.lastPriceCents, ri.lastPriceAt, ri.priceStatus, ri.needsTapCheck,
           ri.remindedAtDaysLeft, r.purchaseDate
    FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId
    WHERE ri.id = :id
    """,
  )
  suspend fun openItem(id: Long): OpenItemRow?

  @Query("UPDATE receipt_items SET priceStatus = :status, needsTapCheck = :needsTapCheck WHERE id = :id")
  suspend fun setPriceStatus(
    id: Long,
    status: String,
    needsTapCheck: Boolean,
  )

  @Query("UPDATE receipt_items SET lastPriceCents = :cents, lastPriceAt = :at, priceStatus = 'OK', needsTapCheck = 0 WHERE id = :id")
  suspend fun setPrice(
    id: Long,
    cents: Long,
    at: Instant,
  )

  @Query("UPDATE receipt_items SET remindedAtDaysLeft = :days WHERE id = :id")
  suspend fun setReminded(
    id: Long,
    days: Int,
  )

  @Query(
    """
    SELECT ri.id AS itemId, r.store, r.accountId, ri.itemNumber, ri.description AS name, ri.qty, ri.returnedQty,
           r.purchaseDate, r.barcode AS orderId, ri.netUnitCents, ri.claimedAt
    FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId
    WHERE r.store = :store AND ri.returnedQty < ri.qty
    ORDER BY r.purchaseDate DESC
    LIMIT 300
    """,
  )
  suspend fun returnCandidates(store: String): List<ReturnCandidateRow>

  @Query("UPDATE receipt_items SET returnedQty = :returnedQty, returnedAt = :at, returnSource = :source WHERE id = :id")
  suspend fun setReturned(
    id: Long,
    returnedQty: Int,
    at: Instant?,
    source: String,
  )

  @Query("SELECT * FROM receipt_items WHERE id = :id")
  suspend fun item(id: Long): ReceiptItemEntity?

  @Query("UPDATE receipt_items SET claimedAt = :at, claimedCents = :cents, claimSource = :source WHERE id = :id")
  suspend fun setClaimed(
    id: Long,
    at: Instant?,
    cents: Long?,
    source: String,
  )

  @Query("UPDATE receipt_items SET reviewRefundCents = :cents, reviewRefundQty = :qty, reviewRefundSource = :source WHERE id = :id")
  suspend fun setReviewRefund(
    id: Long,
    cents: Long?,
    qty: Int,
    source: String,
  )

  @Query("UPDATE receipt_items SET productUrl = :url WHERE id = :id")
  suspend fun setProductUrl(
    id: Long,
    url: String,
  )

  /** What was paid per unit for each product the user bought, for "Final about $Y (you paid $P)". */
  @Query(
    """
    SELECT r.store, ri.itemNumber, MIN(ri.netUnitCents) AS netUnitCents
    FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId
    WHERE ri.returnedQty < ri.qty
    GROUP BY r.store, ri.itemNumber
    """,
  )
  fun observePaid(): Flow<List<PaidRow>>

  @Query("SELECT store FROM receipts WHERE id = :receiptId")
  suspend fun storeOf(receiptId: Long): String?

  @Query("SELECT * FROM receipt_items WHERE receiptId = :receiptId")
  suspend fun itemsFor(receiptId: Long): List<ReceiptItemEntity>
}

@Dao
interface PersonDao {
  @Query("SELECT * FROM people ORDER BY id")
  fun observeAll(): Flow<List<PersonEntity>>

  @Query("SELECT * FROM people ORDER BY id")
  suspend fun all(): List<PersonEntity>

  @Insert
  suspend fun insert(person: PersonEntity): Long

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(people: List<PersonEntity>)

  @Query("INSERT OR IGNORE INTO skipped_receipts (dedupKey, skippedAt) VALUES (:dedupKey, :at)")
  suspend fun skipReceipt(
    dedupKey: String,
    at: Long,
  )

  @Query("SELECT dedupKey FROM skipped_receipts")
  suspend fun skippedReceiptKeys(): List<String>
}

@Dao
interface AccountDao {
  @Query("SELECT * FROM store_accounts ORDER BY sortOrder, id")
  fun observeAll(): Flow<List<AccountEntity>>

  @Query("SELECT * FROM store_accounts ORDER BY sortOrder, id")
  suspend fun all(): List<AccountEntity>

  @Query("SELECT * FROM store_accounts WHERE id = :id")
  suspend fun get(id: Long): AccountEntity?

  @Insert
  suspend fun insert(account: AccountEntity): Long

  @Update
  suspend fun update(account: AccountEntity)

  @Update
  suspend fun updateAll(accounts: List<AccountEntity>)

  @Query("DELETE FROM store_accounts WHERE id = :id")
  suspend fun delete(id: Long)

  @Query("SELECT COALESCE(MAX(sortOrder), -1) + 1 FROM store_accounts")
  suspend fun nextSortOrder(): Int
}

@Dao
interface DealDao {
  /** Product titles the coupon books and weekly lists give for item numbers (they name receipt items). */
  @Query(
    "SELECT itemNumber, itemName FROM deals WHERE store = 'costco' AND itemNumber != '' AND itemName != '' " +
      "AND source IN ('coupon_book', 'weekly', 'hot_buys', 'instant_savings')",
  )
  suspend fun itemTitles(): List<ItemTitleRow>

  @Query("SELECT * FROM deals ORDER BY promoEnd IS NULL, promoEnd DESC, itemName COLLATE NOCASE")
  fun observeAll(): Flow<List<DealEntity>>

  @Query("SELECT * FROM deals")
  suspend fun all(): List<DealEntity>

  @Query("SELECT * FROM deals WHERE dedupKey = :key LIMIT 1")
  suspend fun findByDedupKey(key: String): DealEntity?

  @Query("SELECT * FROM deals WHERE id = :id")
  suspend fun get(id: Long): DealEntity?

  @Insert
  suspend fun insert(deal: DealEntity): Long

  @Update
  suspend fun update(deal: DealEntity)

  @Query("DELETE FROM deals WHERE id = :id")
  suspend fun delete(id: Long)

  /** Pages of a post already read by at least [minVersion] of the coupon parser. */
  @Query("SELECT pageUrl FROM coupon_pages WHERE postUrl = :postUrl AND parserVersion >= :minVersion")
  suspend fun scannedPages(
    postUrl: String,
    minVersion: Int,
  ): List<String>

  @Query(
    "UPDATE deals SET onlinePriceCents = :online, onlineFinalCents = :final, onlineUrl = :url, onlineCheckedAt = :at, " +
      "onlineStatus = :status WHERE id = :id",
  )
  suspend fun setOnlinePrice(
    id: Long,
    online: Long?,
    final: Long?,
    url: String,
    at: java.time.Instant,
    status: String,
  )

  @Query("UPDATE deals SET shelfPriceCents = :cents WHERE id = :id")
  suspend fun setShelfPrice(
    id: Long,
    cents: Long?,
  )

  @Query("SELECT promoStart, promoEnd FROM coupon_pages WHERE postUrl = :postUrl")
  suspend fun pageRanges(postUrl: String): List<PageRangeRow>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertPage(page: CouponPageEntity)

  @Query("SELECT COUNT(*) FROM coupon_pages")
  suspend fun pageCount(): Int
}

@Dao
interface AdjustmentDao {
  /** Merging duplicate deals: claimed/dismissed history moves to the kept deal (open ones are recomputed). */
  @Query("UPDATE OR IGNORE adjustments SET dealId = :to WHERE dealId = :from AND status NOT IN ('ELIGIBLE', 'UPCOMING')")
  suspend fun moveResolved(
    from: Long,
    to: Long,
  )

  @Query(
    """
    SELECT a.id, a.receiptItemId, a.dealId, a.savingsPerUnitCents, a.totalSavingsCents, a.estimatedSaleCents,
           a.status, a.matchType, a.supersededById, a.actualRefundCents, a.resolvedAt,
           ri.itemNumber, ri.description, ri.qty - ri.returnedQty AS qty, ri.unitPriceCents, ri.instantSavingsCents, ri.netUnitCents,
           ri.expiresOn, r.id AS receiptId, r.purchaseDate, r.warehouseName, r.warehouseNumber,
           d.itemName AS dealTitle, d.source AS dealSource, d.sourceUrl, d.quantityLimit, d.promoStart,
           d.promoEnd, d.promoType, d.discountCents, d.promoPriceCents, d.ocrText AS dealOcrText, r.accountId,
           r.store, ri.productUrl, ri.idType, a.resolvedReason, ri.reviewRefundCents,
           EXISTS (
             SELECT 1 FROM unread_refunds u
             WHERE u.accountId = r.accountId AND r.store = 'costco' AND u.refundDate >= r.purchaseDate
               AND (a.claimCheckAck IS NULL OR u.refundDate > a.claimCheckAck)
           ) AS possiblyClaimed, r.barcode AS receiptBarcode, r.channel AS receiptChannel,
           COALESCE(ii.readableName, '') AS readableName, d.notes AS dealNotes
    FROM adjustments a
    JOIN receipt_items ri ON ri.id = a.receiptItemId
    JOIN receipts r ON r.id = ri.receiptId
    JOIN deals d ON d.id = a.dealId
    LEFT JOIN item_info ii ON ii.itemNumber = ri.itemNumber AND r.store = 'costco'
    WHERE a.status IN ('ELIGIBLE', 'UPCOMING') AND ri.returnedQty < ri.qty AND ri.claimedAt IS NULL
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
           d.promoEnd, d.promoType, d.discountCents, d.promoPriceCents, d.ocrText AS dealOcrText, r.accountId,
           r.store, ri.productUrl, ri.idType, a.resolvedReason, ri.reviewRefundCents, 0 AS possiblyClaimed,
           r.barcode AS receiptBarcode, r.channel AS receiptChannel, COALESCE(ii.readableName, '') AS readableName, d.notes AS dealNotes
    FROM adjustments a
    JOIN receipt_items ri ON ri.id = a.receiptItemId
    JOIN receipts r ON r.id = ri.receiptId
    JOIN deals d ON d.id = a.dealId
    LEFT JOIN item_info ii ON ii.itemNumber = ri.itemNumber AND r.store = 'costco'
    WHERE a.status IN ('ADJUSTED', 'DISMISSED') AND a.supersededById IS NULL
    ORDER BY a.resolvedAt DESC
    """,
  )
  fun observeHistory(): Flow<List<AdjustmentRow>>

  @Query("SELECT COALESCE(SUM(actualRefundCents), 0) FROM adjustments WHERE status = 'ADJUSTED'")
  fun observeLifetimeSaved(): Flow<Long>

  /** "Not yet": every suggestion for the item stops asking about refunds up to [date]. */
  @Query("UPDATE adjustments SET claimCheckAck = :date WHERE receiptItemId = :itemId")
  suspend fun ackClaimCheck(
    itemId: Long,
    date: java.time.LocalDate,
  )

  @Query(
    "UPDATE adjustments SET status = 'DISMISSED', resolvedReason = 'returned', resolvedAt = :at, updatedAt = :at " +
      "WHERE receiptItemId = :itemId AND status IN ('ELIGIBLE', 'UPCOMING')",
  )
  suspend fun dismissForReturn(
    itemId: Long,
    at: Instant,
  )

  @Query(
    "UPDATE adjustments SET status = 'ELIGIBLE', resolvedReason = '', resolvedAt = NULL, updatedAt = :at " +
      "WHERE receiptItemId = :itemId AND resolvedReason = 'returned'",
  )
  suspend fun reopenAfterUndoReturn(
    itemId: Long,
    at: Instant,
  )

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

  /** The open (eligible or upcoming) suggestion for an item, best savings first. */
  @Query(
    "SELECT * FROM adjustments WHERE receiptItemId = :itemId AND status IN ('ELIGIBLE', 'UPCOMING') " +
      "ORDER BY totalSavingsCents DESC LIMIT 1",
  )
  suspend fun openForItem(itemId: Long): AdjustmentEntity?

  /** Marks a suggestion claimed on [at] (the refund date), with why: "detected" or "manual". */
  @Query(
    "UPDATE adjustments SET status = 'ADJUSTED', actualRefundCents = :refund, resolvedAt = :at, updatedAt = :now, " +
      "resolvedReason = :reason, supersededById = NULL WHERE id = :id",
  )
  suspend fun resolveClaimed(
    id: Long,
    refund: Long,
    at: Instant,
    now: Instant,
    reason: String,
  )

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

@Dao
interface CategoryDao {
  @Query("SELECT * FROM category_overrides")
  fun observeAll(): Flow<List<CategoryOverrideEntity>>

  @Query("SELECT * FROM category_overrides")
  suspend fun all(): List<CategoryOverrideEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(override: CategoryOverrideEntity)

  @Query("DELETE FROM category_overrides WHERE itemNumber = :itemNumber")
  suspend fun delete(itemNumber: String)
}

@Dao
interface ItemInfoDao {
  @Query("SELECT * FROM item_info")
  fun observeAll(): Flow<List<ItemInfoEntity>>

  @Query("SELECT * FROM item_info")
  suspend fun all(): List<ItemInfoEntity>

  @Query("SELECT * FROM item_info WHERE itemNumber = :itemNumber")
  suspend fun get(itemNumber: String): ItemInfoEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertAll(rows: List<ItemInfoEntity>)

  /** Distinct Costco item numbers with their latest description, department, spend and trips (for naming and lookups). */
  @Query(
    "SELECT ri.itemNumber AS itemNumber, MAX(ri.description) AS description, MAX(ri.department) AS department, " +
      "SUM(ri.netUnitCents * (ri.qty - ri.returnedQty)) AS spentCents, COUNT(DISTINCT ri.receiptId) AS trips, MAX(r.channel = 'gas') AS gas " +
      "FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId " +
      "WHERE r.store = 'costco' AND r.channel != 'refund' AND ri.itemNumber != '' GROUP BY ri.itemNumber",
  )
  suspend fun costcoItems(): List<ItemSummaryRow>

  /** Every store's purchased items (one row per item number), for the on-device AI and categories. */
  @Query(
    "SELECT ri.itemNumber AS itemNumber, MAX(r.store) AS store, MAX(ri.description) AS description, MAX(ri.department) AS department, " +
      "SUM(ri.netUnitCents * (ri.qty - ri.returnedQty)) AS spentCents, COUNT(DISTINCT ri.receiptId) AS trips, MAX(r.channel = 'gas') AS gas, " +
      "MAX(ri.unitPriceCents) AS unitCents " +
      "FROM receipt_items ri JOIN receipts r ON r.id = ri.receiptId " +
      "WHERE r.channel != 'refund' AND ri.itemNumber != '' GROUP BY ri.itemNumber",
  )
  suspend fun purchasedItems(): List<PurchasedItemRow>
}
