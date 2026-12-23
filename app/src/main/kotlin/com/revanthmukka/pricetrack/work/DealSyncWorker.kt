package com.revanthmukka.pricetrack.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.revanthmukka.pricetrack.data.repo.DealSyncService
import com.revanthmukka.pricetrack.data.repo.PriceCheckService
import com.revanthmukka.pricetrack.notifications.Notifier
import com.revanthmukka.pricetrack.widget.WidgetUpdater
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Periodic (and on-demand) deal sync + match recompute + notifications. Never crashes the app. */
@HiltWorker
class DealSyncWorker
  @AssistedInject
  constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val sync: DealSyncService,
    private val prices: PriceCheckService,
    private val notifier: Notifier,
    private val widget: WidgetUpdater,
  ) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
      val result = sync.sync()
      val priceResult = runCatching { prices.runBackground() }.getOrNull()
      runCatching { notifier.afterSync(result, priceResult) }
      runCatching { widget.updateAll() }
      return when {
        result.ok -> Result.success()
        runAttemptCount < MAX_RETRIES -> Result.retry()
        else -> Result.success()
      }
    }

    private companion object {
      const val MAX_RETRIES = 3
    }
  }
