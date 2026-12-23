package com.revanthmukka.pricetrack.ui.adjustments

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.data.repo.DashboardSummary
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.data.settings.SyncStatus
import com.revanthmukka.pricetrack.domain.Money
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
) {
  val accountsById: Map<Long, AccountEntity> get() = accounts.associateBy { it.id }
  val multipleAccounts: Boolean get() = accounts.size > 1
}

sealed interface AdjustmentsEvent {
  data class Resolved(
    val id: Long,
    val message: String,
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
    private val scheduler: SyncScheduler,
    private val savedState: SavedStateHandle,
    private val clock: Clock,
  ) : ViewModel() {
    private val accountFilter = savedState.getStateFlow(KEY_ACCOUNT, ALL)

    fun setAccountFilter(id: Long?) {
      savedState[KEY_ACCOUNT] = id ?: ALL
    }

    private val events = Channel<AdjustmentsEvent>(Channel.BUFFERED)
    val eventFlow: Flow<AdjustmentsEvent> = events.receiveAsFlow()

    val state: StateFlow<AdjustmentsUiState> =
      combine(
        combine(adjustments.observeBestOpen(), accounts.observeAccounts(), accountFilter) { rows, list, filter -> Triple(rows, list, filter) },
        settings.settings,
        settings.syncStatus,
        scheduler.observeSyncRunning(),
        receipts.observeCount(),
      ) { (allRows, accountList, filterRaw), prefs, status, syncing, count ->
        val today = LocalDate.now(clock)
        val filter = filterRaw.takeIf { it != ALL && accountList.any { a -> a.id == it } }
        val rows = if (filter == null) allRows else allRows.filter { it.accountId == filter }
        val eligible = allRows.filter { it.status == com.revanthmukka.pricetrack.domain.AdjustmentStatus.ELIGIBLE }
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

    fun dismiss(row: AdjustmentRow) {
      viewModelScope.launch {
        adjustments.dismiss(row.id)
        events.send(AdjustmentsEvent.Resolved(row.id, "Dismissed ${row.description.take(30)}"))
      }
    }

    fun undo(id: Long) {
      viewModelScope.launch { adjustments.reopen(id) }
    }

    private companion object {
      const val KEY_ACCOUNT = "account_filter"
      const val ALL = -1L
    }
  }
