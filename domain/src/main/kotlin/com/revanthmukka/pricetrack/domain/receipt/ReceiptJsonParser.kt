package com.revanthmukka.pricetrack.domain.receipt

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.ParsedReceipt
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.ParsedReturnLine
import com.revanthmukka.pricetrack.domain.ReceiptParseResult
import com.revanthmukka.pricetrack.domain.UnreadRefund
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import com.revanthmukka.pricetrack.domain.returns.RefundClassifier
import com.revanthmukka.pricetrack.domain.returns.RefundKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Port of the Python `parse_json_receipt` + `_unwrap_costco_graphql_receipt`.
 *
 * Accepts:
 *  - the Costco.com GraphQL wrappers `data.receiptsWithCounts.receipts[]` and legacy `data.receipts[]`
 *    (every receipt in the list is imported, not just the first),
 *  - a bare JSON array of receipt objects (what most console scripts download),
 *  - a single receipt object, either Costco-shaped (`itemArray`, `transactionDate`, ...) or the
 *    normalized export shape (`items`, `purchase_date`, `unit_price_paid`, ...).
 *
 * Negative quantity or amount lines become [ParsedReceipt.returns]; "/ITEMNUMBER" lines stay
 * discount modifiers (negative: instant savings on the item; positive on a refund: the saving
 * given back, which lowers that line's refund). A receipt is a refund when a type field says
 * refund/return, its total is negative, or it has returns but no purchases. Refund receipts are
 * kept; only receipts with neither items nor returns are skipped.
 */
object ReceiptJsonParser {
  private val json = Json { ignoreUnknownKeys = true }
  private val modifierRegex = Regex("""^/\s*(\d{4,10})""")
  private val nonMerchandiseRegex = Regex("""gas|fuel|car\s*wash""", RegexOption.IGNORE_CASE)

  /** Receipt fields that may carry the membership card number (Costco has used several names). */
  val membershipKeys = listOf("membershipNumber", "memberNumber", "membershipCardNumber", "cardNumber", "membership_number")
  private val usDate4: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d/yyyy")
  private val usDate2: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d/yy")

  fun parse(
    raw: String,
    fallbackDate: LocalDate,
  ): ReceiptParseResult {
    val root =
      try {
        json.parseToJsonElement(raw)
      } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("This file is not valid JSON (${e.message?.take(80)}).", e)
      }
    val objects = collectReceiptObjects(root)
    val warnings = mutableListOf<String>()
    val receipts = mutableListOf<ParsedReceipt>()
    val unread = mutableListOf<UnreadRefund>()
    for (obj in objects) {
      // Gas station and car wash receipts are kept (channel "gas") for spending insights.
      val parsed = parseOne(obj, fallbackDate)
      // Refund receipts have no purchases but their returned lines still matter.
      if (parsed.items.isEmpty() && parsed.returns.isEmpty()) {
        if (parsed.isRefund) {
          unread += UnreadRefund(parsed.barcode, parsed.purchaseDate)
        } else {
          warnings += "Skipped a receipt from ${parsed.purchaseDate} with no purchasable items."
        }
        continue
      }
      receipts += parsed
    }
    if (objects.isEmpty()) warnings += "No receipts were found in this JSON."
    return ReceiptParseResult(receipts, warnings, 0, unread.size, unread)
  }

  /** Finds receipt objects inside any of the supported wrappers. */
  fun collectReceiptObjects(root: JsonElement): List<JsonObject> =
    when (root) {
      is JsonArray -> root.flatMap { collectReceiptObjects(it) }
      is JsonObject -> {
        val data = root["data"] as? JsonObject
        val rwc = data?.get("receiptsWithCounts") as? JsonObject
        val rwcList = rwc?.get("receipts") as? JsonArray
        val legacy = data?.get("receipts") as? JsonArray
        val topLevel = root["receipts"] as? JsonArray
        when {
          rwcList != null -> rwcList.filterIsInstance<JsonObject>()
          legacy != null -> legacy.filterIsInstance<JsonObject>()
          data != null -> emptyList()
          topLevel != null -> topLevel.filterIsInstance<JsonObject>()
          else -> listOf(root)
        }
      }
      else -> emptyList()
    }

  private val typeKeys = listOf("receiptType", "documentType", "documentSubType", "transactionType")
  private val refundTypeRegex = Regex("""refund|return""", RegexOption.IGNORE_CASE)

  private fun isNonMerchandise(obj: JsonObject): Boolean {
    val kind = listOf("receiptType", "documentType", "documentSubType").joinToString(" ") { obj.str(it) }
    return nonMerchandiseRegex.containsMatchIn(kind)
  }

  fun parseOne(
    data: JsonObject,
    fallbackDate: LocalDate,
  ): ParsedReceipt {
    val warnings = mutableListOf<String>()
    val rawDate =
      data.str("purchase_date").ifEmpty { data.str("transactionDate") }.ifEmpty { data.str("transactionDateTime") }
    val purchaseDate =
      coerceDate(rawDate) ?: fallbackDate.also {
        warnings += "Could not read purchase date '${rawDate.take(40)}'; defaulted to $it. Please verify."
      }

    val whCode = data.str("warehouse_code").ifEmpty { data.str("warehouseNumber") }.trim().trimStart('#')
    val whName =
      data
        .str("warehouse_label")
        .ifEmpty { data.str("warehouseName") }
        .ifEmpty { data.str("warehouseShortName") }
        .trim()

    val rawItems = (data["items"] as? JsonArray) ?: (data["itemArray"] as? JsonArray) ?: JsonArray(emptyList())
    val gas = isNonMerchandise(data)
    // On a refund document every item line is money back, even when Costco prints it positive.
    val refundDocument = typeKeys.any { refundTypeRegex.containsMatchIn(data.str(it)) }
    val items = mutableListOf<MutableItem>()
    val returns = mutableListOf<MutableReturn>()
    val pendingModifiers = mutableListOf<Pair<String, Long>>()
    // Positive "/ITEMNUMBER" lines on a refund give back an instant saving, so the refund is smaller.
    val reversedModifiers = mutableListOf<Pair<String, Long>>()

    for (element in rawItems) {
      val entry = element as? JsonObject ?: continue
      val frDesc = entry.str("frenchItemDescription1").trim()
      val desc01 = entry.str("itemDescription01").trim()
      val mod = modifierRegex.find(frDesc) ?: modifierRegex.find(desc01)
      if (mod != null) {
        val amount = entry.dec("amount") ?: entry.dec("discount") ?: BigDecimal.ZERO
        val ref = normalizeItemNumber(mod.groupValues[1])
        if (amount.signum() < 0) pendingModifiers += ref to Money.toCents(amount.abs())
        if (amount.signum() > 0) reversedModifiers += ref to Money.toCents(amount)
        continue
      }

      val itemNum = normalizeItemNumber(entry.str("item_number").ifEmpty { entry.str("itemNumber") })
      val department = (entry.dec("itemDepartmentNumber") ?: entry.dec("departmentNumber"))?.toInt()
      if (gas) {
        // Fuel: one line per grade, with the quantity pumped and the price per unit.
        val amount = entry.dec("amount") ?: BigDecimal.ZERO
        val fuelDesc = desc01.ifEmpty { entry.str("fuelGradeDescription").trim() }.ifEmpty { "Fuel" }
        if (amount.signum() < 0 || refundDocument) {
          returns += MutableReturn(itemNum, fuelDesc, 1, Money.toCents(amount.abs()))
        } else if (amount.signum() > 0) {
          val fuelQty = entry.dec("fuelUnitQuantity")?.toDouble()
          val pricePer = entry.dec("itemUnitPriceAmount")?.multiply(BigDecimal(MILLI))?.setScale(0, RoundingMode.HALF_UP)?.toLong()
          items += MutableItem(itemNum.ifEmpty { "FUEL" }, fuelDesc, 1, Money.toCents(amount), 0, department, fuelQty, pricePer)
        }
        continue
      }
      if (itemNum.length < 4) {
        // A credit line without an item number (for example a counter price adjustment) is kept as a
        // return line with no number; the app matches it by amount, or asks the user.
        val amount = entry.dec("amount") ?: entry.dec("unit_price_paid")
        if (amount != null && amount.signum() < 0) {
          val d = entry.str("raw_description").ifEmpty { desc01 }.trim()
          returns += MutableReturn("", d, 1, Money.toCents(amount.abs()))
        }
        continue
      }
      val desc = entry.str("raw_description").ifEmpty { desc01 }.trim()
      val rawQty = entry.dec("qty") ?: entry.dec("unit") ?: BigDecimal.ONE
      val hasUnitPrice = entry["unit_price_paid"].isPresent()
      val price = (if (hasUnitPrice) entry.dec("unit_price_paid") else entry.dec("amount")) ?: BigDecimal.ZERO
      // A refund line without an amount (list data without details) is unread, never a $0 purchase.
      if (refundDocument && price.signum() == 0) continue
      if (rawQty.signum() < 0 || price.signum() < 0 || (refundDocument && price.signum() > 0)) {
        val returnedQty = rawQty.abs().setScale(0, RoundingMode.HALF_UP).toInt().coerceAtLeast(1)
        val lineCents = Money.toCents(price.abs())
        val amount = if (hasUnitPrice) lineCents * returnedQty else lineCents
        returns += MutableReturn(itemNum, desc, returnedQty, amount)
        continue
      }
      val qty = if (rawQty.signum() > 0) rawQty.setScale(0, RoundingMode.HALF_UP).toInt().coerceAtLeast(1) else 1
      val priceCents = Money.toCents(price)
      val unitPrice = if (qty > 1 && !hasUnitPrice) Money.divide(priceCents, qty) else priceCents
      val disc = (entry.dec("instant_savings_applied") ?: entry.dec("discount") ?: BigDecimal.ZERO).abs()
      items += MutableItem(itemNum, desc, qty, unitPrice, Money.toCents(disc), department)
    }

    for ((ref, total) in pendingModifiers) {
      val target = items.lastOrNull { it.itemNumber == ref }
      if (target != null) {
        target.instantSavings += Money.divide(total, target.qty)
      } else if (returns.none { it.itemNumber == ref }) {
        // A "/ITEM" credit with no item on this receipt is money back on an earlier purchase: the
        // shape of a price adjustment at the membership counter.
        returns += MutableReturn(ref, "PRICE ADJ /$ref", 1, total, RefundKind.PRICE_ADJUSTMENT)
      }
    }
    for ((ref, total) in reversedModifiers) {
      val target = returns.lastOrNull { it.itemNumber == ref } ?: continue
      target.amountCents = (target.amountCents - total).coerceAtLeast(0)
    }

    val channel = if (gas) "gas" else data.str("channel").takeIf { it == "warehouse" || it == "online" } ?: "warehouse"
    val subtotal = data.dec("subtotal") ?: data.dec("subTotal")
    val total = data.dec("total") ?: data.dec("totalAmount")
    val parsedItems =
      items.map { ParsedReceiptItem(it.itemNumber, it.description, it.qty, it.unitPrice, it.instantSavings, it.department, it.fuelQuantity, it.fuelPriceMilli) }
    val parsedReturns = returns.map { ParsedReturnLine(it.itemNumber, it.description, it.qty, it.amountCents, it.hint ?: RefundClassifier.hintFrom(it.description)) }
    if (parsedItems.isEmpty() && parsedReturns.isEmpty()) warnings += "No valid items found in JSON payload."
    val totalCents = total?.let(Money::toCents)
    val typeSaysRefund = typeKeys.any { refundTypeRegex.containsMatchIn(data.str(it)) }
    val isRefund =
      typeSaysRefund || (totalCents != null && totalCents < 0) || (parsedReturns.isNotEmpty() && parsedItems.isEmpty())
    return ParsedReceipt(
      barcode = data.str("receipt_number").ifEmpty { data.str("transactionBarcode") }.trim(),
      purchaseDate = purchaseDate,
      warehouseName = if (channel == "online") "Costco.com (Online)" else whName,
      warehouseNumber = if (channel == "online") "" else whCode,
      channel = channel,
      subtotalCents = subtotal?.let(Money::toCents),
      totalCents = totalCents,
      items = parsedItems,
      warnings = warnings,
      membershipNumber = membershipKeys.asSequence().map { data.str(it).trim() }.firstOrNull { it.any(Char::isDigit) }.orEmpty(),
      returns = parsedReturns,
      isRefund = isRefund,
      documentType = typeKeys.joinToString("/") { data.str(it).trim().take(30) },
    )
  }

  /** ISO `YYYY-MM-DD[...]` or US `M/d/yyyy`, `M/d/yy`; null when unrecognized. */
  fun coerceDate(raw: String): LocalDate? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.length >= 10) {
      try {
        return LocalDate.parse(trimmed.substring(0, 10))
      } catch (_: DateTimeParseException) {
        // fall through to US formats
      }
    }
    val token = trimmed.split(' ', 'T').first()
    for (fmt in listOf(usDate4, usDate2)) {
      try {
        val d = LocalDate.parse(token, fmt)
        return if (d.year < 100) d.plusYears(2000) else d
      } catch (_: DateTimeParseException) {
        continue
      }
    }
    return null
  }

  private class MutableItem(
    val itemNumber: String,
    val description: String,
    val qty: Int,
    val unitPrice: Long,
    var instantSavings: Long,
    val department: Int? = null,
    val fuelQuantity: Double? = null,
    val fuelPriceMilli: Long? = null,
  )

  private const val MILLI = 1000

  private class MutableReturn(
    val itemNumber: String,
    val description: String,
    val qty: Int,
    var amountCents: Long,
    val hint: RefundKind? = null,
  )

  private fun JsonElement?.isPresent(): Boolean = this != null && this !is JsonNull

  private fun JsonObject.str(key: String): String {
    val v = this[key] as? JsonPrimitive ?: return ""
    if (v is JsonNull) return ""
    return v.content
  }

  private fun JsonObject.dec(key: String): BigDecimal? {
    val v = this[key] as? JsonPrimitive ?: return null
    if (v is JsonNull) return null
    val text = v.content.trim().replace("$", "").replace(",", "")
    if (text.isEmpty()) return null
    // Costco sometimes prints negatives with a trailing minus ("10.00-").
    val normalized = if (text.endsWith("-")) "-" + text.dropLast(1) else text
    return normalized.toBigDecimalOrNull()
  }
}
