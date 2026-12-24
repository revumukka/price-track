package com.revanthmukka.pricetrack.domain.coupon

import com.revanthmukka.pricetrack.domain.DateRange
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.text.Keywords
import java.time.LocalDate

/** One offer read from a Sam's Club Instant Savings book page or a pasted list. */
data class SavingsBookDeal(
  val title: String,
  /** Item numbers printed with the offer; empty when the offer covers several items by name. */
  val itemNumbers: List<String>,
  val discountCents: Long,
  val quantityLimit: Int? = null,
  /** A date range printed on the offer itself, overriding the book's range. */
  val range: DateRange? = null,
  val regularPriceCents: Long? = null,
  /** "Your cost" after the savings, when printed. */
  val finalPriceCents: Long? = null,
) {
  /** Keywords for name matching when no item number was printed. */
  val keywords: Set<String> get() = Keywords.distinctiveWords(title)
}

data class SavingsBook(
  /** The book's validity, e.g. "Instant Savings valid Dec 3 - Dec 28, 2026". */
  val range: DateRange?,
  val deals: List<SavingsBookDeal>,
)

/**
 * Reads Sam's Club Instant Savings offers from text the user shares: OCR of screenshots of the
 * book, or a list copied from a page or email. The official book sits behind a bot challenge, so
 * Price Track never fetches it; the user brings the pages in.
 *
 * Recognized offer shapes (one offer per block of lines):
 *  - "$5 OFF" / "$5.00 off" / "Save $5" / "$5 Instant Savings" with a product name nearby,
 *  - optional "Item 980123456" / "Item # 123456" / "Item numbers vary",
 *  - optional "Limit 2", optional "Valid 12/3/26 - 12/28/26".
 */
object SamsInstantSavings {
  private val amount =
    Regex(
      """(?:save\s*)?\$\s?(\d{1,4}(?:\.\d{2})?)\s*(?:off\b|instant\s*savings\b)|\bsave\s*\$\s?(\d{1,4}(?:\.\d{2})?)\b""",
      RegexOption.IGNORE_CASE,
    )
  private val itemNumber = Regex("""\bitem\s*(?:#|no\.?|number)?\s*:?\s*(\d{6,9})\b""", RegexOption.IGNORE_CASE)
  private val bareNumber = Regex("""\b(\d{6,9})\b""")
  private val limit = Regex("""\blimit\s*:?\s*(\d{1,2})\b""", RegexOption.IGNORE_CASE)
  private val noise =
    Regex(
      """^(instant savings|sam'?s club|members? only|while supplies last|in club|online|page \d+|see club for details|\W*)$""",
      RegexOption.IGNORE_CASE,
    )

  /** True when the text looks like Instant Savings offers rather than an order receipt. */
  fun looksLikeBook(text: String): Boolean {
    val offers = amount.findAll(text).count()
    return offers >= 2 && Regex("""instant\s*savings|sam'?s\s*club""", RegexOption.IGNORE_CASE).containsMatchIn(text)
  }

  fun parse(
    text: String,
    today: LocalDate,
  ): SavingsBook {
    val bookRange = CouponDates.findRange(text) ?: CouponDates.findRangeWithoutYear(text.replace(Regex("""(\d)(?:st|nd|rd|th)\b"""), "$1"), today.year)
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    // Each offer starts at a line with an amount; names may be just above or just below it.
    val starts = lines.indices.filter { amount.containsMatchIn(lines[it]) }
    val deals = mutableListOf<SavingsBookDeal>()
    for ((n, start) in starts.withIndex()) {
      val end = starts.getOrNull(n + 1) ?: lines.size
      val prevEnd = if (n == 0) maxOf(0, start - 2) else maxOf(starts[n - 1] + 1, start - 2)
      val block = lines.subList(start, end)
      val before = lines.subList(prevEnd, start).filter { !amount.containsMatchIn(it) && !isMeta(it) }
      val m = amount.find(lines[start]) ?: continue
      val cents = Money.parseCents(m.groupValues[1].ifEmpty { m.groupValues[2] }) ?: continue
      if (cents <= 0) continue
      val blockText = block.joinToString("\n")
      val numbers =
        itemNumber.findAll(blockText).map { it.groupValues[1] }.toList().ifEmpty {
          if (Regex("""item numbers? vary""", RegexOption.IGNORE_CASE).containsMatchIn(blockText)) emptyList() else bareNumber.findAll(blockText).map { it.groupValues[1] }.toList()
        }
      // One-line offers ("Almonds 3 lb $4 off Item 980111222 Limit 2"): the name is what's left.
      val sameLineName =
        lines[start]
          .replace(m.value, " ")
          .replace(itemNumber, " ")
          .replace(limit, " ")
          .replace(Regex("""\bvalid\b.*$""", RegexOption.IGNORE_CASE), " ")
          .replace(Regex("""\s+"""), " ")
          .trim(' ', '-', ',', ':', '|')
          .takeIf { it.length >= 4 && it.any(Char::isLetter) && !noise.matches(it) }
      val after = block.drop(1).filter { !isMeta(it) && !amount.containsMatchIn(it) }
      val name =
        listOfNotNull(sameLineName).ifEmpty { after.take(2) }.ifEmpty { before.takeLast(2) }
          .joinToString(" ")
          .replace(Regex("""\s+"""), " ")
          .trim()
          .take(120)
      if (name.length < 3) continue
      val prices = CouponPrices.extract(blockText, cents)
      deals +=
        SavingsBookDeal(
          title = name,
          itemNumbers = numbers.distinct(),
          discountCents = cents,
          quantityLimit = limit.find(blockText)?.groupValues?.get(1)?.toIntOrNull(),
          range = CouponDates.findCardOverride(blockText, bookRange?.end?.year ?: today.year)?.let { p -> p.start?.let { DateRange(it, p.end) } },
          regularPriceCents = prices.regularCents,
          finalPriceCents = prices.finalCents,
        )
    }
    return SavingsBook(bookRange, deals.distinctBy { it.title.lowercase() to it.discountCents })
  }

  private fun isMeta(line: String): Boolean =
    noise.matches(line) ||
      itemNumber.containsMatchIn(line) ||
      limit.containsMatchIn(line) ||
      Regex("""\bvalid\b|item numbers? vary""", RegexOption.IGNORE_CASE).containsMatchIn(line) ||
      Regex("""^\d{6,9}$""").matches(line)
}
