package com.revanthmukka.pricetrack.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

data class AppSettings(
  val windowDays: Int = DEFAULT_WINDOW_DAYS,
  val minSavingsCents: Long = 1,
  val expiringSoonDays: Int = 5,
  val backgroundSync: Boolean = true,
  val syncIntervalHours: Int = 12,
  val notifications: Boolean = true,
  val dynamicColor: Boolean = false,
  val receiptLookbackMonths: Int = 6,
  val onboardingDone: Boolean = false,
  /** The user's own Best Buy developer API key (optional); without it Best Buy uses tap to check. */
  val bestBuyApiKey: String = "",
  /** Background price checks of product pages (one polite request per item, low frequency). */
  val priceChecks: Boolean = true,
) {
  companion object {
    const val DEFAULT_WINDOW_DAYS = 30
    val SYNC_INTERVAL_CHOICES = listOf(6, 12, 24)
  }
}

data class SyncStatus(
  val lastDealSyncAt: Instant? = null,
  val lastDealSyncOk: Boolean = true,
  val lastDealSyncMessage: String = "",
  /** Technical details of the last deal sync (URLs, HTTP codes), shown behind a Details expander. */
  val lastDealSyncDetails: String = "",
  /** Deal downloads are paused until this time after the coupon site refused automated downloads. */
  val dealBackoffUntil: Instant? = null,
  val lastReceiptSyncAt: Instant? = null,
  val lastReceiptSyncMessage: String = "",
  val lastExpiringNotice: String = "",
  val lastReceiptReminder: String = "",
)

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    private object Keys {
      val windowDays = intPreferencesKey("window_days")
      val minSavingsCents = longPreferencesKey("min_savings_cents")
      val expiringSoonDays = intPreferencesKey("expiring_soon_days")
      val backgroundSync = booleanPreferencesKey("background_sync")
      val syncIntervalHours = intPreferencesKey("sync_interval_hours")
      val notifications = booleanPreferencesKey("notifications")
      val dynamicColor = booleanPreferencesKey("dynamic_color")
      val lookbackMonths = intPreferencesKey("receipt_lookback_months")
      val onboardingDone = booleanPreferencesKey("onboarding_done")
      val bestBuyApiKey = stringPreferencesKey("bestbuy_api_key")
      val priceChecks = booleanPreferencesKey("price_checks")
      val hostBackoff = stringPreferencesKey("price_host_backoff")
      val lastCardMember = longPreferencesKey("last_card_member")
      val cardSuggestions = stringPreferencesKey("card_suggestions")
      val lastDealSyncAt = longPreferencesKey("last_deal_sync_at")
      val lastDealSyncOk = booleanPreferencesKey("last_deal_sync_ok")
      val lastDealSyncMessage = stringPreferencesKey("last_deal_sync_message")
      val lastDealSyncDetails = stringPreferencesKey("last_deal_sync_details")
      val dealBackoffUntil = longPreferencesKey("deal_backoff_until")
      val lastReceiptSyncAt = longPreferencesKey("last_receipt_sync_at")
      val lastReceiptSyncMessage = stringPreferencesKey("last_receipt_sync_message")
      val lastExpiringNotice = stringPreferencesKey("last_expiring_notice")
      val lastReceiptReminder = stringPreferencesKey("last_receipt_reminder")
      val costcoPricesPausedUntil = longPreferencesKey("costco_prices_paused_until")
    }

    private fun Preferences.toSettings(): AppSettings {
      val d = AppSettings()
      return AppSettings(
        windowDays = this[Keys.windowDays] ?: d.windowDays,
        minSavingsCents = this[Keys.minSavingsCents] ?: d.minSavingsCents,
        expiringSoonDays = this[Keys.expiringSoonDays] ?: d.expiringSoonDays,
        backgroundSync = this[Keys.backgroundSync] ?: d.backgroundSync,
        syncIntervalHours = this[Keys.syncIntervalHours] ?: d.syncIntervalHours,
        notifications = this[Keys.notifications] ?: d.notifications,
        dynamicColor = this[Keys.dynamicColor] ?: d.dynamicColor,
        receiptLookbackMonths = this[Keys.lookbackMonths] ?: d.receiptLookbackMonths,
        onboardingDone = this[Keys.onboardingDone] ?: d.onboardingDone,
        bestBuyApiKey = this[Keys.bestBuyApiKey] ?: d.bestBuyApiKey,
        priceChecks = this[Keys.priceChecks] ?: d.priceChecks,
      )
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    val syncStatus: Flow<SyncStatus> =
      context.dataStore.data.map { p ->
        SyncStatus(
          lastDealSyncAt = p[Keys.lastDealSyncAt]?.let(Instant::ofEpochMilli),
          lastDealSyncOk = p[Keys.lastDealSyncOk] ?: true,
          lastDealSyncMessage = p[Keys.lastDealSyncMessage].orEmpty(),
          lastDealSyncDetails = p[Keys.lastDealSyncDetails].orEmpty(),
          dealBackoffUntil = p[Keys.dealBackoffUntil]?.let(Instant::ofEpochMilli),
          lastReceiptSyncAt = p[Keys.lastReceiptSyncAt]?.let(Instant::ofEpochMilli),
          lastReceiptSyncMessage = p[Keys.lastReceiptSyncMessage].orEmpty(),
          lastExpiringNotice = p[Keys.lastExpiringNotice].orEmpty(),
          lastReceiptReminder = p[Keys.lastReceiptReminder].orEmpty(),
        )
      }

    suspend fun current(): AppSettings = settings.first()

    suspend fun currentStatus(): SyncStatus = syncStatus.first()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
      context.dataStore.edit { p ->
        val next = transform(p.toSettings())
        p[Keys.windowDays] = next.windowDays.coerceIn(1, 120)
        p[Keys.minSavingsCents] = next.minSavingsCents.coerceAtLeast(1)
        p[Keys.expiringSoonDays] = next.expiringSoonDays.coerceIn(1, 30)
        p[Keys.backgroundSync] = next.backgroundSync
        p[Keys.syncIntervalHours] = next.syncIntervalHours.coerceIn(1, 72)
        p[Keys.notifications] = next.notifications
        p[Keys.dynamicColor] = next.dynamicColor
        p[Keys.lookbackMonths] = next.receiptLookbackMonths.coerceIn(1, 24)
        p[Keys.onboardingDone] = next.onboardingDone
        p[Keys.bestBuyApiKey] = next.bestBuyApiKey.trim().take(64)
        p[Keys.priceChecks] = next.priceChecks
      }
    }

    suspend fun lastCardMember(): Long? = context.dataStore.data.first()[Keys.lastCardMember]

    suspend fun setLastCardMember(id: Long) {
      context.dataStore.edit { it[Keys.lastCardMember] = id }
    }

    /** Card numbers seen in Costco receipts, waiting for the user to confirm them for a member. */
    val cardSuggestions: Flow<Map<Long, String>> =
      context.dataStore.data.map { p ->
        p[Keys.cardSuggestions]
          .orEmpty()
          .split(';')
          .mapNotNull { part -> part.substringBefore('=').toLongOrNull()?.let { it to part.substringAfter('=') } }
          .filter { it.second.isNotBlank() }
          .toMap()
      }

    suspend fun setCardSuggestion(
      memberId: Long,
      number: String?,
    ) {
      context.dataStore.edit { p ->
        val map =
          p[Keys.cardSuggestions]
            .orEmpty()
            .split(';')
            .mapNotNull { part -> part.substringBefore('=').toLongOrNull()?.let { it to part.substringAfter('=') } }
            .toMap()
            .toMutableMap()
        if (number.isNullOrBlank()) map.remove(memberId) else map[memberId] = number
        p[Keys.cardSuggestions] = map.entries.joinToString(";") { "${it.key}=${it.value}" }
      }
    }

    /** Hosts that refused automatic price checks, with the time until which they are left alone. */
    suspend fun hostBackoff(): Map<String, Instant> =
      context.dataStore.data
        .first()[Keys.hostBackoff]
        .orEmpty()
        .split(';')
        .mapNotNull { part ->
          val host = part.substringBefore('=', "")
          val until = part.substringAfter('=', "").toLongOrNull()
          if (host.isEmpty() || until == null) null else host to Instant.ofEpochMilli(until)
        }.toMap()

    suspend fun setHostBackoff(
      host: String,
      until: Instant,
    ) {
      context.dataStore.edit { p ->
        val now = System.currentTimeMillis()
        val map =
          p[Keys.hostBackoff]
            .orEmpty()
            .split(';')
            .mapNotNull { part -> part.substringAfter('=', "").toLongOrNull()?.let { part.substringBefore('=') to it } }
            .filter { it.second > now }
            .toMap()
            .toMutableMap()
        map[host] = until.toEpochMilli()
        p[Keys.hostBackoff] = map.entries.joinToString(";") { "${it.key}=${it.value}" }
      }
    }

    suspend fun recordDealSync(
      ok: Boolean,
      message: String,
      at: Instant,
      details: String = "",
      backoffUntil: Instant? = null,
    ) {
      context.dataStore.edit {
        it[Keys.lastDealSyncAt] = at.toEpochMilli()
        it[Keys.lastDealSyncOk] = ok
        it[Keys.lastDealSyncMessage] = message.take(500)
        it[Keys.lastDealSyncDetails] = details.take(2_000)
        if (backoffUntil != null) it[Keys.dealBackoffUntil] = backoffUntil.toEpochMilli() else it.remove(Keys.dealBackoffUntil)
      }
    }

    suspend fun recordReceiptSync(
      message: String,
      at: Instant,
    ) {
      context.dataStore.edit {
        it[Keys.lastReceiptSyncAt] = at.toEpochMilli()
        it[Keys.lastReceiptSyncMessage] = message.take(500)
      }
    }

    suspend fun markExpiringNotice(key: String) {
      context.dataStore.edit { it[Keys.lastExpiringNotice] = key }
    }

    suspend fun markReceiptReminder(key: String) {
      context.dataStore.edit { it[Keys.lastReceiptReminder] = key }
    }

    /** Automatic costco.com price lookups are paused until this time (a challenge or sign-in wall showed up). */
    val costcoPricesPausedUntil: Flow<Instant?> =
      context.dataStore.data.map { p -> p[Keys.costcoPricesPausedUntil]?.let(Instant::ofEpochMilli) }

    suspend fun setCostcoPricesPausedUntil(until: Instant?) {
      context.dataStore.edit { if (until != null) it[Keys.costcoPricesPausedUntil] = until.toEpochMilli() else it.remove(Keys.costcoPricesPausedUntil) }
    }
  }
