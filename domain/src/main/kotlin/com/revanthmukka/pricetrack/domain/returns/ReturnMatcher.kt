package com.revanthmukka.pricetrack.domain.returns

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
 * over to the next purchase when one doesn't have enough units left. STUB: replaced by the full
 * implementation.
 */
object ReturnMatcher {
  fun allocate(
    request: ReturnRequest,
    candidates: List<ReturnCandidate>,
  ): List<ReturnAllocation> = emptyList()
}
