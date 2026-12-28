package com.revanthmukka.pricetrack

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.revanthmukka.pricetrack.data.repo.AccountSessions
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.di.ApplicationScope
import com.revanthmukka.pricetrack.notifications.Notifier
import com.revanthmukka.pricetrack.widget.WidgetUpdater
import com.revanthmukka.pricetrack.work.SyncScheduler
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class PriceTrackApp :
  Application(),
  Configuration.Provider {
  @Inject lateinit var workerFactory: HiltWorkerFactory

  @Inject lateinit var scheduler: SyncScheduler

  @Inject lateinit var notifier: Notifier

  @Inject lateinit var adjustments: AdjustmentRepository

  @Inject lateinit var widgetUpdater: WidgetUpdater

  @Inject lateinit var sessions: AccountSessions

  @Inject lateinit var updates: com.revanthmukka.pricetrack.data.update.UpdateRepository

  @Inject lateinit var itemInfo: com.revanthmukka.pricetrack.data.repo.ItemInfoRepository

  @Inject lateinit var deals: com.revanthmukka.pricetrack.data.repo.DealRepository

  @Inject @ApplicationScope
  lateinit var appScope: CoroutineScope

  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

  @OptIn(FlowPreview::class)
  override fun onCreate() {
    super.onCreate()
    notifier.createChannels()
    // Finish deleting WebView profiles of signed-out or removed accounts (only possible before any WebView runs).
    runCatching { sessions.purgePendingDeletes() }
    appScope.launch { runCatching { scheduler.applySettings() } }
    // In-app updates: delete leftover downloads (a verified one still on offer is kept). Checks run on
    // every app open or resume (15 min rule), on pull to refresh, and every 6 hours in the background.
    updates.cleanUpOnStart()
    // Readable names and better categories for items saved before 2.5.2 (once, in the background).
    itemInfo.recategorizeIfNeeded()
    appScope.launch { runCatching { itemInfo.refreshCoverage() } }
    // Once after 2.5.3: merge deals a corrected re-read had duplicated, then fix misread amounts.
    appScope.launch { runCatching { deals.repairOnce(getSharedPreferences("deal_repair", MODE_PRIVATE)) } }
    // Keep the home-screen widget in step with what the app shows.
    appScope.launch {
      adjustments
        .observeBestOpen()
        .map { rows -> rows.map { Triple(it.id, it.status, it.totalSavingsCents) } }
        .distinctUntilChanged()
        .drop(1)
        .debounce(500)
        .collect { runCatching { widgetUpdater.updateAll() } }
    }
  }
}
