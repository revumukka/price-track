package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds

/** Best Buy emails: "SKU: 6505727" and "Model: ABC123" under each item, orders like BBY01-806123456789. */
internal object BestBuyParser : StoreOrderParser(
  store = StoreIds.BEST_BUY,
  idRules =
    listOf(
      IdRule(Regex("""(?i)\bSKU\s*(?:#|no\.?|number)?\s*[:#]?\s*(\d{6,8})\b"""), IdTypes.SKU, 0),
      CommonRules.model(5),
    ),
  orderIdRules = listOf(Regex("""(?i)\b(BBY\d{2}-\d{9,14})\b""")),
)
