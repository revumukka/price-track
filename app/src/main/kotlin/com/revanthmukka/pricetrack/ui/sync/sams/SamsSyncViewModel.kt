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

enum class SamsFailure { SIGNED_OUT, SITE_CHANGED, NO_RESPONSE, NOT_STARTED, SAVE, OTHER }

/** A script for the page; [tag] names it in diagnostics with its evaluateJavascript result. */
data class SamsScript(
  val js: String,
  val tag: String,
)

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
  val onSamsHost: Boolean get() = SamsProtocol.isSamsHost(host)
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
    private val lookupStore: com.revanthmukka.pricetrack.ui.prices.SamsLookupStore,
    private val ocr: com.revanthmukka.pricetrack.data.ocr.CouponOcr,
  ) : ViewModel() {
    /** Trips whose order page the screen should photograph for OCR (no receipt file was found). */
    private val renders = Channel<String>(Channel.BUFFERED)
    val renderFlow = renders.receiveAsFlow()
    private val ocrResults = ArrayDeque<JsonElement>()

    private val _state = MutableStateFlow(SamsSyncState())
    val state: StateFlow<SamsSyncState> = _state.asStateFlow()

    private val scripts = Channel<SamsScript>(Channel.CONFLATED)
    val scriptFlow = scripts.receiveAsFlow()
    private val navigations = Channel<String>(Channel.CONFLATED)
    val navigationFlow = navigations.receiveAsFlow()

    private var batcher: ImportBatcher? = null
    private var attempt = 1
    private var injectJob: Job? = null
    private var injections = 0
    private var injectedAt = 0L
    private var heardSinceInject = false
    private var importStartedAt = 0L
    private var navTarget: String? = null
    private var pageEventSinceNav = true
    private var autoRetried = false
    private var lastBridgeType = ""
    private var lastPasswordField = false
    private val pageEvents = ArrayDeque<JsonElement>()
    private val injectLog = ArrayDeque<JsonElement>()
    private var autoStarted = false
    private var flowStartedAt: Instant? = null
    private var lastMessageAt = 0L
    private var watchdog: Job? = null
    private var lastLive: JsonElement? = null
    private var lastSummary: com.revanthmukka.pricetrack.data.repo.ImportSummary? = null
    private var importState = "{}"
    private var pendingCount = 0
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

    /** [probe] is SamsProtocol.PAGE_PROBE's raw answer ("state|bridge|password") on samsclub.com, null elsewhere. */
    fun onPage(
      host: String?,
      path: String?,
      probe: String?,
      loaded: Boolean,
    ) {
      val parts = probe?.split('|').orEmpty()
      val state = parts.getOrNull(0)
      parts.getOrNull(1)?.let { lastBridgeType = it }
      parts.getOrNull(2)?.let { lastPasswordField = it == "true" }
      _state.update { it.copy(host = host, signedIn = state == "yes") }
      if (!SamsProtocol.isSamsHost(host)) return
      if (loaded) pageEvent("load", path)
      val s = _state.value
      when {
        state == "yes" && s.phase == SamsPhase.Browsing && !autoStarted -> {
          autoStarted = true
          startImport()
        }
        // After a human check: one automatic retry once a loaded page no longer shows it, never more.
        loaded && s.phase == SamsPhase.NeedsYou && state != null && state != "challenge" && !autoRetried -> {
          autoRetried = true
          startImport()
        }
        loaded && s.phase is SamsPhase.Importing && attempt >= 2 -> scheduleInject("load")
      }
    }

    private fun pageEvent(
      kind: String,
      path: String?,
    ) {
      pageEventSinceNav = true
      pageEvents.addLast(event(kind, SamsProtocol.scrubPath(path)))
      while (pageEvents.size > MAX_EVENTS) pageEvents.removeFirst()
    }

    private fun event(
      kind: String,
      detail: String,
    ): JsonElement =
      buildJsonObject {
        put("e", JsonPrimitive(kind))
        put("d", JsonPrimitive(detail))
        put("tMs", JsonPrimitive(if (importStartedAt == 0L) 0L else System.currentTimeMillis() - importStartedAt))
      }

    /** evaluateJavascript's answer for a script: "ok" when the importer ran, else what came back. */
    fun onInjectResult(
      tag: String,
      result: String?,
    ) {
      injectLog.addLast(event("result:$tag", if (result?.contains(INJECT_MARK) == true) "ok" else (result ?: "null").take(40)))
      while (injectLog.size > MAX_EVENTS) injectLog.removeFirst()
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
      injections = 0
      navTarget = null
      pageEventSinceNav = true
      importStartedAt = System.currentTimeMillis()
      importState = "{}"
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
      lastMessageAt = 0L
      viewModelScope.launch {
        // An older version could mark the history complete after only the default view: read it all once more.
        if (lookupStore.historyVersion(id) < HISTORY_VERSION) {
          accounts.resetHistory(id)
          lookupStore.setHistoryVersion(id, HISTORY_VERSION)
        }
        importState = pendingState(id)
        inject("start")
      }
      startWatchdog()
    }

    private suspend fun importerScript(): String {
      val id = _state.value.accountId ?: AccountEntity.DEFAULT_ID
      val plan = receipts.syncPlan(id, StoreIds.SAMS_CLUB)
      return SamsProtocol.script(documents.asset("sams_receipts.js"), attempt, plan.plan.mode, plan.plan.since, plan.known, importState)
    }

    /**
     * Trips of this account whose lines still wait for prices, for the importer to open on every sync
     * (incremental too). Each sync counts one attempt per trip; after [SamsLookupStore.MAX_DETAIL_ATTEMPTS]
     * the trip is marked "Prices unavailable" and left alone.
     */
    private suspend fun pendingState(accountId: Long): String {
      val pending = receipts.pendingPriceBarcodes(accountId, StoreIds.SAMS_CLUB)
      // Trips that got their prices: forget their attempts.
      (lookupStore.triedBarcodes() - pending.toSet()).forEach {
        lookupStore.setDetailAttempts(it, 0)
        lookupStore.setUnavailable(it, false)
      }
      val entries =
        pending.take(MAX_PENDING).mapNotNull { barcode ->
          val tries = lookupStore.detailAttempts(barcode)
          if (tries >= com.revanthmukka.pricetrack.ui.prices.SamsLookupStore.MAX_DETAIL_ATTEMPTS) {
            lookupStore.setUnavailable(barcode, true)
            return@mapNotNull null
          }
          lookupStore.setDetailAttempts(barcode, tries + 1)
          val ids = lookupStore.ids(barcode).ifEmpty { mapOf("displayId" to barcode) }
          buildJsonObject {
            put("id", JsonPrimitive(barcode))
            put("ids", JsonObject(ids.mapValues { JsonPrimitive(it.value) }))
            put("tries", JsonPrimitive(tries + 1))
          }
        }
      pendingCount = entries.size
      return if (entries.isEmpty()) "{}" else buildJsonObject { put("pending", JsonArray(entries)) }.toString()
    }

    /** The screen photographed the order page for [trip] (PNG bytes, kept only in memory). */

    /** The screen finished drawing the order page for [trip]: the page may move on now. */
    fun onRenderDrawn(
      trip: String,
      tiles: Int,
    ) {
      viewModelScope.launch {
        scripts.send(SamsScript("window.__ptSamsRenderDone=window.__ptSamsRenderDone||{};window.__ptSamsRenderDone[${JsonPrimitive(trip)}]=${tiles.coerceAtLeast(1)};", "renderDone"))
      }
    }

    /** PNG tiles of the order page (top to bottom, memory only): OCR each, merge the text, parse. */
    fun onRenderedTiles(
      trip: String,
      pngs: List<ByteArray>,
    ) {
      if (pngs.isEmpty()) {
        ocrDiag(trip, "page-render", 0, 0, false, "no image")
        return
      }
      viewModelScope.launch {
        val texts = pngs.mapNotNull { png -> runCatching { ocr.recognize(png) }.getOrNull()?.fullText }
        val text = withContext(Dispatchers.Default) { com.revanthmukka.pricetrack.domain.receipt.OcrTiles.merge(texts) }
        importScan(trip, text, "page-render", tiles = pngs.size, ocrPrices = true)
      }
    }

    /** A receipt image the page found: OCR, then parse (receipt layout, else order-page layout). */
    private fun readReceipt(
      trip: String,
      bytes: ByteArray,
      kind: String,
    ) {
      viewModelScope.launch {
        val text = runCatching { ocr.recognize(bytes) }.getOrNull()?.fullText
        if (text == null) {
          ocrDiag(trip, kind, 0, 0, false, "no text")
          return@launch
        }
        importScan(trip, text, kind, tiles = 1, ocrPrices = true)
      }
    }

    /** The order page's own text (no OCR): parsed here, the answer goes back to the page. */
    private fun readPageText(
      trip: String,
      text: String,
    ) {
      viewModelScope.launch {
        val lines = importScan(trip, text, "page-text", tiles = 0, ocrPrices = false)
        scripts.send(
          SamsScript(
            "window.__ptSamsTextResult=window.__ptSamsTextResult||{};window.__ptSamsTextResult[${JsonPrimitive(trip)}]={lines:${lines.first},sum:${lines.second}};",
            "textResult",
          ),
        )
      }
    }

    /**
     * Parses [text] (order-page layout or receipt layout, whichever reads more lines) off the main
     * thread and merges the prices into the saved trip's $0 lines. Returns lines read and whether
     * they add up to the total.
     */
    private suspend fun importScan(
      trip: String,
      text: String,
      kind: String,
      tiles: Int,
      ocrPrices: Boolean,
    ): Pair<Int, Boolean> {
      val accountId = _state.value.accountId ?: return 0 to false
      if (trip.length < MIN_BARCODE) return 0 to false
      val scan =
        withContext(Dispatchers.Default) {
          val page = com.revanthmukka.pricetrack.domain.receipt.SamsOrderPageText.parse(text)
          val receiptLayout = com.revanthmukka.pricetrack.domain.receipt.SamsReceiptText.parse(text)
          if (receiptLayout.items.size > page.items.size) receiptLayout else page
        }
      if (scan.items.isEmpty()) {
        ocrDiag(trip, kind, 0, 0, false, "no item lines", tiles)
        return 0 to false
      }
      val receipt =
        com.revanthmukka.pricetrack.domain.ParsedReceipt(
          barcode = trip,
          purchaseDate = LocalDate.now(clock),
          warehouseName = "",
          warehouseNumber = "",
          channel = "warehouse",
          subtotalCents = scan.subtotalCents,
          totalCents = null,
          items = scan.items,
          warnings = emptyList(),
          store = StoreIds.SAMS_CLUB,
        )
      val summary =
        runCatching {
          receipts.importParsed(com.revanthmukka.pricetrack.domain.ReceiptParseResult(listOf(receipt), emptyList()), SamsProtocol.SOURCE, accountId, partial = true)
        }.getOrNull()
      // Page text is exact; OCR can misread, so those trips say so (and when lines don't add up).
      if (ocrPrices || !scan.sumMatches) lookupStore.setOcrFlag(trip, checkPrices = !scan.sumMatches)
      ocrDiag(trip, kind, scan.linesParsed, summary?.updated ?: 0, scan.sumMatches, if ((summary?.imported ?: 0) > 0) "new trip" else "", tiles)
      return scan.linesParsed to scan.sumMatches
    }

    private fun ocrDiag(
      trip: String,
      kind: String,
      lines: Int,
      merged: Int,
      sumMatches: Boolean,
      note: String,
      tiles: Int = 0,
    ) {
      ocrResults.addLast(
        buildJsonObject {
          put("trip", JsonPrimitive("…" + trip.takeLast(3)))
          put("asset", JsonPrimitive(kind))
          put("ocrTiles", JsonPrimitive(tiles))
          put("linesParsed", JsonPrimitive(lines))
          put("tripUpdated", JsonPrimitive(merged > 0))
          put("sumMatchesTotal", JsonPrimitive(sumMatches))
          if (note.isNotBlank()) put("note", JsonPrimitive(note))
        },
      )
      while (ocrResults.size > MAX_EVENTS) ocrResults.removeFirst()
    }

    /** Remembers every id kind of the orders the page posted (for order pages on later syncs). */
    private fun rememberIds(list: List<JsonElement>) {
      list.forEach { e ->
        val pt = (e as? JsonObject)?.get("_pt") as? JsonObject ?: return@forEach
        val id = (pt["id"] as? JsonPrimitive)?.content ?: return@forEach
        val ids = (pt["ids"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }?.toMap().orEmpty()
        lookupStore.saveIds(id, ids)
      }
    }

    private suspend fun inject(trigger: String) {
      if (_state.value.phase !is SamsPhase.Importing) return
      injections++
      injectedAt = System.currentTimeMillis()
      heardSinceInject = false
      injectLog.addLast(event("inject", "attempt $attempt by $trigger"))
      while (injectLog.size > MAX_EVENTS) injectLog.removeFirst()
      // The trailing mark makes evaluateJavascript report whether the script actually ran.
      scripts.send(SamsScript(importerScript() + "\n;'$INJECT_MARK'", "attempt$attempt"))
    }

    /**
     * Runs the importer on the page that just loaded or routed (Sam's Club is a single-page app). A
     * second injection on the same page is harmless: the running importer ignores it.
     */
    private fun scheduleInject(trigger: String) {
      if (_state.value.phase !is SamsPhase.Importing || injections >= MAX_INJECTIONS) return
      injectJob?.cancel()
      injectJob =
        viewModelScope.launch {
          delay(PAGE_SETTLE_MS)
          inject(trigger)
        }
    }

    /** Cancel: the page stops after the trip it is on; what was read is saved. */
    fun cancel() {
      val phase = _state.value.phase as? SamsPhase.Importing ?: return
      _state.update { it.copy(phase = phase.copy(stopping = true)) }
      viewModelScope.launch {
        scripts.send(SamsScript("window.__ptSamsStop = true;", "stop"))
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
      // A receipt image (up to 4 MB of base64) is decoded off the main thread.
      if (raw.contains("\"receiptAsset\"")) {
        viewModelScope.launch {
          val asset = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { SamsProtocol.receiptAssetOf(raw) } ?: return@launch
          if (asset.mime.contains("pdf")) {
            // PDFs are not read here: photograph the order page instead.
            renders.send(asset.trip)
          } else {
            readReceipt(asset.trip, asset.bytes, "img")
          }
        }
        return
      }
      if (raw.contains("\"pageText\"")) {
        viewModelScope.launch {
          val page = withContext(Dispatchers.Default) { SamsProtocol.pageTextOf(raw) } ?: return@launch
          readPageText(page.first, page.second)
        }
        return
      }
      SamsProtocol.renderRequestOf(raw)?.let { trip ->
        viewModelScope.launch { renders.send(trip) }
        return
      }
      SamsProtocol.stateOf(raw)?.let {
        importState = SamsProtocol.safeState(it.toString())
        return
      }
      val msg = SamsProtocol.parse(raw)
      if (msg is BridgeMessage.Route) {
        pageEvent("route", msg.path)
        if (_state.value.phase is SamsPhase.Importing && attempt >= 2 && SamsProtocol.isImportRoute(msg.path, navTarget)) scheduleInject("route")
        return
      }
      heardSinceInject = true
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
          rememberIds(msg.receipts)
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
          navTarget = msg.url
          pageEventSinceNav = false
          // The page itself does a full load (location.assign); a load or route event runs the next attempt.
          viewModelScope.launch {
            delay(NAVIGATION_FALLBACK_MS)
            if (_state.value.phase !is SamsPhase.Importing) return@launch
            if (!pageEventSinceNav) navigations.send(msg.url)
            scheduleInject("fallback")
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
        runCatching { batcher?.finish()?.let { lastSummary = it } }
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
          lastSummary = summary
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
            if (SamsProtocol.importerDidNotStart(System.currentTimeMillis(), injectedAt, heardSinceInject)) {
              _state.update { it.copy(phase = SamsPhase.Failed(SamsFailure.NOT_STARTED)) }
              val id = _state.value.accountId
              if (id != null) accounts.recordSync(id, false, "The importer didn't start.")
              break
            }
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
        put("path", JsonPrimitive(SamsProtocol.scrubPath(pageEvents.lastOrNull()?.let { ((it as JsonObject)["d"] as? JsonPrimitive)?.content })))
        put("bridgeType", JsonPrimitive(lastBridgeType.ifBlank { "unknown" }))
        put("passwordField", JsonPrimitive(lastPasswordField))
        put("attempt", JsonPrimitive(attempt))
        put("injections", JsonArray(injectLog.toList()))
        put("pageEvents", JsonArray(pageEvents.toList()))
        put("autoRetriedAfterCheck", JsonPrimitive(autoRetried))
        put("pendingTripsPassed", JsonPrimitive(pendingCount))
        put("receiptOcr", JsonArray(ocrResults.toList()))
        put("pricesUnavailable", JsonPrimitive(lookupStore.unavailable.value.size))
        lastSummary?.let { sum ->
          put(
            "save",
            buildJsonObject {
              put("saved", JsonPrimitive(sum.imported))
              put("merged", JsonPrimitive(sum.updated))
              put("alreadySaved", JsonPrimitive((sum.duplicates - sum.updated).coerceAtLeast(0)))
              put("items", JsonPrimitive(sum.items))
              put("rejected", JsonArray(sum.warnings.take(MAX_WARNINGS).map { JsonPrimitive(it.replace(Regex("\\d"), "#").take(MAX_DETAIL)) }))
            },
          )
        }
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
      const val PAGE_SETTLE_MS = 2_000L
      const val NAVIGATION_FALLBACK_MS = 8_000L
      const val STOP_GRACE_MS = 15_000L
      const val WATCHDOG_TICK_MS = 2_000L
      const val FIRST_MESSAGE_TIMEOUT_MS = 35_000L
      const val MAX_INJECTIONS = 20
      const val MAX_PENDING = 40
      const val MIN_BARCODE = 6
      const val MAX_WARNINGS = 8
      const val HISTORY_VERSION = 2
      const val MAX_EVENTS = 20
      const val INJECT_MARK = "pt-injected"
      const val INACTIVITY_TIMEOUT_MS = 180_000L
      const val STALL_WARNING_MS = 60_000L
      const val MAX_DIAG_RUNS = 4
      const val MAX_LOG = 20
      const val MAX_DETAIL = 200
    }
  }
