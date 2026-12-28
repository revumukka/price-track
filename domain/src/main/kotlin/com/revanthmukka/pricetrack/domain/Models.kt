package com.revanthmukka.pricetrack.domain

import java.time.LocalDate

/** Keeps digits only, mirroring the Python `normalize_item_number`. */
fun normalizeItemNumber(raw: String?): String = raw.orEmpty().filter { it.isDigit() }

enum class PromoType { AMOUNT_OFF, FIXED_PRICE }

/** EXACT deals match on item number; KEYWORD deals are "Item numbers vary" coupon cards. */
enum class MatchMode { EXACT, KEYWORD }

/** Lower rank wins when choosing the best suggestion for one receipt item. */
enum class MatchType(
  val rank: Int,
) {
  EXACT(0),
  PREFIX(1),
  KEYWORD(2),
  ;

  val needsVerification: Boolean get() = this != EXACT
}

enum class AdjustmentStatus {
  ELIGIBLE,
  UPCOMING,
  EXPIRED,
  ADJUSTED,
  DISMISSED,
  ;

  val isOpen: Boolean get() = this == ELIGIBLE || this == UPCOMING
  val isResolved: Boolean get() = this == ADJUSTED || this == DISMISSED
}

object DealSources {
  const val COUPON_BOOK = "coupon_book"
  const val HOT_BUYS = "hot_buys"
  const val WEEKLY = "weekly"
  const val MANUAL = "manual"
  const val PRICE_CHECK = "price_check"
  const val IMPORTED = "imported"
  const val INSTANT_SAVINGS = "instant_savings"

  fun label(source: String): String =
    when (source) {
      COUPON_BOOK -> "Coupon book"
      HOT_BUYS -> "Hot buys"
      WEEKLY -> "Weekly"
      MANUAL -> "Manual"
      PRICE_CHECK -> "Price check"
      IMPORTED -> "Imported"
      INSTANT_SAVINGS -> "Instant Savings"
      else -> source.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}

data class DateRange(
  val start: LocalDate,
  val end: LocalDate,
) {
  fun contains(day: LocalDate): Boolean = !day.isBefore(start) && !day.isAfter(end)
}

/** A date override found inside one coupon card; [start] is null for "Valid through ..." text. */
data class PartialRange(
  val start: LocalDate?,
  val end: LocalDate,
)

data class ParsedReceiptItem(
  val itemNumber: String,
  val description: String,
  val qty: Int,
  val unitPriceCents: Long,
  /** Instant savings already taken at the register, per unit. */
  val instantSavingsCents: Long,
  /** Costco department number (itemDepartmentNumber), when present. */
  val department: Int? = null,
  /** Gas lines: quantity pumped and price per unit in thousandths of a dollar. */
  val fuelQuantity: Double? = null,
  val fuelPriceMilli: Long? = null,
  /** Id kind of [itemNumber] when it is not the store's usual one (IdTypes), e.g. a Sam's catalog id. */
  val idType: String? = null,
) {
  val netUnitCents: Long get() = (unitPriceCents - instantSavingsCents).coerceAtLeast(0)
}

/** A returned (negative) line on a Costco receipt or a refund receipt. */
data class ParsedReturnLine(
  val itemNumber: String,
  val description: String,
  /** Units returned (positive). */
  val qty: Int,
  /** Refunded amount for the line (positive cents). */
  val amountCents: Long,
  /** What the receipt itself says the refund is, when it says so (see RefundClassifier). */
  val hint: com.revanthmukka.pricetrack.domain.returns.RefundKind? = null,
)

data class ParsedReceipt(
  val barcode: String,
  val purchaseDate: LocalDate,
  val warehouseName: String,
  val warehouseNumber: String,
  val channel: String,
  val subtotalCents: Long?,
  val totalCents: Long?,
  val items: List<ParsedReceiptItem>,
  val warnings: List<String>,
  /** Membership card used for this receipt, when the payload exposes it (blank otherwise). */
  val membershipNumber: String = "",
  /** Returned lines (negative quantities or amounts) found on this receipt. */
  val returns: List<ParsedReturnLine> = emptyList(),
  /** The whole receipt is a refund/return transaction (type field, negative total, or only returns). */
  val isRefund: Boolean = false,
  /** receiptType/documentType/documentSubType/transactionType as "a/b/c/d" (for diagnostics only). */
  val documentType: String = "",
  /** Store id (StoreIds); Costco unless a store-specific parser says otherwise. */
  val store: String = com.revanthmukka.pricetrack.domain.store.StoreIds.COSTCO,
) {
  val computedTotalCents: Long get() = items.sumOf { it.netUnitCents * it.qty }

  /** Stable identity used to avoid importing the same receipt twice. */
  val dedupKey: String
    get() {
      val key =
        if (barcode.trim().length >= 6) {
          "bc:${barcode.trim()}"
        } else {
          "dw:$purchaseDate|${warehouseNumber.trimStart('0')}|${totalCents ?: subtotalCents ?: computedTotalCents}"
        }
      // Costco keys stay as they always were; other stores never collide with them.
      return if (store == com.revanthmukka.pricetrack.domain.store.StoreIds.COSTCO) key else "$store:$key"
    }
}

data class ReceiptParseResult(
  val receipts: List<ParsedReceipt>,
  val warnings: List<String>,
  val skippedNonMerchandise: Int = 0,
  /** Refund receipts that came without any lines (their details couldn't be read). */
  val unreadRefunds: Int = 0,
  /** Which refund receipts those were (barcode and date), for "Possibly claimed?". */
  val unreadRefundList: List<UnreadRefund> = emptyList(),
)

/** A refund receipt whose lines couldn't be read. */
data class UnreadRefund(
  val barcode: String,
  val date: LocalDate,
)
