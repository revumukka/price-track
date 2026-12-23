package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes

/**
 * Fallback for unknown layouts and stores: a product line followed by, or containing, a price.
 * Store-specific labels are still read but stored as idType other, since their meaning is unknown.
 */
internal object GenericParser : StoreOrderParser(
  store = null,
  idRules =
    listOf(
      IdRule(Regex("""(?i)\b(?:SKU|Item|Internet|TCIN|Article|Part)\s*(?:#|no\.?|number|id)?\s*[:#]\s*([A-Z0-9][A-Z0-9-]{3,20})\b"""), IdTypes.OTHER, 2),
      CommonRules.model(5),
    ),
  orderIdRules = listOf(CommonRules.LABELED_ORDER),
)

/** Picks the parser for a store id. */
internal object StoreParsers {
  private val byStore =
    listOf(BestBuyParser, TargetParser, HomeDepotParser, WalmartParser, AmazonParser, SamsClubParser, CostcoParser).associateBy { it.store }

  fun forStore(store: String?): StoreOrderParser = byStore[store] ?: GenericParser
}
