package com.revanthmukka.pricetrack.domain.coupon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AmountReaderTest {
  /** "$3³⁰": a tall 3, then small raised 3 and 0 (synthetic symbol boxes, like ML Kit's). */
  private fun word(
    text: String,
    vararg glyphs: Pair<Char, Int>,
  ): OcrWord {
    var x = 0
    val symbols =
      glyphs.map { (c, h) ->
        val s = OcrSymbol(c.toString(), x, 100, 30, h)
        x += 32
        s
      }
    return OcrWord(text, 0, 100, x, 90, symbols)
  }

  @Test
  fun `superscript cents from symbol boxes`() {
    // Ajinomoto Shumai: SAVE $3³⁰ is $3.30, not $330.
    assertEquals(330L, AmountReader.superscriptCents(word("$330", '$' to 90, '3' to 90, '3' to 50, '0' to 50)))
    // Advil: SAVE $4⁵⁰ is $4.50.
    assertEquals(450L, AmountReader.superscriptCents(word("$450", '$' to 90, '4' to 90, '5' to 45, '0' to 45)))
    // Same-size digits: a real $100 (whole dollars) is not superscript.
    assertNull(AmountReader.superscriptCents(word("$100", '$' to 90, '1' to 90, '0' to 90, '0' to 90)))
    assertNull(AmountReader.superscriptCents(OcrWord("$330", 0, 0, 90, 90)))
  }

  @Test
  fun `superscript cents split into their own word`() {
    val dollars = OcrWord("$3", 0, 100, 60, 90)
    val cents = OcrWord("30", 64, 100, 40, 50)
    assertEquals(330L, AmountReader.splitCents(dollars, cents))
    // Same height or far away: not cents.
    assertNull(AmountReader.splitCents(dollars, cents.copy(height = 90)))
    assertNull(AmountReader.splitCents(dollars, cents.copy(left = 400)))
  }

  @Test
  fun `plain digits 330 450 299 1250 are cents unless there is evidence for dollars`() {
    for ((digits, cents) in listOf("330" to 330L, "450" to 450L, "299" to 299L, "1250" to 1250L)) {
      val r = AmountReader.resolveDiscount(digits, knownPriceCents = null, context = "SAMPLE SHUMAI 3 LB")!!
      assertEquals(cents, r.cents)
      assertTrue("no evidence: flagged for a look", r.uncertain)
    }
    // A known price decides: $13.99 regular means SAVE "330" is $3.30, for sure.
    assertEquals(AmountReading(330), AmountReader.resolveDiscount("330", 1399, "SAMPLE SHUMAI"))
    // A $1,999.99 TV: $450 off is plausible.
    assertEquals(AmountReading(45000), AmountReader.resolveDiscount("450", 199_999, "SAMPLE 75 IN TV"))
    // Big-ticket words alone are evidence for dollars.
    assertEquals(AmountReading(45000), AmountReader.resolveDiscount("450", null, "SAMPLE KING MATTRESS"))
    // Never a discount at least the regular price.
    assertEquals(AmountReading(450), AmountReader.resolveDiscount("450", 40_000, "SAMPLE SOFA"))
  }

  @Test
  fun `whole dollar discounts stay whole`() {
    assertEquals(AmountReading(10_000), AmountReader.resolveDiscount("100", null, ""))
    assertEquals(AmountReading(50_000), AmountReader.resolveDiscount("500", null, ""))
    assertEquals(AmountReading(1_000), AmountReader.resolveDiscount("10", null, ""))
    assertFalse(AmountReader.resolveDiscount("100", null, "")!!.uncertain)
  }

  @Test
  fun `YOUR COST superscript prices`() {
    assertEquals(1399L, AmountReader.resolvePrice("1399", "SAMPLE SHUMAI"))
    assertEquals(139_900L, AmountReader.resolvePrice("1399", "SAMPLE 65 IN TV"))
    assertEquals(CardPrices(1729, 1399), CouponPrices.extract("SAMPLE SHUMAI \$1399 YOUR COST", 330))
  }

  @Test
  fun `a coupon card with superscript cents reads 3_30 and flags only when unsure`() {
    // "SAVE" then "$330" whose 30 is small and raised, with the title and item number beneath.
    val words =
      listOf(
        OcrWord("SAVE", 100, 100, 120, 60),
        word("$330", '$' to 90, '3' to 90, '3' to 50, '0' to 50).copy(left = 240, top = 90),
        OcrWord("Sample", 100, 260, 160, 40),
        OcrWord("Shumai", 270, 260, 160, 40),
        OcrWord("Item", 100, 320, 80, 30),
        OcrWord("1781395", 190, 320, 160, 30),
      )
    val card = CouponCardParser.parse(words, 2550, 3300, 2026).single()
    assertEquals(330L, card.discountCents)
    assertFalse(card.amountUncertain)
    // Without symbol boxes the digits are ambiguous: $3.30, flagged "Check amount".
    val plain = words.map { if (it.text == "$330") it.copy(symbols = emptyList()) else it }
    val p = CouponCardParser.parse(plain, 2550, 3300, 2026).single()
    assertEquals(330L, p.discountCents)
    assertTrue(p.amountUncertain)
  }
}
