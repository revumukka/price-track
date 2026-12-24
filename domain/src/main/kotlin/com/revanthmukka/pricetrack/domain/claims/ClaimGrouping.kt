package com.revanthmukka.pricetrack.domain.claims

import com.revanthmukka.pricetrack.domain.store.StoreIds
import java.time.LocalDate

/** Where a claim is made: at a warehouse counter, on Costco.com, or the store's own way. */
enum class ClaimChannel { WAREHOUSE, ONLINE, STORE }

/** What grouping needs to know about one open suggestion. */
data class ClaimInfo(
  val store: String,
  /** Receipt channel as saved: warehouse, online, refund, or a store channel. */
  val receiptChannel: String,
  val warehouseName: String,
  val warehouseNumber: String,
  val expiresOn: LocalDate,
  val savingsCents: Long,
  val accountId: Long,
  /** Counts toward the group's total (eligible, not waiting on "Possibly claimed?"). */
  val ready: Boolean,
)

/** Suggestions claimed in one visit: same store, same channel, same warehouse. */
data class ClaimGroup<T>(
  val key: String,
  val store: String,
  val channel: ClaimChannel,
  val warehouseName: String,
  val warehouseNumber: String,
  val items: List<T>,
  /** Sum of the ready items' savings. */
  val totalCents: Long,
  val readyCount: Int,
  val soonest: LocalDate,
  /** Member cards to bring, in first-seen order. */
  val accountIds: List<Long>,
)

object ClaimGrouping {
  private val onlineName = Regex("""costco\.com|online""", RegexOption.IGNORE_CASE)

  fun channelOf(info: ClaimInfo): ClaimChannel =
    when {
      info.store != StoreIds.COSTCO -> ClaimChannel.STORE
      info.receiptChannel.equals("online", ignoreCase = true) -> ClaimChannel.ONLINE
      info.warehouseNumber.isBlank() && onlineName.containsMatchIn(info.warehouseName) -> ClaimChannel.ONLINE
      else -> ClaimChannel.WAREHOUSE
    }

  /**
   * Groups by store, channel and warehouse. Groups with a ready item come first, then by the soonest
   * deadline; inside a group, soonest deadline first, then the bigger saving.
   */
  fun <T> group(
    rows: List<T>,
    info: (T) -> ClaimInfo,
  ): List<ClaimGroup<T>> {
    val withInfo = rows.map { it to info(it) }
    return withInfo
      .groupBy { (_, i) -> keyOf(i) }
      .map { (key, members) ->
        val sorted = members.sortedWith(compareBy({ it.second.expiresOn }, { -it.second.savingsCents }))
        val first = sorted.first().second
        val ready = sorted.filter { it.second.ready }
        ClaimGroup(
          key = key,
          store = first.store,
          channel = channelOf(first),
          warehouseName = sorted.map { it.second.warehouseName }.firstOrNull { it.isNotBlank() }.orEmpty(),
          warehouseNumber = first.warehouseNumber,
          items = sorted.map { it.first },
          totalCents = ready.sumOf { it.second.savingsCents },
          readyCount = ready.size,
          soonest = sorted.minOf { it.second.expiresOn },
          accountIds = sorted.map { it.second.accountId }.distinct(),
        )
      }.sortedWith(compareBy({ it.readyCount == 0 }, { it.soonest }, { -it.totalCents }))
  }

  private fun keyOf(i: ClaimInfo): String =
    when (channelOf(i)) {
      ClaimChannel.ONLINE -> "${i.store}|online"
      ClaimChannel.STORE -> "${i.store}|store"
      ClaimChannel.WAREHOUSE -> "${i.store}|wh|${i.warehouseNumber.ifBlank { i.warehouseName.trim().uppercase() }}"
    }
}
