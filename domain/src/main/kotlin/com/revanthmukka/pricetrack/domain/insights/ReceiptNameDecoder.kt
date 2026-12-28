package com.revanthmukka.pricetrack.domain.insights

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A receipt line made readable: "KS ULF MLK" is "Kirkland Signature Ultra Filtered Milk", Dairy & Eggs. */
data class DecodedName(
  val readable: String,
  /** An Insights category name, or null when no word points anywhere. */
  val category: String?,
  /** 0..1, from how far the winning category's score is ahead of the next one. */
  val confidence: Double,
)

/**
 * Expands abbreviated Costco receipt text with the bundled shorthand dictionary
 * (receipt_shorthand.json) and scores categories from the words it recognizes.
 *
 * - Sizes (2/1GAL, 64OZ, 3PK, 12X16.9OZ, "64 OZ") are kept, made readable and moved to the end.
 * - Phrases ("PPR TWL", "ICE CRM") win over single words; plurals (BANANAS, TOMATOES) match their singular.
 * - A fused token splits into two dictionary words only when one of them has no vowels (ULFMLK, CHKNBRST).
 * - An unknown token of 3+ letters counts at half weight when it starts every dictionary word it
 *   prefixes in one category only (STRAWBE). It stays as written in the readable name.
 * - Brand and describing words (KS, ORG, BNLS is meat) carry no category, so they never decide.
 * - The last scoring word gets a small head-noun bonus ("CHKN BROTH" is pantry via its phrase,
 *   "CHS PIZZA" leans pizza). Confidence = margin over the runner-up times top / (top + 1).
 */
object ReceiptNameDecoder {
  private class Entry(
    val expansion: String,
    val category: String?,
    val weight: Double,
  )

  @Serializable
  private data class Group(
    val category: String? = null,
    val weight: Double = 0.0,
    val entries: Map<String, String> = emptyMap(),
  )

  @Serializable
  private data class File(
    val groups: List<Group> = emptyList(),
  )

  private val json = Json { ignoreUnknownKeys = true }

  private val entries: Map<String, Entry> by lazy {
    val text =
      ReceiptNameDecoder::class.java
        .getResourceAsStream("/receipt_shorthand.json")
        ?.bufferedReader()
        ?.use { it.readText() }
        .orEmpty()
    if (text.isBlank()) return@lazy emptyMap()
    json
      .decodeFromString<File>(text)
      .groups
      .flatMap { g ->
        val category = g.category?.takeIf { it.isNotBlank() && g.weight > 0 }
        g.entries.map { (k, v) -> normalizeKey(k) to Entry(v, category, if (category == null) 0.0 else g.weight) }
      }.toMap()
  }

  private val maxPhraseWords: Int by lazy { entries.keys.maxOfOrNull { it.count { c -> c == ' ' } + 1 } ?: 1 }

  /** Single-word keys and single-word expansions that carry a category, for prefix matches. */
  private val lexicon: List<Pair<String, Entry>> by lazy {
    entries
      .filter { (k, e) -> e.category != null && ' ' !in k }
      .flatMap { (k, e) ->
        val word = normalizeKey(e.expansion)
        listOfNotNull(k to e, (word to e).takeIf { ' ' !in word && word != k })
      }
  }

  /** The dictionary entry count (for tests and diagnostics). */
  val size: Int get() = entries.size

  /** The category a dictionary key carries, or null (for tests). */
  internal fun categoryOf(key: String): String? = entries[normalizeKey(key)]?.category

  internal fun categoriesInDictionary(): Set<String> = entries.values.mapNotNull { it.category }.toSet()

  private fun normalizeKey(s: String): String = s.uppercase().replace("'", "").replace(Regex("\\s+"), " ").trim()

  private const val UNITS = "SHEETS|COUNT|ROLLS|PACK|FLOZ|SQFT|LBS|GAL|LTR|CNT|PCS|SHT|ROLL|OZ|FZ|LB|QT|PT|ML|LT|KG|MG|CT|PK|PC|DZ|FT|IN|RL|EA|IU|L|G|Z"

  private val tokenRegex =
    Regex(
      "(\\d+)[X/](\\d+(?:\\.\\d+)?)($UNITS)(?![A-Z0-9])" + // 2/1GAL, 12X16.9OZ
        "|(\\d+(?:\\.\\d+)?)($UNITS)(?![A-Z0-9])" + // 64OZ, 1.5LB
        "|([A-Z0-9]*[A-Z][A-Z0-9]*(?:'[A-Z]+)?)" + // words, 4K, PS5, MEN'S
        "|(\\d+(?:[./]\\d+)*%?)" + // 2%, 80/20, 12
        "|(&)",
    )

  private val unitWords =
    mapOf(
      "SHEETS" to "sheets",
      "SHT" to "sheets",
      "COUNT" to "ct",
      "CNT" to "ct",
      "CT" to "ct",
      "ROLLS" to "rolls",
      "ROLL" to "rolls",
      "RL" to "rolls",
      "PACK" to "pk",
      "PK" to "pk",
      "FLOZ" to "fl oz",
      "FZ" to "fl oz",
      "SQFT" to "sq ft",
      "LBS" to "lb",
      "LB" to "lb",
      "GAL" to "gal",
      "LTR" to "L",
      "LT" to "L",
      "L" to "L",
      "PCS" to "pc",
      "PC" to "pc",
      "OZ" to "oz",
      "Z" to "oz",
      "QT" to "qt",
      "PT" to "pt",
      "ML" to "ml",
      "KG" to "kg",
      "MG" to "mg",
      "G" to "g",
      "DZ" to "dz",
      "FT" to "ft",
      "IN" to "in",
      "EA" to "ea",
      "IU" to "IU",
    )

  // A bare number merges with these when the next token is one ("64 OZ"); PT and IN are words too.
  private val looseUnits = unitWords.keys - setOf("PT", "IN", "L", "G", "Z", "EA")

  private sealed interface Token {
    data class Word(
      val text: String,
    ) : Token

    data class Number(
      val text: String,
    ) : Token

    data class Size(
      val readable: String,
    ) : Token
  }

  private fun tokenize(description: String): List<Token> {
    val raw = mutableListOf<Token>()
    for (m in tokenRegex.findAll(description.uppercase())) {
      val g = m.groupValues
      raw +=
        when {
          g[1].isNotEmpty() -> Token.Size("${g[1]} x ${g[2]} ${unitWords.getValue(g[3])}")
          g[4].isNotEmpty() -> Token.Size("${g[4]} ${unitWords.getValue(g[5])}")
          g[6].isNotEmpty() -> Token.Word(g[6])
          g[7].isNotEmpty() -> Token.Number(g[7])
          else -> Token.Word("&")
        }
    }
    val out = mutableListOf<Token>()
    var i = 0
    while (i < raw.size) {
      val t = raw[i]
      val next = raw.getOrNull(i + 1)
      if (t is Token.Number && next is Token.Word && next.text in looseUnits && t.text.all { it.isDigit() || it == '.' }) {
        out += Token.Size("${t.text} ${unitWords.getValue(next.text)}")
        i += 2
      } else {
        out += t
        i++
      }
    }
    return out
  }

  private class Piece(
    val readable: String,
    val category: String? = null,
    val weight: Double = 0.0,
  )

  /** [key] or its singular (BANANAS, TOMATOES), plus the plural ending that was dropped. */
  private fun lookup(key: String): Pair<Entry, String>? {
    entries[key]?.let { return it to "" }
    if (key.length >= 3 && key.endsWith("S")) entries[key.dropLast(1)]?.let { return it to "s" }
    if (key.length >= 4 && key.endsWith("ES")) entries[key.dropLast(2)]?.let { return it to "es" }
    return null
  }

  private fun withPlural(
    expansion: String,
    suffix: String,
  ): String = if (suffix.isEmpty() || expansion.endsWith("s", ignoreCase = true)) expansion else expansion + suffix

  private fun piece(
    entry: Entry,
    suffix: String,
  ) = Piece(withPlural(entry.expansion, suffix), entry.category, entry.weight)

  private val vowels = setOf('A', 'E', 'I', 'O', 'U')

  private fun fusedSplit(key: String): List<Piece>? {
    if (key.length < 6 || !key.all { it in 'A'..'Z' }) return null
    for (cut in key.length - 3 downTo 3) {
      val left = entries[key.substring(0, cut)] ?: continue
      val rightKey = key.substring(cut)
      val (right, suffix) = lookup(rightKey) ?: continue
      val abbreviated = key.substring(0, cut).none { it in vowels } || rightKey.none { it in vowels }
      if (abbreviated && (left.category != null || right.category != null)) return listOf(piece(left, ""), piece(right, suffix))
    }
    return null
  }

  private fun prefixPiece(
    key: String,
    original: String,
  ): Piece {
    val readable = titleCase(original)
    if (key.length < 3 || !key.all { it in 'A'..'Z' }) return Piece(readable)
    val hits = lexicon.filter { (word, _) -> word.length > key.length && word.startsWith(key) }
    val categories = hits.mapNotNull { it.second.category }.toSet()
    if (categories.size != 1) return Piece(readable)
    return Piece(readable, categories.single(), hits.maxOf { it.second.weight } / 2)
  }

  private fun titleCase(word: String): String =
    when {
      word.any { it.isDigit() } -> word
      word.none { it in vowels } -> word // XL, QWV: abbreviations stay as written
      else -> word.lowercase().replaceFirstChar { it.uppercase() }
    }

  private val memo = java.util.concurrent.ConcurrentHashMap<String, DecodedName>()

  /** Pure and memoized: the same text always decodes the same way. */
  fun decode(description: String): DecodedName {
    memo[description]?.let { return it }
    // shortcut: drops the whole memo past 20k texts, enough for years of receipts; use an LRU if that ever churns.
    if (memo.size > 20_000) memo.clear()
    return decodeUncached(description).also { memo[description] = it }
  }

  private fun decodeUncached(description: String): DecodedName {
    val tokens = tokenize(description)
    if (tokens.isEmpty()) return DecodedName(description.trim(), null, 0.0)
    val pieces = mutableListOf<Piece>()
    val sizes = mutableListOf<String>()
    var i = 0
    while (i < tokens.size) {
      val t = tokens[i]
      when (t) {
        is Token.Size -> {
          sizes += t.readable
          i++
        }

        is Token.Number -> {
          pieces += Piece(t.text)
          i++
        }

        is Token.Word -> {
          val phrase = matchPhrase(tokens, i)
          if (phrase != null) {
            pieces += phrase.first
            i += phrase.second
            continue
          }
          val key = normalizeKey(t.text)
          val hit = lookup(key)
          pieces +=
            when {
              hit != null -> listOf(piece(hit.first, hit.second))
              else -> fusedSplit(key) ?: listOf(prefixPiece(key, t.text))
            }
          i++
        }
      }
    }
    val words = pieces.map { it.readable }.filter { it.isNotEmpty() }
    val name =
      words
        .joinToString(" ")
        .replaceFirstChar { it.uppercase() }
        .let { if (sizes.isEmpty()) it else listOf(it, sizes.joinToString(", ")).filter(String::isNotEmpty).joinToString(", ") }
        .ifEmpty { description.trim() }
    val (category, confidence) = score(pieces)
    return DecodedName(name, category, confidence)
  }

  private fun matchPhrase(
    tokens: List<Token>,
    start: Int,
  ): Pair<Piece, Int>? {
    for (n in minOf(maxPhraseWords, tokens.size - start) downTo 2) {
      val words = tokens.subList(start, start + n).map { (it as? Token.Word)?.text ?: return@map null }
      if (words.any { it == null }) continue
      val key = normalizeKey(words.joinToString(" "))
      val (entry, suffix) = lookup(key) ?: continue
      return piece(entry, suffix) to n
    }
    return null
  }

  private fun score(pieces: List<Piece>): Pair<String?, Double> {
    val scoring = pieces.filter { it.category != null && it.weight > 0 }
    if (scoring.isEmpty()) return null to 0.0
    val totals = LinkedHashMap<String, Double>()
    scoring.forEachIndexed { index, p ->
      val bonus = if (scoring.size > 1 && index == scoring.lastIndex) 1.25 else 1.0
      totals[p.category!!] = (totals[p.category] ?: 0.0) + p.weight * bonus
    }
    val ranked = totals.entries.sortedByDescending { it.value }
    val top = ranked[0].value
    val second = ranked.getOrNull(1)?.value ?: 0.0
    val confidence = ((top - second) / top) * (top / (top + 1.0))
    return ranked[0].key to confidence.coerceIn(0.0, 0.99)
  }
}
