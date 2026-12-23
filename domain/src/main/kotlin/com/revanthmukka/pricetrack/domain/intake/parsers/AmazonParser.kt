package com.revanthmukka.pricetrack.domain.intake.parsers

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds

/** Amazon emails: order numbers 3-7-7 digits ("112-1234567-1234567"); ASINs normally come from the product links. */
internal object AmazonParser : StoreOrderParser(
  store = StoreIds.AMAZON,
  idRules = listOf(IdRule(Regex("""(?i)\bASIN\s*[:#]?\s*(B0[A-Z0-9]{8}|\d{9}[\dX])\b"""), IdTypes.ASIN, 0)),
  orderIdRules = listOf(Regex("""(?<![\dA-Z-])((?:\d{3}|D\d{2})-\d{7}-\d{7})(?![\d-])""")),
  // Amazon shows the item price next to "Quantity: N", not the line total.
  singlePriceIsLineTotal = false,
)
