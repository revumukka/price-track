package com.revanthmukka.pricetrack.work

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.data.update.UpdateStore
import com.revanthmukka.pricetrack.domain.update.UpdateSchedule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SyncScheduler
  @Inject
  constructor(
    private val workManager: WorkManager,
    private val settings: SettingsRepository,
    private val updates: UpdateStore,
  ) {
    private val networkConstraints =
      Constraints
        .Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    suspend fun applySettings() {
      val s = settings.current()
      if (s.backgroundSync) schedulePeriodic(s.syncIntervalHours) else cancelPeriodic()
      applyUpdateSchedule()
    }

    /** Update check every 6 hours (on Wi-Fi only when "Wi-Fi only" is on), or none when turned off. */
    fun applyUpdateSchedule() {
      val prefs = updates.current()
      if (!prefs.autoCheck) {
        workManager.cancelUniqueWork(UPDATE_PERIODIC)
        return
      }
      val request =
        PeriodicWorkRequestBuilder<UpdateCheckWorker>(UpdateSchedule.BACKGROUND_INTERVAL.toHours(), TimeUnit.HOURS)
          .setConstraints(updateConstraints(prefs.wifiOnly))
          .addTag(UPDATE_TAG)
          .build()
      workManager.enqueueUniquePeriodicWork(UPDATE_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** One check now (app start when the last one is over 12 hours old). */
    fun checkForUpdateSoon() {
      val request =
        OneTimeWorkRequestBuilder<UpdateCheckWorker>()
          .setConstraints(updateConstraints(updates.current().wifiOnly))
          .addTag(UPDATE_TAG)
          .build()
      workManager.enqueueUniqueWork(UPDATE_ONE_TIME, ExistingWorkPolicy.KEEP, request)
    }

    private fun updateConstraints(wifiOnly: Boolean) =
      Constraints
        .Builder()
        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .build()

    private fun schedulePeriodic(hours: Int) {
      val request =
        PeriodicWorkRequestBuilder<DealSyncWorker>(hours.toLong(), TimeUnit.HOURS)
          .setConstraints(
            Constraints
              .Builder()
              .setRequiredNetworkType(NetworkType.CONNECTED)
              .setRequiresBatteryNotLow(true)
              .build(),
          ).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
          .addTag(TAG)
          .build()
      workManager.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    private fun cancelPeriodic() {
      workManager.cancelUniqueWork(PERIODIC)
    }

    fun syncNow() {
      val request =
        OneTimeWorkRequestBuilder<DealSyncWorker>()
          .setConstraints(networkConstraints)
          .addTag(TAG)
          .build()
      workManager.enqueueUniqueWork(ONE_TIME, ExistingWorkPolicy.KEEP, request)
    }

    /** True while a user-requested sync is queued or running. */
    fun observeSyncRunning(): Flow<Boolean> =
      workManager.getWorkInfosForUniqueWorkFlow(ONE_TIME).map { infos ->
        infos.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
      }

    companion object {
      const val PERIODIC = "deal-sync-periodic"
      const val ONE_TIME = "deal-sync-now"
      const val TAG = "deal-sync"
      const val UPDATE_PERIODIC = "update-check-daily"
      const val UPDATE_ONE_TIME = "update-check-now"
      const val UPDATE_TAG = "update-check"
    }
  }
