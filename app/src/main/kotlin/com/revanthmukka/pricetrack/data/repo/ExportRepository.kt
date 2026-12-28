package com.revanthmukka.pricetrack.data.repo

import com.revanthmukka.pricetrack.BuildConfig
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.account.ReceiptOwnership
import com.revanthmukka.pricetrack.domain.export.ExportAccount
import com.revanthmukka.pricetrack.domain.export.ExportBundle
import com.revanthmukka.pricetrack.domain.export.ExportCodec
import com.revanthmukka.pricetrack.domain.export.ExportDeal
import com.revanthmukka.pricetrack.domain.export.ExportItem
import com.revanthmukka.pricetrack.domain.export.ExportPurchase
import com.revanthmukka.pricetrack.domain.export.ExportResolution
import kotlinx.coroutines.flow.first
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/** Writes everything the user saved into the store-neutral Price Track export format. */
@Singleton
class ExportRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val clock: Clock,
  ) {
    suspend fun buildBundle(): ExportBundle {
      val receipts = db.receiptDao().allWithItems()
      val orderIdByReceipt = receipts.associate { it.receipt.id to it.receipt.orderId() }
      val history =
        db.adjustmentDao().observeHistory().first().mapNotNull { row ->
          val orderId = orderIdByReceipt[row.receiptId] ?: return@mapNotNull null
          ExportResolution(
            store = row.store,
            orderId = orderId,
            productId = row.itemNumber,
            status = if (row.status == AdjustmentStatus.ADJUSTED) "ADJUSTED" else "DISMISSED",
            refundCents = row.actualRefundCents,
            savingsCents = row.totalSavingsCents,
            resolvedAt = row.resolvedAt?.toString(),
            dealTitle = row.dealTitle,
          )
        }
      return ExportBundle(
        formatMinor = ExportBundle.FORMAT_MINOR,
        exportedAt = Instant.now(clock).toString(),
        app = "Price Track ${BuildConfig.VERSION_NAME}",
        accounts =
          db.personDao().all().associateBy { it.id }.let { people ->
            db.accountDao().all().map { a ->
              ExportAccount(
                a.id,
                a.store,
                a.label,
                a.role?.name,
                a.colorIndex,
                a.sortOrder,
                a.membershipNumber,
                owner = a.ownerPersonId?.let { people[it]?.name }.orEmpty(),
                barcodeFormat = a.barcodeFormat,
              )
            }
          },
        purchases =
          receipts.map { r ->
            val e = r.receipt
            ExportPurchase(
              store = e.store,
              accountId = e.accountId,
              orderId = e.orderId(),
              purchaseDate = e.purchaseDate.toString(),
              location = e.warehouseName,
              locationNumber = e.warehouseNumber,
              totalCents = e.totalCents,
              source = e.source,
              alsoSeenIn = ReceiptOwnership.decodeSeen(e.alsoSeenIn).sorted(),
              items =
                r.items.map { i ->
                  ExportItem(
                    i.itemNumber,
                    i.idType,
                    i.description,
                    i.qty,
                    i.unitPriceCents,
                    i.instantSavingsCents,
                    i.netUnitCents,
                    i.productUrl,
                    i.upc,
                    returnedQty = i.returnedQty,
                    returnedAt = i.returnedAt?.toString(),
                    returnSource = i.returnSource,
                    claimedAt = i.claimedAt?.toString(),
                    claimedCents = i.claimedCents,
                    claimSource = i.claimSource,
                  )
                },
            )
          },
        history = history,
        manualDeals =
          db.dealDao().all().filter { it.source == DealSources.MANUAL }.map { d ->
            ExportDeal(
              store = d.store,
              productId = d.itemNumber,
              name = d.itemName,
              promoType = d.promoType.name,
              discountCents = d.discountCents,
              promoPriceCents = d.promoPriceCents,
              start = d.promoStart.toString(),
              end = d.promoEnd?.toString(),
              quantityLimit = d.quantityLimit,
              notes = d.notes,
            )
          },
      )
    }

    suspend fun exportJson(): String = ExportCodec.encode(buildBundle())

    private fun com.revanthmukka.pricetrack.data.db.ReceiptEntity.orderId(): String = barcode.ifBlank { dedupKey }
  }
