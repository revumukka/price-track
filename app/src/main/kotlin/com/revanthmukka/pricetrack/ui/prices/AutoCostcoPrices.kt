package com.revanthmukka.pricetrack.ui.prices

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AccountSessions
import com.revanthmukka.pricetrack.data.repo.DealRepository
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.price.AutoPricePolicy
import com.revanthmukka.pricetrack.domain.price.CostcoComPrices
import com.revanthmukka.pricetrack.domain.price.CostcoLookup
import com.revanthmukka.pricetrack.domain.price.CostcoPageScan
import com.revanthmukka.pricetrack.domain.price.PriceCandidate
import com.revanthmukka.pricetrack.domain.price.PriceTrigger
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import com.revanthmukka.pricetrack.ui.sync.BridgeProtocol
import com.revanthmukka.pricetrack.ui.sync.createCostcoWebView
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shared by every window and screen: which deals are waiting for a costco.com price, requests to
 * look prices up, and who is looking (one hidden lookup at a time, none while the visible
 * Costco.com prices page is open).
 */
@Singleton
class CostcoPriceLookups
  @Inject
  constructor() {
    private val _pending = MutableStateFlow<Set<Long>>(emptySet())

    /** Deals whose price is being looked up right now (or next in this batch). */
    val pending: StateFlow<Set<Long>> = _pending.asStateFlow()

    private val _requests = MutableSharedFlow<PriceTrigger>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val requests: SharedFlow<PriceTrigger> = _requests.asSharedFlow()

    private val owner = AtomicReference<Any?>(null)
    private val visible = AtomicInteger(0)

    fun request(trigger: PriceTrigger) {
      _requests.tryEmit(trigger)
    }

    fun isBusyFor(who: Any): Boolean = visible.get() > 0 || owner.get().let { it != null && it !== who }

    fun claim(who: Any): Boolean = visible.get() == 0 && (owner.compareAndSet(null, who) || owner.get() === who)

    fun release(who: Any) {
      if (owner.compareAndSet(who, null)) _pending.value = emptySet()
    }

    fun setPending(
      who: Any,
      ids: Set<Long>,
    ) {
      if (owner.get() === who) _pending.value = ids
    }

    fun done(dealId: Long) = _pending.update { it - dealId }

    fun visibleStarted() {
      visible.incrementAndGet()
    }

    fun visibleEnded() {
      visible.updateAndGet { (it - 1).coerceAtLeast(0) }
    }
  }

/** What costco_prices.js reported for one item. */
internal data class PriceReading(
  val lookup: CostcoLookup,
  val url: String,
  /** The product's own name and category breadcrumb on Costco.com, when the page showed them. */
  val info: com.revanthmukka.pricetrack.domain.price.ProductInfo? = null,
)

/** Parses a costco_prices.js message for [itemNumber]; null for any other message. */
internal fun readPricesMessage(
  json: Json,
  raw: String,
  itemNumber: String,
): PriceReading? {
  val o = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null

  fun str(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

  fun list(key: String) = (o[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
  if (str("type") != "prices") return null
  val scan =
    CostcoPageScan(
      url = str("url"),
      title = str("title"),
      apiTexts = list("apiTexts"),
      pageText = str("pageText"),
      jsonLd = list("jsonLd"),
      challenge = (o["challenge"] as? JsonPrimitive)?.booleanOrNull == true,
      breadcrumb = list("breadcrumb"),
      heading = str("heading"),
    )
  return PriceReading(
    CostcoComPrices.parse(scan, listOf(itemNumber)),
    scan.url,
    com.revanthmukka.pricetrack.domain.price.CostcoProductInfo.parse(scan, itemNumber),
  )
}

/**
 * The Costco member whose costco.com session the lookups use: the first connected Costco member,
 * else the first Costco member. Without isolated profiles the member already in the shared session
 * is kept, so a lookup never signs anyone out.
 */
internal suspend fun costcoLookupMember(
  accounts: AccountRepository,
  sessions: AccountSessions,
): Long? {
  val costco = accounts.all().filter { it.store == StoreIds.COSTCO }
  val chosen = (costco.firstOrNull { accounts.isCostcoConnected(it) } ?: costco.firstOrNull())?.id
  return if (sessions.isolated) chosen else sessions.sharedOwner ?: chosen
}

/**
 * Looks up costco.com prices on its own while the app is in the foreground, in a hidden page of the
 * app's own WebView (the same hardened settings, document-start capture and origin-restricted
 * bridge as the visible page). It only opens costco.com search, the way a person would, and reads
 * what the site itself loaded or showed. [AutoPricePolicy] decides when and how much. A challenge,
 * queue or sign-in wall stops it quietly and pauses it for a day; it never answers one.
 */
@HiltViewModel
class AutoCostcoPricesViewModel
  @Inject
  constructor(
    private val deals: DealRepository,
    private val accounts: AccountRepository,
    private val sessions: AccountSessions,
    private val settings: SettingsRepository,
    private val documents: DocumentReader,
    private val lookups: CostcoPriceLookups,
    private val clock: Clock,
    private val itemInfo: com.revanthmukka.pricetrack.data.repo.ItemInfoRepository,
  ) : ViewModel() {
    private val _activeBatch = MutableStateFlow(0)
    private var batchCount = 0

    /** The running batch's number, or 0 when idle: the host keeps a hidden WebView only while it runs. */
    val activeBatch: StateFlow<Int> = _activeBatch.asStateFlow()

    private val loads = Channel<String>(Channel.CONFLATED)
    val loadFlow = loads.receiveAsFlow()
    private val scripts = Channel<String>(Channel.CONFLATED)
    val scriptFlow = scripts.receiveAsFlow()

    private var foreground = false
    private var keepSession = false
    private var suppressed = false
    private var lookedUpThisSession = 0
    private var namesThisSession = 0
    private var batch: Job? = null
    private var memberId: Long? = null
    private var current: PriceCandidate? = null
    private var outcome: CompletableDeferred<PriceReading>? = null
    private var injectJob: Job? = null
    private var pendingNotFound: Job? = null
    private val json = Json { ignoreUnknownKeys = true }

    init {
      viewModelScope.launch { lookups.requests.collect { onTrigger(it) } }
      // A Costco receipt sync or a deal sync just finished.
      viewModelScope.launch {
        combine(
          accounts.observeAccounts().map { list -> list.filter { it.store == StoreIds.COSTCO }.mapNotNull { it.lastSyncAt }.maxOrNull() },
          settings.syncStatus.map { it.lastDealSyncAt },
        ) { receipts, deals -> receipts to deals }
          .distinctUntilChanged()
          .drop(1)
          .collect { onTrigger(PriceTrigger.SYNC_FINISHED) }
      }
    }

    /** Activity started or stopped. A stop for a configuration change keeps the session's count. */
    fun onForeground(
      value: Boolean,
      changingConfigurations: Boolean = false,
    ) {
      if (value == foreground) return
      foreground = value
      if (value) {
        if (!keepSession) {
          lookedUpThisSession = 0
          namesThisSession = 0
        }
        keepSession = false
        onTrigger(PriceTrigger.APP_FOREGROUND)
      } else {
        keepSession = changingConfigurations
        stop()
      }
    }

    /** A visible costco.com page (receipt sync or the prices page) is open in this window. */
    fun setSuppressed(value: Boolean) {
      if (value == suppressed) return
      suppressed = value
      // Leaving it means a receipt sync (or a visible price run) just ended.
      if (value) stop() else onTrigger(PriceTrigger.SYNC_FINISHED)
    }

    private fun onTrigger(trigger: PriceTrigger) {
      if (!foreground || suppressed || batch?.isActive == true) return
      batch =
        viewModelScope.launch {
          val self = coroutineContext[Job]
          try {
            val plan =
              AutoPricePolicy.plan(
                candidates = deals.costcoPriceCandidates(LocalDate.now(clock)),
                trigger = trigger,
                now = Instant.now(clock),
                foreground = foreground && !suppressed,
                pausedUntil = settings.costcoPricesPausedUntil.first(),
                lookedUpThisSession = lookedUpThisSession,
                busy = lookups.isBusyFor(this@AutoCostcoPricesViewModel),
              )
            // Product names and categories for the user's own items, most-bought first (same rules: foreground, paused after a challenge).
            val paused = settings.costcoPricesPausedUntil.first()?.isAfter(Instant.now(clock)) == true
            val names =
              if (paused || lookups.isBusyFor(this@AutoCostcoPricesViewModel)) emptyList() else itemInfo.nameLookupCandidates(NAMES_PER_SESSION - namesThisSession)
            // Items the rules left unsure: the phone's on-device AI, when it has one (foreground only, nothing leaves the phone).
            // Not while a hidden receipt sync runs (one heavy job at a time on the phone).
            if (accounts.syncing.value.isEmpty()) runCatching { kotlinx.coroutines.withTimeoutOrNull(NANO_RUN_MS) { itemInfo.understandWithNano() } }
            if ((!plan.runs && names.isEmpty()) || !lookups.claim(this@AutoCostcoPricesViewModel)) return@launch
            if (trigger == PriceTrigger.MANUAL_REFRESH) lookedUpThisSession = 0
            val stoppedByChallenge = plan.runs && !run(plan.items)
            if (!stoppedByChallenge && names.isNotEmpty() && runNames(names)) itemInfo.recategorizeInBackground()
          } finally {
            // A batch stopped by stop() was already cleaned up (and a newer one may be running).
            if (batch === self) {
              batch = null
              finishBatch()
            }
          }
        }
    }

    /** Looks up Costco.com names and categories; true when anything was saved. Stops quietly on a challenge. */
    private suspend fun runNames(itemNumbers: List<String>): Boolean {
      if (memberId == null) memberId = costcoLookupMember(accounts, sessions)
      if (_activeBatch.value == 0) _activeBatch.value = ++batchCount
      var saved = false
      for ((index, number) in itemNumbers.withIndex()) {
        val wait = AutoPricePolicy.delayBefore(if (index == 0 && lookedUpThisSession == 0) 0 else 1).toMillis()
        if (wait > 0) delay(wait)
        if (!foreground || suppressed) break
        val reading = lookup(PriceCandidate(dealId = NO_DEAL, itemNumber = number, checkedAt = null, hasPrice = false))
        namesThisSession++
        if (reading?.lookup == CostcoLookup.Challenge) {
          settings.setCostcoPricesPausedUntil(AutoPricePolicy.pausedUntilAfterChallenge(Instant.now(clock)))
          break
        }
        // No answer from the page: tried again another time. An answer without a product is remembered.
        if (reading != null) {
          itemInfo.saveLookup(number, reading.info)
          saved = saved || reading.info != null
        }
      }
      return saved
    }

    /** Returns false when a challenge stopped it. */
    private suspend fun run(items: List<PriceCandidate>): Boolean {
      memberId = costcoLookupMember(accounts, sessions)
      lookups.setPending(this, items.map { it.dealId }.toSet())
      _activeBatch.value = ++batchCount
      for ((index, item) in items.withIndex()) {
        val wait = AutoPricePolicy.delayBefore(index).toMillis()
        if (wait > 0) delay(wait)
        if (!foreground || suppressed) break
        val reading = lookup(item)
        lookedUpThisSession++
        when (val r = reading?.lookup) {
          CostcoLookup.Challenge -> {
            settings.setCostcoPricesPausedUntil(AutoPricePolicy.pausedUntilAfterChallenge(Instant.now(clock)))
            return false
          }
          is CostcoLookup.Found ->
            deals.saveOnlinePrice(item.dealId, r.onlineCents, r.finalCents(item.discountCents), reading.url, found = true, warehouse = r.warehouse)
          CostcoLookup.NotFound -> deals.saveOnlinePrice(item.dealId, null, null, reading.url, found = false)
          null -> Unit // the page never reported: not cached, tried again next time
        }
        // The same page often names the product and its category: keep that for Insights.
        reading?.info?.let { itemInfo.saveLookup(item.itemNumber, it) }
        lookups.done(item.dealId)
      }
      return true
    }

    private suspend fun lookup(item: PriceCandidate): PriceReading? {
      val result = CompletableDeferred<PriceReading>()
      outcome = result
      current = item
      loads.send(CostcoPricesViewModel.SEARCH_URL + item.itemNumber)
      return try {
        withTimeoutOrNull(ITEM_TIMEOUT_MS) { result.await() }
      } finally {
        injectJob?.cancel()
        pendingNotFound?.cancel()
        outcome = null
        current = null
      }
    }

    /** Uses the Costco member's own WebView profile (sign-in is not required to see prices). */
    fun attachSession(view: WebView) {
      memberId?.let { sessions.attach(view, it) }
    }

    fun onPageFinished(host: String?) {
      if (host != BridgeProtocol.ALLOWED_HOST) return
      val item = current ?: return
      // A search can redirect to the product page: a new page load cancels a pending "not found".
      pendingNotFound?.cancel()
      injectJob?.cancel()
      injectJob =
        viewModelScope.launch {
          delay(PAGE_SETTLE_MS)
          if (current != item) return@launch
          val template = documents.asset("costco_prices.js")
          scripts.send(template.replace("__ITEMS__", JsonArray(listOf(JsonPrimitive(item.itemNumber))).toString()))
        }
    }

    fun onMessage(raw: String) {
      val item = current ?: return
      val result = outcome ?: return
      val reading = readPricesMessage(json, raw, item.itemNumber) ?: return
      if (reading.lookup == CostcoLookup.NotFound) {
        pendingNotFound?.cancel()
        pendingNotFound =
          viewModelScope.launch {
            delay(NOT_FOUND_GRACE_MS)
            result.complete(reading)
          }
      } else {
        pendingNotFound?.cancel()
        result.complete(reading)
      }
    }

    /** Stops the batch now (app in the background, a visible Costco page opened, or the page crashed). */
    fun stop() {
      batch?.cancel()
      batch = null
      finishBatch()
    }

    private fun finishBatch() {
      injectJob?.cancel()
      pendingNotFound?.cancel()
      current = null
      outcome = null
      loads.tryReceive()
      scripts.tryReceive()
      _activeBatch.value = 0
      lookups.release(this)
    }

    override fun onCleared() {
      stop()
    }

    private companion object {
      const val PAGE_SETTLE_MS = 1_200L
      const val NOT_FOUND_GRACE_MS = 1_500L
      const val ITEM_TIMEOUT_MS = 25_000L
      const val NAMES_PER_SESSION = 40
      private const val NANO_RUN_MS = 180_000L
      const val NO_DEAL = -1L
    }
  }

/**
 * Keeps a hidden costco.com WebView in this window while [AutoCostcoPricesViewModel] runs a batch:
 * added to the activity's content, placed off screen, fully transparent, not focusable and hidden
 * from accessibility, so it never shows or takes a touch. Released as soon as the batch ends or
 * the app goes to the background.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AutoCostcoPricesHost(
  suppressed: Boolean,
  viewModel: AutoCostcoPricesViewModel = hiltViewModel(),
) {
  val activity = LocalActivity.current ?: return
  val lifecycleOwner = LocalLifecycleOwner.current
  val activeBatch by viewModel.activeBatch.collectAsStateWithLifecycle()
  var webView by remember { mutableStateOf<WebView?>(null) }
  val release: () -> Unit =
    remember {
      {
        webView?.let { v ->
          webView = null
          (v.parent as? ViewGroup)?.removeView(v)
          v.stopLoading()
          v.destroy()
        }
      }
    }
  DisposableEffect(lifecycleOwner, viewModel) {
    val observer =
      LifecycleEventObserver { _, event ->
        when (event) {
          Lifecycle.Event.ON_START -> viewModel.onForeground(true)
          Lifecycle.Event.ON_STOP -> {
            viewModel.onForeground(false, activity.isChangingConfigurations)
            release()
          }
          else -> Unit
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      viewModel.onForeground(false, activity.isChangingConfigurations)
      release()
    }
  }
  LaunchedEffect(suppressed) { viewModel.setSuppressed(suppressed) }
  LaunchedEffect(activeBatch) {
    if (activeBatch == 0) {
      release()
      return@LaunchedEffect
    }
    if (webView != null || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@LaunchedEffect
    val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return@LaunchedEffect
    val metrics = activity.resources.displayMetrics
    val width = content.width.takeIf { it > 0 } ?: metrics.widthPixels
    val height = content.height.takeIf { it > 0 } ?: metrics.heightPixels
    val view =
      createCostcoWebView(
        activity,
        onCreated = viewModel::attachSession,
        captureScript = activity.assets.open("costco_capture.js").bufferedReader().use { it.readText() },
        onMessage = viewModel::onMessage,
        onProgress = {},
        onNavigated = { v -> viewModel.onPageFinished(v.url?.toUri()?.host) },
        // A hidden page never opens other apps or links.
        onExternal = {},
        onRendererGone = {
          viewModel.stop()
          content.post { release() }
        },
      )
    view.apply {
      layoutParams = FrameLayout.LayoutParams(width, height)
      translationX = -(width + OFFSCREEN_MARGIN_PX).toFloat()
      alpha = 0f
      isFocusable = false
      isFocusableInTouchMode = false
      isVerticalScrollBarEnabled = false
      isHorizontalScrollBarEnabled = false
      importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    content.addView(view)
    webView = view
  }
  LaunchedEffect(webView) {
    val view = webView ?: return@LaunchedEffect
    launch { viewModel.loadFlow.collect { view.loadUrl(it) } }
    launch { viewModel.scriptFlow.collect { view.evaluateJavascript(it, null) } }
  }
}

private const val OFFSCREEN_MARGIN_PX = 64
