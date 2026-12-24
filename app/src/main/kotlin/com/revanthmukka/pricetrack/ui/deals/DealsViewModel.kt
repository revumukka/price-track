package com.revanthmukka.pricetrack.ui.deals

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.DealEntity
import com.revanthmukka.pricetrack.data.repo.DealRepository
import com.revanthmukka.pricetrack.data.repo.NewDeal
import com.revanthmukka.pricetrack.data.repo.wantsCostcoPrice
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.data.settings.SyncStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.price.AutoPricePolicy
import com.revanthmukka.pricetrack.domain.price.PriceTrigger
import com.revanthmukka.pricetrack.ui.prices.CostcoPriceLookups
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
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject

enum class DealFilter(
  val label: String,
) {
  ALL("All"),
  COUPON_BOOK("Coupon book"),
  HOT_BUYS("Hot buys"),
  WEEKLY("Weekly"),
  MANUAL("Manual"),
  PRICE_CHECK("Price checks"),
  INSTANT_SAVINGS("Instant Savings"),
  BY_NAME("Item numbers vary"),
  ;

  fun matches(d: DealEntity): Boolean =
    when (this) {
      ALL -> d.source != DealSources.IMPORTED
      COUPON_BOOK -> d.source == DealSources.COUPON_BOOK
      HOT_BUYS -> d.source == DealSources.HOT_BUYS
      WEEKLY -> d.source == DealSources.WEEKLY
      MANUAL -> d.source == DealSources.MANUAL
      PRICE_CHECK -> d.source == DealSources.PRICE_CHECK
      INSTANT_SAVINGS -> d.source == DealSources.INSTANT_SAVINGS
      BY_NAME -> d.matchMode == MatchMode.KEYWORD
    }
}

data class DealsUiState(
  val loading: Boolean = true,
  val deals: List<DealEntity> = emptyList(),
  val totalCount: Int = 0,
  val query: String = "",
  val filter: DealFilter = DealFilter.ALL,
  val showExpired: Boolean = false,
  val syncing: Boolean = false,
  val status: SyncStatus = SyncStatus(),
  val today: LocalDate = LocalDate.now(),
  /** Price paid per unit by "store|itemNumber", for deals the user bought. */
  val paid: Map<String, Long> = emptyMap(),
  /** Deals whose costco.com price is being looked up now. */
  val lookingUp: Set<Long> = emptySet(),
  /** Automatic costco.com lookups are paused (a challenge or sign-in wall showed up). */
  val pricesPaused: Boolean = false,
  /** Some Costco deal can get its price from costco.com. */
  val hasCostcoPriceDeals: Boolean = false,
)

@HiltViewModel
class DealsViewModel
  @Inject
  constructor(
    private val repo: DealRepository,
    settings: SettingsRepository,
    private val scheduler: SyncScheduler,
    private val lookups: CostcoPriceLookups,
    private val savedState: SavedStateHandle,
    private val clock: Clock,
  ) : ViewModel() {
    private val messages = Channel<String>(Channel.BUFFERED)
    val messageFlow: Flow<String> = messages.receiveAsFlow()

    private val query = savedState.getStateFlow("query", "")
    private val filter = savedState.getStateFlow("filter", DealFilter.ALL.name)
    private val showExpired = savedState.getStateFlow("expired", false)

    val state: StateFlow<DealsUiState> =
      combine(
        repo.observeDeals(),
        combine(query, filter, showExpired) { q, f, e -> Triple(q, DealFilter.valueOf(f), e) },
        combine(scheduler.observeSyncRunning(), repo.observePaid(), lookups.pending, settings.costcoPricesPausedUntil) { a, b, c, d -> Extras(a, b, c, d) },
        settings.syncStatus,
      ) { deals, (q, f, expired), extras, status ->
        val today = LocalDate.now(clock)
        val needle = q.trim().lowercase()
        val filtered =
          deals.filter { d ->
            f.matches(d) &&
              (expired || d.promoEnd == null || !d.promoEnd.isBefore(today)) &&
              (
                needle.isEmpty() ||
                  d.itemName.lowercase().contains(needle) ||
                  d.itemNumber.contains(needle) ||
                  d.matchKeywords.contains(needle)
              )
          }
        DealsUiState(
          loading = false,
          deals = filtered,
          totalCount = deals.size,
          query = q,
          filter = f,
          showExpired = expired,
          syncing = extras.syncing,
          status = status,
          today = today,
          paid = extras.paid,
          lookingUp = extras.lookingUp,
          pricesPaused = AutoPricePolicy.isPaused(extras.pausedUntil, Instant.now(clock)),
          hasCostcoPriceDeals = deals.any { it.wantsCostcoPrice(today) },
        )
      }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DealsUiState())

    private data class Extras(
      val syncing: Boolean,
      val paid: Map<String, Long>,
      val lookingUp: Set<Long>,
      val pausedUntil: Instant?,
    )

    /** The Deals tab is on screen: Costco deals without a recent price get one in the background. */
    fun onShown() = lookups.request(PriceTrigger.DEALS_SHOWN)

    /** "Refresh Costco.com prices" (still waits out a pause; the paused line continues in the visible page). */
    fun refreshCostcoPrices() = lookups.request(PriceTrigger.MANUAL_REFRESH)

    fun setQuery(q: String) {
      savedState["query"] = q
    }

    fun setFilter(f: DealFilter) {
      savedState["filter"] = f.name
    }

    fun setShowExpired(show: Boolean) {
      savedState["expired"] = show
    }

    fun syncNow() = scheduler.syncNow()

    fun add(deal: NewDeal) {
      viewModelScope.launch {
        try {
          repo.addManual(deal)
          messages.send("Deal added. Matching your receipts…")
        } catch (e: IllegalArgumentException) {
          messages.send(e.message ?: "Couldn't add that deal.")
        }
      }
    }

    /** The shelf price the user typed for a deal without a printed price (null clears it). */
    fun setShelfPrice(
      id: Long,
      cents: Long?,
    ) {
      viewModelScope.launch { repo.setShelfPrice(id, cents) }
    }

    fun delete(id: Long) {
      viewModelScope.launch {
        repo.delete(id)
        messages.send("Deal deleted")
      }
    }
  }
