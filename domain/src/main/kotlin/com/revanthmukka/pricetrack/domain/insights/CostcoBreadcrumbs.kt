package com.revanthmukka.pricetrack.domain.insights

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Costco.com category breadcrumb to an Insights category, from the bundled costco_breadcrumbs.json. */
object CostcoBreadcrumbs {
  @Serializable
  private data class File(
    val categories: Map<String, String> = emptyMap(),
    val broad: List<String> = emptyList(),
  )

  private val json = Json { ignoreUnknownKeys = true }

  /** Case and punctuation insensitive: "Patio, Lawn & Garden" and "patio lawn and garden" are the same crumb. */
  internal fun normalize(crumb: String): String =
    crumb
      .lowercase()
      .replace("&", " and ")
      .replace(Regex("[^a-z0-9]+"), " ")
      .trim()

  private class Table(
    val map: Map<String, String>,
    val broad: Set<String>,
  )

  private fun parse(text: String): Table {
    val file = json.decodeFromString<File>(text)
    return Table(
      file.categories
        .map { (k, v) -> normalize(k) to v.trim() }
        .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
        .toMap(),
      file.broad.map(::normalize).toSet(),
    )
  }

  private val table: Table by lazy {
    CostcoBreadcrumbs::class.java
      .getResourceAsStream("/costco_breadcrumbs.json")
      ?.bufferedReader()
      ?.use { it.readText() }
      ?.let(::parse)
      ?: Table(emptyMap(), emptySet())
  }

  internal val map: Map<String, String> get() = table.map

  private fun crumbs(breadcrumb: List<String>): List<String> = breadcrumb.flatMap { it.split('>') }.map { it.trim() }.filter { it.isNotEmpty() }

  /**
   * The category for a breadcrumb like ["Grocery", "Dairy & Eggs", "Milk"]; crumbs may also arrive
   * joined ("Grocery > Dairy & Eggs"). The deepest crumb in the map wins; null when none is.
   */
  fun categoryFor(breadcrumb: List<String>): String? = crumbs(breadcrumb).asReversed().firstNotNullOfOrNull { table.map[normalize(it)] }

  /**
   * The breadcrumb joined with " > " when no crumb in it maps to a category, for diagnostics; null
   * when it maps, is empty, or only holds crumbs that are broad on purpose (Grocery, Deli, Organic).
   */
  fun unmappedPath(breadcrumb: List<String>): String? {
    val list = crumbs(breadcrumb)
    if (list.isEmpty() || categoryFor(list) != null) return null
    if (list.all { normalize(it) in table.broad }) return null
    return list.joinToString(" > ")
  }
}
