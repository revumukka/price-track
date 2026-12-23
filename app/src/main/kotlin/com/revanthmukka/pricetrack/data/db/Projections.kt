package com.revanthmukka.pricetrack.data.db

import androidx.room.Embedded
import androidx.room.Relation
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import java.time.Instant
import java.time.LocalDate

/** Flattened adjustment + receipt item + receipt + deal row used by the UI. */
data class AdjustmentRow(
  val id: Long,
  val receiptItemId: Long,
  val dealId: Long,
  val savingsPerUnitCents: Long,
  val totalSavingsCents: Long,
  val estimatedSaleCents: Long?,
  val status: AdjustmentStatus,
  val matchType: MatchType,
  val supersededById: Long?,
  val actualRefundCents: Long?,
  val resolvedAt: Instant?,
  val itemNumber: String,
  val description: String,
  val qty: Int,
  val unitPriceCents: Long,
  val instantSavingsCents: Long,
  val netUnitCents: Long,
  val expiresOn: LocalDate,
  val receiptId: Long,
  val purchaseDate: LocalDate,
  val warehouseName: String,
  val warehouseNumber: String,
  val dealTitle: String,
  val dealSource: String,
  val sourceUrl: String,
  val quantityLimit: Int?,
  val promoStart: LocalDate,
  val promoEnd: LocalDate?,
  val promoType: PromoType,
  val discountCents: Long?,
  val promoPriceCents: Long?,
  val dealOcrText: String = "",
  val accountId: Long = AccountEntity.DEFAULT_ID,
)

data class ReceiptSummary(
  val id: Long,
  val barcode: String,
  val purchaseDate: LocalDate,
  val warehouseName: String,
  val warehouseNumber: String,
  val source: String,
  val totalCents: Long?,
  val subtotalCents: Long?,
  val itemCount: Int,
  val itemsTotalCents: Long?,
  val expiresOn: LocalDate?,
  val accountId: Long = AccountEntity.DEFAULT_ID,
  val alsoSeenIn: String = "",
)

data class ReceiptOwnerRow(
  val id: Long,
  val accountId: Long,
  val alsoSeenIn: String,
)

data class ReceiptWithItems(
  @Embedded val receipt: ReceiptEntity,
  @Relation(parentColumn = "id", entityColumn = "receiptId")
  val items: List<ReceiptItemEntity>,
)

/** Receipt item joined with its purchase date, as needed by the matcher. */
data class MatchItemRow(
  val id: Long,
  val itemNumber: String,
  val description: String,
  val qty: Int,
  val unitPriceCents: Long,
  val instantSavingsCents: Long,
  val purchaseDate: LocalDate,
  val expiresOn: LocalDate,
)

data class AdjustmentLite(
  val id: Long,
  val receiptItemId: Long,
  val dealId: Long,
  val status: AdjustmentStatus,
)

data class PageRangeRow(
  val promoStart: LocalDate?,
  val promoEnd: LocalDate?,
)
