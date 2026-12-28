package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AdjustmentEntity
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.match.ExistingAdjustment
import com.revanthmukka.pricetrack.domain.match.MatchDeal
import com.revanthmukka.pricetrack.domain.match.MatchItem
import com.revanthmukka.pricetrack.domain.match.MatchPlan
import com.revanthmukka.pricetrack.domain.match.Matcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** Runs the pure [Matcher] against Room and applies its plan atomically. */
@Singleton
class MatchingEngine
  @Inject
  constructor(
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val clock: Clock,
  ) {
    private val mutex = Mutex()

    suspend fun recompute(): MatchPlan =
      mutex.withLock {
        withContext(Dispatchers.Default) {
          val prefs = settings.current()
          val today = LocalDate.now(clock)
          val now = Instant.now(clock)
          db.withTransaction {
            // Misread coupon amounts are fixed first, with every price known by now.
            sanitizeDeals(db)
            val items =
              db.receiptDao().matchItems().map {
                MatchItem(
                  it.id,
                  it.itemNumber,
                  it.description,
                  it.qty,
                  it.unitPriceCents,
                  it.instantSavingsCents,
                  it.purchaseDate,
                  it.expiresOn,
                  it.store,
                )
              }
            val deals =
              db.dealDao().all().map {
                MatchDeal(
                  id = it.id,
                  itemNumber = it.itemNumber,
                  title = it.itemName,
                  promoType = it.promoType,
                  discountCents = it.discountCents,
                  promoPriceCents = it.promoPriceCents,
                  promoStart = it.promoStart,
                  promoEnd = it.promoEnd,
                  quantityLimit = it.quantityLimit,
                  matchMode = it.matchMode,
                  keywords =
                    if (it.matchMode == MatchMode.KEYWORD) {
                      it.matchKeywords.split(',').map(String::trim).filter(String::isNotEmpty).toSet()
                    } else {
                      emptySet()
                    },
                  store = it.store,
                )
              }
            val existing =
              db.adjustmentDao().allLite().map { ExistingAdjustment(it.id, it.receiptItemId, it.dealId, it.status) }
            val plan = Matcher.plan(items, deals, existing, today, prefs.minSavingsCents)
            val dao = db.adjustmentDao()
            if (plan.deleteIds.isNotEmpty()) plan.deleteIds.chunked(500).forEach { dao.deleteIds(it) }
            for (u in plan.upserts) {
              if (u.existingId == null) {
                dao.insert(
                  AdjustmentEntity(
                    receiptItemId = u.itemId,
                    dealId = u.dealId,
                    savingsPerUnitCents = u.savings.perUnitCents,
                    totalSavingsCents = u.savings.totalCents,
                    estimatedSaleCents = u.savings.estimatedSaleCents,
                    status = u.status,
                    matchType = u.matchType,
                    createdAt = now,
                    updatedAt = now,
                  ),
                )
              } else {
                dao.updateComputed(
                  u.existingId!!,
                  u.savings.perUnitCents,
                  u.savings.totalCents,
                  u.savings.estimatedSaleCents,
                  u.status,
                  u.matchType,
                  now,
                )
              }
            }
            plan
          }
        }
      }
  }
