package com.revanthmukka.pricetrack.domain.purchase

import java.security.MessageDigest
import java.time.LocalDate

/** One item on a purchase the user is about to save. */
data class PurchaseItemDraft(
  val name: String,
  val productId: String = "",
  val idType: String = "other",
  val qty: Int = 1,
  val unitPriceCents: Long,
  val upc: String = "",
  val url: String = "",
)

/** A purchase from any store, built from a shared email, a link, a barcode or manual entry. */
data class PurchaseDraft(
  val store: String,
  val purchaseDate: LocalDate,
  val items: List<PurchaseItemDraft>,
  val orderId: String = "",
  val location: String = "",
  val accountId: Long = 1,
  val source: String = "manual",
  val online: Boolean = false,
  val totalCents: Long? = null,
)

/** De-duplication rules: store + order id + product id. */
object PurchaseKeys {
  /**
   * Receipt-level key. With an order id: store + order id, so sharing the same confirmation twice
   * (or a shipping update for the same order) lands on one purchase. Without one: store + date +
   * the item list, so the same manual entry is not saved twice.
   */
  fun dedupKey(draft: PurchaseDraft): String {
    val order = draft.orderId.trim().uppercase().replace(Regex("\\s+"), "")
    if (order.isNotEmpty()) return "${draft.store}|order:$order"
    val items = draft.items.map { itemKey(it.productId.ifBlank { it.upc }, it.name) + "@" + it.unitPriceCents + "x" + it.qty }.sorted()
    return "${draft.store}|${draft.purchaseDate}|" + sha1(items.joinToString(";")).take(16)
  }

  /** Item-level key inside one purchase: the product id when known, else the normalized name. */
  fun itemKey(
    productId: String,
    name: String,
  ): String {
    val id = productId.trim().uppercase()
    return if (id.isNotEmpty()) "id:$id" else "name:" + name.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
  }

  private fun sha1(text: String): String =
    MessageDigest
      .getInstance("SHA-1")
      .digest(text.toByteArray())
      .joinToString("") { "%02x".format(it) }
}
