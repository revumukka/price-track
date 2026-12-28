package com.revanthmukka.pricetrack.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.store.StoreIds
import java.time.Instant
import java.time.LocalDate

object ReceiptSources {
  const val COSTCO_SYNC = "costco_sync"
  const val JSON_IMPORT = "json_import"
  const val MANUAL = "manual"
}

enum class MembershipRole(
  val label: String,
) {
  PRIMARY("Main card"),
  HOUSEHOLD("Household card"),
  BUSINESS_ADDON("Business add-on card"),
}

/**
 * One store account: a store sign-in and/or membership card (Costco, Sam's Club, ...), optionally owned
 * by a [PersonEntity]. Receipts, suggestions and refunds point at it by id (their `accountId` column).
 */
@Entity(tableName = "store_accounts")
data class AccountEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val label: String,
  val colorIndex: Int,
  val role: MembershipRole?,
  val sortOrder: Int,
  /** Card number (or its last digits) used to decide which login owns a shared receipt. */
  val membershipNumber: String = "",
  val lastSyncAt: Instant? = null,
  val lastSyncOk: Boolean = true,
  val lastSyncMessage: String = "",
  val lastReminderAt: Instant? = null,
  val createdAt: Instant,
  /** Store this login belongs to (accounts are Costco logins today). */
  @ColumnInfo(defaultValue = "costco") val store: String = StoreIds.COSTCO,
  /** Oldest receipt date a full-history import reached for this member. */
  val historyFrom: LocalDate? = null,
  /** The full-history import reached the end (Costco returned nothing older). */
  @ColumnInfo(defaultValue = "0") val historyComplete: Boolean = false,
  /** Who carries this card ([PersonEntity.id]); null = nobody chosen. */
  val ownerPersonId: Long? = null,
  /** ML Kit barcode format name of the scanned card (CODE_128 when typed). */
  @ColumnInfo(defaultValue = "CODE_128") val barcodeFormat: String = "CODE_128",
  /** WebView profile holding this account's store sign-in (kept as is across upgrades). */
  @ColumnInfo(defaultValue = "") val webProfileName: String = "",
  /** Saved [com.revanthmukka.pricetrack.domain.store.StoreAccountStatus] name; empty = not known yet. */
  @ColumnInfo(defaultValue = "") val status: String = "",
) {
  val initial: String get() = label.trim().firstOrNull()?.uppercase() ?: "?"

  companion object {
    const val DEFAULT_ID = 1L
  }
}

/** Someone who shops: optional owner of store accounts ("Whose card is this?"). */
@Entity(tableName = "people")
data class PersonEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val name: String,
  val colorIndex: Int,
)

/** Trips the user unchecked on the review step: later syncs skip them. */
@Entity(tableName = "skipped_receipts")
data class SkippedReceiptEntity(
  @PrimaryKey val dedupKey: String,
  val skippedAt: Instant,
)

@Entity(
  tableName = "receipts",
  indices = [Index(value = ["dedupKey"], unique = true), Index("purchaseDate"), Index("accountId"), Index("store")],
)
data class ReceiptEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  /** Store id (StoreIds), e.g. costco, bestbuy, target. */
  @ColumnInfo(defaultValue = "costco") val store: String = StoreIds.COSTCO,
  val barcode: String,
  val purchaseDate: LocalDate,
  val warehouseName: String,
  val warehouseNumber: String,
  val channel: String,
  val source: String,
  val subtotalCents: Long?,
  val totalCents: Long?,
  val dedupKey: String,
  val createdAt: Instant,
  /** Account (costco.com login) the receipt belongs to; v1 data migrates to the default "Primary". */
  @ColumnInfo(defaultValue = "1") val accountId: Long = AccountEntity.DEFAULT_ID,
  /** Other accounts whose sync returned the same receipt, comma separated. */
  @ColumnInfo(defaultValue = "") val alsoSeenIn: String = "",
  /** Membership card on the receipt payload, when Costco exposes it. */
  @ColumnInfo(defaultValue = "") val membershipNumber: String = "",
)

@Entity(
  tableName = "receipt_items",
  foreignKeys = [
    ForeignKey(
      entity = ReceiptEntity::class,
      parentColumns = ["id"],
      childColumns = ["receiptId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [Index("receiptId"), Index("itemNumber")],
)
data class ReceiptItemEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val receiptId: Long,
  val itemNumber: String,
  val description: String,
  val qty: Int,
  val unitPriceCents: Long,
  /** Per-unit instant savings already applied at the register. */
  val instantSavingsCents: Long,
  val netUnitCents: Long,
  /** Last day to claim a price adjustment (or to return and rebuy), from the store policy. */
  val expiresOn: LocalDate,
  /** Kind of [itemNumber]: costco_item, sku, tcin, itemId, asin, upc, homedepot_id, samsclub_item, other. */
  @ColumnInfo(defaultValue = "costco_item") val idType: String = "costco_item",
  @ColumnInfo(defaultValue = "") val upc: String = "",
  /** Product page used for price checks (shared link or known product URL). */
  @ColumnInfo(defaultValue = "") val productUrl: String = "",
  val lastPriceCents: Long? = null,
  val lastPriceAt: Instant? = null,
  /** OK, BLOCKED, NO_PRICE, UNSUPPORTED or empty when never checked. */
  @ColumnInfo(defaultValue = "") val priceStatus: String = "",
  /** The store blocked automatic checks; the user can open the page to check it. */
  @ColumnInfo(defaultValue = "0") val needsTapCheck: Boolean = false,
  /** Smallest "days left" reminder already sent (3, then 1), so each reminder goes out once. */
  val remindedAtDaysLeft: Int? = null,
  /** Units returned to the store; returned units get no adjustments, reminders or price checks. */
  @ColumnInfo(defaultValue = "0") val returnedQty: Int = 0,
  val returnedAt: Instant? = null,
  /** Where the return came from: costco:<refund barcode>, email, manual. */
  @ColumnInfo(defaultValue = "") val returnSource: String = "",
  /** A price adjustment for this item was already claimed (detected from a refund, or marked by the user). */
  val claimedAt: Instant? = null,
  val claimedCents: Long? = null,
  /** detected:costco:<barcode>, detected:email, manual. */
  @ColumnInfo(defaultValue = "") val claimSource: String = "",
  /** A refund for this item that couldn't be classified: the user picks Return or Price adjustment. */
  val reviewRefundCents: Long? = null,
  @ColumnInfo(defaultValue = "0") val reviewRefundQty: Int = 0,
  @ColumnInfo(defaultValue = "") val reviewRefundSource: String = "",
  /** Costco department number of the line (itemDepartmentNumber), when the receipt has it. */
  val department: Int? = null,
  /** Gas station lines: gallons (or litres) pumped and the price per unit in thousandths of a dollar. */
  val fuelQuantity: Double? = null,
  val fuelPriceMilli: Long? = null,
) {
  val openQty: Int get() = (qty - returnedQty).coerceAtLeast(0)
  val fullyReturned: Boolean get() = returnedQty >= qty
}

@Entity(
  tableName = "deals",
  indices = [Index(value = ["dedupKey"], unique = true), Index("itemNumber"), Index("promoEnd")],
)
data class DealEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  @ColumnInfo(defaultValue = "costco") val store: String = StoreIds.COSTCO,
  /** Digits for exact deals, "VAR" for keyword ("Item numbers vary") deals. */
  val itemNumber: String,
  val itemName: String,
  val source: String,
  val promoType: PromoType,
  val discountCents: Long?,
  val promoPriceCents: Long?,
  val promoStart: LocalDate,
  val promoEnd: LocalDate?,
  val quantityLimit: Int?,
  val sourceUrl: String,
  val notes: String,
  val matchMode: MatchMode,
  /** Comma-separated lowercase keywords for KEYWORD deals. */
  val matchKeywords: String,
  val dedupKey: String,
  val fetchedAt: Instant,
  /** Full OCR text of the coupon card (the display title is a cleaned version of it). */
  val ocrText: String = "",
  /** Regular price printed with the deal (or reported by the store), when known. */
  val regularPriceCents: Long? = null,
  /** Final price after the discount ("YOUR COST"), when known. */
  val finalPriceCents: Long? = null,
  /** Shelf price the user typed in when the book doesn't print one. */
  val shelfPriceCents: Long? = null,
  /** costco.com price read in the app's WebView (before any discount), and the final price after it. */
  val onlinePriceCents: Long? = null,
  val onlineFinalCents: Long? = null,
  @ColumnInfo(defaultValue = "") val onlineUrl: String = "",
  val onlineCheckedAt: Instant? = null,
  /** "found", "not_found", or empty when never looked up. */
  @ColumnInfo(defaultValue = "") val onlineStatus: String = "",
)

@Entity(
  tableName = "adjustments",
  foreignKeys = [
    ForeignKey(
      entity = ReceiptItemEntity::class,
      parentColumns = ["id"],
      childColumns = ["receiptItemId"],
      onDelete = ForeignKey.CASCADE,
    ),
    ForeignKey(
      entity = DealEntity::class,
      parentColumns = ["id"],
      childColumns = ["dealId"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [
    Index(value = ["receiptItemId", "dealId"], unique = true),
    Index("dealId"),
    Index("status"),
    Index("supersededById"),
  ],
)
data class AdjustmentEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val receiptItemId: Long,
  val dealId: Long,
  val savingsPerUnitCents: Long,
  val totalSavingsCents: Long,
  val estimatedSaleCents: Long?,
  val status: AdjustmentStatus,
  val matchType: MatchType,
  /** Set when this suggestion was auto-dismissed because another one for the same item was resolved. */
  val supersededById: Long? = null,
  val actualRefundCents: Long? = null,
  val resolvedAt: Instant? = null,
  val createdAt: Instant,
  val updatedAt: Instant,
  /** Why a suggestion was closed without a refund, e.g. "returned". */
  @ColumnInfo(defaultValue = "") val resolvedReason: String = "",
  /** "Not yet" on "Possibly claimed?": unread refunds up to this date are not asked about again. */
  val claimCheckAck: LocalDate? = null,
)

/** A refund line already classified (return, claim or review), so a re-sync never applies it twice. */
@Entity(tableName = "applied_refunds")
data class AppliedRefundEntity(
  @PrimaryKey val refundKey: String,
  val appliedAt: Instant,
)

/** A member's Costco refund receipt whose lines couldn't be read; replaced on every sync of that member. */
@Entity(tableName = "unread_refunds", primaryKeys = ["accountId", "barcode"])
data class UnreadRefundEntity(
  val accountId: Long,
  val barcode: String,
  val refundDate: LocalDate,
  val seenAt: Instant,
)

/** Each coupon page image is OCR'd once; the row is written in the same transaction as its deals. */
@Entity(tableName = "coupon_pages", indices = [Index("postUrl")])
data class CouponPageEntity(
  @PrimaryKey val pageUrl: String,
  @ColumnInfo(defaultValue = "costco") val store: String = StoreIds.COSTCO,
  val postUrl: String,
  val postTitle: String,
  val promoStart: LocalDate?,
  val promoEnd: LocalDate?,
  val source: String,
  val ocrText: String,
  val dealsExtracted: Int,
  val scannedAt: Instant,
  /** Coupon parser version that read this page; older pages are read again once (CouponPageVersions.CURRENT). */
  @ColumnInfo(defaultValue = "1") val parserVersion: Int = 1,
)

/** Per-store user settings that override the built-in policy table. */
@Entity(tableName = "store_overrides")
data class StoreOverrideEntity(
  @PrimaryKey val storeId: String,
  val enabled: Boolean = true,
  /** Claim window in days instead of the policy default (null = policy). */
  val windowDays: Int? = null,
  /** Membership tier id from the policy (for example Best Buy "plus"). */
  val tierId: String? = null,
)

/** The user's category for an item number ("Recategorize"), applied to every purchase of it. */
@Entity(tableName = "category_overrides")
data class CategoryOverrideEntity(
  @PrimaryKey val itemNumber: String,
  val category: String,
  val updatedAt: Instant,
)

/**
 * What Price Track knows about an item number beyond the receipt text: a readable name and an
 * automatic category with its source and confidence (the user's own choice lives in
 * category_overrides), plus what Costco.com showed for it (name and category breadcrumb).
 */
@Entity(tableName = "item_info")
data class ItemInfoEntity(
  @PrimaryKey val itemNumber: String,
  @ColumnInfo(defaultValue = "costco") val store: String = StoreIds.COSTCO,
  /** "Kirkland Signature Ultra Filtered Milk": Costco.com name, else a coupon title, else the decoded receipt text. */
  @ColumnInfo(defaultValue = "") val readableName: String = "",
  @ColumnInfo(defaultValue = "") val category: String = "",
  /** CategorySource name: COSTCO, LEARNED, DECODER_HIGH, COUPON, DECODER_LOW, OTHER. */
  @ColumnInfo(defaultValue = "") val categorySource: String = "",
  @ColumnInfo(defaultValue = "0") val confidence: Double = 0.0,
  @ColumnInfo(defaultValue = "") val costcoName: String = "",
  /** Costco.com category breadcrumb, joined with " > ". */
  @ColumnInfo(defaultValue = "") val costcoBreadcrumb: String = "",
  /** found, not_found, or empty when never looked up. */
  @ColumnInfo(defaultValue = "") val lookupStatus: String = "",
  val lookedUpAt: Instant? = null,
  val updatedAt: Instant,
  /** Category from the phone's on-device AI (Gemini Nano), for items the rules left unsure; empty = not asked. */
  @ColumnInfo(defaultValue = "") val aiCategory: String = "",
  @ColumnInfo(defaultValue = "0") val aiConfidence: Double = 0.0,
  /** On-device AI's readable name (checked against the inputs; empty when it used other words). */
  @ColumnInfo(defaultValue = "") val aiName: String = "",
  @ColumnInfo(defaultValue = "") val aiSubcategory: String = "",
  /** Fingerprint of the inputs the AI saw, plus the prompt version: asked again only when they change. */
  @ColumnInfo(defaultValue = "") val aiInputHash: String = "",
)
