package com.revanthmukka.pricetrack.domain.export

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Portable backup of purchases, accounts and claim history, shared by Costco Price Watch (export
 * only, from 1.2.0) and Price Track (export and import). Store-neutral: every record names its store
 * and product id type, so other stores fit the same shape. Contains only what the user saved on
 * their own phone; nothing here is sent anywhere by the apps.
 */
@Serializable
data class ExportBundle(
  val format: String = FORMAT,
  val version: Int = VERSION,
  /**
   * Backward-compatible additions within [version]: 0 = 2.0/2.1, 1 = 2.2 (returned items),
   * 2 = 2.3.1 (claimed price adjustments on items, shelf prices on manual deals), 3 = 2.6.0 (store
   * accounts: owner name and barcode format). Readers
   * accept any minor; older readers ignore the new optional fields.
   */
  val formatMinor: Int = 0,
  /** ISO-8601 instant. */
  val exportedAt: String,
  /** App name and version that wrote the file, e.g. "Costco Price Watch 1.2.0". */
  val app: String,
  val accounts: List<ExportAccount> = emptyList(),
  val purchases: List<ExportPurchase> = emptyList(),
  val history: List<ExportResolution> = emptyList(),
  val manualDeals: List<ExportDeal> = emptyList(),
) {
  companion object {
    const val FORMAT = "price-track-export"
    const val VERSION = 1
    const val FORMAT_MINOR = 3
  }
}

@Serializable
data class ExportAccount(
  /** Id within this file; purchases refer to it. */
  val id: Long,
  val store: String,
  val label: String,
  val role: String? = null,
  val colorIndex: Int = 0,
  val sortOrder: Int = 0,
  val membershipNumber: String = "",
  /** Person who carries this card ("Whose card?"), empty = nobody chosen. Minor 3. */
  val owner: String = "",
  /** Barcode format of the card, e.g. CODE_128. Minor 3. */
  val barcodeFormat: String = "CODE_128",
)

@Serializable
data class ExportPurchase(
  val store: String,
  val accountId: Long? = null,
  /** Receipt barcode, order number, or another stable id for de-duplication. */
  val orderId: String,
  /** ISO date (yyyy-MM-dd). */
  val purchaseDate: String,
  val location: String = "",
  val locationNumber: String = "",
  val totalCents: Long? = null,
  val source: String = "",
  val alsoSeenIn: List<Long> = emptyList(),
  val items: List<ExportItem> = emptyList(),
)

@Serializable
data class ExportItem(
  val productId: String,
  /** costco_item, sku, tcin, itemId, asin, upc, homedepot_id, samsclub_item, or other. */
  val idType: String,
  val name: String,
  val qty: Int = 1,
  val unitPriceCents: Long,
  val instantSavingsCents: Long = 0,
  val netUnitCents: Long,
  val url: String = "",
  val upc: String = "",
  /** Units that went back to the store (format minor 1). */
  val returnedQty: Int = 0,
  /** ISO-8601 instant of the return, when known (format minor 1). */
  val returnedAt: String? = null,
  /** Where the return came from: manual, email, or costco:<receipt barcode> (format minor 1). */
  val returnSource: String = "",
  /** ISO-8601 instant when a price adjustment for this item was claimed (format minor 2). */
  val claimedAt: String? = null,
  val claimedCents: Long? = null,
  /** detected:costco:<barcode>, detected:email or manual (format minor 2). */
  val claimSource: String = "",
)

@Serializable
data class ExportResolution(
  val store: String,
  val orderId: String,
  val productId: String,
  /** ADJUSTED or DISMISSED. */
  val status: String,
  val refundCents: Long? = null,
  val savingsCents: Long = 0,
  /** ISO-8601 instant. */
  val resolvedAt: String? = null,
  val dealTitle: String = "",
)

@Serializable
data class ExportDeal(
  val store: String,
  val productId: String,
  val name: String,
  /** AMOUNT_OFF or FIXED_PRICE. */
  val promoType: String,
  val discountCents: Long? = null,
  val promoPriceCents: Long? = null,
  val start: String,
  val end: String? = null,
  val quantityLimit: Int? = null,
  val notes: String = "",
)

class ExportFormatException(
  message: String,
) : IllegalArgumentException(message)

object ExportCodec {
  private val json =
    Json {
      prettyPrint = true
      ignoreUnknownKeys = true
      encodeDefaults = true
      explicitNulls = false
    }

  fun encode(bundle: ExportBundle): String = json.encodeToString(ExportBundle.serializer(), bundle)

  /** Reads a bundle, rejecting other files and newer format versions with a readable message. */
  fun decode(text: String): ExportBundle {
    val bundle =
      try {
        json.decodeFromString(ExportBundle.serializer(), text)
      } catch (e: kotlinx.serialization.SerializationException) {
        throw ExportFormatException("This isn't a Price Track export file (${e.message?.take(80)}).")
      } catch (e: IllegalArgumentException) {
        throw ExportFormatException("This isn't a Price Track export file (${e.message?.take(80)}).")
      }
    if (bundle.format != ExportBundle.FORMAT) throw ExportFormatException("This isn't a Price Track export file.")
    if (bundle.version > ExportBundle.VERSION) {
      throw ExportFormatException("This file comes from a newer app version (format ${bundle.version}). Update the app, then import it again.")
    }
    return bundle
  }
}
