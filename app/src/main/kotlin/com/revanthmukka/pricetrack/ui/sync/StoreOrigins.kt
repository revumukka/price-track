package com.revanthmukka.pricetrack.ui.sync

/**
 * Per-store origins that get the document-start capture script and the JS bridge. Nothing else
 * can post to the app. samsclub.com may serve from the bare domain, so both are listed.
 */
object StoreOrigins {
  val COSTCO: Set<String> = setOf("https://www.costco.com")
  val SAMS: Set<String> = setOf("https://www.samsclub.com", "https://samsclub.com")

  fun hosts(origins: Set<String>): Set<String> = origins.map { it.removePrefix("https://") }.toSet()

  /** True when [host] belongs to one of [origins] (exact host, https only). */
  fun allows(
    origins: Set<String>,
    host: String?,
  ): Boolean = host != null && host.lowercase() in hosts(origins)
}
