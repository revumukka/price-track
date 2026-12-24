package com.revanthmukka.pricetrack.domain.returns

import com.revanthmukka.pricetrack.domain.text.Keywords
import java.time.LocalDate

/** A purchased item that a return could apply to. */
data class ReturnCandidate(
  val itemId: Long,
  val store: String,
  val accountId: Long?,
  val itemNumber: String,
  val name: String,
  val qty: Int,
  val returnedQty: Int,
  val purchaseDate: LocalDate,
  val orderId: String = "",
) {
  val openQty: Int get() = (qty - returnedQty).coerceAtLeast(0)
}

/** Something that was returned: from a refund receipt, a return email, or the user. */
data class ReturnRequest(
  val store: String,
  val returnDate: LocalDate,
  val itemNumber: String,
  val name: String,
  val qty: Int,
  val accountId: Long? = null,
  val orderId: String = "",
)

data class ReturnAllocation(
  val itemId: Long,
  val qty: Int,
)

/**
 * Decides which purchases a return applies to: same store; same order when the return names one;
 * same item number (or, without one, the same product name); bought on or before the return date;
 * the same member first when known; earliest unreturned purchase first; quantity-aware, spilling
 * over to the next purchase when one doesn't have enough units left.
 *
 * Units that no purchase can cover are simply not allocated; callers compare the allocated total
 * with [ReturnRequest.qty] when they need to tell the user.
 */
object ReturnMatcher {
  fun allocate(
    request: ReturnRequest,
    candidates: List<ReturnCandidate>,
  ): List<ReturnAllocation> {
    if (request.qty <= 0) return emptyList()
    var pool = candidates.filter { it.store == request.store && it.openQty > 0 }

    val orderKey = orderKey(request.orderId)
    if (orderKey.isNotEmpty()) {
      val sameOrder = pool.filter { orderKey(it.orderId) == orderKey }
      if (sameOrder.isNotEmpty()) pool = sameOrder
    }

    val requestNumber = normalizeItemNumber(request.itemNumber)
    pool =
      if (requestNumber.isNotEmpty()) {
        pool.filter { normalizeItemNumber(it.itemNumber) == requestNumber }
      } else {
        pool.filter { sameProductName(request.name, it.name) }
      }

    pool = pool.filter { !it.purchaseDate.isAfter(request.returnDate) }

    val account = request.accountId
    if (account != null) {
      val sameMember = pool.filter { it.accountId == account }
      if (sameMember.isNotEmpty()) pool = sameMember
    }

    val out = ArrayList<ReturnAllocation>()
    var remaining = request.qty
    for (c in pool.sortedWith(compareBy<ReturnCandidate>({ it.purchaseDate }, { it.itemId }))) {
      if (remaining <= 0) break
      val take = minOf(remaining, c.openQty)
      if (take <= 0) continue
      out += ReturnAllocation(c.itemId, take)
      remaining -= take
    }
    return out
  }

  /** Uppercase letters and digits only; all-digit ids lose their leading zeros ("0001234" = "1234"). */
  internal fun normalizeItemNumber(raw: String): String {
    val cleaned = raw.uppercase().filter { it.isLetterOrDigit() }
    if (cleaned.isEmpty() || !cleaned.all { it.isDigit() }) return cleaned
    return cleaned.trimStart('0').ifEmpty { "0" }
  }

  private fun orderKey(raw: String): String = raw.filterNot { it.isWhitespace() }.uppercase()

  private fun normalizedName(raw: String): String =
    raw
      .lowercase()
      .replace(Regex("[^a-z0-9]+"), " ")
      .trim()

  /** Equal names after normalizing, or a shared distinctive word of 4+ letters ("airpods", "dewalt"). */
  internal fun sameProductName(
    a: String,
    b: String,
  ): Boolean {
    val na = normalizedName(a)
    val nb = normalizedName(b)
    if (na.isEmpty() || nb.isEmpty()) return false
    if (na == nb) return true
    val wa = Keywords.distinctiveWords(na)
    if (wa.isEmpty()) return false
    return Keywords.distinctiveWords(nb).any { it in wa }
  }
}
