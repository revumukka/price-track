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
  val store: String = "costco",
  val productUrl: String = "",
  val idType: String = "costco_item",
  /** "detected" when the claim was found in a refund receipt or email; "returned" for returns. */
  val resolvedReason: String = "",
  /** A refund for this item that needs the user to say Return or Price adjustment. */
  val reviewRefundCents: Long? = null,
  /** The member has a refund receipt (on or after the purchase) whose lines couldn't be read. */
  val possiblyClaimed: Boolean = false,
  /** The receipt's own barcode (or order number), for the counter checklist. */
  val receiptBarcode: String = "",
  /** warehouse, online, refund or a store channel. */
  val receiptChannel: String = "",
  /** Readable name from item_info ("Kirkland Signature Ultra Filtered Milk"), blank when unknown. */
  val readableName: String = "",
  /** The deal's notes (carries the "check amount" mark). */
  val dealNotes: String = "",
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
  val store: String = "costco",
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
  val store: String,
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

data class ItemDateRow(
  val id: Long,
  val purchaseDate: LocalDate,
  val expiresOn: LocalDate,
)

/** An item still inside its claim window, as needed by price checks, reminders and the check queue. */
data class OpenItemRow(
  val id: Long,
  val store: String,
  val itemNumber: String,
  val idType: String,
  val upc: String,
  val productUrl: String,
  val description: String,
  val netUnitCents: Long,
  val qty: Int,
  val expiresOn: LocalDate,
  val lastPriceCents: Long?,
  val lastPriceAt: Instant?,
  val priceStatus: String,
  val needsTapCheck: Boolean,
  val remindedAtDaysLeft: Int?,
  val purchaseDate: LocalDate,
)

data class ReturnCandidateRow(
  val itemId: Long,
  val store: String,
  val accountId: Long,
  val itemNumber: String,
  val name: String,
  val qty: Int,
  val returnedQty: Int,
  val purchaseDate: LocalDate,
  val orderId: String,
  val netUnitCents: Long = 0,
  val claimedAt: java.time.Instant? = null,
)

data class PaidRow(
  val store: String,
  val itemNumber: String,
  val netUnitCents: Long,
)

data class MemberReceiptCount(
  val accountId: Long,
  val count: Int,
  val since: LocalDate?,
)

data class YearReceiptStats(
  val year: String,
  val count: Int,
  val withDetails: Int,
)

/** One Costco item number across all purchases (see ItemInfoDao.costcoItems). */
data class ItemSummaryRow(
  val itemNumber: String,
  val description: String,
  val department: Int?,
  val spentCents: Long,
  val trips: Int,
  val gas: Boolean,
)

data class ItemTitleRow(
  val itemNumber: String,
  val itemName: String,
)

/** One trip on the add flow's review step. */
data class ReviewReceiptRow(
  val id: Long,
  val purchaseDate: java.time.LocalDate,
  val warehouseName: String,
  val totalCents: Long?,
  val channel: String,
)

/** Most paid per unit for an item number. */
data class ItemPaidRow(
  val itemNumber: String,
  val cents: Long,
)

/** One purchased item number in any store (see ItemInfoDao.purchasedItems). */
data class PurchasedItemRow(
  val itemNumber: String,
  val store: String,
  val description: String,
  val department: Int?,
  val spentCents: Long,
  val trips: Int,
  val gas: Boolean,
  val unitCents: Long?,
)
