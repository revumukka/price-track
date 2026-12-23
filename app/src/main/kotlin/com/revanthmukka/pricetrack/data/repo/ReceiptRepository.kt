package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.ReceiptEntity
import com.revanthmukka.pricetrack.data.db.ReceiptItemEntity
import com.revanthmukka.pricetrack.data.db.ReceiptSummary
import com.revanthmukka.pricetrack.data.db.ReceiptWithItems
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.ParsedReceipt
import com.revanthmukka.pricetrack.domain.ParsedReceiptItem
import com.revanthmukka.pricetrack.domain.ReceiptParseResult
import com.revanthmukka.pricetrack.domain.account.AccountIdentity
import com.revanthmukka.pricetrack.domain.account.OwnershipDecision
import com.revanthmukka.pricetrack.domain.account.ReceiptOwnership
import com.revanthmukka.pricetrack.domain.account.StoredReceiptOwner
import com.revanthmukka.pricetrack.domain.receipt.ReceiptJsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

data class ImportSummary(
  val imported: Int,
  val duplicates: Int,
  val items: Int,
  val warnings: List<String>,
  /** Receipts that another account had already imported (kept as one row, "also seen in" recorded). */
  val shared: Int = 0,
  /** Shared receipts whose owner changed because the membership card matched this account. */
  val reassigned: Int = 0,
) {
  val message: String
    get() =
      buildString {
        append(if (imported == 1) "Imported 1 receipt" else "Imported $imported receipts")
        append(" ($items items)")
        if (duplicates > 0) append(", skipped $duplicates already saved")
        if (shared > 0) append(", $shared also seen under another account")
        if (reassigned > 0) append(" ($reassigned moved to this account by membership card)")
        append('.')
      }
}

@Singleton
class ReceiptRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val matching: MatchingEngine,
    private val clock: Clock,
  ) {
    private val dao get() = db.receiptDao()

    fun observeSummaries(): Flow<List<ReceiptSummary>> = dao.observeSummaries()

    fun observeReceipt(id: Long): Flow<ReceiptWithItems?> = dao.observeWithItems(id)

    fun observeCount(): Flow<Int> = dao.observeCount()

    /** Parses Costco GraphQL / exported JSON and imports it with de-duplication. */
    suspend fun importJson(
      raw: String,
      source: String,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): ImportSummary {
      val parsed = withContext(Dispatchers.Default) { ReceiptJsonParser.parse(raw, LocalDate.now(clock)) }
      return importParsed(parsed, source, accountId)
    }

    /**
     * Imports receipts for [accountId]. The same receipt (same barcode / transaction) is kept as one
     * row across accounts: see [ReceiptOwnership] for who owns it and how "also seen in" is recorded.
     */
    suspend fun importParsed(
      result: ReceiptParseResult,
      source: String,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): ImportSummary {
      val window = settings.current().windowDays.toLong()
      val now = Instant.now(clock)
      var imported = 0
      var duplicates = 0
      var shared = 0
      var reassigned = 0
      var items = 0
      db.withTransaction {
        val accounts = db.accountDao().all().associate { it.id to AccountIdentity(it.id, it.membershipNumber) }
        val incoming = accounts[accountId] ?: AccountIdentity(accountId, "")
        for (receipt in result.receipts) {
          val stored =
            dao.findOwner(receipt.dedupKey)?.let {
              StoredReceiptOwner(it.id, it.accountId, ReceiptOwnership.decodeSeen(it.alsoSeenIn))
            }
          when (val decision = ReceiptOwnership.decide(stored, incoming, receipt.membershipNumber, accounts)) {
            is OwnershipDecision.Insert -> {
              insert(receipt, source, window, now, decision.accountId)
              imported++
              items += receipt.items.size
            }
            OwnershipDecision.Duplicate -> duplicates++
            is OwnershipDecision.Merge -> {
              dao.updateOwner(decision.receiptId, decision.ownerAccountId, ReceiptOwnership.encodeSeen(decision.alsoSeenIn))
              shared++
              if (decision.ownerAccountId != stored?.accountId) reassigned++
            }
          }
        }
      }
      if (imported > 0) matching.recompute()
      val warnings = result.warnings + result.receipts.flatMap { it.warnings }
      return ImportSummary(imported, duplicates, items, warnings.distinct(), shared, reassigned)
    }

    private suspend fun insert(
      receipt: ParsedReceipt,
      source: String,
      windowDays: Long,
      now: Instant,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): Long {
      val id =
        dao.insertReceipt(
          ReceiptEntity(
            barcode = receipt.barcode,
            purchaseDate = receipt.purchaseDate,
            warehouseName = receipt.warehouseName,
            warehouseNumber = receipt.warehouseNumber,
            channel = receipt.channel,
            source = source,
            subtotalCents = receipt.subtotalCents,
            totalCents = receipt.totalCents,
            dedupKey = receipt.dedupKey,
            createdAt = now,
            accountId = accountId,
            membershipNumber = receipt.membershipNumber.take(20),
          ),
        )
      val expires = receipt.purchaseDate.plusDays(windowDays)
      dao.insertItems(receipt.items.map { it.toEntity(id, expires) })
      return id
    }

    /** Manual receipt entry. Returns the new receipt id, or null if an identical receipt exists. */
    suspend fun addManual(
      purchaseDate: LocalDate,
      warehouseName: String,
      warehouseNumber: String,
      barcode: String,
      items: List<ParsedReceiptItem>,
      accountId: Long = AccountEntity.DEFAULT_ID,
    ): Long? {
      val receipt =
        ParsedReceipt(
          barcode = barcode.trim(),
          purchaseDate = purchaseDate,
          warehouseName = warehouseName.trim(),
          warehouseNumber = warehouseNumber.trim().trimStart('#'),
          channel = "warehouse",
          subtotalCents = null,
          totalCents = items.sumOf { it.netUnitCents * it.qty },
          items = items,
          warnings = emptyList(),
        )
      val window = settings.current().windowDays.toLong()
      val id =
        db.withTransaction {
          if (dao.findIdByDedupKey(receipt.dedupKey) != null) null else insert(receipt, "manual", window, Instant.now(clock), accountId)
        }
      if (id != null) matching.recompute()
      return id
    }

    suspend fun addItem(
      receiptId: Long,
      purchaseDate: LocalDate,
      item: ParsedReceiptItem,
    ) {
      val window = settings.current().windowDays.toLong()
      dao.insertItem(item.toEntity(receiptId, purchaseDate.plusDays(window)))
      matching.recompute()
    }

    suspend fun deleteReceipt(id: Long) {
      dao.deleteReceipt(id)
      matching.recompute()
    }

    suspend fun deleteItem(id: Long) {
      dao.deleteItem(id)
      matching.recompute()
    }

    private fun ParsedReceiptItem.toEntity(
      receiptId: Long,
      expires: LocalDate,
    ) = ReceiptItemEntity(
      receiptId = receiptId,
      itemNumber = itemNumber,
      description = description.ifBlank { "Item $itemNumber" },
      qty = qty,
      unitPriceCents = unitPriceCents,
      instantSavingsCents = instantSavingsCents,
      netUnitCents = netUnitCents,
      expiresOn = expires,
    )
  }
