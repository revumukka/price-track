package com.revanthmukka.pricetrack.ui.sync

import com.revanthmukka.pricetrack.data.db.ReceiptSources
import com.revanthmukka.pricetrack.data.repo.ImportSummary
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement

/**
 * Saves a Costco sync as it arrives, every [FLUSH_AT] receipts, so a long full-history import that is
 * cancelled or killed keeps what it read (the next sync skips receipts already saved with prices).
 */
class ImportBatcher(
  private val receipts: ReceiptRepository,
  private val accountId: Long,
  /** Saves one batch (the Costco receipt JSON by default; Sam's Club passes its own parser). */
  private val save: suspend (List<JsonElement>) -> ImportSummary = { batch ->
    receipts.importJson(BridgeProtocol.wrap(BridgeProtocol.preferDetailed(batch)), ReceiptSources.COSTCO_SYNC, accountId, partial = true)
  },
  private val onFinished: () -> Unit = {},
) {
  private val mutex = Mutex()
  private val pending = mutableListOf<JsonElement>()
  private val summaries = mutableListOf<ImportSummary>()

  /** Receipts saved so far (new plus updated), for Copy diagnostics while the import runs. */
  @Volatile var saved: Int = 0
    private set

  suspend fun add(list: List<JsonElement>) {
    val ready =
      mutex.withLock {
        pending += list
        pending.size >= FLUSH_AT
      }
    if (ready) flush()
  }

  suspend fun flush() {
    mutex.withLock {
      if (pending.isEmpty()) return@withLock
      val batch = pending.toList()
      pending.clear()
      val s = save(batch)
      summaries += s
      saved += s.imported + s.updated
    }
  }

  /** Saves the rest and returns one summary for the whole sync. */
  suspend fun finish(): ImportSummary {
    flush()
    val combined = mutex.withLock { ImportSummary.combine(summaries.toList()) }
    receipts.rememberUnread(accountId, combined.unreadRefundList)
    onFinished()
    return combined
  }

  companion object {
    const val FLUSH_AT = 20
  }
}
