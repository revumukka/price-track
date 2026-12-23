package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds

/** Costco online emails: "Item # 1234567" (the warehouse item number) per line. */
internal object CostcoParser : StoreOrderParser(
  store = StoreIds.COSTCO,
  idRules = listOf(IdRule(Regex("""(?i)\bItem\s*(?:#|no\.?|number)?\s*[:#]?\s*(\d{4,8})\b"""), IdTypes.COSTCO_ITEM, 0)),
  orderIdRules = listOf(Regex("""(?i)\border\b\s*(?:number|no\.?|#)?\s*[:#]?\s*(\d{8,14})\b"""), CommonRules.LABELED_ORDER),
)
