package com.revanthmukka.pricetrack.ui.savings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.savings.ClaimRecord
import com.revanthmukka.pricetrack.domain.savings.SavingsStats
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class SavingsUiState(
  /** null while loading. */
  val stats: SavingsStats? = null,
  val accounts: List<AccountEntity> = emptyList(),
) {
  val loading: Boolean get() = stats == null
  val accountsById: Map<Long, AccountEntity> get() = accounts.associateBy { it.id }

  /** A per-member breakdown only helps when more than one member shops. */
  val showMembers: Boolean get() = accounts.size > 1 || (stats?.byMember?.size ?: 0) > 1
}

/** An adjusted claim with a known refund, dated by the day it was resolved (purchase day if unknown). */
fun AdjustmentRow.toClaimRecord(zone: ZoneId): ClaimRecord? {
  if (status != AdjustmentStatus.ADJUSTED) return null
  val cents = actualRefundCents ?: return null
  return ClaimRecord(
    refundCents = cents,
    date = resolvedAt?.atZone(zone)?.toLocalDate() ?: purchaseDate,
    store = store,
    accountId = accountId,
    warehouse = warehouseNumber.ifBlank { warehouseName },
    itemName = description,
  )
}

fun savingsState(
  history: List<AdjustmentRow>,
  accounts: List<AccountEntity>,
  today: LocalDate,
  zone: ZoneId,
): SavingsUiState = SavingsUiState(SavingsStats.of(history.mapNotNull { it.toClaimRecord(zone) }, today), accounts)

@HiltViewModel
class SavingsViewModel
  @Inject
  constructor(
    adjustments: AdjustmentRepository,
    accounts: AccountRepository,
    clock: Clock,
  ) : ViewModel() {
    val state: StateFlow<SavingsUiState> =
      combine(adjustments.observeHistory(), accounts.observeAccounts()) { history, list ->
        savingsState(history, list, LocalDate.now(clock), clock.zone)
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SavingsUiState())
  }
