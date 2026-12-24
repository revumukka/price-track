package com.revanthmukka.pricetrack.ui.adjustments

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.data.repo.DashboardSummary
import com.revanthmukka.pricetrack.data.repo.PriceCheckService
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.data.repo.ReturnsRepository
import com.revanthmukka.pricetrack.data.repo.StoreRepository
import com.revanthmukka.pricetrack.data.repo.isReady
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.data.settings.SyncStatus
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.claims.ClaimGroup
import com.revanthmukka.pricetrack.domain.claims.ClaimGrouping
import com.revanthmukka.pricetrack.domain.claims.ClaimInfo
import com.revanthmukka.pricetrack.domain.store.StorePolicy
import com.revanthmukka.pricetrack.work.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

data class AdjustmentsUiState(
  val loading: Boolean = true,
  val rows: List<AdjustmentRow> = emptyList(),
  val summary: DashboardSummary = DashboardSummary(0, 0, 0, 0, null),
  val today: LocalDate = LocalDate.now(),
  val expiringSoonDays: Int = 5,
  val syncing: Boolean = false,
  val syncStatus: SyncStatus = SyncStatus(),
  val receiptCount: Int = 0,
  val accounts: List<AccountEntity> = emptyList(),
  /** null = all accounts. */
  val accountFilter: Long? = null,
  /** Ready-to-claim total per account (only shown when there is more than one account). */
  val perAccount: List<Pair<AccountEntity, Long>> = emptyList(),
  /** Store policies (with the user's overrides) by store id. */
  val stores: Map<String, StorePolicy> = emptyMap(),
  /** Stores that have suggestions, for the store filter chips. */
  val storesPresent: List<String> = emptyList(),
  /** null = all stores. */
  val storeFilter: String? = null,
  /** Items a store wouldn't let Price Track check automatically ("tap to check" queue). */
  val needsCheck: Int = 0,
  /** [rows] as one-visit groups (warehouse, Costco.com, other store). */
  val groups: List<ClaimGroup<AdjustmentRow>> = AdjustmentsViewModel.groupsOf(rows),
) {
  val accountsById: Map<Long, AccountEntity> get() = accounts.associateBy { it.id }
  val multipleAccounts: Boolean get() = accounts.size > 1
}

sealed interface AdjustmentsEvent {
  data class Resolved(
    val id: Long,
    val message: String,
  ) : AdjustmentsEvent

  /** Several suggestions claimed at once from a checklist: one Undo restores them all. */
  data class ResolvedMany(
    val ids: List<Long>,
  ) : AdjustmentsEvent

  /** The item went back to the store: offer to undo. */
  data class Returned(
    val itemId: Long,
  ) : AdjustmentsEvent
}

@HiltViewModel
class AdjustmentsViewModel
  @Inject
  constructor(
    private val adjustments: AdjustmentRepository,
    receipts: ReceiptRepository,
    settings: SettingsRepository,
    accounts: AccountRepository,
    stores: StoreRepository,
    prices: PriceCheckService,
    private val scheduler: SyncScheduler,
    private val returns: ReturnsRepository,
    private val savedState: SavedStateHandle,
    private val clock: Clock,
  ) : ViewModel() {
    private val accountFilter = savedState.getStateFlow(KEY_ACCOUNT, ALL)

    fun setAccountFilter(id: Long?) {
      savedState[KEY_ACCOUNT] = id ?: ALL
    }

    private val storeFilter = savedState.getStateFlow(KEY_STORE, "")

    fun setStoreFilter(store: String?) {
      savedState[KEY_STORE] = store.orEmpty()
    }

    private val extras =
      combine(stores.observeSetups(), storeFilter, prices.observeNeedsCheck(LocalDate.now(clock))) { setups, store, needs ->
        Triple(setups.associate { it.id to it.policy }, store.ifEmpty { null }, needs.size)
      }

    private val events = Channel<AdjustmentsEvent>(Channel.BUFFERED)
    val eventFlow: Flow<AdjustmentsEvent> = events.receiveAsFlow()

    val state: StateFlow<AdjustmentsUiState> =
      combine(
        combine(adjustments.observeBestOpen(), accounts.observeAccounts(), accountFilter) { rows, list, filter -> Triple(rows, list, filter) },
        settings.settings,
        settings.syncStatus,
        scheduler.observeSyncRunning(),
        combine(receipts.observeCount(), extras) { count, ex -> count to ex },
      ) { (allRows, accountList, filterRaw), prefs, status, syncing, countAndExtras ->
        val (count, ex) = countAndExtras
        val (policies, storeRaw, needs) = ex
        val today = LocalDate.now(clock)
        val filter = filterRaw.takeIf { it != ALL && accountList.any { a -> a.id == it } }
        val present = allRows.map { it.store }.distinct().sortedBy { com.revanthmukka.pricetrack.domain.store.StoreIds.ALL.indexOf(it) }
        val storeSel = storeRaw?.takeIf { it in present }
        val rows =
          allRows
            .filter { filter == null || it.accountId == filter }
            .filter { storeSel == null || it.store == storeSel }
        val eligible = allRows.filter { it.isReady }
        AdjustmentsUiState(
          loading = false,
          rows = rows,
          summary = AdjustmentRepository.summarize(rows, today, prefs.expiringSoonDays),
          today = today,
          expiringSoonDays = prefs.expiringSoonDays,
          syncing = syncing,
          syncStatus = status,
          receiptCount = count,
          accounts = accountList,
          accountFilter = filter,
          stores = policies,
          storesPresent = present,
          storeFilter = storeSel,
          needsCheck = needs,
          perAccount =
            if (accountList.size > 1 && filter == null) {
              accountList.map { a -> a to eligible.filter { it.accountId == a.id }.sumOf { it.totalSavingsCents } }.filter { it.second > 0 }
            } else {
              emptyList()
            },
        )
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AdjustmentsUiState())

    fun refresh() = scheduler.syncNow()

    fun markAdjusted(
      row: AdjustmentRow,
      refundCents: Long,
    ) {
      viewModelScope.launch {
        adjustments.markAdjusted(row.id, refundCents)
        events.send(AdjustmentsEvent.Resolved(row.id, "Marked adjusted: ${Money.format(refundCents)} back"))
      }
    }

    /** "Yes, claimed" on "Possibly claimed?": moves it to History with the estimated refund (Undo restores). */
    fun confirmClaimed(row: AdjustmentRow) = markAdjusted(row, row.totalSavingsCents)

    /** "Not yet": back to Ready to claim. */
    fun notYetClaimed(row: AdjustmentRow) {
      viewModelScope.launch { adjustments.notYetClaimed(row) }
    }

    /** "Mark checked as claimed" from a counter checklist, each at its estimated saving. */
    fun markClaimedMany(rows: List<AdjustmentRow>) {
      if (rows.isEmpty()) return
      viewModelScope.launch {
        rows.forEach { adjustments.markAdjusted(it.id, it.totalSavingsCents) }
        events.send(AdjustmentsEvent.ResolvedMany(rows.map { it.id }))
      }
    }

    fun undoMany(ids: List<Long>) {
      viewModelScope.launch { ids.forEach { adjustments.reopen(it) } }
    }

    fun dismiss(row: AdjustmentRow) {
      viewModelScope.launch {
        adjustments.dismiss(row.id)
        events.send(AdjustmentsEvent.Resolved(row.id, "Dismissed ${row.description.take(30)}"))
      }
    }

    /** "Mark as returned": the item gets no more suggestions, reminders or price checks. */
    fun markReturned(row: AdjustmentRow) {
      viewModelScope.launch {
        returns.markReturned(row.receiptItemId)
        events.send(AdjustmentsEvent.Returned(row.receiptItemId))
      }
    }

    /** The user says what a flagged refund was. */
    fun resolveRefund(
      row: AdjustmentRow,
      asReturn: Boolean,
    ) {
      viewModelScope.launch {
        if (asReturn) {
          returns.reviewAsReturn(row.receiptItemId)
          events.send(AdjustmentsEvent.Returned(row.receiptItemId))
        } else {
          returns.markClaimed(row.receiptItemId, row.reviewRefundCents ?: row.totalSavingsCents)
          events.send(AdjustmentsEvent.Resolved(row.id, "Moved to History"))
        }
      }
    }

    fun undoReturn(itemId: Long) {
      viewModelScope.launch { returns.undoReturn(itemId) }
    }

    fun undo(id: Long) {
      viewModelScope.launch { adjustments.reopen(id) }
    }

    companion object {
      fun groupsOf(rows: List<AdjustmentRow>): List<ClaimGroup<AdjustmentRow>> =
        ClaimGrouping.group(rows) {
          ClaimInfo(it.store, it.receiptChannel, it.warehouseName, it.warehouseNumber, it.expiresOn, it.totalSavingsCents, it.accountId, it.isReady)
        }

      private const val KEY_ACCOUNT = "account_filter"
      private const val KEY_STORE = "store_filter"
      private const val ALL = -1L
    }
  }
