package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds

/** Target emails: "TCIN: 54191097" or "DPCI 123-45-6789", 15-digit order numbers starting with 10 (or 9 on older orders). */
internal object TargetParser : StoreOrderParser(
  store = StoreIds.TARGET,
  idRules =
    listOf(
      IdRule(Regex("""(?i)\bTCIN\s*(?:#|no\.?)?\s*[:#]?\s*(\d{8,9})\b"""), IdTypes.TCIN, 0),
      IdRule(Regex("""(?i)\bDPCI\s*(?:#|no\.?)?\s*[:#]?\s*(\d{3}-?\d{2}-?\d{4})\b"""), IdTypes.OTHER, 3),
    ),
  orderIdRules =
    listOf(
      Regex("""(?i)\border\b\s*(?:number|no\.?|#)?\s*[:#]?\s*(\d{12,15})\b"""),
      Regex("""(?<!\d)(10\d{13}|9\d{12,14})(?!\d)"""),
    ),
)
