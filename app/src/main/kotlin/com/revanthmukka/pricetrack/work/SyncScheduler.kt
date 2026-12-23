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
  ) {
    private val networkConstraints =
      Constraints
        .Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    suspend fun applySettings() {
      val s = settings.current()
      if (s.backgroundSync) schedulePeriodic(s.syncIntervalHours) else cancelPeriodic()
    }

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
    }
  }
