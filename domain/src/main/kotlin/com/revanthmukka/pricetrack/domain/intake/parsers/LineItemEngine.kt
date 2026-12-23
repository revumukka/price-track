package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.intake.ProductRef
import com.revanthmukka.pricetrack.domain.store.IdTypes

/** One cleaned line of order text, with the product links that were written on it. */
internal data class SourceLine(
  val index: Int,
  val text: String,
  val refs: List<ProductRef> = emptyList(),
)

/** A product id pattern; group 1 is the id. Lower [priority] wins when a line block shows several. */
internal data class IdRule(
  val regex: Regex,
  val idType: String,
  val priority: Int = 0,
  /** Ids that only fill [com.revanthmukka.pricetrack.domain.intake.ParsedLine.upc]. */
  val isUpc: Boolean = false,
)

/** A purchased line found by [LineItemEngine], before links are matched. */
internal data class ItemDraft(
  val name: String,
  val productId: String,
  val idType: String,
  val qty: Int,
  val unitPriceCents: Long?,
  val upc: String,
  val startLine: Int,
  val endLine: Int,
  val inlineRefs: List<ProductRef>,
)

/**
 * The line-by-line reader every store parser shares. It walks the lines once and groups them into
 * items: a product name opens an item, and the ids, quantity and prices on the following lines
 * attach to it until the next name or a summary row (subtotal, tax, payment) closes it.
 */
internal class LineItemEngine(
  private val idRules: List<IdRule>,
  private val singlePriceIsLineTotal: Boolean,
) {
  private class Draft(
    name: String,
    val start: Int,
  ) {
    val nameParts = mutableListOf(name)
    var end = start
    var id = ""
    var idType = IdTypes.OTHER
    var idPriority = Int.MAX_VALUE
    var upc = ""
    var qty: Int? = null
    var unit: Long? = null
    var total: Long? = null
    val plain = mutableListOf<Long>()
    var discount = 0L
    var closed = false
    val refs = mutableListOf<ProductRef>()

    val hasPrice get() = unit != null || total != null || plain.isNotEmpty()
    val hasDetails get() = hasPrice || id.isNotEmpty() || qty != null || upc.isNotEmpty()
  }

  private data class LineFacts(
    val ids: List<Triple<String, String, Int>>,
    val upc: String,
    val qty: Int?,
    val money: List<MoneyToken>,
    val rest: String,
  )

  fun run(lines: List<SourceLine>): List<ItemDraft> {
    val drafts = ArrayList<Draft>()
    var current: Draft? = null
    for (line in lines) {
      val text = line.text
      if (text.isEmpty()) continue
      val facts = facts(text)
      val hasIds = facts.ids.isNotEmpty() || facts.upc.isNotEmpty()

      if (!hasIds && LineSyntax.isSummary(text)) {
        val cur = current
        val negative = facts.money.filter { it.role == MoneyToken.Role.DISCOUNT }
        if (cur != null && !cur.closed && cur.hasPrice && negative.isNotEmpty() && LineSyntax.isItemDiscount(text)) {
          cur.discount += negative.sumOf { it.cents }
          cur.end = line.index
        } else if (LineSyntax.closesItem(text)) {
          cur?.closed = true
        }
        continue
      }

      val isName = !LineSyntax.isAttributeLine(text) && facts.rest.isNotEmpty() && LineSyntax.looksLikeName(facts.rest)
      val hasFacts = hasIds || facts.qty != null || facts.money.isNotEmpty()
      if (!isName && !hasFacts) continue

      if (isName) {
        // Keep a trailing comma so a name wrapped onto the next line ("Eggs," / "18 Count") reads as one.
        val part = if (text.trimEnd().endsWith(",") && !facts.rest.endsWith(",")) facts.rest + "," else facts.rest
        val cur = current
        if (cur == null || cur.closed || cur.hasDetails) {
          current = Draft(part, line.index).also { drafts += it }
        } else {
          val last = cur.nameParts.last()
          when {
            last.trimEnd(',').equals(facts.rest, ignoreCase = true) -> Unit
            cur.nameParts.size < 3 && continues(last, facts.rest) -> cur.nameParts += part
            else -> {
              drafts.remove(cur)
              current = Draft(part, line.index).also { drafts += it }
            }
          }
        }
      }
      val d = current ?: continue
      if (d.closed) continue
      apply(d, facts)
      d.refs += line.refs
      d.end = line.index
    }
    return drafts.mapNotNull(::finish)
  }

  private fun facts(text: String): LineFacts {
    var rest = text
    val ids = ArrayList<Triple<String, String, Int>>()
    var upc = ""
    for (rule in idRules) {
      val m = rule.regex.find(rest) ?: continue
      val value = m.groupValues[1].trim()
      if (value.isEmpty()) continue
      if (rule.isUpc) upc = value.filter { it.isDigit() } else ids += Triple(value, rule.idType, rule.priority)
      rest = rest.replaceRange(m.range, " ")
    }
    var qty: Int? = null
    LineSyntax.qty(rest)?.let { (q, stripped) ->
      qty = q
      rest = stripped
    }
    val dollarOnly = LineSyntax.money(rest, allowBare = false)
    val afterDollar = cut(rest, dollarOnly.map { it.range })
    val bare = LineSyntax.money(afterDollar, allowBare = true)
    // Numbers without "$" count as prices only when nothing but labels is left on the line.
    val bareOk = bare.isNotEmpty() && LineSyntax.isLabelOnly(LineSyntax.tidy(cut(afterDollar, bare.map { it.range })).replace(Regex("\\d+"), ""))
    val money = dollarOnly + if (bareOk) bare else emptyList()
    rest = if (bareOk) cut(afterDollar, bare.map { it.range }) else afterDollar
    // "Widget $12.00 2 $24.00": a bare count between a unit price and its line total.
    val plain = money.filter { it.role == MoneyToken.Role.PLAIN && it.cents > 0 }.map { it.cents }
    if (qty == null && plain.size >= 2) {
      val a = plain.min()
      val b = plain.max()
      val k = if (b % a == 0L) b / a else 0L
      val count = Regex("""(?<![\w.$,#/-])$k(?![\w.,%/])""")
      val hit = if (k in 2L..99L) count.findAll(rest).lastOrNull() else null
      if (hit != null) {
        qty = k.toInt()
        rest = rest.replaceRange(hit.range, " ")
      }
    }
    var tidy = LineSyntax.tidy(rest)
    if (LineSyntax.isLabelOnly(tidy)) tidy = ""
    return LineFacts(ids, upc, qty, money, tidy)
  }

  private fun cut(
    s: String,
    ranges: List<IntRange>,
  ): String {
    if (ranges.isEmpty()) return s
    val sb = StringBuilder(s)
    ranges.sortedByDescending { it.first }.forEach { r -> sb.replace(r.first, r.last + 1, " ") }
    return sb.toString()
  }

  private fun apply(
    d: Draft,
    f: LineFacts,
  ) {
    for ((value, type, priority) in f.ids) {
      if (priority < d.idPriority) {
        d.id = value
        d.idType = type
        d.idPriority = priority
      }
    }
    if (f.upc.isNotEmpty() && d.upc.isEmpty()) d.upc = f.upc
    if (f.qty != null && d.qty == null) d.qty = f.qty
    val plainHere = ArrayList<Long>()
    for (t in f.money) {
      if (t.cents <= 0L && t.role != MoneyToken.Role.DISCOUNT) continue
      when (t.role) {
        MoneyToken.Role.UNIT -> if (d.unit == null) d.unit = t.cents
        MoneyToken.Role.TOTAL -> if (d.total == null) d.total = t.cents
        MoneyToken.Role.DISCOUNT -> if (d.hasPrice || plainHere.isNotEmpty()) d.discount += t.cents
        MoneyToken.Role.IGNORE -> Unit
        MoneyToken.Role.PLAIN -> plainHere += t.cents
      }
    }
    d.plain += plainHere
  }

  private fun continues(
    prev: String,
    next: String,
  ): Boolean {
    val p = prev.trimEnd()
    if (p.isEmpty()) return false
    if (p.last() in "-,&/(+:") return true
    if (Regex("""(?i)\b(?:and|with|for|of|in|the|w/|to|by|or|plus)$""").containsMatchIn(p)) return true
    val first = next.first()
    if (first.isLowerCase() || first == '(' || first == '-') return true
    return p.length >= 30 && next.length <= 40 && next.split(' ').size <= 4
  }

  private fun finish(d: Draft): ItemDraft? {
    val name =
      d.nameParts
        .joinToString(" ")
        .replace(Regex("\\s+"), " ")
        .replace(Regex("""[\s,]*-?[\s,]*$"""), "")
        .trim()
        .take(200)
    if (name.isEmpty()) return null
    val qty = (d.qty ?: 1).coerceIn(1, 999)
    var unit: Long? =
      when {
        d.unit != null -> d.unit
        d.total != null -> Money.divide(d.total!!, qty)
        d.plain.isNotEmpty() -> {
          val pair = if (qty > 1) d.plain.firstOrNull { a -> d.plain.any { b -> b == a * qty } } else null
          pair ?: d.plain.last().let { if (qty > 1 && singlePriceIsLineTotal) Money.divide(it, qty) else it }
        }
        else -> null
      }
    if (unit != null && d.discount > 0) unit = (unit - Money.divide(d.discount, qty)).coerceAtLeast(0)
    if (unit == null && d.id.isEmpty() && d.refs.none { it.productId.isNotEmpty() }) return null
    return ItemDraft(name, d.id, d.idType, qty, unit, d.upc, d.start, d.end, d.refs.toList())
  }
}
