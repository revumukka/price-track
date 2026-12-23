package com.revanthmukka.pricetrack.domain.price

import com.revanthmukka.pricetrack.domain.Money
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal

/** Small, never-throwing helpers for walking kotlinx.serialization JSON trees. */
internal object JsonWalk {
  @OptIn(ExperimentalSerializationApi::class)
  private val json =
    Json {
      isLenient = true
      allowTrailingComma = true
      allowComments = true
    }

  fun parse(text: String): JsonElement? =
    try {
      json.parseToJsonElement(text.trim())
    } catch (e: Exception) {
      null
    } catch (e: StackOverflowError) {
      null
    }

  /** String content of a primitive (numbers included), or null for objects, arrays and JSON null. */
  fun str(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

  fun obj(e: JsonElement?): JsonObject? = e as? JsonObject

  /** Elements of an array, or the element itself as a one-item list. */
  fun list(e: JsonElement?): List<JsonElement> =
    when (e) {
      null, is JsonNull -> emptyList()
      is JsonArray -> e
      else -> listOf(e)
    }

  /**
   * Cents from a JSON price: 19.99, "19.99", "1,299.99", "$19.99", "USD 19.99" or "19.99 - 24.99" (first number).
   * Null for missing, unreadable or non-positive prices.
   */
  fun cents(e: JsonElement?): Long? {
    val p = e as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    val raw = p.content.trim()
    val direct = if (!p.isString) raw.toBigDecimalOrNull() else null
    val value =
      direct ?: Regex("""\d[\d,]*(?:\.\d+)?""").find(raw)?.value?.replace(",", "")?.toBigDecimalOrNull()
    val cents =
      try {
        value?.let(Money::toCents)
      } catch (e: ArithmeticException) {
        null
      }
    return cents?.takeIf { it > 0 }
  }

  fun decimalCents(e: JsonElement?): Long? {
    val raw = str(e)?.trim() ?: return null
    val bd: BigDecimal = raw.replace("$", "").replace(",", "").toBigDecimalOrNull() ?: return null
    return try {
      Money.toCents(bd)
    } catch (e: ArithmeticException) {
      null
    }
  }
}
