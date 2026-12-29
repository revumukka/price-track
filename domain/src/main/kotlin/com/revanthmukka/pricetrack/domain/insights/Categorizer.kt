package com.revanthmukka.pricetrack.domain.insights

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Spending categories. The label is also the value stored in category_overrides. */
object Categories {
  const val PRODUCE = "Produce"
  const val MEAT = "Meat & Seafood"
  const val DAIRY = "Dairy & Eggs"
  const val BAKERY = "Bakery"
  const val PANTRY = "Pantry"
  const val FROZEN = "Frozen"
  const val SNACKS = "Snacks"
  const val BEVERAGES = "Beverages"
  const val ALCOHOL = "Alcohol"
  const val HOUSEHOLD = "Household"
  const val PAPER = "Paper Goods"
  const val HEALTH = "Health & Beauty"
  const val BABY = "Baby"
  const val PET = "Pet"
  const val ELECTRONICS = "Electronics"
  const val APPAREL = "Apparel"
  const val HOME = "Home & Garden"
  const val PHARMACY = "Pharmacy/Optical"
  const val GAS = "Gas"
  const val OTHER = "Other"

  /**
   * Nothing confident is known about the item yet (shown as its own bucket and in Review). Never a
   * pick target: a user's explicit choice of Other stays Other.
   */
  const val NEEDS_REVIEW = "Needs review"

  /**
   * The part of trips' spend not yet split into items (lines waiting for a price), so the category
   * total still equals Spent. A chart slice only: never a pick, a move target or in Review.
   */
  const val UNPRICED = "Unpriced"

  /** Every category a user can pick, in menu order. */
  val ALL =
    listOf(
      PRODUCE,
      MEAT,
      DAIRY,
      BAKERY,
      PANTRY,
      FROZEN,
      SNACKS,
      BEVERAGES,
      ALCOHOL,
      HOUSEHOLD,
      PAPER,
      HEALTH,
      BABY,
      PET,
      ELECTRONICS,
      APPAREL,
      HOME,
      PHARMACY,
      GAS,
      OTHER,
    )

  /** Placeholder for a Costco department nobody has named yet. */
  fun department(number: Int): String = "Dept $number"

  /** category_overrides key that names a whole department instead of one item number. */
  fun departmentKey(number: Int): String = "dept:$number"
}

/**
 * Picks a category for a receipt line, first match wins:
 * 1. the user's choice for the item number (category_overrides);
 * 2. the user's name for the line's department (override key "dept:17");
 * 3. Gas for gas station lines;
 * 4. the automatic category for the item number (item_info: Costco.com, learned or decoded in the background), unless it is Other;
 * 5. the bundled department map (departments.json);
 * 6. the decoded receipt text or readable name ([ReceiptNameDecoder] through [CategoryResolver]), then [KeywordRules];
 * 7. otherwise Needs review ([Categories.NEEDS_REVIEW]), with or without a department number.
 */
class Categorizer(
  private val overrides: Map<String, String> = emptyMap(),
  private val departments: Map<Int, String> = DepartmentMap.builtIn(),
  /** item_info.category by item number; blank values and Other are ignored. */
  private val automatic: Map<String, String> = emptyMap(),
  /** Readable names by item number (the Costco.com name), decoded alongside the receipt text. */
  private val names: Map<String, String> = emptyMap(),
  /** Item numbers whose automatic Other is real (Costco.com files them there: tires, gift cards). */
  private val trustedOther: Set<String> = emptySet(),
) {
  private val cache = java.util.concurrent.ConcurrentHashMap<Triple<String, String, Int?>, String>()

  fun categorize(
    itemNumber: String,
    description: String,
    department: Int? = null,
    gas: Boolean = false,
  ): String {
    if (itemNumber.isNotBlank()) overrides[itemNumber]?.let { return it }
    if (department != null) overrides[Categories.departmentKey(department)]?.let { return it }
    if (gas) return Categories.GAS
    if (itemNumber.isNotBlank()) {
      automatic[itemNumber]?.takeIf { it.isNotBlank() && (it != Categories.OTHER || itemNumber in trustedOther) }?.let { return it }
    }
    if (department != null) departments[department]?.let { return it }
    val name = names[itemNumber].orEmpty()
    return cache.getOrPut(Triple(description, name, department)) {
      decoded(description, name) ?: KeywordRules.match(description) ?: Categories.NEEDS_REVIEW
    }
  }

  private fun decoded(
    description: String,
    name: String,
  ): String? =
    CategoryResolver
      .resolve(CategoryEvidence(decoded = ReceiptNameDecoder.decode(description), nameDecoded = name.takeIf { it.isNotBlank() }?.let(ReceiptNameDecoder::decode)))
      .category
      .takeIf { it != Categories.OTHER }

  fun categorize(line: PurchaseLine): String = categorize(line.itemNumber, line.description, line.department, line.fuelLine)

  /** The user picked this category (for the item or its department). */
  fun isOverridden(
    itemNumber: String,
    department: Int?,
  ): Boolean = (itemNumber.isNotBlank() && itemNumber in overrides) || (department != null && Categories.departmentKey(department) in overrides)
}

/** Costco department number to category, from the bundled (editable) departments.json. */
object DepartmentMap {
  @Serializable
  private data class File(
    val departments: Map<String, String> = emptyMap(),
  )

  private val json = Json { ignoreUnknownKeys = true }

  fun parse(text: String): Map<Int, String> =
    json
      .decodeFromString<File>(text)
      .departments
      .mapNotNull { (k, v) -> k.trim().toIntOrNull()?.let { it to v.trim() } }
      .filter { it.second.isNotEmpty() }
      .toMap()

  private val builtIn: Map<Int, String> by lazy {
    DepartmentMap::class.java
      .getResourceAsStream("/departments.json")
      ?.bufferedReader()
      ?.use { it.readText() }
      ?.let(::parse)
      .orEmpty()
  }

  fun builtIn(): Map<Int, String> = builtIn
}

/**
 * On-device keyword rules for abbreviated, uppercase receipt descriptions ("KS PAPER TWL",
 * "ORG BANANAS", "ROTISSERIE CHKN"). Descriptions are split into words; a keyword matches a word
 * exactly or with a plural S/ES, and multi-word keywords match consecutive words. The longest
 * keyword wins ("PEANUT BUTTER" beats "BUTTER", "HOT DOG" beats "DOG"), then an exact word beats a
 * plural, then rule order. Brand words like KS, KIRKLAND and ORG match nothing, so they're ignored.
 */
object KeywordRules {
  private val rules: List<Pair<String, List<String>>> =
    listOf(
      Categories.GAS to words("GAS GASOLINE UNLEADED UNL DIESEL FUEL"),
      Categories.PHARMACY to
        words("RX PHARMACY OPTICAL CONTACTS EYEGLASS EYEGLASSES IBUPROFEN ACETAMINOPHEN ASPIRIN ALLERGY ZYRTEC CLARITIN") +
        listOf("CONTACT LENS", "CONTACT LENSES", "HEARING AID", "READING GLASSES"),
      Categories.BABY to words("BABY DIAPER INFANT TODDLER FORMULA HUGGIES PAMPERS") + listOf("BABY WIPES"),
      Categories.PET to
        words("DOG CAT PET PUPPY KITTEN KIBBLE LITTER") + listOf("DOG FOOD", "CAT FOOD", "DOG TREATS", "CAT LITTER"),
      Categories.ALCOHOL to
        words(
          "BEER WINE VODKA WHISKEY WHISKY BOURBON TEQUILA RUM GIN SCOTCH CABERNET CHARDONNAY CHARD PINOT MERLOT " +
            "ROSE PROSECCO CHAMPAGNE IPA LAGER SAKE LIQUOR MEZCAL BRANDY COGNAC",
        ) + listOf("CAB SAUV", "SAUV BLANC", "HARD SELTZER"),
      Categories.ELECTRONICS to
        words("TV LAPTOP IPAD TABLET HDMI USB HEADPHONE EARBUD AIRPODS CHARGER CAMERA MONITOR PRINTER SSD SPEAKER ROUTER") +
        listOf("SMART WATCH"),
      Categories.APPAREL to
        words("SHIRT TEE PANT PANTS JEAN JEANS SOCK SOCKS JACKET HOODIE SHORTS DRESS SHOE SHOES BOOT BOOTS UNDERWEAR BRA LEGGING PAJAMA SWEATER"),
      Categories.PAPER to
        words("TWL TOWEL TP NAPKIN TISSUE KLEENEX") +
        listOf("PAPER TWL", "PAPER TOWEL", "BATH TISSUE", "BATH TISS", "TOILET PAPER", "FACIAL TISSUE", "PAPER PLATE"),
      Categories.HOUSEHOLD to
        words("DETERGENT DTRGNT LAUNDRY LNDRY DISH DSHWSHR DISHWASHER BLEACH CLEANER SPONGE FOIL ZIPLOC WIPES BATTERY BATTERIES TRASH GARBAGE TIDE PODS CLOROX LYSOL") +
        listOf("TRASH BAG", "PLASTIC WRAP", "DRYER SHEETS", "FABRIC SOFTENER", "LIGHT BULB", "AIR FRESHENER"),
      Categories.HEALTH to
        words(
          "SHAMPOO CONDITIONER LOTION TOOTHPASTE TOOTHBRUSH DEODORANT RAZOR SUNSCREEN VITAMIN MULTIVITAMIN SOAP " +
            "FLOSS MOUTHWASH MELATONIN PROBIOTIC",
        ) + listOf("FISH OIL", "BODY WASH", "HAND SOAP"),
      Categories.FROZEN to words("FROZEN FRZN FRZ GELATO POPSICLE") + listOf("ICE CREAM"),
      Categories.BAKERY to
        words("BREAD BAGEL MUFFIN CROISSANT CROISSANTS CAKE PIE BAGUETTE DONUT DANISH BUN TORTILLA") +
        listOf("DINNER ROLLS", "CINNAMON ROLL", "SHEET CAKE"),
      Categories.DAIRY to
        words("MILK EGG EGGS CHEESE CHS CHED CHEDDAR MOZZ MOZZARELLA PARM PARMESAN BRIE BUTTER YOGURT YOGRT YOG CREAM CREAMER COTTAGE KEFIR") +
        listOf("HALF HALF", "SOUR CREAM", "GREEK YOGURT", "OAT MILK", "ALMOND MILK"),
      Categories.MEAT to
        words(
          "CHKN CHICKEN BEEF STEAK RIBEYE SIRLOIN BRISKET PORK BACON HAM SAUSAGE TURKEY LAMB SALMON SALMN SHRIMP SHRMP " +
            "TUNA COD TILAPIA CRAB LOBSTER SCALLOP FISH ROTISSERIE ROTIS WINGS BRST THIGH DRUMSTICK TENDERLOIN PATTIES MEATBALL MEATBALLS",
        ) + listOf("HOT DOG", "GRND BF", "GROUND BEEF", "NY STRIP"),
      Categories.PRODUCE to
        words(
          "PRODUCE BANANA APPLE ORANGE GRAPE GRAPES STRAWBERRY STRAWBERRIES BLUEBERRY BLUEBERRIES RASPBERRY RASPBERRIES " +
            "BLACKBERRY BLACKBERRIES BERRIES AVOCADO LEMON LIME TOMATO POTATO ONION LETTUCE SPINACH KALE BROCCOLI " +
            "CARROT CUCUMBER PEPPERS MUSHROOM CELERY ASPARAGUS MANGO PINEAPPLE WATERMELON MELON CANTALOUPE PEAR PEACH " +
            "CHERRY CHERRIES KIWI CLEMENTINE MANDARIN GARLIC GINGER CILANTRO VEGGIE",
        ) + listOf("BELL PEPPER", "SPRING MIX", "SALAD KIT"),
      Categories.BEVERAGES to
        words("WATER WTR SPARKLING SPRKLNG SODA COLA COKE PEPSI JUICE OJ COFFEE ESPRESSO TEA KCUP LACROIX GATORADE KOMBUCHA LEMONADE") +
        listOf("K CUP", "ENERGY DRINK", "COCONUT WATER", "SPRING WATER"),
      Categories.SNACKS to
        words(
          "CHIPS CHIP CRACKER PRETZEL POPCORN NUTS ALMONDS CASHEW PISTACHIO COOKIE COOKIES CANDY CHOCOLATE CHOC " +
            "GUMMY GUMMIES JERKY SNACK",
        ) + listOf("TRAIL MIX", "GRANOLA BAR", "PROTEIN BAR", "FRUIT SNACKS", "TORTILLA CHIPS"),
      Categories.HOME to
        words(
          "PLANT FLOWERS BOUQUET ROSES SOIL MULCH FERTILIZER GARDEN PATIO GRILL PROPANE PILLOW BLANKET COMFORTER " +
            "MATTRESS RUG LAMP CHAIR TABLE FURNITURE COOKWARE KNIFE CUTLERY CANDLE VACUUM",
        ) + listOf("BATH TOWEL", "SHEET SET"),
      Categories.PANTRY to
        words(
          "RICE PASTA SPAGHETTI FLOUR SUGAR OIL EVOO VINEGAR SAUCE SALSA KETCHUP MUSTARD MAYO JAM HONEY SYRUP MAPLE " +
            "CEREAL OATS OATMEAL BEANS SOUP BROTH STOCK CANNED SPICE SALT PEPPER QUINOA COUSCOUS NOODLE RAMEN YEAST VANILLA",
        ) + listOf("OLIVE OIL", "PEANUT BUTTER", "CHKN BROTH", "CHICKEN BROTH", "COCONUT OIL", "CHKN STOCK"),
    )

  private fun words(s: String): List<String> = s.split(' ').filter { it.isNotEmpty() }

  private val splitter = Regex("[^A-Z0-9]+")

  private class Keyword(
    val category: String,
    val words: List<String>,
    val order: Int,
  )

  private val keywords: List<Keyword> =
    rules.flatMapIndexed { order, (category, list) -> list.map { Keyword(category, it.split(' '), order) } }

  /** The category for [description], or null when no rule matches. */
  fun match(description: String): String? {
    val tokens = description.uppercase().split(splitter).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return null
    var best: Keyword? = null
    var bestScore = 0
    for (k in keywords) {
      val score = score(tokens, k.words)
      if (score > bestScore || (score == bestScore && score > 0 && k.order < best!!.order)) {
        best = k
        bestScore = score
      }
    }
    return best?.category
  }

  /** 0 when [words] don't appear; otherwise 2 per word plus 1 when every word matched exactly. */
  private fun score(
    tokens: List<String>,
    words: List<String>,
  ): Int {
    var top = 0
    for (start in 0..tokens.size - words.size) {
      var exact = true
      var ok = true
      for (i in words.indices) {
        val t = tokens[start + i]
        val w = words[i]
        when {
          t == w -> Unit
          w.length >= 3 && (t == w + "S" || t == w + "ES") -> exact = false
          else -> {
            ok = false
            break
          }
        }
      }
      if (ok) top = maxOf(top, words.size * 2 + if (exact) 1 else 0)
    }
    return top
  }
}
