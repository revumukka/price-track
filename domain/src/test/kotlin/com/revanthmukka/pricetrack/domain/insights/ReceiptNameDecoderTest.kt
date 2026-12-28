package com.revanthmukka.pricetrack.domain.insights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ReceiptNameDecoder, CostcoBreadcrumbs, CategoryResolver and DepartmentLearner on synthetic receipt text. */
class ReceiptNameDecoderTest {
  private val c = Categories

  /** Synthetic receipt strings in the Costco style and the category each should land in. */
  private val table: List<Pair<String, String>> =
    listOf(
      "KS ULF MLK" to c.DAIRY,
      "KS ULF MLK 2/1GAL" to c.DAIRY,
      "ORG WHL MLK 3PK" to c.DAIRY,
      "UF 2% MLK 52OZ" to c.DAIRY,
      "KS GRK YGRT" to c.DAIRY,
      "ORG YOGRT VAN 24CT" to c.DAIRY,
      "KS SHRD CHS" to c.DAIRY,
      "TILLAMOOK CHED 2LB" to c.DAIRY,
      "KS PARM 24MO" to c.DAIRY,
      "KS BTR SLTD 4LB" to c.DAIRY,
      "KS 24CT EGGS" to c.DAIRY,
      "ORG EGGS 24CT" to c.DAIRY,
      "HALF & HALF 2QT" to c.DAIRY,
      "KS HVY CRM" to c.DAIRY,
      "STRING CHS 48CT" to c.DAIRY,
      "MOZZ STRING CHS" to c.DAIRY,
      "PHILLY CRM CHS" to c.DAIRY,
      "ORG BNLS SKNLS CHKN BRST" to c.MEAT,
      "KS CHKN THGH BNLS" to c.MEAT,
      "ROTIS CHKN" to c.MEAT,
      "KS GRND BF 88/12" to c.MEAT,
      "GRND TKY 93/7" to c.MEAT,
      "USDA PRIME RIBEYE" to c.MEAT,
      "CHOICE NY STRIP" to c.MEAT,
      "KS BCN 4PK" to c.MEAT,
      "ATL SLMN FLT" to c.MEAT,
      "KS RAW SHRMP 2LB" to c.MEAT,
      "PRK TNDRLN" to c.MEAT,
      "KS HOT DOG 14CT" to c.MEAT,
      "BABY BACK RIBS" to c.MEAT,
      "CHKN WNGS" to c.MEAT,
      "ITAL SAUS" to c.MEAT,
      "ORG BANANAS 3LB" to c.PRODUCE,
      "BANA" to c.PRODUCE,
      "STRWB 2LB" to c.PRODUCE,
      "ORG BLUEB 18OZ" to c.PRODUCE,
      "GRP RED SDLS" to c.PRODUCE,
      "AVOC 6CT" to c.PRODUCE,
      "ORG SPNCH 1LB" to c.PRODUCE,
      "ROMAINE HEARTS" to c.PRODUCE,
      "RUSSET POT 10LB" to c.PRODUCE,
      "YLW ONIN 5LB" to c.PRODUCE,
      "ORG BABY CARROTS" to c.PRODUCE,
      "MINI CUKES" to c.PRODUCE,
      "HONEYCRISP APPLES" to c.PRODUCE,
      "LIMES 3LB" to c.PRODUCE,
      "BELL PEPPERS 6CT" to c.PRODUCE,
      "ORG SPRING MIX" to c.PRODUCE,
      "KS SOURDOUGH BRD" to c.BAKERY,
      "KS BAGL 12CT" to c.BAKERY,
      "KS CROIS 12CT" to c.BAKERY,
      "KS MUFN 12CT" to c.BAKERY,
      "BLUEB MUFFINS" to c.BAKERY,
      "FLOUR TORT 30CT" to c.BAKERY,
      "KS DINNER ROLLS" to c.BAKERY,
      "PUMPKIN PIE" to c.BAKERY,
      "SHEET CAKE 1/2" to c.BAKERY,
      "KS EVOO 2L" to c.PANTRY,
      "ORG PSTA 6PK" to c.PANTRY,
      "KS JASMINE RICE 25LB" to c.PANTRY,
      "KS ORG PNUT BTR" to c.PANTRY,
      "KS MAPLE SYRUP" to c.PANTRY,
      "ORG CHKN BROTH 6PK" to c.PANTRY,
      "MARINARA 3PK" to c.PANTRY,
      "KRAFT MAC & CHS" to c.PANTRY,
      "QUAKER OATS 10LB" to c.PANTRY,
      "KS AVOCADO OIL" to c.PANTRY,
      "SOY SAUCE 2PK" to c.PANTRY,
      "KS HONEY 3LB" to c.PANTRY,
      "KS FRZN BLBRY 4LB" to c.FROZEN,
      "KS ICE CRM BARS" to c.FROZEN,
      "FRZN PIZZA 4CT" to c.FROZEN,
      "BIBIGO POTSTICKER" to c.FROZEN,
      "TATER TOTS 5LB" to c.FROZEN,
      "KS CHKN POT PIE" to c.FROZEN,
      "GELATO 6PK" to c.FROZEN,
      "KS MXD NUTS 2.5LB" to c.SNACKS,
      "KS TORT CHIPS" to c.SNACKS,
      "KS TRAIL MIX" to c.SNACKS,
      "PRTZL 3.5LB" to c.SNACKS,
      "KIND PROTEIN BAR 18CT" to c.SNACKS,
      "KS CASHEW 2.5LB" to c.SNACKS,
      "BEEF JERKY" to c.SNACKS,
      "CHEDDAR CRACKERS 45CT" to c.SNACKS,
      "KS WTR 40PK" to c.BEVERAGES,
      "KS SPRKL WTR 35PK" to c.BEVERAGES,
      "KS COLD BREW 12PK" to c.BEVERAGES,
      "KS COFF 3LB" to c.BEVERAGES,
      "KS HOUSE BLEND KCUP 120CT" to c.BEVERAGES,
      "ORG OJ 2/59OZ" to c.BEVERAGES,
      "KS COLA 35PK" to c.BEVERAGES,
      "KS GREEN TEA 100CT" to c.BEVERAGES,
      "SPRKL WTR 24PK" to c.BEVERAGES,
      "KS CAB SAUV 750ML" to c.ALCOHOL,
      "KS VODKA 1.75L" to c.ALCOHOL,
      "KS PROSECCO" to c.ALCOHOL,
      "HARD SELTZER 24PK" to c.ALCOHOL,
      "KS IPA 24PK" to c.ALCOHOL,
      "KS PINOT NOIR" to c.ALCOHOL,
      "KS BATH TISS 30RL" to c.PAPER,
      "KS PPR TWL 12RL" to c.PAPER,
      "KS TP 30PK" to c.PAPER,
      "KS FACIAL TISS 12PK" to c.PAPER,
      "KS NAPKINS 1000CT" to c.PAPER,
      "KS PAPER PLATE" to c.PAPER,
      "KS HE LNDRY DTRG" to c.HOUSEHOLD,
      "KS LNDRY PODS 152CT" to c.HOUSEHOLD,
      "KS DISH PODS" to c.HOUSEHOLD,
      "KS TRSH BAG 200CT" to c.HOUSEHOLD,
      "KS FOIL 500SQFT" to c.HOUSEHOLD,
      "ZIPLOC GAL 152CT" to c.HOUSEHOLD,
      "KS AA BATT 48PK" to c.HOUSEHOLD,
      "CLOROX WIPES 5PK" to c.HOUSEHOLD,
      "KS DRYER SHEETS" to c.HOUSEHOLD,
      "KS MULTIVIT 500CT" to c.HEALTH,
      "KS FISH OIL 400CT" to c.HEALTH,
      "KS VIT D3 2000IU" to c.HEALTH,
      "KS SHMP 2PK" to c.HEALTH,
      "KS CND 1L" to c.HEALTH,
      "CREST TOOTHPST 5PK" to c.HEALTH,
      "KS BODY WASH" to c.HEALTH,
      "KS SUNSCRN SPF50" to c.HEALTH,
      "KS MELATONIN" to c.HEALTH,
      "KS IBU 200MG 500CT" to c.PHARMACY,
      "KS ACET 500MG" to c.PHARMACY,
      "KS ALLERGY 365CT" to c.PHARMACY,
      "KS ASPIRIN 81MG" to c.PHARMACY,
      "CONTACT LENS" to c.PHARMACY,
      "KS DIAPR SZ3 198CT" to c.BABY,
      "KS BABY WIPES 900CT" to c.BABY,
      "DIAPERS SZ 4" to c.BABY,
      "SIMILAC FORMULA" to c.BABY,
      "KS DOG FOOD 40LB" to c.PET,
      "KS CAT LTTR 40LB" to c.PET,
      "KS DOG TREATS" to c.PET,
      "PURINA CAT CHOW" to c.PET,
      "65IN 4K TV" to c.ELECTRONICS,
      "LG 55 OLED TV" to c.ELECTRONICS,
      "13IN LAPTOP" to c.ELECTRONICS,
      "LPTP 15IN" to c.ELECTRONICS,
      "WIRELESS EARBUDS" to c.ELECTRONICS,
      "10IN TABLET 64GB" to c.ELECTRONICS,
      "HDMI CABLE 3PK" to c.ELECTRONICS,
      "MENS JEAN 32X30" to c.APPAREL,
      "KS MENS SHRT" to c.APPAREL,
      "LDS LEGGING 2PK" to c.APPAREL,
      "KS SOCK 6PK" to c.APPAREL,
      "WMNS JCKT" to c.APPAREL,
      "KIDS HOODIE" to c.APPAREL,
      "MENS SHORTS" to c.APPAREL,
      "KS BATH TOWEL" to c.HOME,
      "QUEEN SHEET SET" to c.HOME,
      "KS PILLOW 2PK" to c.HOME,
      "ROSES 24 STEM" to c.HOME,
      "PATIO UMBRELLA" to c.HOME,
      "AIR FRYER 6QT" to c.HOME,
      "POTTING SOIL" to c.HOME,
      "UNLEADED" to c.GAS,
    )

  @Test
  fun decoder_table_of_receipt_strings() {
    assertTrue("table has ${table.size} rows", table.size >= 100)
    val wrong =
      table.mapNotNull { (text, expected) ->
        val d = ReceiptNameDecoder.decode(text)
        if (d.category == expected) null else "$text -> ${d.category} (${d.readable}, ${"%.2f".format(d.confidence)}), want $expected"
      }
    assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
  }

  @Test
  fun ks_ulf_mlk_is_milk_with_high_confidence() {
    val d = ReceiptNameDecoder.decode("KS ULF MLK")
    assertEquals("Kirkland Signature Ultra Filtered Milk", d.readable)
    assertEquals(Categories.DAIRY, d.category)
    assertTrue(d.confidence >= CategoryResolver.HIGH_CONFIDENCE)
  }

  @Test
  fun readable_names() {
    mapOf(
      "KS ULF MLK 2/1GAL" to "Kirkland Signature Ultra Filtered Milk, 2 x 1 gal",
      "ORG BNLS SKNLS CHKN BRST" to "Organic Boneless Skinless Chicken Breast",
      "KS PPR TWL 12RL" to "Kirkland Signature Paper Towel, 12 rolls",
      "KS BATH TISS 30RL" to "Kirkland Signature Bath Tissue, 30 rolls",
      "ORG BANANAS 3LB" to "Organic Bananas, 3 lb",
      "KS WTR 12X16.9OZ" to "Kirkland Signature Water, 12 x 16.9 oz",
      "KS COFF 64 OZ" to "Kirkland Signature Coffee, 64 oz",
      "KS EVOO 2L" to "Kirkland Signature Extra Virgin Olive Oil, 2 L",
      "KS MLK 2% 1.5LB" to "Kirkland Signature Milk 2%, 1.5 lb",
      "KS ICE CRM BARS" to "Kirkland Signature Ice Cream Bars",
      "KRAFT MAC & CHS" to "Kraft Mac & Cheese",
      "HOT DOG W/ SODA" to "Hot Dog with Soda",
      "TOMATOES ON VINE" to "Tomatoes On Vine",
      "ULFMLK" to "Ultra Filtered Milk",
      "KS 3PK" to "Kirkland Signature, 3 pk",
    ).forEach { (text, want) -> assertEquals(text, want, ReceiptNameDecoder.decode(text).readable) }
  }

  @Test
  fun unknown_tokens_are_kept_and_decide_nothing() {
    val d = ReceiptNameDecoder.decode("ZORBLAX QWV 2CT")
    assertEquals("Zorblax QWV, 2 ct", d.readable)
    assertNull(d.category)
    assertEquals(0.0, d.confidence, 0.0)
    assertEquals(DecodedName("", null, 0.0), ReceiptNameDecoder.decode("  "))
  }

  @Test
  fun brand_words_never_decide() {
    listOf("KS", "KIRKLAND SIGNATURE", "ORG", "KS ORG").forEach { assertNull(it, ReceiptNameDecoder.decode(it).category) }
    listOf("KS", "KIRKLAND", "ORG", "ORGN").forEach { assertNull(it, ReceiptNameDecoder.categoryOf(it)) }
  }

  @Test
  fun specific_words_beat_generic_ones() {
    // MLK and CHS are specific; CRM (cream) is generic, so it can't pull "ICE CRM" away from Frozen.
    val d = ReceiptNameDecoder.decode("KS CHS CRM")
    assertEquals(Categories.DAIRY, d.category)
    val weak = ReceiptNameDecoder.decode("KS CRM")
    assertTrue(weak.confidence < ReceiptNameDecoder.decode("KS MLK").confidence)
    assertTrue(weak.confidence < CategoryResolver.HIGH_CONFIDENCE)
  }

  @Test
  fun mixed_signals_lower_confidence() {
    val clear = ReceiptNameDecoder.decode("KS CHKN BRST")
    val mixed = ReceiptNameDecoder.decode("CHKN BAGEL")
    assertTrue(clear.confidence >= CategoryResolver.HIGH_CONFIDENCE)
    assertTrue(mixed.confidence < CategoryResolver.HIGH_CONFIDENCE)
  }

  @Test
  fun prefix_matches_are_partial_evidence() {
    val d = ReceiptNameDecoder.decode("STRAWBE")
    assertEquals(Categories.PRODUCE, d.category)
    assertTrue(d.confidence < CategoryResolver.HIGH_CONFIDENCE)
    assertEquals("Strawbe", d.readable)
  }

  @Test
  fun dictionary_is_large_and_uses_known_categories() {
    assertTrue("entries: ${ReceiptNameDecoder.size}", ReceiptNameDecoder.size >= 600)
    assertTrue(Categories.ALL.containsAll(ReceiptNameDecoder.categoriesInDictionary()))
    val text = javaClass.getResourceAsStream("/receipt_shorthand.json")!!.bufferedReader().use { it.readText() }
    val keys = Regex("\"([A-Z0-9&' -]+)\"\\s*:").findAll(text).map { it.groupValues[1] }.toList()
    val dupes = keys.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    assertTrue("duplicate keys: $dupes", dupes.isEmpty())
  }

  @Test
  fun categorizer_uses_overrides_then_item_info_then_the_decoder() {
    val cat = Categorizer(overrides = mapOf("1" to c.PET), departments = emptyMap(), automatic = mapOf("1" to c.HOME, "2" to c.HOME, "3" to " "))
    assertEquals(c.PET, cat.categorize("1", "KS ULF MLK"))
    assertEquals(c.HOME, cat.categorize("2", "KS ULF MLK"))
    assertEquals(c.DAIRY, cat.categorize("3", "KS ULF MLK"))
    assertEquals(c.GAS, cat.categorize("2", "UNLEADED", gas = true))
    assertEquals(c.FROZEN, cat.categorize("4", "FRZN CHKN BRST"))
    assertEquals(c.HOME, cat.categorize("5", "KS GAS GRILL"))
  }

  // 2.6.2: failures seen on real receipts (rewritten as synthetic strings)

  @Test
  fun fused_receipt_tokens_and_leading_stars() {
    listOf("KSWTR40PK", "***KSWTR40PK", "* KSWTR40PK").forEach { text ->
      val d = ReceiptNameDecoder.decode(text)
      assertEquals(text, "Kirkland Signature Water, 40 pk", d.readable)
      assertEquals(text, c.BEVERAGES, d.category)
      assertTrue(text, d.confidence >= CategoryResolver.HIGH_CONFIDENCE)
    }
    assertEquals("Kirkland Signature Eggs, 24 ct", ReceiptNameDecoder.decode("KS24CTEGGS").readable)
    // Words with digits but no unit stay whole.
    assertEquals("PS5 Console", ReceiptNameDecoder.decode("PS5 CONSOLE").readable)
    assertEquals("Vitamin D3", ReceiptNameDecoder.decode("VIT D3").readable)
    // Real words never split into dictionary pieces.
    assertEquals("Brandywine", ReceiptNameDecoder.decode("BRANDYWINE").readable)
  }

  @Test
  fun whole_milk_only_pairs_wh_with_milk() {
    val d = ReceiptNameDecoder.decode("KS ORG WH MK")
    assertEquals("Kirkland Signature Organic Whole Milk", d.readable)
    assertEquals(c.DAIRY, d.category)
    assertTrue(d.confidence >= CategoryResolver.HIGH_CONFIDENCE)
    assertEquals("Kirkland Signature Organic Whole Milk", ReceiptNameDecoder.decode("KS ORG WH MLK").readable)
    assertEquals(c.DAIRY, ReceiptNameDecoder.decode("KS 2% MK").category)
    assertEquals("Skim Milk", ReceiptNameDecoder.decode("SKM MLK").readable)
    // WH alone means nothing.
    assertEquals("WH Zorb", ReceiptNameDecoder.decode("WH ZORB").readable)
    assertNull(ReceiptNameDecoder.decode("WH ZORB").category)
  }

  @Test
  fun kimchi_and_world_foods_are_groceries() {
    listOf("KIMCHI", "Jongga Sliced Napa Cabbage Kimchi, 52.9 oz", "ORG TOFU", "KS UDON 6PK", "HUMMUS 2PK", "BIBIGO GYOZA", "PANEER", "BULGOGI", "NAAN 8CT", "MOCHI").forEach { text ->
      val d = ReceiptNameDecoder.decode(text)
      assertTrue("$text -> ${d.category}", d.category in setOf(c.PANTRY, c.PRODUCE, c.DAIRY, c.MEAT, c.FROZEN, c.BAKERY))
    }
    assertEquals(c.PANTRY, ReceiptNameDecoder.decode("Jongga Sliced Napa Cabbage Kimchi, 52.9 oz").category)
  }

  @Test
  fun a_size_after_a_food_word_raises_confidence() {
    assertTrue(ReceiptNameDecoder.decode("KS SALSA 2PK").confidence > ReceiptNameDecoder.decode("KS SALSA").confidence)
  }

  @Test
  fun reserve_alone_is_not_guessed() {
    // "Reserve" could be wine, liquor or a bakery or furniture line: never a confident category.
    val d = ReceiptNameDecoder.decode("RESERVE")
    assertTrue("${d.category} ${d.confidence}", d.category == null || d.confidence < CategoryResolver.HIGH_CONFIDENCE)
    assertEquals(c.ALCOHOL, ReceiptNameDecoder.decode("KS RESERVE CAB SAUV").category)
  }

  @Test
  fun resolver_reads_the_costco_name_when_the_breadcrumb_is_missing() {
    val receipt = ReceiptNameDecoder.decode("KIMCHI")
    val name = ReceiptNameDecoder.decode("Jongga Sliced Napa Cabbage Kimchi, 52.9 oz")
    val r = CategoryResolver.resolve(CategoryEvidence(decoded = ReceiptNameDecoder.decode("JNG KMCH"), nameDecoded = name))
    assertEquals(c.PANTRY, r.category)
    assertTrue(r.source == CategorySource.DECODER_HIGH || r.source == CategorySource.DECODER_LOW)
    // A mapped breadcrumb still wins over any decode.
    assertEquals(c.HOME, CategoryResolver.resolve(CategoryEvidence(costco = c.HOME, decoded = receipt, nameDecoded = name)).category)
    // The surer of the two reads counts.
    val weak = DecodedName("x", c.SNACKS, 0.2)
    val strong = DecodedName("y", c.DAIRY, 0.9)
    assertEquals(strong, CategoryResolver.bestDecoded(weak, strong, null))
    assertNull(CategoryResolver.bestDecoded(DecodedName("z", null, 0.0)))
    // Insights reads the readable name too, and an item_info Other no longer blocks a better answer.
    val cat = Categorizer(departments = emptyMap(), automatic = mapOf("9" to c.OTHER), names = mapOf("9" to "Jongga Sliced Napa Cabbage Kimchi, 52.9 oz"))
    assertEquals(c.PANTRY, cat.categorize("9", "JNG KMCH"))
  }

  // CostcoBreadcrumbs

  @Test
  fun breadcrumbs_map_costco_categories() {
    mapOf(
      listOf("Grocery", "Dairy & Eggs") to c.DAIRY,
      listOf("Grocery > Dairy & Eggs") to c.DAIRY,
      listOf("Meat & Seafood") to c.MEAT,
      listOf("Household", "Paper & Plastic") to c.PAPER,
      listOf("Health & Personal Care") to c.HEALTH,
      listOf("Electronics", "Televisions") to c.ELECTRONICS,
      listOf("Clothing") to c.APPAREL,
      listOf("Pet Supplies") to c.PET,
      listOf("Baby") to c.BABY,
      listOf("Grocery", "Beverages & Water") to c.BEVERAGES,
      listOf("Grocery", "Snacks") to c.SNACKS,
      listOf("Grocery", "Bakery & Desserts") to c.BAKERY,
      listOf("Grocery", "Pantry & Dry Goods") to c.PANTRY,
      listOf("Grocery", "Frozen Foods") to c.FROZEN,
      listOf("Wine, Beer & Spirits") to c.ALCOHOL,
      listOf("Home & Kitchen") to c.HOME,
      listOf("Patio, Lawn & Garden") to c.HOME,
      listOf("Pharmacy") to c.PHARMACY,
      listOf("Optical") to c.PHARMACY,
    ).forEach { (crumbs, want) -> assertEquals(crumbs.toString(), want, CostcoBreadcrumbs.categoryFor(crumbs)) }
  }

  @Test
  fun breadcrumbs_deepest_match_wins_case_insensitive() {
    assertEquals(c.PAPER, CostcoBreadcrumbs.categoryFor(listOf("Household", "Paper & Plastic")))
    assertEquals(c.HOUSEHOLD, CostcoBreadcrumbs.categoryFor(listOf("Household", "Some New Aisle")))
    assertEquals(c.DAIRY, CostcoBreadcrumbs.categoryFor(listOf("GROCERY", "dairy and eggs", "Unknown Leaf")))
    assertEquals(c.HOME, CostcoBreadcrumbs.categoryFor(listOf("  patio,  lawn & garden ")))
    assertNull(CostcoBreadcrumbs.categoryFor(listOf("Grocery")))
    assertNull(CostcoBreadcrumbs.categoryFor(emptyList()))
    assertTrue(Categories.ALL.containsAll(CostcoBreadcrumbs.map.values))
  }

  @Test
  fun breadcrumbs_cover_every_costco_top_level() {
    mapOf(
      "Grocery > Pantry & Dry Goods > Pasta, Rice & Grains" to c.PANTRY,
      "Grocery > Snacks" to c.SNACKS,
      "Grocery > Beverages & Water > Sparkling Water" to c.BEVERAGES,
      "Grocery > Coffee" to c.BEVERAGES,
      "Grocery > Breakfast" to c.PANTRY,
      "Grocery > Candy" to c.SNACKS,
      "Grocery > Meat & Seafood > Beef" to c.MEAT,
      "Grocery > Bakery & Desserts" to c.BAKERY,
      "Grocery > Dairy & Eggs" to c.DAIRY,
      "Grocery > Frozen" to c.FROZEN,
      "Grocery > Produce" to c.PRODUCE,
      "Health & Personal Care > Vitamins & Supplements" to c.HEALTH,
      "Household > Paper & Plastic" to c.PAPER,
      "Household > Laundry" to c.HOUSEHOLD,
      "Household > Cleaning" to c.HOUSEHOLD,
      "Baby > Diapers & Wipes" to c.BABY,
      "Pet Supplies > Dog Food" to c.PET,
      "Electronics > Televisions" to c.ELECTRONICS,
      "Appliances > Refrigerators" to c.HOME,
      "Furniture > Living Room" to c.HOME,
      "Home & Kitchen > Cookware" to c.HOME,
      "Patio & Garden > Grills" to c.HOME,
      "Clothing > Men's" to c.APPAREL,
      "Jewelry" to c.APPAREL,
      "Toys" to c.HOME,
      "Office > Office Supplies" to c.HOUSEHOLD,
      "Automotive > Tires" to c.OTHER,
      "Automotive > Car Care" to c.OTHER,
      "Gift Cards" to c.OTHER,
      "Floral" to c.HOME,
      "Wine & Liquor > Red Wine" to c.ALCOHOL,
      "Pharmacy" to c.PHARMACY,
    ).forEach { (path, want) -> assertEquals(path, want, CostcoBreadcrumbs.categoryFor(listOf(path))) }
  }

  @Test
  fun breadcrumbs_deepest_known_segment_wins_and_unmapped_paths_are_reported() {
    // Household alone is Household; its Paper & Plastic aisle is Paper Goods.
    assertEquals(c.PAPER, CostcoBreadcrumbs.categoryFor(listOf("Household", "Paper & Plastic", "Some New Shelf")))
    assertEquals(c.FROZEN, CostcoBreadcrumbs.categoryFor(listOf("Grocery", "Meat & Seafood", "Frozen Seafood")))
    // Broad aisles defer to a deeper crumb, and alone they map to nothing.
    assertEquals(c.DAIRY, CostcoBreadcrumbs.categoryFor(listOf("Grocery", "Deli", "Cheese")))
    assertNull(CostcoBreadcrumbs.categoryFor(listOf("Grocery", "Deli")))
    assertEquals(c.HOME, CostcoBreadcrumbs.categoryFor(listOf("PATIO LAWN AND GARDEN")))
    assertNull(CostcoBreadcrumbs.unmappedPath(listOf("Grocery", "Deli")))
    assertNull(CostcoBreadcrumbs.unmappedPath(listOf("Grocery > Dairy & Eggs")))
    assertNull(CostcoBreadcrumbs.unmappedPath(emptyList()))
    assertEquals("Grocery > Mystery Aisle", CostcoBreadcrumbs.unmappedPath(listOf("Grocery > Mystery Aisle")))
  }

  // CategoryResolver

  private val high = DecodedName("Milk", c.DAIRY, 0.9)
  private val low = DecodedName("Cream", c.DAIRY, 0.4)
  private val coupon = DecodedName("Kirkland Signature Paper Towels", c.PAPER, 0.8)

  @Test
  fun resolver_priority_ladder() {
    val all = CategoryEvidence(override = c.PET, costco = c.HOME, learned = c.BAKERY, decoded = high, couponDecoded = coupon)
    assertEquals(ResolvedCategory(c.PET, CategorySource.OVERRIDE, 1.0), CategoryResolver.resolve(all))
    assertEquals(CategorySource.COSTCO, CategoryResolver.resolve(all.copy(override = null)).source)
    assertEquals(c.HOME, CategoryResolver.resolve(all.copy(override = null)).category)
    assertEquals(CategorySource.LEARNED, CategoryResolver.resolve(all.copy(override = null, costco = null)).source)
    val decodedHigh = CategoryResolver.resolve(all.copy(override = null, costco = null, learned = null))
    assertEquals(ResolvedCategory(c.DAIRY, CategorySource.DECODER_HIGH, 0.9), decodedHigh)
    val couponWins = CategoryResolver.resolve(CategoryEvidence(decoded = low, couponDecoded = coupon))
    assertEquals(ResolvedCategory(c.PAPER, CategorySource.COUPON, 0.8), couponWins)
    assertEquals(ResolvedCategory(c.DAIRY, CategorySource.DECODER_LOW, 0.4), CategoryResolver.resolve(CategoryEvidence(decoded = low)))
    assertEquals(ResolvedCategory(c.OTHER, CategorySource.OTHER, 0.0), CategoryResolver.resolve(CategoryEvidence()))
  }

  @Test
  fun resolver_ignores_blanks_and_empty_decodes() {
    val e = CategoryEvidence(override = " ", costco = "", learned = null, decoded = DecodedName("Zorblax", null, 0.0))
    assertEquals(CategorySource.OTHER, CategoryResolver.resolve(e).source)
    val exact = CategoryResolver.resolve(CategoryEvidence(decoded = DecodedName("x", c.DAIRY, CategoryResolver.HIGH_CONFIDENCE)))
    assertEquals(CategorySource.DECODER_HIGH, exact.source)
    val couponNoCategory = CategoryEvidence(decoded = low, couponDecoded = DecodedName("Thing", null, 0.0))
    assertEquals(CategorySource.DECODER_LOW, CategoryResolver.resolve(couponNoCategory).source)
  }

  // DepartmentLearner

  private fun votes(
    dept: Int,
    vararg cats: Pair<String, CategorySource>,
  ) = cats.map { (cat, src) -> DepartmentVote(dept, cat, src, 0.9) }

  @Test
  fun learner_needs_enough_trusted_votes_that_agree() {
    val hi = CategorySource.DECODER_HIGH
    val costco = CategorySource.COSTCO
    val v =
      votes(17, c.PRODUCE to hi, c.PRODUCE to costco, c.PRODUCE to hi) +
        votes(20, c.DAIRY to hi, c.DAIRY to hi) +
        votes(30, c.MEAT to hi, c.MEAT to hi, c.MEAT to hi, c.MEAT to hi, c.FROZEN to hi) +
        votes(31, c.MEAT to hi, c.MEAT to hi, c.MEAT to hi, c.FROZEN to hi) +
        votes(40, c.PET to CategorySource.DECODER_LOW, c.PET to CategorySource.COUPON, c.PET to CategorySource.LEARNED, c.PET to hi) +
        votes(50, c.OTHER to hi, c.OTHER to hi, c.OTHER to hi)
    val learned = DepartmentLearner.learn(v)
    assertEquals(mapOf(17 to c.PRODUCE, 30 to c.MEAT), learned)
    assertEquals(mapOf(17 to c.PRODUCE, 20 to c.DAIRY, 30 to c.MEAT), DepartmentLearner.learn(v, minItems = 2, minAgreement = 0.8))
    assertEquals(c.MEAT, DepartmentLearner.learn(v, minAgreement = 0.75)[31])
    assertTrue(DepartmentLearner.learn(emptyList()).isEmpty())
  }
}
