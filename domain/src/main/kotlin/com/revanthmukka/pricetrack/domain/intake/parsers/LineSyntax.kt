package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.Money

/** A money amount found on a line, with what the words around it say it is. */
internal data class MoneyToken(
  val cents: Long,
  val role: Role,
  val range: IntRange,
  val hasDollar: Boolean,
) {
  enum class Role { PLAIN, UNIT, TOTAL, IGNORE, DISCOUNT }
}

/** Recognizes money, quantities and summary/noise rows in order text. Pure functions, no state. */
internal object LineSyntax {
  private val DOLLAR_MONEY = Regex("""(\(\s*)?(-\s?)?\$\s?(-\s?)?(\d{1,3}(?:,\d{3})+|\d{1,6})(?:\.(\d{1,2}))?(?!\d)(\s*\))?""")
  private val BARE_MONEY = Regex("""(?<![\w.$,/#:-])(-)?(\d{1,3}(?:,\d{3})+|\d{1,5})\.(\d{2})(?![\w.%/,-])""")

  private val UNIT_AFTER = Regex("""^\s*(?:/\s*(?:ea|each|unit|item|pc|ct)\b|ea\b|each\b|per\s+(?:item|unit|each)\b|a\s+piece\b|apiece\b)""", RegexOption.IGNORE_CASE)
  private val UNIT_BEFORE = Regex("""(?:@|\beach|\bea\.?|\bunit\s*price|\bprice\s*each|\bper\s*(?:item|unit)|\bitem\s*price|\bunit\s*cost)\s*:?\s*$""", RegexOption.IGNORE_CASE)
  private val IGNORE_BEFORE =
    Regex(
      """(?:\bwas|\breg\.?|\bregular(?:\s*price)?|\blist(?:\s*price)?|\borig\.?|\boriginal(?:\s*price)?|\bcompare(?:\s*at)?|\bmsrp|\bbefore|\bvalue|\bretail)\s*:?\s*$""",
      RegexOption.IGNORE_CASE,
    )
  private val TOTAL_BEFORE = Regex("""(?:\btotal|\bitem\s*total|\bline\s*total|\bamount)\s*:?\s*$""", RegexOption.IGNORE_CASE)
  private val DISCOUNT_NEAR = Regex("""\b(?:save[sd]?|savings|discount|coupon|off|promo|promotion|markdown|instant)\b""", RegexOption.IGNORE_CASE)

  /** Money in [line]. Bare numbers without "$" are only accepted when [allowBare] is set. */
  fun money(
    line: String,
    allowBare: Boolean,
  ): List<MoneyToken> {
    val out = ArrayList<MoneyToken>()
    for (m in DOLLAR_MONEY.findAll(line)) {
      val negative = m.groupValues[2].isNotEmpty() || m.groupValues[3].isNotEmpty() || (m.groupValues[1].isNotEmpty() && m.groupValues[6].isNotEmpty())
      val cents = cents(m.groupValues[4], m.groupValues[5]) ?: continue
      out += MoneyToken(cents, role(line, m.range, negative), m.range, true)
    }
    if (allowBare) {
      for (m in BARE_MONEY.findAll(line)) {
        if (out.any { it.range.first <= m.range.last && m.range.first <= it.range.last }) continue
        val cents = cents(m.groupValues[2], m.groupValues[3]) ?: continue
        out += MoneyToken(cents, role(line, m.range, m.groupValues[1].isNotEmpty()), m.range, false)
      }
    }
    return out.sortedBy { it.range.first }
  }

  private fun cents(
    whole: String,
    frac: String,
  ): Long? {
    val f = if (frac.length == 1) "${frac}0" else frac
    return Money.parseCents(whole.replace(",", "") + if (f.isEmpty()) "" else ".$f")
  }

  private fun role(
    line: String,
    range: IntRange,
    negative: Boolean,
  ): MoneyToken.Role {
    val before = line.substring(maxOf(0, range.first - 24), range.first)
    val after = line.substring(minOf(line.length, range.last + 1), minOf(line.length, range.last + 16))
    return when {
      negative -> MoneyToken.Role.DISCOUNT
      // A positive "save $5" or "$5 off" restates a saving already in the price shown, so it is not subtracted again.
      Regex("""^\s*off\b""", RegexOption.IGNORE_CASE).containsMatchIn(after) -> MoneyToken.Role.IGNORE
      IGNORE_BEFORE.containsMatchIn(before) -> MoneyToken.Role.IGNORE
      UNIT_AFTER.containsMatchIn(after) || UNIT_BEFORE.containsMatchIn(before) -> MoneyToken.Role.UNIT
      TOTAL_BEFORE.containsMatchIn(before) -> MoneyToken.Role.TOTAL
      DISCOUNT_NEAR.containsMatchIn(before.takeLast(14)) -> MoneyToken.Role.IGNORE
      else -> MoneyToken.Role.PLAIN
    }
  }

  // ---- quantity ----

  private val QTY_RULES =
    listOf(
      Regex("""(?i)\b(?:qty|qnty|qtv|qly|quantity|quant)\s*[:.#=]?\s*(\d{1,3})(?!\d)"""),
      Regex("""(?i)(?<![A-Za-z0-9])[x×]\s?(\d{1,2})(?=\s*$|\s+\$|\s*-\s|\s+\d+\.\d{2}|\s*\))"""),
      Regex("""^(\d{1,2})\s?[x×]\s+(?=[A-Za-z])"""),
      Regex("""(?<![\d.,])(\d{1,3})\s*@\s*(?=\$|\d)"""),
      Regex("""(?i)\bx\s?(\d{1,2})\s*$"""),
    )

  /** Quantity on the line and the line with the quantity text removed, or null when none. */
  fun qty(line: String): Pair<Int, String>? {
    for (rule in QTY_RULES) {
      val m = rule.find(line) ?: continue
      val q = m.groupValues[1].toIntOrNull() ?: continue
      if (q !in 1..999) continue
      val kept = if (rule === QTY_RULES[3]) "@ " else " "
      return q to (line.substring(0, m.range.first) + kept + line.substring(m.range.last + 1))
    }
    return null
  }

  // ---- summary rows: totals, tax, shipping, payment, addresses ----

  private val SUMMARY_START =
    Regex(
      """(?i)^(?:sub\s?-?\s?total|total\b|order\s*total|grand\s*total|estimated\s*total|est\.?\s*total|items?\s*\(?s?\)?\s*sub|""" +
        """merchandise\s*(?:sub)?total|product\s*subtotal|tax(?:es)?\b|estimated\s*tax|est\.?\s*tax|sales\s*tax|state\s*tax|""" +
        """shipping\b|shipping\s*&|s\s*&\s*h\b|delivery\s*(?:fee|charge|cost)|handling|discounts?\b|coupons?\b|promo\b|promo\s*code|""" +
        """promotions?\b|promotion\s*applied|savings\b|instant\s*savings|you\s*saved|you\s*save|total\s*savings|your\s*savings|""" +
        """gift\s*cards?\b|giftcard|e-?gift|payment|paid\b|paid\s*with|charged\b|amount\s*charged|visa\b|master\s?card|amex\b|""" +
        """american\s*express|discover\b|paypal|apple\s*pay|google\s*pay|klarna|affirm|afterpay|debit\s*card|credit\s*card|""" +
        """rewards?\b|points\b|my\s*best\s*buy|target\s*circle|walmart\s*(?:\+|plus)|membership\b|bag\s*fee|fees?\b|deposit\b|""" +
        """environmental\s*fee|recycling\s*fee|ehf\b|crv\b|balance\s*(?:due|remaining|:)|refund|donation|billing|bill\s*to|""" +
        """ship\s*to|shipping\s*address|shipping\s*to|deliver(?:ing)?\s*to|delivery\s*address|pickup\s*(?:location|at|person)|""" +
        """pick\s*up\s*(?:at|location)|address\s*:|phone\s*(?:number|#|:)|tel\s*[:.]|e-?mail\s*:|order\b|order\s*(?:number|#|no)|""" +
        """invoice|receipt\s*(?:#|number|:)|transaction\s*(?:#|id|number|:)|auth(?:orization)?\s*(?:code|#|:)|approval|""" +
        """reference\s*(?:#|number|:)|estimated\s*(?:delivery|arrival)|price\s*adjustment|adjustment|tip\b)""",
    )
  private val SUMMARY_ANYWHERE =
    Regex(
      """(?i)(?:card\s*ending|ending\s*in\s*\d|\bsubtotal\b|grand\s*total|order\s*total|\btotal\s*(?:before|after)\s*tax|""" +
        """[\w.+-]+@[\w-]+\.[\w.]+|\(\d{3}\)\s?\d{3}[-.\s]\d{4}|\b\d{3}[-.]\d{3}[-.]\d{4}\b|(?-i:,?\s[A-Z]{2}\s+\d{5}(?:-\d{4})?)\s*$|""" +
        """^\d{1,6}\s+[\w.]+(?:\s+[\w.]+){0,3}\s+(?:st|street|ave|avenue|rd|road|blvd|boulevard|dr|drive|ln|lane|way|ct|court|""" +
        """pkwy|parkway|hwy|highway|pl|place|cir|circle|ter|terrace)\b\.?\s*(?:,|$|apt|suite|unit|#))""",
    )
  private val CLOSES =
    Regex(
      """(?i)^(?:sub\s?-?\s?total|total\b|order\s*total|grand\s*total|estimated\s*total|items?\s*\(?s?\)?\s*sub|tax\b|estimated\s*tax|sales\s*tax|""" +
        """payment|paid|charged|amount\s*charged|visa|master\s?card|amex|discover|paypal|gift\s*card|billing|bill\s*to|ship\s*to|""" +
        """shipping\s*address|order\s*summary)|\bsubtotal\b|grand\s*total|order\s*total|card\s*ending""",
    )

  fun isSummary(line: String): Boolean = SUMMARY_START.containsMatchIn(line) || SUMMARY_ANYWHERE.containsMatchIn(line)

  fun closesItem(line: String): Boolean = CLOSES.containsMatchIn(line)

  fun isItemDiscount(line: String): Boolean =
    Regex("""(?i)\b(?:discount|savings|instant\s*savings|coupon|promo|promotion|markdown|you\s*saved|off)\b""").containsMatchIn(line) &&
      !Regex("""(?i)\b(?:order|subtotal|total)\b""").containsMatchIn(line)

  // ---- noise rows: greetings, headers, delivery status, page furniture ----

  private val NOISE_START =
    Regex(
      """(?i)^(?:subject\b|from\s*:|sent\s*:|date\s*:|cc\s*:|bcc\s*:|re\s*:|fwd?\s*:|placed\b|ordered\b|purchased\b|thank|thanks|hi\b|hello|hey\b|dear\b|good\s*news|great\s*news|here'?s|here\s*is|we\b|we'|we’|your\b|you\b|you'|you’|""" +
        """this\b|these\b|it'?s\b|items?\b(?!\s*#)|item\s*\(s\)|summary|order\s*summary|details?\b|receipt|view\b|manage|track(?:ing)?\s*(?:#|number|your|package|order|shipment|:|$)|""" +
        """cancel|questions?|need\s*help|help\b|contact\s*(?:us|customer)|estimated|est\.|arriv|deliver|ship(?:s|ped|ping)?\b|pick\s*-?\s*up|ready|sold\s*by|fulfilled|""" +
        """seller|returns?\s*(?:by|policy|window|eligible|or|items?|info|label|through|until|:|$)|buy\s*(?:it\s*)?again|write\s*a\s*review|review|rate\b|get\s*it|copyright|©|privacy|unsubscribe|terms|""" +
        """see\s+(?:all|more|details|your|order|how|what)|learn|download|shop\s+(?:now|more|all|our|the|deals)|shop\s*$|continue|sign\s*in|log\s*in|account|status|preparing|processing|confirm|""" +
        """package\s*(?:#|\d|:|details|status)|shipment|carrier\s*:|eligible|gift\s*receipt|please|if\s*you|to\b|for\s*(?:help|questions|more|details)|""" +
        """in\s*stock|only\b|free\s*(?:shipping|delivery|pickup|returns?|$)|colou?r\b|size\b|style\b|condition\b|notice|important|note\b|in\s*progress|expected|""" +
        """(?:standard|express|ground|same[\s-]*day|next[\s-]*day|two[\s-]*day|2[\s-]*day)\s*(?:shipping|delivery)|reorder|add\s*to\s*cart|available|qty\b|quantity\b|price\s*(?::|$|each)|prices\b|each\b|""" +
        """unit\s*price|item\s*price|description\b|product\s*(?:name|details)?$|sku\b|model\b|upc\b|out\s*for|on\s*its\s*way|""" +
        """on\s*the\s*way|order\s*(?:details|status|confirmation|received|placed)|purchase\s*(?:details|summary)|""" +
        """download|apps?\b|follow\s*us|privacy|legal|all\s*rights|item\s*details|subscribe|save\s*(?:with|on|up|big|more)|""" +
        """shipped|arrives|delivered|monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon,|tue,|wed,|thu,|fri,|sat,|sun,)""",
    )
  private val BRAND_ONLY =
    Regex(
      """(?i)^(?:the\s*)?(?:best\s*buy|target|walmart|walmart\.com|amazon|amazon\.com|home\s*depot|sam'?s\s*club|samsclub\.com|""" +
        """costco|costco\s*wholesale|costco\.com|bestbuy\.com|target\.com|homedepot\.com)(?:\s*(?:inc|llc|corp|corporation)\.?)?$""",
    )
  private val ATTRIBUTE_LINE =
    Regex(
      """(?i)^(?:colou?r|size|style|condition|sold\s*by|seller|fulfilled\s*by|ships?\s*from|shipped\s*by|delivery|arrives|status|""" +
        """finish|material|pattern|flavou?r|scent|count|pack|capacity|edition|platform|format|configuration|carrier|tracking|""" +
        """return(?:s|\s*by|\s*window)?|gift|store|pickup|ready|fulfillment|ship(?:ping)?|version|length|width|height|weight|""" +
        """dimensions|brand|type|model|item|sku|upc|dpci|tcin|internet|store\s*sku|qty|quantity|asin|isbn|mfr|manufacturer|""" +
        """part|vendor|department|dept|aisle|bay|seller|warranty\s*(?:ends|expires)|protection\s*plan\s*ends)""" +
        """\s*(?:#|no\.?|number)?\s*[:#]""",
    )
  private val LABEL_ONLY =
    Regex(
      """(?i)^(?:(?:price|item\s*price|unit\s*price|sale\s*price|your\s*price|our\s*price|special\s*price|now|was|reg\.?|regular|""" +
        """each|ea|per\s*item|per\s*unit|unit|total|item\s*total|line\s*total|amount|cost|you\s*pay|paid|sale|list|orig\.?|""" +
        """original|msrp|@|x|discount|save|savings|off|you\s*saved|qty|quantity|on\s*sale|clearance|final|""" +
        """item|items|sku|model|price\s*each|subtotal|n/a)\b\W*)+$""",
    )
  private val DATE_WORDS =
    Regex(
      """(?i)\b(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|june?|july?|aug(?:ust)?|sept?(?:ember)?|oct(?:ober)?|""" +
        """nov(?:ember)?|dec(?:ember)?|mon(?:day)?|tue(?:s(?:day)?)?|wed(?:nesday)?|thu(?:rs(?:day)?)?|fri(?:day)?|""" +
        """sat(?:urday)?|sun(?:day)?|by|on|at|am|pm|est|pst|cst|mst|et|pt)\b|\d""",
    )

  /** "Target order #1020...", "Order Confirmation": order furniture, not products. */
  private val ORDER_REF = Regex("""(?i)\border\s*(?:#|number|no\.|id\b|confirmation|details|summary|status)|\bconfirmation\b""")

  fun isAttributeLine(line: String): Boolean = ATTRIBUTE_LINE.containsMatchIn(line)

  fun isLabelOnly(rest: String): Boolean = rest.isBlank() || LABEL_ONLY.matches(rest.trim())

  fun isNoise(line: String): Boolean {
    val t = line.trim()
    if (t.isEmpty()) return true
    if (NOISE_START.containsMatchIn(t) || BRAND_ONLY.matches(t.trimEnd('.', '!', ','))) return true
    if (t.contains("http", ignoreCase = true) || t.contains("www.", ignoreCase = true)) return true
    if (ORDER_REF.containsMatchIn(t)) return true
    val words = t.split(' ').filter { it.isNotBlank() }
    if (t.length > 180 || words.size > 28) return true
    if ((t.endsWith("?") || t.endsWith("!")) && words.size > 2) return true
    if (t.endsWith(".") && words.size > 8) return true
    val noDates = DATE_WORDS.replace(t, " ")
    if (noDates.count { it.isLetter() } < 3) return true
    return false
  }

  /** True when [rest] reads like a product name: enough letters and not a known non-product row. */
  fun looksLikeName(rest: String): Boolean {
    val t = rest.trim()
    if (t.count { it.isLetter() } < 3) return false
    if (!Regex("[A-Za-z]{2,}").containsMatchIn(t)) return false
    if (isLabelOnly(t)) return false
    return !isNoise(t)
  }

  private val TRIM_EDGES = Regex("""^[\s\-–:|,;/@*.·•]+|[\s\-–:|,;/@*·•]+$""")
  private val LEFTOVER_UNIT = Regex("""(?i)\s*/\s*(?:ea|each|unit)\b""")

  /** Tidies the text left after money, quantity and ids are cut out of a line. */
  fun tidy(rest: String): String {
    var t = LEFTOVER_UNIT.replace(rest, " ")
    t = t.replace(Regex("""\(\s*\)"""), " ").replace(Regex("""\s+"""), " ")
    t = TRIM_EDGES.replace(t, "")
    t = Regex("""(?i)\s+(?:each|ea|@|x)$""").replace(t, "")
    t = Regex("""(?i)^(?:price|item\s*price|unit\s*price|sale\s*price)\s*:?\s*""").replace(t, "")
    return TRIM_EDGES.replace(t, "").trim()
  }
}
