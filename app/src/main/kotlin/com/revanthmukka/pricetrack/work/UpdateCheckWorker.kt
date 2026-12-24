package com.revanthmukka.pricetrack.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.revanthmukka.pricetrack.data.update.CheckOutcome
import com.revanthmukka.pricetrack.data.update.UpdateRepository
import com.revanthmukka.pricetrack.notifications.Notifier
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** Daily (and on app start when due) check of GitHub Releases; notifies once per new version. Never crashes. */
@HiltWorker
class UpdateCheckWorker
  @AssistedInject
  constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val updates: UpdateRepository,
    private val notifier: Notifier,
  ) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
      val outcome = runCatching { updates.check() }.getOrNull()
      if (outcome is CheckOutcome.Available && updates.offers(outcome.release) && updates.claimNotification(outcome.release)) {
        runCatching { notifier.notifyUpdate(outcome.release.version.toString()) }
      }
      return Result.success()
    }
  }
