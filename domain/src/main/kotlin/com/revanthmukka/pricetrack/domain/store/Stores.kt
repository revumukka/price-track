package com.revanthmukka.pricetrack.domain.store

/** Store-specific facts the app needs besides the policy table: product URLs and supported id kinds. */
data class StoreInfo(
  val id: String,
  val displayName: String,
  /** Id kind stored for items from this store when the user types or scans one. */
  val primaryIdType: String,
  /** Hosts whose product links belong to this store. */
  val hosts: List<String>,
  /** Builds a product page URL for price checks, when the id kind allows it. */
  val productUrl: (productId: String, idType: String) -> String?,
)

object Stores {
  val ALL: List<StoreInfo> =
    listOf(
      StoreInfo(StoreIds.COSTCO, "Costco", IdTypes.COSTCO_ITEM, listOf("costco.com")) { _, _ -> null },
      StoreInfo(StoreIds.BEST_BUY, "Best Buy", IdTypes.SKU, listOf("bestbuy.com")) { id, type ->
        if (type == IdTypes.SKU) "https://www.bestbuy.com/site/$id.p?skuId=$id" else null
      },
      StoreInfo(StoreIds.TARGET, "Target", IdTypes.TCIN, listOf("target.com")) { id, type ->
        if (type == IdTypes.TCIN) "https://www.target.com/p/-/A-$id" else null
      },
      StoreInfo(StoreIds.HOME_DEPOT, "Home Depot", IdTypes.HOME_DEPOT, listOf("homedepot.com")) { id, type ->
        if (type == IdTypes.HOME_DEPOT) "https://www.homedepot.com/p/$id" else null
      },
      StoreInfo(StoreIds.SAMS_CLUB, "Sam's Club", IdTypes.SAMS_ITEM, listOf("samsclub.com")) { id, type ->
        if (type == IdTypes.SAMS_ITEM) "https://www.samsclub.com/ip/$id" else null
      },
      StoreInfo(StoreIds.WALMART, "Walmart", IdTypes.WALMART_ITEM, listOf("walmart.com")) { id, type ->
        if (type == IdTypes.WALMART_ITEM) "https://www.walmart.com/ip/$id" else null
      },
      StoreInfo(StoreIds.AMAZON, "Amazon", IdTypes.ASIN, listOf("amazon.com", "a.co", "amzn.to")) { id, type ->
        if (type == IdTypes.ASIN) "https://www.amazon.com/dp/$id" else null
      },
    )

  private val byId = ALL.associateBy { it.id }

  operator fun get(id: String): StoreInfo? = byId[id]

  fun displayName(id: String): String = byId[id]?.displayName ?: id.replaceFirstChar { it.uppercase() }

  /** Store that owns [host] (www. and subdomains included), or null. */
  fun forHost(host: String): StoreInfo? {
    val h = host.lowercase().removePrefix("www.")
    return ALL.firstOrNull { s -> s.hosts.any { h == it || h.endsWith(".$it") } }
  }
}
