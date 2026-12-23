package com.revanthmukka.pricetrack.domain.intake

/**
 * True when shared text is really a product link with a few words around it ("Check this out
 * https://..."): no line has a price, but a product link was found. The app then asks what was
 * paid instead of treating the surrounding words as an item.
 */
fun ParsedOrder.isLinkShare(): Boolean = links.isNotEmpty() && lines.none { it.unitPriceCents > 0 }
