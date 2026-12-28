package com.revanthmukka.pricetrack.ui.sync

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.ReceiptSources
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AccountSessions
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.CostcoSyncRoute
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import javax.inject.Inject

sealed interface SyncPhase {
  data object Browsing : SyncPhase

  data class Importing(
    val message: String,
    val progress: Float?,
  ) : SyncPhase

  data class Done(
    val message: String,
  ) : SyncPhase

  data class Failed(
    val message: String,
  ) : SyncPhase
}

data class CostcoSyncState(
  val signedIn: Boolean = false,
  val onCostcoHost: Boolean = false,
  val phase: SyncPhase = SyncPhase.Browsing,
  val received: Int = 0,
  val log: List<String> = emptyList(),
  val hasRawExport: Boolean = false,
  /** Account whose costco.com session is shown (null while loading). */
  val account: AccountEntity? = null,
  /** Accounts to sync in this run ("Sync all accounts" walks through every one). */
  val queue: List<AccountEntity> = emptyList(),
  val queueIndex: Int = 0,
  val accountCount: Int = 1,
  /** False on WebView builds without Multi-Profile: one shared session, sign in again per account. */
  val isolatedSessions: Boolean = true,
  val sessionWasReset: Boolean = false,
  val results: List<String> = emptyList(),
  /** Seconds without any progress from the page while importing (a warning shows from 60). */
  val stalledSeconds: Int = 0,
) {
  val syncingAll: Boolean get() = queue.size > 1
  val hasNext: Boolean get() = queueIndex < queue.lastIndex
}

@HiltViewModel
class CostcoSyncViewModel
  @Inject
  constructor(
    private val receipts: ReceiptRepository,
    private val settings: SettingsRepository,
    private val documents: DocumentReader,
    private val accounts: AccountRepository,
    private val sessions: AccountSessions,
    savedState: SavedStateHandle,
    private val itemInfo: com.revanthmukka.pricetrack.data.repo.ItemInfoRepository,
    private val refreshCoordinator: RefreshCoordinator,
  ) : ViewModel() {
    private val _state = MutableStateFlow(CostcoSyncState(isolatedSessions = sessions.isolated))
    val state: StateFlow<CostcoSyncState> = _state
    private val route = savedState.toRoute<CostcoSyncRoute>()
    private val autoAttempted = HashSet<Long>()

    /** Item catalog facts (coverage, category sources, unmapped Costco.com paths) for Copy diagnostics. */
    @Volatile private var catalog: kotlinx.serialization.json.JsonElement? = null

    private fun refreshCatalog() {
      viewModelScope.launch { catalog = runCatching { toJson(itemInfo.diagnostics()) }.getOrNull() }
    }

    private fun toJson(value: Any?): kotlinx.serialization.json.JsonElement =
      when (value) {
        null -> kotlinx.serialization.json.JsonNull
        is Number -> JsonPrimitive(value)
        is Boolean -> JsonPrimitive(value)
        is Map<*, *> -> kotlinx.serialization.json.JsonObject(value.entries.associate { it.key.toString() to toJson(it.value) })
        is Collection<*> -> kotlinx.serialization.json.JsonArray(value.map(::toJson))
        else -> JsonPrimitive(value.toString())
      }

    /** Store account shown as "Syncing" on the Stores tab while this screen imports. */
    private var syncingId: Long? = null

    override fun onCleared() {
      syncingId?.let { accounts.markSyncing(it, false) }
    }

    init {
      refreshCatalog()
      viewModelScope.launch {
        _state.collect { st ->
          val now = st.account?.id?.takeIf { st.phase is SyncPhase.Importing }
          if (now != syncingId) {
            syncingId?.let { accounts.markSyncing(it, false) }
            now?.let { accounts.markSyncing(it, true) }
            syncingId = now
          }
        }
      }
      viewModelScope.launch {
        val everyone = accounts.all()
        // Only members whose card is a Costco card have a Costco sign-in.
        val all = everyone.filter { it.store == StoreIds.COSTCO }.ifEmpty { everyone }
        val queue =
          if (route.all) {
            all
          } else {
            listOfNotNull(everyone.firstOrNull { it.id == route.accountId } ?: all.firstOrNull())
          }
        _state.update { it.copy(queue = queue, queueIndex = 0, account = queue.firstOrNull(), accountCount = all.size) }
      }
    }

    /** Attaches a freshly created WebView to the current account's isolated session. */
    fun attachSession(view: android.webkit.WebView) {
      val account = _state.value.account ?: return
      val reset = sessions.attach(view, account.id)
      if (reset) _state.update { it.copy(sessionWasReset = true) }
    }

    /** Moves "Sync all accounts" on to the next account (also used to skip a failing one). */
    fun nextAccount() {
      val s = _state.value
      if (!s.hasNext) return
      watchdog?.cancel()
      collected.clear()
      batcher = null
      lastExport = null
      retryAfterNavigation = false
      val next = s.queue[s.queueIndex + 1]
      _state.update {
        it.copy(
          queueIndex = s.queueIndex + 1,
          account = next,
          phase = SyncPhase.Browsing,
          received = 0,
          log = emptyList(),
          hasRawExport = false,
          signedIn = false,
          onCostcoHost = false,
        )
      }
    }

    /** One-shot requests for the WebView (evaluate the importer script). */
    private val scripts = Channel<String>(Channel.CONFLATED)
    val scriptFlow = scripts.receiveAsFlow()

    /** One-shot navigation requests (open Orders & Purchases so the site makes its own API call). */
    private val navigations = Channel<String>(Channel.CONFLATED)
    val navigationFlow = navigations.receiveAsFlow()

    private var retryAfterNavigation = false
    private var lastRefunds: com.revanthmukka.pricetrack.data.repo.RefundDiagnostics? = null

    /** Diagnostics of every importer run in this import (attempt 1 before navigating, attempt 2 after). */
    private val diagHistory = ArrayDeque<JsonElement>()
    private var lastStrategy: String? = null
    private val logLines = ArrayDeque<String>()

    private val collected = mutableListOf<JsonElement>()

    /** Saves the sync in batches as it arrives, so a long full-history import can resume. */
    private var batcher: ImportBatcher? = null
    private var lastHistory: kotlinx.serialization.json.JsonObject? = null
    private var lastLive: JsonElement? = null
    private var lastSaved = 0
    private var lastExport: String? = null
    private var lastMessageAt = 0L
    private var watchdog: Job? = null

    /** [pageLoaded] is true for real page loads / history changes, false for the periodic session probe. */
    fun onPage(
      host: String?,
      signedIn: Boolean,
      pageLoaded: Boolean = false,
      confident: Boolean = false,
    ) {
      _state.update { it.copy(onCostcoHost = host == BridgeProtocol.ALLOWED_HOST, signedIn = signedIn) }
      // A still-valid session imports without a prompt (once per account per visit), but only when the
      // page positively looks signed in; a half-loaded page or the sign-in form never auto-imports.
      val account = _state.value.account
      if (account != null &&
        confident &&
        host == BridgeProtocol.ALLOWED_HOST &&
        _state.value.phase == SyncPhase.Browsing &&
        autoAttempted.add(account.id)
      ) {
        startImport()
        return
      }
      if (pageLoaded && retryAfterNavigation && host == BridgeProtocol.ALLOWED_HOST && _state.value.phase is SyncPhase.Importing) {
        injectAttempt2()
      }
    }

    /** Runs the importer again on the Orders page (after a page load, or a fallback timer for hash-only navigation). */
    private fun injectAttempt2() {
      if (!retryAfterNavigation) return
      retryAfterNavigation = false
      viewModelScope.launch {
        lastMessageAt = System.currentTimeMillis()
        delay(NAVIGATION_SETTLE_MS) // let the Orders page start its own API calls
        scripts.send(importerScript(attempt = 2))
      }
    }

    fun signOutCurrent() {
      val id = _state.value.account?.id ?: return
      sessions.clear(id)
      autoAttempted.remove(id)
    }

    fun startImport() {
      val phase = _state.value.phase
      if (phase is SyncPhase.Importing || _state.value.account == null) return
      viewModelScope.launch {
        collected.clear()
        retryAfterNavigation = false
        diagHistory.clear()
        lastStrategy = null
        lastLive = null
        _state.update { it.copy(phase = SyncPhase.Importing("Finding receipts…", null), received = 0, log = emptyList(), stalledSeconds = 0) }
        batcher = ImportBatcher(receipts, _state.value.account?.id ?: AccountEntity.DEFAULT_ID) { itemInfo.recategorizeInBackground() }
        lastMessageAt = 0L
        scripts.send(importerScript(attempt = 1))
        startWatchdog()
      }
    }

    /** The importer for this member: the whole history the first time, then since the last receipt. */
    private suspend fun importerScript(attempt: Int): String {
      val template = documents.asset("costco_receipts.js")
      val plan = receipts.syncPlan(_state.value.account?.id ?: AccountEntity.DEFAULT_ID)
      return BridgeProtocol.script(template, settings.current().receiptLookbackMonths, attempt, plan.plan.mode, plan.plan.since, plan.known)
    }

    /** Never leave the user staring at a spinner if the page stops answering. */
    private fun startWatchdog() {
      watchdog?.cancel()
      val started = System.currentTimeMillis()
      watchdog =
        viewModelScope.launch {
          while (_state.value.phase is SyncPhase.Importing) {
            delay(WATCHDOG_TICK_MS)
            val now = System.currentTimeMillis()
            val silentFor = now - (if (lastMessageAt == 0L) started else lastMessageAt)
            val stalled = if (silentFor >= STALL_WARNING_MS) (silentFor / 1000).toInt() else 0
            if (stalled != _state.value.stalledSeconds) _state.update { it.copy(stalledSeconds = stalled) }
            val limit = if (lastMessageAt == 0L) FIRST_MESSAGE_TIMEOUT_MS else INACTIVITY_TIMEOUT_MS
            if (_state.value.phase is SyncPhase.Importing && silentFor > limit && lastExport == null) {
              if (collected.isNotEmpty()) {
                finish("The Costco page stopped responding.")
              } else {
                _state.update {
                  it.copy(
                    phase =
                      SyncPhase.Failed(
                        "The Costco page didn't respond. Make sure you're on www.costco.com and signed in, then try again.",
                      ),
                  )
                }
              }
              break
            }
          }
        }
    }

    /** "Stop, continue later": the page stops after the receipt it's on; what was read is saved. */
    fun stopImport() {
      if (_state.value.phase !is SyncPhase.Importing) return
      _state.update { it.copy(phase = SyncPhase.Importing("Stopping…", null)) }
      viewModelScope.launch { scripts.send("window.__cpwStop = true;") }
    }

    /** "Retry" on the stalled warning: start the import again (what was saved stays and is skipped). */
    fun retryImport() {
      watchdog?.cancel()
      viewModelScope.launch {
        batcher?.finish()
        batcher = null
        _state.update { it.copy(phase = SyncPhase.Browsing, stalledSeconds = 0) }
        startImport()
      }
    }

    fun onBridgeMessage(raw: String) {
      lastMessageAt = System.currentTimeMillis()
      if (_state.value.stalledSeconds != 0) _state.update { it.copy(stalledSeconds = 0) }
      val parsed = BridgeProtocol.parse(raw)
      // A client-side route to the Orders page counts as that page loading.
      if (parsed is BridgeMessage.Route) {
        if (_state.value.phase is SyncPhase.Importing) injectAttempt2()
        return
      }
      // After the import ended (stopped, done or failed), late page messages change nothing but diagnostics.
      if (_state.value.phase !is SyncPhase.Importing && parsed !is BridgeMessage.Diag) return
      when (val msg = parsed) {
        null -> Unit
        is BridgeMessage.Progress ->
          _state.update {
            it.copy(phase = SyncPhase.Importing(msg.message, if (msg.steps > 0) msg.step.toFloat() / msg.steps else null))
          }
        is BridgeMessage.Receipts -> {
          collected += msg.receipts
          _state.update { it.copy(received = collected.size) }
          batcher?.let { b -> viewModelScope.launch { b.add(msg.receipts) } }
        }
        is BridgeMessage.History -> {
          val id = _state.value.account?.id
          if (id != null) viewModelScope.launch { accounts.recordHistory(id, msg.oldest.takeIf { it.isNotEmpty() }?.let(java.time.LocalDate::parse), msg.complete) }
        }
        is BridgeMessage.Log -> {
          logLines.addLast(msg.message.take(200))
          while (logLines.size > 20) logLines.removeFirst()
          _state.update { it.copy(log = (it.log + msg.message).takeLast(20)) }
        }
        is BridgeMessage.Diag -> {
          diagHistory.addLast(msg.data)
          while (diagHistory.size > MAX_DIAG_RUNS) diagHistory.removeFirst()
        }
        is BridgeMessage.Live -> lastLive = msg.data
        is BridgeMessage.Route -> Unit
        is BridgeMessage.Account -> {
          val id = _state.value.account?.id
          if (id != null) viewModelScope.launch { accounts.learnMembershipNumber(id, msg.membershipNumber) }
        }
        is BridgeMessage.Navigate -> {
          retryAfterNavigation = true
          _state.update { it.copy(phase = SyncPhase.Importing("Opening your Costco orders…", null)) }
          viewModelScope.launch {
            navigations.send(msg.url)
            // A hash-only change inside costco.com/myaccount may not report a page load; don't wait forever.
            delay(NAVIGATION_FALLBACK_MS)
            if (_state.value.phase is SyncPhase.Importing) injectAttempt2()
          }
        }
        is BridgeMessage.Error -> {
          // Never silent: the member's sync status shows the failure on Home too.
          val status = BridgeProtocol.statusFor(msg.message)
          _state.value.account?.let { a -> viewModelScope.launch { accounts.recordSync(a.id, false, "Sync failed", status) } }
          // Keep whatever arrived before the failure so the user does not lose it.
          if (collected.isNotEmpty()) {
            finish(BridgeProtocol.friendlyError(msg.message))
          } else {
            _state.update { it.copy(phase = SyncPhase.Failed(BridgeProtocol.friendlyError(msg.message))) }
          }
        }
        is BridgeMessage.Done -> {
          lastStrategy = msg.strategy.ifBlank { null }
          finish(null, msg.detailFailures)
        }
      }
    }

    private fun finish(
      errorNote: String?,
      detailFailures: Int = 0,
    ) {
      watchdog?.cancel()
      val payload = BridgeProtocol.wrap(BridgeProtocol.preferDetailed(collected.toList()))
      lastExport = payload
      _state.update { it.copy(phase = SyncPhase.Importing("Saving receipts…", 1f), hasRawExport = true) }
      viewModelScope.launch {
        try {
          val account = _state.value.account
          val accountId = account?.id ?: AccountEntity.DEFAULT_ID
          val summary = batcher?.finish() ?: receipts.importJson(payload, ReceiptSources.COSTCO_SYNC, accountId)
          lastSaved = summary.imported + summary.updated
          batcher = null
          lastHistory = historyDiagnostics(accountId, detailFailures)
          lastRefunds = summary.refundDiagnostics
          val extra =
            buildString {
              if (detailFailures > 0) append(" $detailFailures receipt(s) had no item details.")
              if (errorNote != null) append(" Stopped early: ").append(errorNote)
            }
          val stopped = if (lastStrategy == "stopped") " Stopped; the rest continues next sync." else ""
          val message = summary.message + extra + stopped
          accounts.recordSync(accountId, errorNote == null, message)
          val line = "${account?.label ?: "Member"}: $message"
          _state.update { it.copy(phase = SyncPhase.Done(message), results = it.results + line) }
          if (_state.value.hasNext) {
            delay(NEXT_ACCOUNT_DELAY_MS)
            nextAccount()
          }
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          _state.update { it.copy(phase = SyncPhase.Failed("Couldn't read the receipts Costco returned: ${e.message?.take(200)}")) }
        }
      }
    }

    fun reset() {
      watchdog?.cancel()
      lastExport = null
      _state.update { it.copy(phase = SyncPhase.Browsing, hasRawExport = false) }
    }

    /** The alternative when the costco.com import fails: a receipts .json file saved elsewhere. */
    fun importReceiptsFile(uri: Uri) {
      if (_state.value.phase is SyncPhase.Importing) return
      watchdog?.cancel()
      _state.update { it.copy(phase = SyncPhase.Importing("Importing the receipts file…", null)) }
      viewModelScope.launch {
        try {
          val text = documents.readText(uri)
          val accountId = _state.value.account?.id ?: AccountEntity.DEFAULT_ID
          val summary = receipts.importJson(text, ReceiptSources.JSON_IMPORT, accountId)
          val warning = summary.warnings.firstOrNull()?.let { " $it" }.orEmpty()
          _state.update { it.copy(phase = SyncPhase.Done(summary.message + warning)) }
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          _state.update { it.copy(phase = SyncPhase.Failed("Couldn't import that file: ${e.message?.take(200) ?: e.javaClass.simpleName}")) }
        }
      }
    }

    /**
     * Privacy-safe diagnostics for bug reports: storage key names (no values), which token key was used,
     * the full strategy trail of every importer run (attempt 1 and, after opening Orders & Purchases,
     * attempt 2), HTTP codes, gateway error descriptions (first 500 chars, numbers and emails masked),
     * our request's variable names and date format, the site's captured operation names, variable
     * names, date formats and header names, GraphQL error snippets, app and WebView versions.
     * Never tokens, cookies, emails, names or membership numbers.
     */
    fun diagnostics(
      appVersion: String,
      webViewVersion: String,
      features: Map<String, Boolean>,
    ): String =
      kotlinx.serialization.json
        .buildJsonObject {
          put("app", JsonPrimitive(appVersion))
          put("webView", JsonPrimitive(webViewVersion))
          put("android", JsonPrimitive(android.os.Build.VERSION.SDK_INT))
          put("features", kotlinx.serialization.json.JsonObject(features.mapValues { JsonPrimitive(it.value) }))
          put("phase", JsonPrimitive(_state.value.phase.javaClass.simpleName))
          put("isolatedSessions", JsonPrimitive(_state.value.isolatedSessions))
          put("accounts", JsonPrimitive(_state.value.accountCount))
          put("onCostcoHost", JsonPrimitive(_state.value.onCostcoHost))
          put("pageLooksSignedIn", JsonPrimitive(_state.value.signedIn))
          put("receiptsReceived", JsonPrimitive(_state.value.received))
          put("receiptsSaved", JsonPrimitive(batcher?.saved ?: lastSaved))
          put("importerState", JsonPrimitive(importerState()))
          lastLive?.let { put("importerLive", it) }
          put("importer", diagHistory.lastOrNull() ?: JsonPrimitive("none yet (run Import receipts first)"))
          if (diagHistory.size > 1) put("importerEarlierRuns", kotlinx.serialization.json.JsonArray(diagHistory.toList().dropLast(1)))
          lastStrategy?.let { put("importStrategy", JsonPrimitive(it)) }
          lastHistory?.let { put("history", it) }
          lastRefunds?.let { r ->
            put(
              "refunds",
              buildJsonObject {
                put("documentTypes", kotlinx.serialization.json.JsonObject(r.documentTypes.mapValues { JsonPrimitive(it.value) }))
                put("negativeLines", JsonPrimitive(r.negativeLines))
                put(
                  "lines",
                  kotlinx.serialization.json.JsonArray(
                    r.lines.map { l ->
                      buildJsonObject {
                        put("item", JsonPrimitive("…" + l.itemTail))
                        put("amountCents", JsonPrimitive(l.amountCents))
                        put("qty", JsonPrimitive(l.qty))
                        put("keywords", JsonPrimitive(l.keywords))
                        put("result", JsonPrimitive(l.result))
                        put("reason", JsonPrimitive(l.reason))
                        put("openSuggestion", JsonPrimitive(l.openSuggestion))
                      }
                    },
                  ),
                )
              },
            )
          }
          catalog?.let { put("catalog", it) }
          put("refreshSteps", kotlinx.serialization.json.JsonArray(refreshCoordinator.steps.lines().map { JsonPrimitive(it) }))
          put("log", kotlinx.serialization.json.JsonArray(logLines.map { JsonPrimitive(it) }))
        }.toString()

    /** running, finished, failed, or "stalled (no progress for Ns)". */
    private fun importerState(): String =
      when (val p = _state.value.phase) {
        is SyncPhase.Importing -> {
          val silent = ((System.currentTimeMillis() - lastMessageAt) / 1000).coerceAtLeast(0)
          if (lastMessageAt != 0L && silent * 1000 >= STALL_WARNING_MS) "stalled (no progress for ${silent}s)" else "running"
        }
        is SyncPhase.Done -> "finished"
        is SyncPhase.Failed -> "failed: " + p.message.take(120)
        SyncPhase.Browsing -> if (lastLive != null) "finished" else "not started"
      }

    /** Full-history diagnostics, counts only: oldest date, receipts per year, with details, failed details. */
    private suspend fun historyDiagnostics(
      accountId: Long,
      detailFailures: Int,
    ): kotlinx.serialization.json.JsonObject {
      val account = accounts.all().firstOrNull { it.id == accountId }
      val years = receipts.yearStats(accountId)
      return buildJsonObject {
        put("oldest", JsonPrimitive(account?.historyFrom?.toString() ?: years.firstOrNull()?.year ?: "none"))
        put("complete", JsonPrimitive(account?.historyComplete == true))
        put("receiptsPerYear", kotlinx.serialization.json.JsonObject(years.associate { it.year to JsonPrimitive(it.count) }))
        put("withDetails", JsonPrimitive(years.sumOf { it.withDetails }))
        put("withoutDetails", JsonPrimitive(years.sumOf { it.count - it.withDetails }))
        put("detailFailuresLastSync", JsonPrimitive(detailFailures))
      }
    }

    private companion object {
      const val NAVIGATION_SETTLE_MS = 2_500L
      const val NAVIGATION_FALLBACK_MS = 8_000L
      const val NEXT_ACCOUNT_DELAY_MS = 1_500L
      const val WATCHDOG_TICK_MS = 2_000L
      const val FIRST_MESSAGE_TIMEOUT_MS = 20_000L
      const val INACTIVITY_TIMEOUT_MS = 180_000L
      const val STALL_WARNING_MS = 60_000L
      const val MAX_DIAG_RUNS = 4
    }

    /** Saves the raw JSON from the last sync (handy when Costco changes its format). */
    fun saveRawExport(uri: Uri) {
      val text = lastExport ?: return
      viewModelScope.launch { runCatching { documents.writeText(uri, text) } }
    }
  }
