package com.revanthmukka.pricetrack.data.repo

import androidx.room.withTransaction
import com.revanthmukka.pricetrack.data.db.AppDatabase
import com.revanthmukka.pricetrack.data.db.StoreOverrideEntity
import com.revanthmukka.pricetrack.domain.store.ClaimWindows
import com.revanthmukka.pricetrack.domain.store.PolicyOverride
import com.revanthmukka.pricetrack.domain.store.PolicyTable
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.StorePolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** A store's built-in policy together with the user's overrides from Settings. */
data class StoreSetup(
  val policy: StorePolicy,
  val enabled: Boolean = true,
  val override: PolicyOverride = PolicyOverride(),
) {
  val id: String get() = policy.storeId
  val windowDays: Int get() = ClaimWindows.windowDays(policy, override)
}

/** Policy table (bundled JSON) plus per-store overrides kept in Room. */
@Singleton
class StoreRepository
  @Inject
  constructor(
    private val db: AppDatabase,
    private val matching: MatchingEngine,
  ) {
    val table: PolicyTable by lazy { PolicyTable.builtIn() }

    fun observeSetups(): Flow<List<StoreSetup>> = db.storeDao().observeOverrides().map(::combine)

    suspend fun setups(): List<StoreSetup> = combine(db.storeDao().overrides())

    suspend fun setup(storeId: String): StoreSetup = setups().firstOrNull { it.id == storeId } ?: StoreSetup(table[storeId])

    suspend fun deadline(
      storeId: String,
      purchaseDate: LocalDate,
    ): LocalDate {
      val s = setup(storeId)
      return ClaimWindows.deadline(s.policy, purchaseDate, s.override)
    }

    suspend fun setWindowDays(
      storeId: String,
      days: Int?,
    ) = update(storeId) { it.copy(windowDays = days?.takeIf { d -> d in 1..365 }) }

    suspend fun setTier(
      storeId: String,
      tierId: String?,
    ) = update(storeId) { it.copy(tierId = tierId) }

    suspend fun setEnabled(
      storeId: String,
      enabled: Boolean,
    ) = update(storeId) { it.copy(enabled = enabled) }

    /** Saves the override, then moves every open deadline for that store to match it. */
    private suspend fun update(
      storeId: String,
      change: (StoreOverrideEntity) -> StoreOverrideEntity,
    ) {
      db.withTransaction {
        val current = db.storeDao().overrides().firstOrNull { it.storeId == storeId } ?: StoreOverrideEntity(storeId)
        db.storeDao().upsert(change(current))
      }
      recomputeDeadlines(storeId)
    }

    suspend fun recomputeDeadlines(storeId: String) {
      val s = setup(storeId)
      db.withTransaction {
        for (row in db.receiptDao().itemDates(storeId)) {
          val deadline = ClaimWindows.deadline(s.policy, row.purchaseDate, s.override)
          if (deadline != row.expiresOn) db.receiptDao().setExpiresOn(row.id, deadline)
        }
      }
      matching.recompute()
    }

    private fun combine(overrides: List<StoreOverrideEntity>): List<StoreSetup> {
      val byId = overrides.associateBy { it.storeId }
      return table.all().map { p ->
        val o = byId[p.storeId]
        StoreSetup(p, o?.enabled ?: true, PolicyOverride(o?.windowDays, o?.tierId))
      }
    }

    companion object {
      val DEFAULT_STORE = StoreIds.COSTCO
    }
  }
