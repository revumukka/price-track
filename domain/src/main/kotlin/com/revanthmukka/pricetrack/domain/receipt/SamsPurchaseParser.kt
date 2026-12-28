package com.revanthmukka.pricetrack.domain.receipt

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.ParsedReceipt
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.ParsedReturnLine
import com.revanthmukka.pricetrack.domain.ReceiptParseResult
import com.revanthmukka.pricetrack.domain.normalizeItemNumber
import com.revanthmukka.pricetrack.domain.returns.RefundClassifier
import com.revanthmukka.pricetrack.domain.returns.RefundKind
import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Sam's Club purchase history (in-club trips and online orders) from the JSON samsclub.com itself
 * loaded. The real shape is unknown, so every field is found by key discovery over candidate key
 * lists, at any depth, and unknown keys are ignored.
 *
 * Accepts a whole response (orders anywhere inside), a list of order objects, or the objects the
 * in-page importer posts (an order merged with its detail, plus an optional `_pt` hint object with
 * `id`, `date` and `channel`). Copies of one order (list row and detail) are merged by id.
 *
 * Lines follow the Costco conventions so refunds reach the same ledger: negative quantities or
 * amounts are returns; on a refund/return order every line is money back; a negative savings line
 * lowers the item it names (or the item just above it); a savings or adjustment credit for an item
 * that is not on this order is a price adjustment (like Costco's "/ITEM" credit).
 */
object SamsPurchaseParser {
  const val ONLINE_LABEL = "samsclub.com (Online)"

  private val json = Json { ignoreUnknownKeys = true }

  private val ID_KEYS =
    listOf(
      "orderId",
      "orderNumber",
      "orderNo",
      "tripId",
      "transactionId",
      "receiptId",
      "receiptNumber",
      "tcNumber",
      "tcNbr",
      "salesOrderId",
      "purchaseId",
      "visitId",
      "displayId",
      "id",
    )
  private val DATE_KEYS =
    listOf(
      "orderDate",
      "purchaseDate",
      "transactionDate",
      "tripDate",
      "orderPlacedDate",
      "placedDate",
      "purchasedOn",
      "transactionDateTime",
      "orderedDate",
      "visitDate",
      "createdDate",
      "createdAt",
      "date",
    )
  private val LINE_KEYS =
    listOf(
      "items",
      "lineItems",
      "orderLines",
      "orderItems",
      "lines",
      "itemList",
      "tripItems",
      "receiptItems",
      "purchasedItems",
      "orderLineItems",
      "itemDetails",
      "products",
    )
  private val GROUP_KEYS = listOf("groups", "fulfillmentGroups", "shipments", "packages", "orderGroups")
  private val NESTED_DETAIL_KEYS = listOf("details", "orderDetails", "detail", "receipt", "tripDetails", "order", "orderDetail")
  private val TYPE_KEYS =
    listOf("orderType", "purchaseType", "channel", "tripType", "fulfillmentType", "transactionType", "orderChannel", "purchaseChannel", "type", "source")
  private val STATUS_KEYS = listOf("status", "orderStatus", "itemStatus", "lineStatus", "returnStatus", "statusCode", "statusType", "state", "statusText")
  private val CLUB_OBJ_KEYS = listOf("club", "store", "location", "clubDetails", "storeDetails", "clubInfo")
  private val CLUB_NUM_TOP = listOf("clubNumber", "clubNbr", "clubId", "storeNumber", "storeNbr", "storeId", "locationId")
  private val CLUB_NUM_NESTED = CLUB_NUM_TOP + listOf("number", "id")
  private val CLUB_NAME_TOP = listOf("clubName", "storeName", "locationName")
  private val CLUB_NAME_NESTED = CLUB_NAME_TOP + listOf("name", "displayName", "city")
  private val TOTAL_KEYS =
    listOf("total", "orderTotal", "totalAmount", "grandTotal", "transactionTotal", "totalPrice", "amountPaid", "paidAmount", "amount")
  private val SUBTOTAL_KEYS = listOf("subtotal", "subTotal", "merchandiseTotal", "itemsSubtotal", "itemSubtotal")
  private val TOTALS_OBJ_KEYS = listOf("priceDetails", "totals", "summary", "priceSummary", "orderSummary", "paymentSummary", "amounts", "orderTotals")
  private val TITLE_DATE_KEYS = listOf("title", "displayDate", "orderDateText", "dateText", "subtitle")

  // A Sam's item number first (what receipts and Instant Savings use), product ids last.
  private val SAMS_NUM_KEYS = listOf("itemNumber", "catalogItemNumber", "itemNbr", "itemNo", "articleNumber")
  private val PRODUCT_ID_KEYS = listOf("usItemId", "offerId", "itemId", "skuId", "sku", "productId", "gtin", "upc")
  private val ITEM_NUM_KEYS = SAMS_NUM_KEYS + PRODUCT_ID_KEYS
  private val GALLON_KEYS = listOf("gallons", "fuelQuantity", "fuelUnitQuantity", "quantityGallons", "volume")
  private val PER_GALLON_KEYS = listOf("pricePerGallon", "fuelPricePerGallon", "pricePerUnit", "unitPrice")
  private val ITEM_INFO_KEYS = listOf("productInfo", "product", "item", "itemInfo", "productDetails")
  private val PRICE_OBJ_KEYS = listOf("priceInfo", "pricing", "priceDetails", "prices")
  private val DESC_KEYS = listOf("description", "itemDescription", "productName", "itemName", "name", "title", "displayName", "shortDescription")
  private val QTY_KEYS = listOf("quantity", "qty", "units", "unitCount", "quantityOrdered", "orderedQuantity", "count")

  // "price"-like keys are per unit, "amount/total"-like keys are the line total (split per unit).
  private val UNIT_PRICE_KEYS = listOf("unitPrice", "itemPrice", "unitAmount", "pricePerUnit", "salePrice", "finalPrice", "price")
  private val LINE_TOTAL_KEYS = listOf("lineTotal", "linePrice", "totalPrice", "extendedPrice", "lineAmount", "itemTotal", "amount", "total", "subtotal")
  private val SAVINGS_KEYS =
    listOf("instantSavings", "savingsAmount", "discountAmount", "totalSavings", "promotionSavings", "itemSavings", "totalDiscount", "savings", "discount")
  private val SAVINGS_LIST_KEYS = listOf("discounts", "savings", "promotions", "adjustments", "appliedDiscounts", "instantSavingsList")
  private val LINE_TYPE_KEYS = listOf("lineType", "itemType", "type", "category")
  private val RETURNED_QTY_KEYS = listOf("returnedQuantity", "quantityReturned", "returnedQty", "refundedQuantity")
  private val REFUND_AMOUNT_KEYS = listOf("refundAmount", "refundedAmount", "returnAmount", "refundTotal")
  private val MONEY_INNER_KEYS = listOf("amount", "value", "currencyAmount", "price", "displayValue", "formattedAmount", "formattedValue", "total")

  private val ONLINE = Regex("""online|ship|deliver|pickup|curbside|\bweb\b|ecom|digital|dotcom""", RegexOption.IGNORE_CASE)
  private val IN_CLUB = Regex("""club|in.?store|warehouse|\bpos\b|register|instore""", RegexOption.IGNORE_CASE)
  private val FUEL = Regex("""fuel|\bgas\b|gasoline""", RegexOption.IGNORE_CASE)
  private val REFUND = Regex("""refund|return""", RegexOption.IGNORE_CASE)
  private val CANCELLED = Regex("""cancel""", RegexOption.IGNORE_CASE)
  private val SAVINGS_LINE =
    Regex("""instant\s*savings|\bsavings\b|\bdiscount\b|\bcoupon\b|\bpromo|markdown|\bIS\b""", RegexOption.IGNORE_CASE)
  private val WORD_DATE = Regex("""\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+(\d{1,2}),?\s+(\d{4})\b""", RegexOption.IGNORE_CASE)
  private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
  private val MONEY_TEXT = Regex("""^[\s(\-${'$'}USD]*-?\d[\d,]*(?:\.\d+)?[\s)\-]*${'$'}""")
  private const val MAX_DEPTH = 12
  private const val MILLI = 1000
  private const val PRICED_WEIGHT = 1000
  private const val NAME_HASH_BYTES = 6
  private const val EPOCH_MILLIS_MIN = 100_000_000_000L
  private const val EPOCH_SECONDS_MIN = 1_000_000_000L

  /** Parses JSON text (any of the accepted shapes). */
  fun parse(
    raw: String,
    fallbackDate: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
  ): ReceiptParseResult {
    val root =
      try {
        json.parseToJsonElement(raw)
      } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("This is not valid JSON (${e.message?.take(80)}).", e)
      }
    return parse(listOf(root), fallbackDate, zone)
  }

  /** Parses already decoded elements (what the in-page importer posted). */
  fun parse(
    elements: List<JsonElement>,
    fallbackDate: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
  ): ReceiptParseResult {
    val orders = mergeById(elements.flatMap { findOrders(it) })
    val receipts = mutableListOf<ParsedReceipt>()
    val warnings = mutableListOf<String>()
    for (order in orders) {
      val parsed = parseOrder(order, fallbackDate, zone) ?: continue
      // Kept even without lines (date, club, total, type): lines arrive later and merge into it.
      receipts += parsed
    }
    if (orders.isEmpty()) warnings += "No Sam's Club purchases were found."
    return ReceiptParseResult(receipts, warnings)
  }

  /** Order-like objects anywhere in [root]; line arrays are never searched for orders. */
  fun findOrders(root: JsonElement): List<JsonObject> {
    val out = mutableListOf<JsonObject>()

    fun visit(
      e: JsonElement,
      depth: Int,
    ) {
      if (depth > MAX_DEPTH) return
      when (e) {
        is JsonArray -> e.forEach { visit(it, depth + 1) }
        is JsonObject ->
          if (orderLike(e)) {
            out += e
          } else {
            e.values.forEach { visit(it, depth + 1) }
          }
        else -> Unit
      }
    }
    visit(root, 0)
    return out
  }

  /** The order's id, from its own keys or the importer's `_pt` hint (blank when none). */
  fun orderId(o: JsonObject): String = str(o["_pt"] as? JsonObject, listOf("id")).ifBlank { str(o, ID_KEYS) }.trim()

  private fun orderLike(o: JsonObject): Boolean {
    if (o["_pt"] is JsonObject) return true
    val hasDate = DATE_KEYS.any { dateOf(o[it]) != null }
    val hasId = ID_KEYS.any { k -> k != "id" && str(o, listOf(k)).isNotBlank() }
    val hasTotal = TOTAL_KEYS.any { money(o[it]) != null }
    return lines(o).isNotEmpty() && (hasDate || hasId || hasTotal) || (hasDate && (hasId || hasTotal))
  }

  private fun itemLike(e: JsonElement): Boolean =
    e is JsonObject && (ITEM_NUM_KEYS.any { e[it] != null } || DESC_KEYS.any { e[it] is JsonPrimitive } || ITEM_INFO_KEYS.any { e[it] is JsonObject })

  /** A status as text: a string, or an object's text/label/type. */
  private fun statusText(o: JsonObject): String =
    STATUS_KEYS
      .joinToString(" ") { k ->
        when (val v = o[k]) {
          is JsonObject -> str(v, listOf("text", "label", "message", "statusType", "type", "code", "status"))
          else -> str(o, listOf(k))
        }
      }.trim()

  /** The order's line objects: a known line array on it, or one level down in a detail object. */
  private fun lines(o: JsonObject): List<JsonObject> {
    for (k in LINE_KEYS) {
      val arr = o[k] as? JsonArray ?: continue
      val found = arr.filter(::itemLike).filterIsInstance<JsonObject>()
      if (found.isNotEmpty()) return found
    }
    // Lines grouped by fulfillment (groups[].items): a group's status (returned, cancelled) applies to its lines.
    val grouped =
      GROUP_KEYS.flatMap { g ->
        (o[g] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().flatMap { grp ->
          val status = statusText(grp)
          LINE_KEYS.flatMap { k -> (grp[k] as? JsonArray).orEmpty().filter(::itemLike).filterIsInstance<JsonObject>() }.map { line ->
            if (status.isBlank() || statusText(line).isNotBlank()) line else JsonObject(line + ("status" to JsonPrimitive(status)))
          }
        }
      }
    if (grouped.isNotEmpty()) return grouped
    for (k in NESTED_DETAIL_KEYS) {
      val child = o[k] as? JsonObject ?: continue
      for (lk in LINE_KEYS) {
        val found = (child[lk] as? JsonArray)?.filter(::itemLike)?.filterIsInstance<JsonObject>().orEmpty()
        if (found.isNotEmpty()) return found
      }
    }
    return emptyList()
  }

  /** One object per order id: the copy with the most lines, filled with the others' missing keys. */
  private fun mergeById(orders: List<JsonObject>): List<JsonObject> {
    val byId = LinkedHashMap<String, MutableList<JsonObject>>()
    var anon = 0
    for (o in orders) {
      val id = orderId(o).ifBlank { "#anon${anon++}" }
      byId.getOrPut(id) { mutableListOf() } += o
    }
    return byId.values.map { copies ->
      // The copy with priced lines (a detail) wins over a list copy with the same lines.
      val base = copies.maxBy { c -> lines(c).let { l -> l.count(::priced) * PRICED_WEIGHT + l.size } }
      val merged = LinkedHashMap<String, JsonElement>(base)
      copies.filter { it !== base }.forEach { c -> c.forEach { (k, v) -> if (merged[k].isMissing()) merged[k] = v } }
      JsonObject(merged)
    }
  }

  private fun parseOrder(
    o: JsonObject,
    fallbackDate: LocalDate,
    zone: ZoneId,
  ): ParsedReceipt? {
    val hint = o["_pt"] as? JsonObject
    val warnings = mutableListOf<String>()
    val date =
      (listOf(hint?.get("date")) + DATE_KEYS.map { o[it] }).firstNotNullOfOrNull { dateOf(it, zone) }
        ?: TITLE_DATE_KEYS.firstNotNullOfOrNull { k -> WORD_DATE.find(str(o, listOf(k)))?.let { dateOf(JsonPrimitive(it.value), zone) } }
        ?: fallbackDate.also { warnings += "Could not read a Sam's Club purchase date; defaulted to $it. Please verify." }
    val typeText = TYPE_KEYS.joinToString(" ") { str(o, listOf(it)) }
    val inClub = listOf("inClub", "isInClub", "isInStore", "inStore").firstNotNullOfOrNull { (o[it] as? JsonPrimitive)?.content }
    val hintChannel =
      str(hint, listOf("channel")).ifBlank {
        if (inClub == "true") {
          "club"
        } else if (inClub == "false") {
          "online"
        } else {
          ""
        }
      }
    val statusText = statusText(o)
    if (CANCELLED.containsMatchIn(statusText) && !REFUND.containsMatchIn(statusText)) return null
    val refundDocument = REFUND.containsMatchIn(typeText)
    // The club may sit on the order or on its first fulfillment group (groups[].store).
    val clubObj =
      CLUB_OBJ_KEYS.firstNotNullOfOrNull { o[it] as? JsonObject }
        ?: GROUP_KEYS.firstNotNullOfOrNull { g -> (o[g] as? JsonArray)?.firstOrNull()?.let { it as? JsonObject }?.let { grp -> CLUB_OBJ_KEYS.firstNotNullOfOrNull { grp[it] as? JsonObject } } }
    val clubNumber = str(o, CLUB_NUM_TOP).ifBlank { str(clubObj, CLUB_NUM_NESTED) }.trim().trimStart('#')
    val clubName = str(o, CLUB_NAME_TOP).ifBlank { str(clubObj, CLUB_NAME_NESTED) }.trim()
    val channel =
      when {
        FUEL.containsMatchIn(typeText) || FUEL.containsMatchIn(hintChannel) -> "gas"
        ONLINE.containsMatchIn(typeText) -> "online"
        IN_CLUB.containsMatchIn(typeText) -> "warehouse"
        // The site's own type wins; the tab the importer read it from comes next.
        ONLINE.containsMatchIn(hintChannel) -> "online"
        IN_CLUB.containsMatchIn(hintChannel) -> "warehouse"
        clubNumber.isEmpty() && (o["shippingAddress"] != null || o["deliveryAddress"] != null || o["trackingNumber"] != null) -> "online"
        else -> "warehouse"
      }

    val items = mutableListOf<MutableItem>()
    val returns = mutableListOf<ParsedReturnLine>()
    for (line in lines(o)) readLine(line, refundDocument, items, returns, channel == "gas")

    val totalsObj = TOTALS_OBJ_KEYS.firstNotNullOfOrNull { o[it] as? JsonObject }
    val total = TOTAL_KEYS.firstNotNullOfOrNull { money(o[it]) } ?: totalsObj?.let { t -> TOTAL_KEYS.firstNotNullOfOrNull { money(t[it]) } }
    val subtotal = SUBTOTAL_KEYS.firstNotNullOfOrNull { money(o[it]) } ?: totalsObj?.let { t -> SUBTOTAL_KEYS.firstNotNullOfOrNull { money(t[it]) } }
    val totalCents = total?.let(Money::toCents)
    val parsedItems = items.map { ParsedReceiptItem(it.itemNumber, it.description, it.qty, it.unitPrice, it.savings, null, it.fuelQuantity, it.fuelPriceMilli, it.idType) }
    return ParsedReceipt(
      barcode = orderId(o),
      purchaseDate = date,
      warehouseName = if (channel == "online") ONLINE_LABEL else clubName,
      warehouseNumber = if (channel == "online") "" else clubNumber,
      channel = channel,
      subtotalCents = subtotal?.let(Money::toCents),
      totalCents = totalCents,
      items = parsedItems,
      warnings = warnings,
      membershipNumber = ReceiptJsonParser.membershipKeys.asSequence().map { str(o, listOf(it)).trim() }.firstOrNull { it.any(Char::isDigit) }.orEmpty(),
      returns = returns,
      isRefund = refundDocument || (totalCents != null && totalCents < 0) || (returns.isNotEmpty() && parsedItems.isEmpty()),
      documentType = listOf(typeText.trim(), statusText.trim()).joinToString("/") { it.take(30) },
      store = StoreIds.SAMS_CLUB,
    )
  }

  private fun readLine(
    line: JsonObject,
    refundDocument: Boolean,
    items: MutableList<MutableItem>,
    returns: MutableList<ParsedReturnLine>,
    fuel: Boolean = false,
  ) {
    val status = statusText(line)
    if (CANCELLED.containsMatchIn(status)) return
    val info = ITEM_INFO_KEYS.firstNotNullOfOrNull { line[it] as? JsonObject }
    val priceObj = PRICE_OBJ_KEYS.firstNotNullOfOrNull { line[it] as? JsonObject }
    val desc = str(line, DESC_KEYS).ifBlank { str(info, DESC_KEYS) }.trim().take(200)
    // A Sam's item number when shown; else the catalog id (usItemId/offerId); else a stable key from the name.
    val samsNumber = normalizeItemNumber(str(line, SAMS_NUM_KEYS).ifBlank { str(info, SAMS_NUM_KEYS) }).trimStart('0')
    val productId = normalizeItemNumber(str(line, PRODUCT_ID_KEYS).ifBlank { str(info, PRODUCT_ID_KEYS) }).trimStart('0')
    val (number, idType) =
      when {
        samsNumber.length >= 4 -> samsNumber to null
        productId.length >= 4 -> productId to IdTypes.SAMS_USITEM
        desc.isNotBlank() && !SAVINGS_LINE.containsMatchIn(desc) -> nameKey(desc) to IdTypes.OTHER
        else -> "" to null
      }
    val rawQty = QTY_KEYS.firstNotNullOfOrNull { money(line[it]) } ?: BigDecimal.ONE
    val unit = UNIT_PRICE_KEYS.firstNotNullOfOrNull { money(line[it]) } ?: priceObj?.let { p -> UNIT_PRICE_KEYS.firstNotNullOfOrNull { money(p[it]) } }
    val lineTotal = LINE_TOTAL_KEYS.firstNotNullOfOrNull { money(line[it]) } ?: priceObj?.let { p -> LINE_TOTAL_KEYS.firstNotNullOfOrNull { money(p[it]) } }
    val signed = unit ?: lineTotal ?: BigDecimal.ZERO
    val lineType = LINE_TYPE_KEYS.joinToString(" ") { str(line, listOf(it)) }
    val isSavingsLine = SAVINGS_LINE.containsMatchIn(lineType) || (SAVINGS_LINE.containsMatchIn(desc) && signed.signum() < 0)

    if (isSavingsLine && !refundDocument) {
      val cents = Money.toCents(signed.abs())
      if (cents == 0L) return
      val target = items.lastOrNull { number.length >= 4 && it.itemNumber == number } ?: items.lastOrNull().takeIf { number.length < 4 }
      if (target != null) {
        target.savings += Money.divide(cents, target.qty)
      } else if (number.length >= 4) {
        // A credit for an item that is not on this order: money back on an earlier purchase.
        returns += ParsedReturnLine(number, desc.ifBlank { "PRICE ADJ /$number" }, 1, cents, RefundKind.PRICE_ADJUSTMENT)
      }
      return
    }

    val qtyAbs = rawQty.abs().setScale(0, RoundingMode.HALF_UP).toInt().coerceAtLeast(1)
    val lineCents = lineCentsOf(unit, lineTotal, qtyAbs)
    if (fuel && signed.signum() > 0 && !refundDocument) {
      // Fuel: one line per grade, with gallons and the price per gallon when shown.
      val gallons = GALLON_KEYS.firstNotNullOfOrNull { money(line[it]) ?: money(priceObj?.get(it)) }
      val perGallon = PER_GALLON_KEYS.firstNotNullOfOrNull { money(line[it]) ?: money(priceObj?.get(it)) }
      val total = lineTotal ?: unit ?: BigDecimal.ZERO
      items +=
        MutableItem(
          number.ifEmpty { "FUEL" },
          desc.ifBlank { "Fuel" },
          1,
          Money.toCents(total.abs()),
          0,
          gallons?.toDouble(),
          perGallon?.multiply(BigDecimal(MILLI))?.setScale(0, RoundingMode.HALF_UP)?.toLong(),
        )
      return
    }
    if (number.length < 4) {
      // A credit without an item number (a counter adjustment, say): matched by amount or reviewed.
      if (signed.signum() < 0 || (refundDocument && lineCents > 0)) returns += ParsedReturnLine("", desc, 1, lineCents, RefundClassifier.hintFrom(desc))
      return
    }
    if (rawQty.signum() < 0 || signed.signum() < 0 || refundDocument) {
      if (lineCents > 0) returns += ParsedReturnLine(number, desc, qtyAbs, lineCents, RefundClassifier.hintFrom(desc))
      return
    }
    val unitCents = if (unit != null) Money.toCents(unit) else Money.divide(lineCents, qtyAbs)
    val savingsTotal = lineSavings(line)
    // No price yet (list data): kept at $0, priced in place when the detail arrives.
    items += MutableItem(number, desc, qtyAbs, unitCents, if (savingsTotal > 0) Money.divide(savingsTotal, qtyAbs) else 0, idType = idType)
    // An online line already marked returned: bought, then money back for the returned units.
    if (REFUND.containsMatchIn(status)) {
      val back = RETURNED_QTY_KEYS.firstNotNullOfOrNull { money(line[it]) }?.abs()?.toInt()?.coerceIn(1, qtyAbs) ?: qtyAbs
      val amount = REFUND_AMOUNT_KEYS.firstNotNullOfOrNull { money(line[it]) }?.abs()?.let(Money::toCents) ?: ((unitCents - Money.divide(savingsTotal, qtyAbs)) * back)
      returns += ParsedReturnLine(number, desc, back, amount, RefundKind.RETURN)
    }
  }

  private fun lineCentsOf(
    unit: BigDecimal?,
    lineTotal: BigDecimal?,
    qty: Int,
  ): Long =
    when {
      lineTotal != null && unit == null -> Money.toCents(lineTotal.abs())
      unit != null -> Money.toCents(unit.abs()) * qty
      else -> 0L
    }

  /** Savings on the line itself: a number, or a list of discount entries (summed). */
  private fun lineSavings(line: JsonObject): Long {
    SAVINGS_KEYS.firstNotNullOfOrNull { money(line[it]) }?.let { return Money.toCents(it.abs()) }
    // priceInfo.savings / discount / instantSavings / promotions
    PRICE_OBJ_KEYS.firstNotNullOfOrNull { line[it] as? JsonObject }?.let { p ->
      val inner = lineSavings(JsonObject(p.filterKeys { k -> k in SAVINGS_KEYS || k in SAVINGS_LIST_KEYS }))
      if (inner > 0) return inner
    }
    for (k in SAVINGS_LIST_KEYS) {
      val arr = line[k] as? JsonArray ?: continue
      val sum = arr.mapNotNull { e -> (e as? JsonObject)?.let { d -> (MONEY_INNER_KEYS + SAVINGS_KEYS).firstNotNullOfOrNull { money(d[it]) } } ?: money(e) }
      if (sum.isNotEmpty()) return sum.sumOf { Money.toCents(it.abs()) }
    }
    return 0L
  }

  /** A signed amount from a number, "$1,299.99", "(1.00)", "1.00-", or an object like {amount: 1.0}. */
  internal fun money(e: JsonElement?): BigDecimal? {
    when (e) {
      null, is JsonNull -> return null
      is JsonObject -> return MONEY_INNER_KEYS.firstNotNullOfOrNull { k -> (e[k] as? JsonPrimitive)?.let { money(it) } }
      is JsonArray -> return null
      is JsonPrimitive -> {
        if (!e.isString) return e.content.toBigDecimalOrNull()
        val t = e.content.trim()
        val m = Regex("""-?\d[\d,]*(?:\.\d+)?""").find(t) ?: return null
        val value = m.value.replace(",", "").toBigDecimalOrNull() ?: return null
        // Only money-looking strings: digits with an optional $ / USD and sign, never free text.
        if (!MONEY_TEXT.matches(t)) return null
        val negative = value.signum() >= 0 && (t.startsWith("-") || t.startsWith("(") || t.endsWith("-"))
        return if (negative) value.negate() else value
      }
    }
  }

  private fun dateOf(
    e: JsonElement?,
    zone: ZoneId = ZoneId.systemDefault(),
  ): LocalDate? {
    val p = e as? JsonPrimitive ?: return null
    if (p is JsonNull) return null
    if (!p.isString) {
      val n = p.content.toLongOrNull() ?: return null
      return when {
        n >= EPOCH_MILLIS_MIN -> Instant.ofEpochMilli(n).atZone(zone).toLocalDate()
        n >= EPOCH_SECONDS_MIN -> Instant.ofEpochSecond(n).atZone(zone).toLocalDate()
        else -> null
      }
    }
    val s = p.content.trim()
    if (s.isEmpty() || s.length > 40) return null
    ReceiptJsonParser.coerceDate(s)?.let { return it }
    val m = WORD_DATE.find(s) ?: return null
    return runCatching { LocalDate.of(m.groupValues[3].toInt(), MONTHS.indexOf(m.groupValues[1].lowercase().take(3)) + 1, m.groupValues[2].toInt()) }.getOrNull()
  }

  private fun str(
    o: JsonObject?,
    keys: List<String>,
  ): String {
    if (o == null) return ""
    for (k in keys) {
      val v = o[k] as? JsonPrimitive ?: continue
      if (v is JsonNull) continue
      if (v.content.isNotBlank()) return v.content
    }
    return ""
  }

  private fun priced(line: JsonObject): Boolean =
    (UNIT_PRICE_KEYS + LINE_TOTAL_KEYS).any { money(line[it]) != null } || PRICE_OBJ_KEYS.any { k -> (line[k] as? JsonObject)?.let { p -> (UNIT_PRICE_KEYS + LINE_TOTAL_KEYS).any { money(p[it]) != null } } == true }

  /** A stable key for an item known only by name (letters only, so it never looks like an item number). */
  fun nameKey(name: String): String {
    val norm = name.lowercase().filter(Char::isLetterOrDigit)
    val hash = java.security.MessageDigest.getInstance("SHA-256").digest(norm.toByteArray())
    return "name:" + hash.take(NAME_HASH_BYTES).joinToString("") { b -> "${'a' + ((b.toInt() shr 4) and 0xF)}${'a' + (b.toInt() and 0xF)}" }
  }

  private fun JsonElement?.isMissing(): Boolean = this == null || this is JsonNull || (this is JsonArray && isEmpty())

  private class MutableItem(
    val itemNumber: String,
    val description: String,
    val qty: Int,
    val unitPrice: Long,
    var savings: Long,
    val fuelQuantity: Double? = null,
    val fuelPriceMilli: Long? = null,
    val idType: String? = null,
  )
}
