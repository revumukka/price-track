package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.data.db.ReceiptEntity
import com.revanthmukka.pricetrack.data.db.ReceiptItemEntity
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.account.ReceiptOwnership
import com.revanthmukka.pricetrack.domain.export.ExportBundle
import com.revanthmukka.pricetrack.domain.export.ExportCodec
import com.revanthmukka.pricetrack.domain.purchase.PurchaseKeys
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

data class ImportResult(
  val accounts: Int,
  val purchases: Int,
  val items: Int,
  val skipped: Int,
  val history: Int,
) {
  val message: String
    get() =
      "Imported $purchases purchase${if (purchases == 1) "" else "s"} ($items items)" +
        (if (skipped > 0) ", skipped $skipped already saved" else "") +
        (if (history > 0) ", $history claims in history" else "") +
        (if (accounts > 0) ", $accounts new member${if (accounts == 1) "" else "s"}" else "") + "."
}

/** Imports a Price Track export (also written by Costco Price Watch 1.2.0) without duplicating anything. */
@Singleton
class ImportRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val stores: StoreRepository,
    private val matching: MatchingEngine,
    private val clock: Clock,
  ) {
    suspend fun importJson(text: String): ImportResult = import(ExportCodec.decode(text))

    /** A new store account from a backup, with its owner (a person, found by name or added). */
    private suspend fun insertAccount(
      a: com.revanthmukka.pricetrack.domain.export.ExportAccount,
      now: Instant,
    ): Long {
      val people = db.personDao()
      val ownerName = a.owner.trim().take(40)
      val owner =
        ownerName.takeIf { it.isNotEmpty() }?.let { name ->
          people.all().firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
            ?: people.insert(com.revanthmukka.pricetrack.data.db.PersonEntity(name = name, colorIndex = a.colorIndex))
        }
      val id =
        db.accountDao().insert(
          AccountEntity(
            store = a.store,
            label = a.label.take(40),
            colorIndex = a.colorIndex,
            role = a.role?.let { r -> MembershipRole.entries.firstOrNull { it.name == r } },
            sortOrder = db.accountDao().nextSortOrder(),
            membershipNumber = a.membershipNumber.filter(Char::isDigit).take(20),
            createdAt = now,
            ownerPersonId = owner,
            barcodeFormat = a.barcodeFormat.ifBlank { "CODE_128" },
            status = com.revanthmukka.pricetrack.domain.store.StoreAccountStatus.CARD_ONLY.name,
          ),
        )
      db.accountDao().get(id)?.let { db.accountDao().update(it.copy(webProfileName = if (id == AccountEntity.DEFAULT_ID) "Default" else "acct-$id")) }
      return id
    }

    suspend fun import(bundle: ExportBundle): ImportResult {
      val now = Instant.now(clock)
      var newAccounts = 0
      var purchases = 0
      var items = 0
      var skipped = 0
      var history = 0
      db.withTransaction {
        // Accounts: reuse an existing one with the same store and name, else add it.
        val existing = db.accountDao().all()
        val idMap = HashMap<Long, Long>()
        for (a in bundle.accounts.sortedBy { it.sortOrder }) {
          val match = existing.firstOrNull { it.store == a.store && it.label.equals(a.label, ignoreCase = true) }
          idMap[a.id] = match?.id ?: insertAccount(a, now).also { newAccounts++ }
        }
        val itemIdByKey = HashMap<String, Long>()
        for (p in bundle.purchases) {
          val date = runCatching { LocalDate.parse(p.purchaseDate) }.getOrNull() ?: continue
          val key = if (p.store == "costco" && p.orderId.isNotBlank()) costcoKey(p.orderId) else "${p.store}|order:${p.orderId.trim().uppercase()}"
          if (db.receiptDao().findIdByDedupKey(key) != null || (p.store == "costco" && db.receiptDao().findIdByDedupKey(p.orderId) != null)) {
            skipped++
            continue
          }
          val deadline = stores.deadline(p.store, date)
          val receiptId =
            db.receiptDao().insertReceipt(
              ReceiptEntity(
                store = p.store,
                barcode = p.orderId,
                purchaseDate = date,
                warehouseName = p.location,
                warehouseNumber = p.locationNumber,
                channel = "warehouse",
                source = p.source.ifBlank { "imported" },
                subtotalCents = null,
                totalCents = p.totalCents,
                dedupKey = key,
                createdAt = now,
                accountId = p.accountId?.let { idMap[it] } ?: AccountEntity.DEFAULT_ID,
                alsoSeenIn = ReceiptOwnership.encodeSeen(p.alsoSeenIn.mapNotNull { idMap[it] }.toSet()),
              ),
            )
          for (i in p.items) {
            val itemId =
              db.receiptDao().insertItem(
                ReceiptItemEntity(
                  receiptId = receiptId,
                  itemNumber = i.productId,
                  description = i.name.take(200),
                  qty = i.qty.coerceAtLeast(1),
                  unitPriceCents = i.unitPriceCents,
                  instantSavingsCents = i.instantSavingsCents,
                  netUnitCents = i.netUnitCents,
                  expiresOn = deadline,
                  idType = i.idType,
                  upc = i.upc,
                  productUrl = i.url,
                  returnedQty = i.returnedQty.coerceIn(0, i.qty.coerceAtLeast(1)),
                  returnedAt = i.returnedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
                  returnSource = i.returnSource.take(80),
                  claimedAt = i.claimedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
                  claimedCents = i.claimedCents,
                  claimSource = i.claimSource.take(80),
                ),
              )
            itemIdByKey["${p.store}|${p.orderId}|${PurchaseKeys.itemKey(i.productId, i.name)}"] = itemId
            items++
          }
          purchases++
        }
        // Claim history: kept as resolved suggestions against an "imported" record of the old deal.
        for (h in bundle.history) {
          val itemId = itemIdByKey["${h.store}|${h.orderId}|${PurchaseKeys.itemKey(h.productId, "")}"] ?: continue
          val resolvedAt = h.resolvedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: now
          val day = resolvedAt.atZone(clock.zone).toLocalDate()
          val dealId =
            db.dealDao().insert(
              DealEntity(
                store = h.store,
                itemNumber = "IMPORTED-$itemId",
                itemName = h.dealTitle.ifBlank { "Imported claim" },
                source = DealSources.IMPORTED,
                promoType = PromoType.AMOUNT_OFF,
                discountCents = h.savingsCents,
                promoPriceCents = null,
                promoStart = day,
                promoEnd = day,
                quantityLimit = null,
                sourceUrl = "",
                notes = "Imported from an earlier app",
                matchMode = MatchMode.EXACT,
                matchKeywords = "",
                dedupKey = "imported:$itemId:${h.status}:${resolvedAt.toEpochMilli()}",
                fetchedAt = now,
              ),
            )
          db.adjustmentDao().insert(
            AdjustmentEntity(
              receiptItemId = itemId,
              dealId = dealId,
              savingsPerUnitCents = h.savingsCents,
              totalSavingsCents = h.savingsCents,
              estimatedSaleCents = null,
              status = if (h.status == "ADJUSTED") AdjustmentStatus.ADJUSTED else AdjustmentStatus.DISMISSED,
              matchType = MatchType.EXACT,
              actualRefundCents = h.refundCents,
              resolvedAt = resolvedAt,
              createdAt = now,
              updatedAt = now,
            ),
          )
          history++
        }
        for (d in bundle.manualDeals) {
          val start = runCatching { LocalDate.parse(d.start) }.getOrNull() ?: continue
          val key = "manual:${d.store}:${d.productId}:${d.start}:${d.discountCents ?: d.promoPriceCents}"
          if (db.dealDao().findByDedupKey(key) != null) continue
          db.dealDao().insert(
            DealEntity(
              store = d.store,
              itemNumber = d.productId,
              itemName = d.name,
              source = DealSources.MANUAL,
              promoType = if (d.promoType == "FIXED_PRICE") PromoType.FIXED_PRICE else PromoType.AMOUNT_OFF,
              discountCents = d.discountCents,
              promoPriceCents = d.promoPriceCents,
              promoStart = start,
              promoEnd = d.end?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
              quantityLimit = d.quantityLimit,
              sourceUrl = "",
              notes = d.notes,
              matchMode = MatchMode.EXACT,
              matchKeywords = "",
              dedupKey = key,
              fetchedAt = now,
            ),
          )
        }
      }
      matching.recompute()
      return ImportResult(newAccounts, purchases, items, skipped, history)
    }

    /** Costco receipts keep the key format of the receipt importer, so a later sync recognizes them. */
    private fun costcoKey(orderId: String): String =
      when {
        orderId.contains(':') || orderId.contains('|') -> orderId
        orderId.trim().length >= 6 -> "bc:${orderId.trim()}"
        else -> orderId
      }
  }
