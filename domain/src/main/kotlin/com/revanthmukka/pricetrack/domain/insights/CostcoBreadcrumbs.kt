package com.revanthmukka.pricetrack.domain.insights

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Costco.com category breadcrumb to an Insights category, from the bundled costco_breadcrumbs.json. */
object CostcoBreadcrumbs {
  @Serializable
  private data class File(
    val categories: Map<String, String> = emptyMap(),
  )

  private val json = Json { ignoreUnknownKeys = true }

  private fun normalize(crumb: String): String =
    crumb
      .lowercase()
      .replace(Regex("\\band\\b"), "&")
      .replace(Regex("\\s+"), " ")
      .trim()

  internal fun parse(text: String): Map<String, String> =
    json
      .decodeFromString<File>(text)
      .categories
      .map { (k, v) -> normalize(k) to v.trim() }
      .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
      .toMap()

  internal val map: Map<String, String> by lazy {
    CostcoBreadcrumbs::class.java
      .getResourceAsStream("/costco_breadcrumbs.json")
      ?.bufferedReader()
      ?.use { it.readText() }
      ?.let(::parse)
      .orEmpty()
  }

  /**
   * The category for a breadcrumb like ["Grocery", "Dairy & Eggs", "Milk"]; crumbs may also arrive
   * joined ("Grocery > Dairy & Eggs"). The deepest crumb in the map wins; null when none is.
   */
  fun categoryFor(breadcrumb: List<String>): String? =
    breadcrumb
      .flatMap { it.split('>') }
      .map(::normalize)
      .filter { it.isNotEmpty() }
      .asReversed()
      .firstNotNullOfOrNull { map[it] }
}
