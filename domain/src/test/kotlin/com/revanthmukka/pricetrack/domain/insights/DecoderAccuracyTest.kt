package com.revanthmukka.pricetrack.domain.insights

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Accuracy of the offline decoder (the fallback behind the on-device AI) on 162 synthetic receipt
 * strings, 9 per category. No brand names: the decoder must get there from general shorthand and
 * product words. Thresholds, not exact names, so dictionary growth doesn't churn this test.
 */
class DecoderAccuracyTest {
  private val c = Categories

  private val samples: Map<String, List<String>> =
    mapOf(
      c.PRODUCE to listOf("ORG GALA APPLES 4LB", "SWT POTATOES 5LB", "KS ORG SPRING MIX", "RED GRAPES SDLS", "LEMONS 2LB", "ORG CELERY HEARTS", "MINI SWT PEPPERS", "BROCCOLI FLORETS", "ORG KIWI 2LB"),
      c.MEAT to listOf("KS BNLS CHKN THGH", "USDA CHOICE SIRLOIN", "PRK LOIN BNLS", "WILD SOCKEYE SLMN", "KS RAW SHRMP 31/40", "GRND BF 85/15 5LB", "LAMB RACK", "SMKD TKY BRST", "KS BACON 4PK"),
      c.DAIRY to listOf("KS ORG WH MK 3PK", "KS SHRD MOZZ 5LB", "KS UNSLTD BTR 4PK", "GRK YGRT PLAIN 48OZ", "KS 2DZ LG EGGS", "HALF & HALF 3QT", "KS PARM REGG", "COTTAGE CHS 3LB", "SOUR CRM 3LB"),
      c.BAKERY to listOf("KS CROIS 12CT", "KS SOURDOUGH BREAD", "KS BAGL VARIETY", "BLUEB MUFN 12CT", "KS CHEESECAKE", "CINN ROLL 6CT", "KS DINNER ROLLS 36CT", "APPLE PIE 10IN", "KS BRIOCHE BUNS"),
      c.PANTRY to listOf("KS ORG EVOO 2L", "KS JASMINE RICE 25LB", "ORG PNUT BTR 2PK", "KS MAPLE SYRUP 1L", "MARINARA SCE 3PK", "ORG QUINOA 4.5LB", "KS ORG CHKN BROTH", "SOY SAUCE 2PK", "KS CANOLA OIL 3QT"),
      c.FROZEN to listOf("KS FRZN BLBRY 4LB", "FRZN MXD VEG 5LB", "KS ICE CRM VAN", "FRZN PIZZA 4CT", "GYOZA 50CT", "FRZN SHRMP TEMPURA", "MOCHI 24CT", "FRZN WAFFLES 60CT", "TATER TOTS 5LB"),
      c.SNACKS to listOf("KS MXD NUTS 2.5LB", "KS TORT CHIPS 3LB", "PRTZL TWISTS", "KS TRAIL MIX 4LB", "ROASTED CASHEW 2.5LB", "DARK CHOC SEA SALT", "PROTEIN BAR 20CT", "POPCORN 44CT", "BEEF JERKY 12OZ"),
      c.BEVERAGES to listOf("KS WTR 40PK", "KS SPRKL WTR LIME 35PK", "KS COLD BREW 12PK", "KS HOUSE BLEND COFF 2.5LB", "ORG OJ 2/59OZ", "GREEN TEA 100CT", "COCONUT WTR 12PK", "LEMONADE 2/89OZ", "KCUP DARK ROAST 100CT"),
      c.ALCOHOL to listOf("KS CAB SAUV 750ML", "KS VODKA 1.75L", "KS PROSECCO 750ML", "HARD SELTZER VAR 24PK", "KS IPA 24PK", "PINOT NOIR 750ML", "BLANCO TEQUILA 1.75L", "KS SCOTCH 1.75L", "LAGER 30PK"),
      c.HOUSEHOLD to listOf("KS HE LNDRY DTRG 194LD", "KS DISH PODS 115CT", "KS TRSH BAG 200CT", "KS FOIL 500SQFT", "AA BATT 48PK", "DISINFECTING WIPES 5PK", "DRYER SHEETS 250CT", "KS STRETCH WRAP", "LED LIGHT BULB 8PK"),
      c.PAPER to listOf("KS BATH TISS 30RL", "KS PPR TWL 12RL", "KS FACIAL TISS 12PK", "KS NAPKINS 1000CT", "KS PAPER PLATE 240CT", "TP 36 MEGA", "KS TOILET PAPER 30RL", "PAPER TOWEL 15RL", "PAPER CUP 240CT"),
      c.HEALTH to listOf("KS MULTIVIT 500CT", "KS FISH OIL 400CT", "KS VIT D3 600CT", "KS SHMP 2PK", "TOOTHPST 5PK", "KS BODY WASH 3PK", "KS SUNSCRN SPF50 2PK", "KS MELATONIN 3MG", "DEOD 4PK"),
      c.PHARMACY to listOf("KS IBU 200MG 500CT", "KS ACET 500MG", "KS ALLERGY 365CT", "KS ASPIRIN 81MG", "CONTACT LENS SOL", "KS OMEPRAZOLE 42CT", "KS NAPROXEN 400CT", "KS CETIRIZINE 365CT", "READING GLASSES 3PK"),
      c.BABY to listOf("KS DIAPR SZ3 198CT", "KS BABY WIPES 900CT", "KS INFANT FORMULA 2PK", "TODDLER CUPS 4PK", "NEWBORN DIAPERS", "BABY FOOD POUCH 18CT", "KS DIAPERS SZ5", "TRAINING PANTS 3T", "BABY LOTION 2PK"),
      c.PET to listOf("KS DOG FOOD 40LB", "KS CAT LTTR 40LB", "DOG TREATS 3LB", "KS CAT FOOD 25LB", "PUPPY KIBBLE 20LB", "DOG CHEWS 30CT", "KITTEN FOOD 12LB", "CANINE DENTAL", "PET BED XL"),
      c.ELECTRONICS to listOf("65IN 4K TV", "55IN OLED TV", "15IN LAPTOP 512GB", "WIRELESS EARBUDS", "HDMI CABLE 3PK", "SOUNDBAR 5.1", "WIFI ROUTER MESH", "GAMING MONITOR 27IN", "USB CHARGER 4PK"),
      c.APPAREL to listOf("MENS JEAN 32X30", "KS MENS SHRT", "LDS LEGGING 2PK", "KS SOCK 6PK", "WMNS JCKT", "KIDS HOODIE", "MENS SHORTS", "WMNS SWEATER", "UNDERWEAR 4PK"),
      c.HOME to listOf("KS BATH TOWEL", "QUEEN SHEET SET", "KS PILLOW 2PK", "ROSES 24 STEM", "PATIO UMBRELLA", "AIR FRYER 6QT", "POTTING SOIL 2CF", "KNIFE BLOCK 15PC", "OUTDOOR RUG 8X10"),
    )

  @Test
  fun decoder_fallback_accuracy_per_category() {
    assertTrue(samples.size == 18 && samples.values.all { it.size >= 9 })
    val perCategory =
      samples.mapValues { (want, list) -> list.count { ReceiptNameDecoder.decode(it).category == want }.toDouble() / list.size }
    val total = samples.values.sumOf { it.size }
    val right = samples.entries.sumOf { (want, list) -> list.count { ReceiptNameDecoder.decode(it).category == want } }
    val overall = right.toDouble() / total
    val misses =
      samples.flatMap { (want, list) ->
        list.mapNotNull { s -> ReceiptNameDecoder.decode(s).let { d -> if (d.category == want) null else "$s -> ${d.category}, want $want" } }
      }
    println("Decoder fallback accuracy: $right/$total = ${"%.1f".format(overall * 100)}%")
    perCategory.forEach { (k, v) -> println("  $k: ${"%.0f".format(v * 100)}%") }
    misses.forEach { println("  miss: $it") }
    assertTrue("overall ${"%.3f".format(overall)}\n${misses.joinToString("\n")}", overall >= 0.9)
    perCategory.forEach { (k, v) -> assertTrue("$k at ${"%.2f".format(v)}\n${misses.joinToString("\n")}", v >= 0.75) }
  }
}
