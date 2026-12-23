package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds

/** Walmart emails: "Item # 123456789" per line, orders like "Order# 2000123456789" or "2000123-45678901". */
internal object WalmartParser : StoreOrderParser(
  store = StoreIds.WALMART,
  idRules = listOf(IdRule(Regex("""(?i)\bItem\s*(?:#|no\.?|number|id)\s*[:#]?\s*(\d{6,14})\b"""), IdTypes.WALMART_ITEM, 0)),
  orderIdRules =
    listOf(
      Regex("""(?i)\border\b\s*(?:number|no\.?|#)?\s*[:#]?\s*(\d{7}-\d{6,10}|\d{9,18})\b"""),
      Regex("""(?<!\d)(2000\d{3}-?\d{6,10})(?!\d)"""),
    ),
)
