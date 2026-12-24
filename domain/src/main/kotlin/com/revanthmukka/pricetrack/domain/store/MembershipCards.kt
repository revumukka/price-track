package com.revanthmukka.pricetrack.domain.store

/** Membership card numbers: store detection from the number, masking for lists. STUB. */
object MembershipCards {
  /** Best guess of the store from a typed or scanned card number, or null when unsure. */
  fun detectStore(number: String): String? = null

  /** Digits only, as stored. */
  fun normalize(raw: String): String = raw.filter(Char::isDigit)

  /** "•••• 3333" for lists; the full number only appears on the card screen. */
  fun mask(number: String): String {
    val d = normalize(number)
    return if (d.length <= 4) d else "\u2022\u2022\u2022\u2022 " + d.takeLast(4)
  }
}
