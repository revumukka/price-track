package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes

/**
 * A parser for one store's order emails. Each store supplies its id patterns and order number
 * format; the shared [LineItemEngine] does the line grouping.
 */
internal abstract class StoreOrderParser(
  /** StoreIds constant, or null for the generic fallback. */
  val store: String?,
  idRules: List<IdRule>,
  private val orderIdRules: List<Regex>,
  singlePriceIsLineTotal: Boolean = true,
) {
  private val engine = LineItemEngine(idRules + CommonRules.UPC, singlePriceIsLineTotal)

  open fun items(lines: List<SourceLine>): List<ItemDraft> = engine.run(lines)

  /** First order number in [text] that matches this store's formats, or "". */
  open fun orderId(text: String): String {
    for (rule in orderIdRules) {
      val m = rule.find(text) ?: continue
      val id = (m.groups[1]?.value ?: m.value).trim()
      if (id.isNotEmpty()) return id
    }
    return ""
  }
}

internal object CommonRules {
  val UPC = listOf(IdRule(Regex("""(?i)\bUPC\s*(?:#|code|:)?\s*[:#]?\s*(\d{12,14})\b"""), IdTypes.UPC, isUpc = true))

  /** "Model: MTJV3AM/A", "Model # DCD771C2", "Model No. ABC-123" as a last-resort id. */
  fun model(priority: Int) =
    IdRule(Regex("""(?i)\bmodel\s*(?:#|no\.?|number)?\s*[:#]?\s*((?=[A-Z./_-]*\d)[A-Z0-9][A-Z0-9./_-]{2,30})"""), IdTypes.OTHER, priority)

  /** Order number after an "Order", "Order #", "Order Number:" label: letters optional, at least one digit. */
  val LABELED_ORDER = Regex("""(?i)\border\b\s*(?:number|no\.?|#|id|num)?\s*[:#]?\s*([A-Z]{0,4}\d[A-Z0-9-]{4,24})""")
}
