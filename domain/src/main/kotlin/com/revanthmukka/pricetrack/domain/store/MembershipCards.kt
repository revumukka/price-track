package com.revanthmukka.pricetrack.domain.store

/** Membership card numbers: store detection from the number, masking for lists. */
object MembershipCards {
  /**
   * Best guess of the store from a typed or scanned card number, or null when unsure.
   *
   * Conservative heuristics on the digits only (spaces and dashes are ignored):
   *  - Sam's Club: 13 to 17 digits starting with "101", or 14 to 17 digits (the card barcode);
   *  - Costco: a 12-digit member number, or a 13-digit card barcode starting with "1".
   *
   * 13 digits starting with "101" is read as Sam's Club; the UI always asks to confirm.
   *
   * This is only a starting point: neither store publishes its numbering, so the UI always lets
   * the user change the store.
   */
  fun detectStore(number: String): String? {
    val d = normalize(number)
    return when {
      d.length in 13..17 && d.startsWith("101") -> StoreIds.SAMS_CLUB
      d.length in 14..17 -> StoreIds.SAMS_CLUB
      d.length == 12 -> StoreIds.COSTCO
      d.length == 13 && d.startsWith("1") -> StoreIds.COSTCO
      else -> null
    }
  }

  /** Digits only, as stored. */
  fun normalize(raw: String): String = raw.filter(Char::isDigit)

  /** "•••• 3333" for lists; the full number only appears on the card screen. */
  fun mask(number: String): String {
    val d = normalize(number)
    return if (d.length <= 4) d else "\u2022\u2022\u2022\u2022 " + d.takeLast(4)
  }
}
