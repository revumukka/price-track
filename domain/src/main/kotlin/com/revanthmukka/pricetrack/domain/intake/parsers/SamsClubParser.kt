package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds

/** Sam's Club emails: "Item # 980012345" per line. */
internal object SamsClubParser : StoreOrderParser(
  store = StoreIds.SAMS_CLUB,
  idRules = listOf(IdRule(Regex("""(?i)\bItem\s*(?:#|no\.?|number)\s*[:#]?\s*(\d{5,14})\b"""), IdTypes.SAMS_ITEM, 0)),
  orderIdRules = listOf(Regex("""(?i)\border\b\s*(?:number|no\.?|#)?\s*[:#]?\s*(\d{8,16})\b"""), CommonRules.LABELED_ORDER),
)
