package com.revanthmukka.pricetrack.domain.price

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What Costco.com itself calls an item, and its category path ("Grocery > Dairy & Eggs > Milk"). */
data class ProductInfo(
  val name: String,
  val breadcrumb: List<String>,
)

/**
 * Reads an item's product name and category breadcrumb from what a costco.com page loaded: the
 * page's JSON-LD (Product, BreadcrumbList), the site's own search or product API responses, the
 * rendered breadcrumb and heading. Only data tied to [itemNumber] counts; a challenge page gives null.
 */
object CostcoProductInfo {
  private val json = Json { ignoreUnknownKeys = true }
  private val NAME_KEYS = listOf("item_product_name", "productName", "name", "displayName", "title")
  private val ID_KEYS = listOf("itemNumber", "item_number", "sku", "productID", "productId", "partNumber", "mpn", "item_id")
  private val CATEGORY_KEYS = listOf("categoryPath", "category_path", "item_category", "categories", "breadcrumb", "breadcrumbs", "categoryName", "category")
  private val SKIP_CRUMBS = setOf("home", "costco", "costco wholesale", "search results")
  private const val MAX_NAME = 200
  private const val MAX_CRUMBS = 8
  private const val MAX_DEPTH = 12

  fun parse(
    scan: CostcoPageScan,
    itemNumber: String,
  ): ProductInfo? {
    if (scan.challenge || itemNumber.isBlank()) return null
    val ld = scan.jsonLd.mapNotNull { runCatching { json.parseToJsonElement(it) }.getOrNull() }
    val api = scan.apiTexts.mapNotNull { runCatching { json.parseToJsonElement(it) }.getOrNull() }
    val labeled = Regex("""item\s*#?\s*$itemNumber(\D|$)""", RegexOption.IGNORE_CASE).containsMatchIn(scan.pageText)
    val name =
      ld.firstNotNullOfOrNull { productName(it, itemNumber) }
        ?: api.firstNotNullOfOrNull { apiName(it, itemNumber) }
        ?: scan.heading.trim().takeIf { it.isNotEmpty() && labeled }
    val crumbs =
      clean(scan.breadcrumb).ifEmpty { clean(ld.flatMap { breadcrumbList(it) }) }.ifEmpty {
        clean(api.firstNotNullOfOrNull { apiCategory(it, itemNumber) }.orEmpty())
      }
    // A breadcrumb alone (no name) only counts on a page that is about this item.
    if (name.isNullOrBlank() && (crumbs.isEmpty() || !labeled)) return null
    return ProductInfo(name.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_NAME), crumbs.take(MAX_CRUMBS))
  }

  private fun clean(list: List<String>): List<String> =
    list.map { it.replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() && it.length <= 60 && it.lowercase() !in SKIP_CRUMBS }.distinct()

  private fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.contentOrNull

  private fun objects(
    e: JsonElement,
    depth: Int = 0,
  ): Sequence<JsonObject> =
    sequence {
      if (depth > MAX_DEPTH) return@sequence
      when (e) {
        is JsonObject -> {
          yield(e)
          e.values.forEach { yieldAll(objects(it, depth + 1)) }
        }
        is JsonArray -> e.forEach { yieldAll(objects(it, depth + 1)) }
        else -> Unit
      }
    }

  private fun hasId(
    o: JsonObject,
    itemNumber: String,
  ): Boolean = ID_KEYS.any { k -> str(o[k])?.trim() == itemNumber }

  private fun productName(
    e: JsonElement,
    itemNumber: String,
  ): String? =
    objects(e).firstOrNull { o -> str(o["@type"]).equals("Product", true) && hasId(o, itemNumber) }?.let { str(it["name"]) }

  private fun breadcrumbList(e: JsonElement): List<String> {
    val list = objects(e).firstOrNull { o -> str(o["@type"]).equals("BreadcrumbList", true) } ?: return emptyList()
    val items = (list["itemListElement"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    return items
      .sortedBy { str(it["position"])?.toIntOrNull() ?: 0 }
      .mapNotNull { str(it["name"]) ?: str((it["item"] as? JsonObject)?.get("name")) }
  }

  private fun apiName(
    e: JsonElement,
    itemNumber: String,
  ): String? =
    objects(e).filter { hasId(it, itemNumber) }.firstNotNullOfOrNull { o ->
      NAME_KEYS.firstNotNullOfOrNull { k -> str(o[k])?.takeIf { it.isNotBlank() } }
        ?: str((o["description"] as? JsonObject)?.get("shortDescription"))
    }

  private fun apiCategory(
    e: JsonElement,
    itemNumber: String,
  ): List<String>? =
    objects(e).filter { hasId(it, itemNumber) }.firstNotNullOfOrNull { o ->
      CATEGORY_KEYS.firstNotNullOfOrNull { k ->
        when (val v = o[k]) {
          is JsonPrimitive -> str(v)?.split('|', '>', '/')?.map { it.trim() }?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }
          is JsonArray ->
            v.mapNotNull { x -> str(x) ?: str((x as? JsonObject)?.get("name")) }.flatMap { it.split('|', '>') }.map { it.trim() }.filter { it.isNotEmpty() }
              .takeIf { it.isNotEmpty() }
          else -> null
        }
      }
    }
}
