package com.revanthmukka.pricetrack.data.db

import androidx.room.Dao
import androidx.room.Query
import com.revanthmukka.pricetrack.domain.insights.PurchaseLine
import kotlinx.coroutines.flow.Flow

/** Read-only queries behind History > Insights (no schema of its own). */
@Dao
interface InsightsDao {
  /**
   * Every kept line joined with its receipt once: returned units are taken out of qty, fully
   * returned lines and refund receipts are left out.
   */
  @Query(
    """
    SELECT i.id AS lineId, i.receiptId AS receiptId, r.purchaseDate AS date, r.store AS store, r.channel AS channel,
      r.warehouseName AS warehouseName, r.warehouseNumber AS warehouseNumber, r.accountId AS accountId,
      i.itemNumber AS itemNumber, i.description AS description, (i.qty - i.returnedQty) AS qty,
      i.unitPriceCents AS unitPriceCents, i.instantSavingsCents AS instantSavingsCents, i.netUnitCents AS netUnitCents,
      i.department AS department, i.fuelQuantity AS fuelQuantity, i.fuelPriceMilli AS fuelPriceMilli,
      COALESCE(r.subtotalCents, r.totalCents) AS receiptTotalCents
    FROM receipt_items i JOIN receipts r ON r.id = i.receiptId
    WHERE r.channel != 'refund' AND i.qty - i.returnedQty > 0
    ORDER BY r.purchaseDate, i.id
    """,
  )
  fun observeLines(): Flow<List<PurchaseLine>>

  /** Deals seen for one item number at one store, newest first. */
  @Query("SELECT * FROM deals WHERE itemNumber = :itemNumber AND store = :store ORDER BY promoStart DESC, id DESC")
  fun observeDeals(
    itemNumber: String,
    store: String,
  ): Flow<List<DealEntity>>
}
