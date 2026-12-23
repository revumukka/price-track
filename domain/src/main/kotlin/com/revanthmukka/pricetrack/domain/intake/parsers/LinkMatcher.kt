package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.intake.IntakeText
import com.revanthmukka.pricetrack.domain.intake.ParsedLine
import com.revanthmukka.pricetrack.domain.intake.ProductRef
import com.revanthmukka.pricetrack.domain.store.IdTypes

/**
 * Ties product links from an HTML email to the parsed lines: an id already on the line, link slug
 * words that match the product name, links written on the item's own lines or just before it, and
 * finally list order when the counts agree.
 */
internal object LinkMatcher {
  private val SLUG_STOP = setOf("www", "com", "html", "site", "product", "ip", "dp", "gp", "aw", "https", "http", "skuid", "preselect", "intl")

  fun attach(
    drafts: List<ItemDraft>,
    lines: List<SourceLine>,
    store: String?,
  ): List<ParsedLine> {
    val refsByLine =
      lines
        .flatMap { l -> l.refs.map { l.index to it } }
        .filter { (_, r) -> r.productId.isNotEmpty() && (store == null || r.store == store) }
    val firstLine = LinkedHashMap<String, Pair<Int, ProductRef>>()
    refsByLine.forEach { (i, r) -> firstLine.putIfAbsent(r.store + "|" + r.productId, i to r) }
    val refs = firstLine.values.toList()
    val used = HashSet<ProductRef>()
    val chosen = arrayOfNulls<ProductRef>(drafts.size)

    // 1. The line already shows the same id the link carries.
    drafts.forEachIndexed { i, d ->
      if (d.productId.isEmpty()) return@forEachIndexed
      val r = refs.firstOrNull { (_, r) -> r !in used && r.productId.equals(d.productId, ignoreCase = true) }?.second ?: return@forEachIndexed
      chosen[i] = r
      used += r
    }
    // 2. Slug words in the URL match the product name.
    val pairs = ArrayList<Triple<Double, Int, ProductRef>>()
    drafts.forEachIndexed { i, d ->
      if (chosen[i] != null) return@forEachIndexed
      val nameWords = IntakeText.words(d.name)
      for ((_, r) in refs) {
        if (r in used) continue
        val slug = slugWords(r)
        if (slug.isEmpty() || nameWords.isEmpty()) continue
        val overlap = slug.count { it in nameWords }
        val score = overlap.toDouble() / minOf(slug.size, nameWords.size)
        if (overlap >= 2 || (overlap == 1 && minOf(slug.size, nameWords.size) == 1)) pairs += Triple(score, i, r)
      }
    }
    for ((score, i, r) in pairs.sortedByDescending { it.first }) {
      if (score < 0.5 || chosen[i] != null || r in used) continue
      chosen[i] = r
      used += r
    }
    // 3. Links on the item's own lines, then on the lines just before it.
    drafts.forEachIndexed { i, d ->
      if (chosen[i] != null) return@forEachIndexed
      val nextStart = drafts.getOrNull(i + 1)?.startLine ?: Int.MAX_VALUE
      val own = refsByLine.firstOrNull { (li, r) -> li in d.startLine until nextStart && r !in used && compatible(d, r) }
      val prevEnd = drafts.getOrNull(i - 1)?.endLine ?: -1
      val before = refsByLine.lastOrNull { (li, r) -> li in (prevEnd + 1) until d.startLine && li >= d.startLine - 3 && r !in used && compatible(d, r) }
      val r = (own ?: before)?.second ?: return@forEachIndexed
      chosen[i] = r
      used += r
    }
    // 4. Same number of leftover links and leftover lines: pair them in order.
    val openItems = drafts.indices.filter { chosen[it] == null && (drafts[it].productId.isEmpty() || drafts[it].idType == IdTypes.OTHER) }
    val leftover = refs.map { it.second }.filter { it !in used }
    if (store != null && openItems.isNotEmpty() && openItems.size == leftover.size) {
      openItems.forEachIndexed { k, i -> chosen[i] = leftover[k] }
    }

    return drafts.mapIndexed { i, d ->
      val r = chosen[i]
      val takeId = r != null && r.productId.isNotEmpty() && (d.productId.isEmpty() || d.idType == IdTypes.OTHER || d.productId.equals(r.productId, true))
      ParsedLine(
        name = d.name,
        productId = if (takeId) r!!.productId else d.productId,
        idType = if (takeId) r!!.idType else d.idType,
        qty = d.qty,
        unitPriceCents = d.unitPriceCents ?: 0L,
        upc = d.upc,
        url = if (r != null && (takeId || d.productId.isEmpty())) r.url else "",
      )
    }
  }

  private fun compatible(
    d: ItemDraft,
    r: ProductRef,
  ): Boolean = d.productId.isEmpty() || d.idType == IdTypes.OTHER || d.productId.equals(r.productId, ignoreCase = true)

  private fun slugWords(r: ProductRef): Set<String> {
    val path = r.url.substringAfter("://").substringAfter('/').substringBefore('?')
    return IntakeText.words(path.replace(r.productId, " ")).filter { it !in SLUG_STOP && !it.all(Char::isDigit) }.toSet()
  }
}
