package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds

/**
 * Home Depot emails: "Internet #312345678" is the product id; "Store SKU #" and "Model #" are fallbacks.
 * Orders look like "Order Number: W123456789" or start with H.
 */
internal object HomeDepotParser : StoreOrderParser(
  store = StoreIds.HOME_DEPOT,
  idRules =
    listOf(
      IdRule(Regex("""(?i)\bInternet\s*(?:#|no\.?|number)?\s*[:#]?\s*(\d{9})\b"""), IdTypes.HOME_DEPOT, 0),
      IdRule(Regex("""(?i)\bStore\s*SKU\s*(?:#|no\.?|number)?\s*[:#]?\s*(\d{6,10})\b"""), IdTypes.OTHER, 4),
      CommonRules.model(5),
    ),
  orderIdRules =
    listOf(
      Regex("""(?i)\border\b\s*(?:number|no\.?|#)?\s*[:#]?\s*([WH]\d{6,12}|[WH]\d{3,5}-\d{3,8})\b"""),
      Regex("""\b(W\d{8,10})\b"""),
      CommonRules.LABELED_ORDER,
    ),
)
