package com.revanthmukka.pricetrack.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.revanthmukka.pricetrack.MainActivity
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.data.repo.DealSyncResult
import com.revanthmukka.pricetrack.data.repo.PriceCheckResult
import com.revanthmukka.pricetrack.data.repo.ReminderSource
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.store.ClaimWindows
import com.revanthmukka.pricetrack.domain.store.Stores
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class Notifier
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val adjustments: AdjustmentRepository,
    private val settings: SettingsRepository,
    private val accounts: AccountRepository,
    private val receipts: ReminderSource,
    private val clock: Clock,
  ) {
    fun createChannels() {
      val nm = context.getSystemService(NotificationManager::class.java) ?: return
      nm.createNotificationChannel(
        NotificationChannel(
          CHANNEL_ADJUSTMENTS,
          context.getString(R.string.channel_adjustments),
          NotificationManager.IMPORTANCE_DEFAULT,
        ).apply { description = context.getString(R.string.channel_adjustments_desc) },
      )
      nm.createNotificationChannel(
        NotificationChannel(
          CHANNEL_UPDATES,
          context.getString(R.string.channel_updates),
          NotificationManager.IMPORTANCE_LOW,
        ).apply { description = context.getString(R.string.channel_updates_desc) },
      )
      nm.createNotificationChannel(
        NotificationChannel(
          CHANNEL_REMINDERS,
          context.getString(R.string.channel_reminders),
          NotificationManager.IMPORTANCE_LOW,
        ).apply { description = context.getString(R.string.channel_reminders_desc) },
      )
    }

    fun canNotify(): Boolean {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) {
        return false
      }
      return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    suspend fun afterSync(
      result: DealSyncResult,
      prices: PriceCheckResult? = null,
    ) {
      val prefs = settings.current()
      if (!prefs.notifications) return
      val today = LocalDate.now(clock)
      val rows = adjustments.currentBestOpen()
      val summary = AdjustmentRepository.summarize(rows, today, prefs.expiringSoonDays)
      val newCount = result.plan?.newlyEligible ?: 0
      if (newCount > 0) {
        post(
          ID_NEW,
          CHANNEL_ADJUSTMENTS,
          context.resources.getQuantityString(R.plurals.notif_new_title, newCount, newCount),
          context.getString(R.string.notif_new_body, Money.format(summary.readyCents)),
        )
      }
      val status = settings.currentStatus()
      if (summary.expiringSoonCount > 0 && status.lastExpiringNotice != today.toString()) {
        post(
          ID_EXPIRING,
          CHANNEL_REMINDERS,
          context.resources.getQuantityString(
            R.plurals.notif_expiring_title,
            summary.expiringSoonCount,
            summary.expiringSoonCount,
          ),
          context.getString(R.string.notif_expiring_body),
        )
        settings.markExpiringNotice(today.toString())
      }
      // Per-account reminder: each costco.com login needs its own sync (it needs that member's session).
      val now = Instant.now(clock)
      for (account in accounts.all()) {
        // Never synced: nothing to remind about yet. (After a 1.0.x upgrade, Primary inherits the old
        // app-wide sync time in AccountRepository.all().)
        val last = account.lastSyncAt ?: continue
        val stale = Duration.between(last, now).toDays() >= RECEIPT_STALE_DAYS
        val remindedRecently = account.lastReminderAt?.let { Duration.between(it, now).toDays() < REMINDER_EVERY_DAYS } ?: false
        if (stale && !remindedRecently) {
          post(
            ID_RECEIPTS_BASE + account.id.toInt(),
            CHANNEL_REMINDERS,
            context.getString(R.string.notif_receipts_title_account, account.label),
            context.getString(R.string.notif_receipts_body),
          )
          accounts.markReminded(account.id)
        }
      }
      deadlineReminders(today)
      // One grouped "tap to check" notice per day when a store blocked automatic checks.
      val needs = prices?.needsTapCheck ?: 0
      if (needs > 0 && status.lastReceiptReminder != "tap:$today") {
        post(
          ID_TAP_CHECK,
          CHANNEL_REMINDERS,
          context.resources.getQuantityString(R.plurals.notif_tap_check_title, needs, needs),
          context.getString(R.string.notif_tap_check_body),
          open = OPEN_CHECK_QUEUE,
        )
        settings.markReceiptReminder("tap:$today")
      }
    }

    /** "3 days left" and "last day tomorrow" reminders for every purchase, even without a price check. */
    private suspend fun deadlineReminders(today: LocalDate) {
      val due =
        receipts.openItems(today).mapNotNull { item ->
          val left = ClaimWindows.daysLeft(item.expiresOn, today)
          ClaimWindows.reminderDue(left, item.remindedAtDaysLeft)?.let { threshold -> Triple(item, threshold, left) }
        }
      for ((threshold, group) in due.groupBy { it.second }) {
        val lines =
          group.take(MAX_REMINDER_LINES).map { (item, _, left) ->
            val store = Stores.displayName(item.store)
            val days = context.resources.getQuantityString(R.plurals.days_left_short, left.toInt(), left.toInt())
            "$store: ${item.description.take(40)} ($days)"
          }
        val more = group.size - lines.size
        val body = lines.joinToString("\n") + if (more > 0) "\n" + context.resources.getQuantityString(R.plurals.notif_and_more, more, more) else ""
        post(
          ID_DEADLINE_BASE + threshold,
          CHANNEL_REMINDERS,
          context.resources.getQuantityString(R.plurals.notif_deadline_title, group.size, group.size),
          body,
        )
        group.forEach { (item, t, _) -> receipts.setReminded(item.id, t) }
      }
    }

    /** "Price Track 2.3.1 is available": opens the update sheet. Not tied to the deal notifications setting. */
    fun notifyUpdate(version: String) {
      post(
        ID_UPDATE,
        CHANNEL_UPDATES,
        context.getString(R.string.update_available_title, version),
        context.getString(R.string.update_notif_body),
        open = OPEN_UPDATE,
      )
    }

    /**
     * A verified update waits for one tap: [confirm] is Android's own install confirmation (tapping
     * it is the system prompt); without it the tap opens Price Track to finish (install permission).
     */
    fun notifyUpdateReady(
      version: String,
      confirm: Intent?,
      needsPermission: Boolean = false,
    ) {
      val content =
        confirm?.let {
          PendingIntent.getActivity(
            context,
            ID_UPDATE,
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
          )
        }
      post(
        ID_UPDATE,
        CHANNEL_UPDATES,
        context.getString(R.string.update_ready_notif_title, version),
        context.getString(if (needsPermission) R.string.update_ready_notif_permission else R.string.update_ready_notif_body),
        open = OPEN_UPDATE,
        content = content,
      )
    }

    /** After a background install: the app isn't running, so say it once in a notification. */
    fun notifyUpdated(version: String) {
      post(ID_UPDATE, CHANNEL_UPDATES, context.getString(R.string.updated_to, version), context.getString(R.string.update_installed_body))
    }

    private fun post(
      id: Int,
      channel: String,
      title: String,
      body: String,
      open: String? = null,
      content: PendingIntent? = null,
    ) {
      if (!canNotify()) return
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
      ) {
        return
      }
      val intent =
        Intent(context, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
          if (open != null) putExtra(EXTRA_OPEN, open)
        }
      val pending = content ?: PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
      val notification =
        NotificationCompat
          .Builder(context, channel)
          .setSmallIcon(R.drawable.ic_stat_tag)
          .setContentTitle(title)
          .setContentText(body)
          .setStyle(NotificationCompat.BigTextStyle().bigText(body))
          .setContentIntent(pending)
          .setAutoCancel(true)
          .setCategory(NotificationCompat.CATEGORY_REMINDER)
          .build()
      NotificationManagerCompat.from(context).notify(id, notification)
    }

    companion object {
      const val CHANNEL_ADJUSTMENTS = "price_adjustments"
      const val CHANNEL_REMINDERS = "reminders"
      const val CHANNEL_UPDATES = "app_updates"
      const val OPEN_UPDATE = "update"
      private const val ID_UPDATE = 1004
      private const val ID_NEW = 1001
      private const val ID_EXPIRING = 1002
      private const val ID_RECEIPTS_BASE = 3000
      private const val ID_TAP_CHECK = 1003
      private const val ID_DEADLINE_BASE = 4000
      private const val MAX_REMINDER_LINES = 5
      const val EXTRA_OPEN = "open"
      const val OPEN_CHECK_QUEUE = "check_queue"
      private const val RECEIPT_STALE_DAYS = 14L
      private const val REMINDER_EVERY_DAYS = 7L
    }
  }
