package com.revanthmukka.pricetrack.domain.text

/** Word lists ported from `coupon_ocr.STOPWORDS` and `matcher._NON_IDENTIFYING_WORDS`. */
object Keywords {
  /** Generic words ignored when matching multi-size coupon cards ("Item numbers vary"). */
  val STOPWORDS: Set<String> =
    setOf(
      "about",
      "additional",
      "after",
      "available",
      "business",
      "center",
      "centers",
      "choose",
      "clean",
      "complete",
      "costco",
      "costcoinsider",
      "count",
      "cream",
      "daily",
      "deals",
      "delivery",
      "extra",
      "fresh",
      "great",
      "including",
      "instant",
      "item",
      "items",
      "kirkland",
      "limit",
      "location",
      "locations",
      "member",
      "more",
      "natural",
      "numbers",
      "online",
      "organic",
      "other",
      "pack",
      "package",
      "plus",
      "price",
      "prices",
      "pricing",
      "product",
      "regular",
      "replacement",
      "save",
      "savings",
      "selection",
      "signature",
      "size",
      "sizes",
      "store",
      "total",
      "ultra",
      "valid",
      "varies",
      "vary",
      "value",
      "warehouse",
      "while",
      "with",
      "your",
      "fruit",
      "water",
      "milk",
      "coffee",
      "paper",
      "towels",
      "wipes",
      "snack",
      "protein",
      "powder",
      "shake",
      "shakes",
      "drink",
      "drinks",
      "vitamin",
      "vitamins",
      "series",
      "super",
      "white",
      "black",
      "green",
      "smart",
      "style",
      "classic",
      "original",
      "minis",
      "large",
      "small",
      "medium",
      "jumbo",
      "multi",
      "flavor",
      "flavored",
      "blend",
      "brand",
      "foods",
      "goods",
      "home",
      "care",
      "body",
      "skin",
      "baby",
      "kids",
      "mens",
      "womens",
      "youth",
      "adult",
      "active",
      "power",
      "light",
      "heavy",
      "soft",
      "strong",
      "advanced",
      "professional",
      "assorted",
      "variety",
      "colors",
      "color",
      "cotton",
      "stretch",
      "women",
      "men",
    )

  /** Category words that may corroborate a name but never identify a product on their own. */
  val NON_IDENTIFYING: Set<String> =
    STOPWORDS +
      setOf(
        "any",
        "set",
        "cost",
        "off",
        "per",
        "buy",
        "get",
        "the",
        "and",
        "for",
        "greek",
        "yogurt",
        "lowfat",
        "nonfat",
        "diapers",
        "laundry",
        "detergent",
        "pods",
        "beads",
        "scent",
        "booster",
        "jogger",
        "tires",
      )

  private val nonAlnum = Regex("[^A-Za-z0-9\\s]")
  private val word3 = Regex("\\b[a-z]{3,}\\b")
  private val word4 = Regex("\\b[a-z]{4,}\\b")

  /** Port of `extract_brand_keywords`: distinctive 5+ letter tokens, max 6, in order. */
  fun extractBrandKeywords(text: String): List<String> {
    val seen = LinkedHashSet<String>()
    for (tok in nonAlnum.replace(text.lowercase(), " ").split(Regex("\\s+"))) {
      if (tok.length < 5 || tok.all { it.isDigit() } || tok in STOPWORDS) continue
      seen += tok
    }
    return seen.take(6)
  }

  /** Port of `_receipt_brand_tokens`: 3+ letter tokens from a receipt description minus stopwords. */
  fun receiptTokens(description: String): Set<String> =
    word3
      .findAll(description.lowercase())
      .map { it.value }
      .filter { it !in STOPWORDS }
      .toSet()

  /** Distinctive words (4+ letters, not generic) used to corroborate item-number prefix matches. */
  fun distinctiveWords(text: String): Set<String> =
    word4
      .findAll(text.lowercase())
      .map { it.value }
      .filter { it !in NON_IDENTIFYING }
      .toSet()

  fun titleWords(text: String): List<String> = word3.findAll(text.lowercase()).map { it.value }.toList()
}
