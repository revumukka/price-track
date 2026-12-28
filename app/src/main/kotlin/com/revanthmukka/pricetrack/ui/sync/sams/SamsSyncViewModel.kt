package com.revanthmukka.pricetrack.ui.sync.sams

import android.webkit.WebView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AccountSessions
import com.revanthmukka.pricetrack.data.repo.ItemInfoRepository
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.domain.receipt.SamsPurchaseParser
import com.revanthmukka.pricetrack.domain.store.StoreAccountStatus
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import com.revanthmukka.pricetrack.ui.sync.BridgeMessage
import com.revanthmukka.pricetrack.ui.sync.ImportBatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** What one Sam's Club import run saved: the review screen lists this account's receipts created since [startedAt]. */
data class SamsSyncResult(
  val accountId: Long,
  val startedAt: Instant,
  val imported: Int,
  val updated: Int,
)

/** The last Sam's Club import result, for the screen that opens after "Done". */
@Singleton
class SamsSyncResults
  @Inject
  constructor() {
    private val _last = MutableStateFlow<SamsSyncResult?>(null)
    val last: StateFlow<SamsSyncResult?> = _last.asStateFlow()

    fun publish(result: SamsSyncResult) {
      _last.value = result
    }
  }

enum class SamsFailure { SIGNED_OUT, SITE_CHANGED, NO_RESPONSE, SAVE, OTHER }

sealed interface SamsPhase {
  data object Browsing : SamsPhase

  /** [steps] > 0 when the page reports "n of m trips". */
  data class Importing(
    val message: String,
    val step: Int = 0,
    val steps: Int = 0,
    val stopping: Boolean = false,
    val saving: Boolean = false,
  ) : SamsPhase

  /** A human check is on the page: the user completes it, then taps Continue. */
  data object NeedsYou : SamsPhase

  data class Done(
    val imported: Int,
    val updated: Int,
    val stopped: Boolean,
    val detailFailures: Int,
  ) : SamsPhase

  data class Failed(
    val reason: SamsFailure,
    val detail: String = "",
  ) : SamsPhase
}

data class SamsSyncState(
  val accountId: Long? = null,
  val account: AccountEntity? = null,
  /** Host of the page shown (the app bar shows it with a lock). */
  val host: String? = null,
  val signedIn: Boolean = false,
  val phase: SamsPhase = SamsPhase.Browsing,
  val received: Int = 0,
  /** A "Sign in with Google / Apple" page was kept from opening. */
  val thirdPartyBlocked: Boolean = false,
  val stalledSeconds: Int = 0,
  val result: SamsSyncResult? = null,
) {
  val onSamsHost: Boolean get() = host == SamsProtocol.HOST
}

/**
 * The visible Sam's Club import: the user signs in to samsclub.com themselves in the account's own
 * WebView profile; sams_receipts.js reads the purchase history inside the page and posts it in
 * batches, which are parsed by [SamsPurchaseParser] and saved as they arrive (resumable: saved
 * purchases are skipped next time).
 */
@HiltViewModel
class SamsSyncViewModel
  @Inject
  constructor(
    private val receipts: ReceiptRepository,
    private val accounts: AccountRepository,
    private val sessions: AccountSessions,
    private val documents: DocumentReader,
    private val results: SamsSyncResults,
    private val itemInfo: ItemInfoRepository,
    private val clock: Clock,
  ) : ViewModel() {
    private val _state = MutableStateFlow(SamsSyncState())
    val state: StateFlow<SamsSyncState> = _state.asStateFlow()

    private val scripts = Channel<String>(Channel.CONFLATED)
    val scriptFlow = scripts.receiveAsFlow()
    private val navigations = Channel<String>(Channel.CONFLATED)
    val navigationFlow = navigations.receiveAsFlow()

    private var batcher: ImportBatcher? = null
    private var attempt = 1
    private var awaitingPage = false
    private var autoStarted = false
    private var flowStartedAt: Instant? = null
    private var lastMessageAt = 0L
    private var watchdog: Job? = null
    private var lastLive: JsonElement? = null
    private var blockedCount = 0
    private val diagHistory = ArrayDeque<JsonElement>()
    private val logLines = ArrayDeque<String>()

    fun bind(accountId: Long) {
      if (_state.value.accountId == accountId) return
      _state.update { SamsSyncState(accountId = accountId) }
      viewModelScope.launch { _state.update { it.copy(account = accounts.get(accountId)) } }
    }

    /** Must run right after the WebView is created, before it loads anything. */
    fun attachSession(view: WebView) {
      _state.value.accountId?.let { sessions.attach(view, it) }
    }

    /** [probe] is SamsProtocol.PAGE_PROBE's answer on samsclub.com (null elsewhere). */
    fun onPage(
      host: String?,
      probe: String?,
      loaded: Boolean,
    ) {
      _state.update { it.copy(host = host, signedIn = probe == "yes") }
      val s = _state.value
      if (host != SamsProtocol.HOST) return
      if (probe == "yes" && s.phase == SamsPhase.Browsing && !autoStarted) {
        autoStarted = true
        startImport()
        return
      }
      if (loaded && awaitingPage && s.phase is SamsPhase.Importing) injectNext()
    }

    fun onThirdPartyBlocked() {
      blockedCount++
      _state.update { it.copy(thirdPartyBlocked = true) }
    }

    fun dismissNotice() = _state.update { it.copy(thirdPartyBlocked = false) }

    fun startImport() {
      val id = _state.value.accountId ?: return
      if (_state.value.phase is SamsPhase.Importing) return
      attempt = 1
      awaitingPage = false
      lastLive = null
      if (flowStartedAt == null) flowStartedAt = Instant.now(clock)
      batcher =
        ImportBatcher(
          receipts,
          id,
          save = { batch ->
            val parsed = withContext(Dispatchers.Default) { SamsPurchaseParser.parse(batch, LocalDate.now(clock)) }
            receipts.importParsed(parsed, SamsProtocol.SOURCE, id, partial = true)
          },
          onFinished = { itemInfo.recategorizeInBackground() },
        )
      _state.update { it.copy(phase = SamsPhase.Importing(""), received = 0, stalledSeconds = 0) }
      viewModelScope.launch {
        lastMessageAt = 0L
        scripts.send(importerScript())
        startWatchdog()
      }
    }

    private suspend fun importerScript(): String {
      val id = _state.value.accountId ?: AccountEntity.DEFAULT_ID
      val plan = receipts.syncPlan(id, StoreIds.SAMS_CLUB)
      return SamsProtocol.script(documents.asset("sams_receipts.js"), attempt, plan.plan.mode, plan.plan.since, plan.known)
    }

    /** The importer asked for another page: run it again once that page has loaded. */
    private fun injectNext() {
      if (!awaitingPage) return
      awaitingPage = false
      viewModelScope.launch {
        lastMessageAt = System.currentTimeMillis()
        delay(PAGE_SETTLE_MS)
        if (_state.value.phase is SamsPhase.Importing) scripts.send(importerScript())
      }
    }

    /** Cancel: the page stops after the trip it is on; what was read is saved. */
    fun cancel() {
      val phase = _state.value.phase as? SamsPhase.Importing ?: return
      _state.update { it.copy(phase = phase.copy(stopping = true)) }
      viewModelScope.launch {
        scripts.send("window.__ptSamsStop = true;")
        // A page that is not running the importer never answers: end here instead.
        delay(STOP_GRACE_MS)
        if ((_state.value.phase as? SamsPhase.Importing)?.stopping == true) finish(stopped = true, detailFailures = 0)
      }
    }

    fun reset() {
      watchdog?.cancel()
      _state.update { it.copy(phase = SamsPhase.Browsing, stalledSeconds = 0) }
    }

    fun signOut() {
      val id = _state.value.accountId ?: return
      sessions.clear(id)
      autoStarted = true // never auto-import right after signing out
      reset()
    }

    fun onBridgeMessage(raw: String) {
      lastMessageAt = System.currentTimeMillis()
      if (_state.value.stalledSeconds != 0) _state.update { it.copy(stalledSeconds = 0) }
      val msg = SamsProtocol.parse(raw)
      if (msg is BridgeMessage.Diag) {
        diagHistory.addLast(msg.data)
        while (diagHistory.size > MAX_DIAG_RUNS) diagHistory.removeFirst()
        return
      }
      if (msg is BridgeMessage.Live) {
        lastLive = msg.data
        return
      }
      val phase = _state.value.phase as? SamsPhase.Importing ?: return
      when (msg) {
        is BridgeMessage.Progress ->
          if (!phase.stopping) _state.update { it.copy(phase = SamsPhase.Importing(msg.message, msg.step, msg.steps)) }
        is BridgeMessage.Receipts -> {
          _state.update { it.copy(received = it.received + msg.receipts.size) }
          batcher?.let { b -> viewModelScope.launch { b.add(msg.receipts) } }
        }
        is BridgeMessage.History -> {
          val id = _state.value.accountId ?: return
          viewModelScope.launch { accounts.recordHistory(id, msg.oldest.takeIf { it.isNotEmpty() }?.let(LocalDate::parse), msg.complete) }
        }
        is BridgeMessage.Log -> {
          logLines.addLast(msg.message.take(200))
          while (logLines.size > MAX_LOG) logLines.removeFirst()
        }
        is BridgeMessage.Navigate -> {
          if (attempt >= SamsProtocol.MAX_ATTEMPT) return
          attempt++
          awaitingPage = true
          viewModelScope.launch {
            navigations.send(msg.url)
            // A single-page route change may not report a page load: don't wait forever.
            delay(NAVIGATION_FALLBACK_MS)
            injectNext()
          }
        }
        is BridgeMessage.Error -> onError(msg.message)
        is BridgeMessage.Done -> finish(stopped = msg.strategy == "stopped", detailFailures = msg.detailFailures)
        else -> Unit
      }
    }

    private fun onError(message: String) {
      watchdog?.cancel()
      val id = _state.value.accountId ?: return
      val status = SamsProtocol.statusFor(message)
      viewModelScope.launch {
        // Keep what arrived before the stop.
        runCatching { batcher?.finish() }
        batcher = null
        when (status) {
          StoreAccountStatus.NEEDS_YOU -> {
            accounts.recordSync(id, false, "Complete the site's check to continue.", status)
            _state.update { it.copy(phase = SamsPhase.NeedsYou) }
          }
          StoreAccountStatus.NEEDS_SIGN_IN -> {
            accounts.recordSync(id, false, "Sign in to Sam's Club again.", status)
            _state.update { it.copy(phase = SamsPhase.Failed(SamsFailure.SIGNED_OUT)) }
          }
          StoreAccountStatus.SITE_CHANGED -> {
            accounts.recordSync(id, false, "Sam's Club changed its pages.", status)
            _state.update { it.copy(phase = SamsPhase.Failed(SamsFailure.SITE_CHANGED)) }
          }
          else -> {
            accounts.recordSync(id, false, "Sync failed")
            _state.update { it.copy(phase = SamsPhase.Failed(SamsFailure.OTHER, message.take(MAX_DETAIL))) }
          }
        }
      }
    }

    private fun finish(
      stopped: Boolean,
      detailFailures: Int,
    ) {
      watchdog?.cancel()
      val id = _state.value.accountId ?: return
      val b = batcher ?: return
      batcher = null
      _state.update { it.copy(phase = SamsPhase.Importing("", saving = true)) }
      viewModelScope.launch {
        try {
          val summary = b.finish()
          accounts.recordSync(id, true, summary.message, StoreAccountStatus.CONNECTED)
          val result = SamsSyncResult(id, flowStartedAt ?: Instant.now(clock), summary.imported, summary.updated)
          results.publish(result)
          _state.update { it.copy(phase = SamsPhase.Done(summary.imported, summary.updated, stopped, detailFailures), result = result) }
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          _state.update { it.copy(phase = SamsPhase.Failed(SamsFailure.SAVE, e.message?.take(MAX_DETAIL).orEmpty())) }
        }
      }
    }

    private fun startWatchdog() {
      watchdog?.cancel()
      val started = System.currentTimeMillis()
      watchdog =
        viewModelScope.launch {
          while (_state.value.phase is SamsPhase.Importing) {
            delay(WATCHDOG_TICK_MS)
            val silent = System.currentTimeMillis() - (if (lastMessageAt == 0L) started else lastMessageAt)
            val stalled = if (silent >= STALL_WARNING_MS) (silent / 1000).toInt() else 0
            if (stalled != _state.value.stalledSeconds) _state.update { it.copy(stalledSeconds = stalled) }
            val limit = if (lastMessageAt == 0L) FIRST_MESSAGE_TIMEOUT_MS else INACTIVITY_TIMEOUT_MS
            if (silent > limit && (_state.value.phase as? SamsPhase.Importing)?.saving != true) {
              if (_state.value.received > 0) {
                finish(stopped = true, detailFailures = 0)
              } else {
                _state.update { it.copy(phase = SamsPhase.Failed(SamsFailure.NO_RESPONSE)) }
              }
              break
            }
          }
        }
    }

    /**
     * Privacy-safe diagnostics: the importer's strategy trail, paths, request variable names, JSON
     * key shapes (keys only), counts, scrubbed errors and log lines, whether a human check was seen.
     * Never names, addresses, membership numbers, barcodes, order ids or item lists.
     */
    fun diagnostics(
      appVersion: String,
      webViewVersion: String,
      features: Map<String, Boolean>,
    ): String {
      val s = _state.value
      val last = diagHistory.lastOrNull()
      return buildJsonObject {
        put("store", JsonPrimitive(StoreIds.SAMS_CLUB))
        put("app", JsonPrimitive(appVersion))
        put("webView", JsonPrimitive(webViewVersion))
        put("android", JsonPrimitive(android.os.Build.VERSION.SDK_INT))
        put("features", JsonObject(features.mapValues { JsonPrimitive(it.value) }))
        put("phase", JsonPrimitive(s.phase.javaClass.simpleName))
        put("isolatedSessions", JsonPrimitive(sessions.isolated))
        put("onSamsHost", JsonPrimitive(s.onSamsHost))
        put("pageLooksSignedIn", JsonPrimitive(s.signedIn))
        put("thirdPartySignInBlocked", JsonPrimitive(blockedCount))
        put("tripsReceived", JsonPrimitive(s.received))
        put("tripsSaved", JsonPrimitive(batcher?.saved ?: (s.result?.let { it.imported + it.updated } ?: 0)))
        put("challengeSeen", JsonPrimitive(s.phase == SamsPhase.NeedsYou || diagHistory.any { ((it as? JsonObject)?.get("challenge") as? JsonPrimitive)?.content == "true" }))
        put("importerState", JsonPrimitive(importerState()))
        lastLive?.let { put("importerLive", it) }
        put("importer", last ?: JsonPrimitive("none yet"))
        if (diagHistory.size > 1) put("importerEarlierRuns", JsonArray(diagHistory.toList().dropLast(1)))
        put("log", JsonArray(logLines.map { JsonPrimitive(it) }))
      }.toString()
    }

    private fun importerState(): String =
      when (val p = _state.value.phase) {
        is SamsPhase.Importing -> {
          val silent = ((System.currentTimeMillis() - lastMessageAt) / 1000).coerceAtLeast(0)
          if (lastMessageAt != 0L && silent * 1000 >= STALL_WARNING_MS) "stalled (no progress for ${silent}s)" else "running"
        }
        is SamsPhase.Done -> "finished"
        SamsPhase.NeedsYou -> "needs you (human check)"
        is SamsPhase.Failed -> "failed: ${p.reason}"
        SamsPhase.Browsing -> if (lastLive != null) "finished" else "not started"
      }

    override fun onCleared() {
      watchdog?.cancel()
    }

    private companion object {
      const val PAGE_SETTLE_MS = 2_500L
      const val NAVIGATION_FALLBACK_MS = 8_000L
      const val STOP_GRACE_MS = 15_000L
      const val WATCHDOG_TICK_MS = 2_000L
      const val FIRST_MESSAGE_TIMEOUT_MS = 20_000L
      const val INACTIVITY_TIMEOUT_MS = 180_000L
      const val STALL_WARNING_MS = 60_000L
      const val MAX_DIAG_RUNS = 4
      const val MAX_LOG = 20
      const val MAX_DETAIL = 200
    }
  }
