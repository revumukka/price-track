package com.revanthmukka.pricetrack.ui.prices

import android.annotation.SuppressLint
import android.content.Context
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
import androidx.core.content.edit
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
import com.revanthmukka.pricetrack.data.repo.NewDeal
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.price.CostcoPageScan
import com.revanthmukka.pricetrack.domain.price.SamsLookup
import com.revanthmukka.pricetrack.domain.price.SamsProductPrices
import com.revanthmukka.pricetrack.domain.price.SamsSavingsPolicy
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import com.revanthmukka.pricetrack.ui.sync.StoreOrigins
import com.revanthmukka.pricetrack.ui.sync.ThirdPartySignIn
import com.revanthmukka.pricetrack.ui.sync.createCostcoWebView
import com.revanthmukka.pricetrack.ui.sync.sams.SamsProtocol
import com.revanthmukka.pricetrack.ui.sync.sams.SamsSyncResults
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import javax.inject.Inject
import javax.inject.Singleton

/** The weekly per-item cache and the pause after a human check (no item data, just item numbers and times). */
@Singleton
class SamsLookupStore
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    private val prefs get() = context.getSharedPreferences("sams_instant_savings", Context.MODE_PRIVATE)

    fun pausedUntil(): Instant? = prefs.getLong(KEY_PAUSED, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    fun pauseUntil(until: Instant) = prefs.edit { putLong(KEY_PAUSED, until.toEpochMilli()) }

    fun checkedAt(item: String): Instant? = prefs.getLong(KEY_ITEM + item, 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    fun markChecked(
      item: String,
      at: Instant,
    ) = prefs.edit { putLong(KEY_ITEM + item, at.toEpochMilli()) }

    /** Which version of the Sam's history logic last marked this account's history (older versions marked it complete too early). */
    fun historyVersion(accountId: Long): Int = prefs.getInt(KEY_HISTORY + accountId, 0)

    fun setHistoryVersion(
      accountId: Long,
      version: Int,
    ) = prefs.edit { putInt(KEY_HISTORY + accountId, version) }

    /** Every id kind a Sam's order carries (id, displayId…), kept by its barcode for order-page lookups. */
    fun saveIds(
      barcode: String,
      ids: Map<String, String>,
    ) {
      if (barcode.isBlank() || ids.isEmpty()) return
      val json = kotlinx.serialization.json.JsonObject(ids.mapValues { JsonPrimitive(it.value.take(MAX_ID)) }.entries.take(MAX_IDS).associate { it.key to it.value })
      prefs.edit { putString(KEY_IDS + barcode, json.toString()) }
    }

    fun ids(barcode: String): Map<String, String> =
      runCatching {
        (Json.parseToJsonElement(prefs.getString(KEY_IDS + barcode, null) ?: return emptyMap()) as JsonObject)
          .mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }
          .toMap()
      }.getOrDefault(emptyMap())

    /** Syncs that tried to read this trip's prices so far. */
    fun detailAttempts(barcode: String): Int = prefs.getInt(KEY_TRIES + barcode, 0)

    fun setDetailAttempts(
      barcode: String,
      n: Int,
    ) = prefs.edit { putInt(KEY_TRIES + barcode, n) }

    private val _unavailable = MutableStateFlow(prefs.getStringSet(KEY_UNAVAILABLE, emptySet()).orEmpty().toSet())

    /** Trips whose prices could not be read after [MAX_DETAIL_ATTEMPTS] syncs ("Prices unavailable"). */
    val unavailable: StateFlow<Set<String>> = _unavailable.asStateFlow()

    fun setUnavailable(
      barcode: String,
      value: Boolean,
    ) {
      val next = if (value) _unavailable.value + barcode else _unavailable.value - barcode
      if (next == _unavailable.value) return
      _unavailable.value = next
      prefs.edit { putStringSet(KEY_UNAVAILABLE, next) }
    }

    private val _ocr = MutableStateFlow(prefs.getStringSet(KEY_OCR, emptySet()).orEmpty().associate { e -> e.substringBefore('|') to (e.substringAfter('|') == "check") })

    /** Trips priced from a receipt photo (OCR, medium confidence): barcode to "check prices" (lines don't add up). */
    val ocrPriced: StateFlow<Map<String, Boolean>> = _ocr.asStateFlow()

    fun setOcrFlag(
      barcode: String,
      checkPrices: Boolean,
    ) {
      val next = _ocr.value + (barcode to checkPrices)
      _ocr.value = next
      prefs.edit { putStringSet(KEY_OCR, next.map { (k, v) -> k + "|" + if (v) "check" else "ok" }.toSet()) }
    }

    /** Barcodes with a detail attempt count (to forget the ones that got their prices). */
    fun triedBarcodes(): Set<String> = prefs.all.keys.filter { it.startsWith(KEY_TRIES) }.map { it.removePrefix(KEY_TRIES) }.toSet()

    companion object {
      const val MAX_DETAIL_ATTEMPTS = 3
      private const val KEY_IDS = "ids_"
      private const val KEY_TRIES = "detail_tries_"
      private const val KEY_UNAVAILABLE = "prices_unavailable"
      private const val KEY_OCR = "ocr_priced"
      private const val MAX_ID = 60
      private const val MAX_IDS = 12
      private const val KEY_HISTORY = "history_v_"
      private const val KEY_PAUSED = "paused_until"
      private const val KEY_ITEM = "checked_"
    }
  }

/** Reads a sams_prices.js message for [itemNumber]; null for any other message. */
internal fun readSamsPrices(
  json: Json,
  raw: String,
  itemNumber: String,
  today: LocalDate,
): Pair<SamsLookup, String>? {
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
    )
  return SamsProductPrices.parse(scan, itemNumber, today) to scan.url
}

/**
 * Sam's Club Instant Savings for items the user bought: while the app is in the foreground, a
 * hidden samsclub.com page (the same hardened WebView, document-start capture and origin-restricted
 * bridge as the visible sync) opens each item's search page the way a person would and reads what
 * the site itself loaded or showed. [SamsSavingsPolicy] decides how much; any human check pauses it
 * for a day. It never calls samsclub.com from the app's own HTTP client.
 */
@HiltViewModel
class SamsInstantSavingsViewModel
  @Inject
  constructor(
    private val receipts: ReceiptRepository,
    private val deals: DealRepository,
    private val matching: com.revanthmukka.pricetrack.data.repo.MatchingEngine,
    private val accounts: AccountRepository,
    private val sessions: AccountSessions,
    private val documents: DocumentReader,
    private val lookups: CostcoPriceLookups,
    private val store: SamsLookupStore,
    private val clock: Clock,
    results: SamsSyncResults,
  ) : ViewModel() {
    private val _activeBatch = MutableStateFlow(0)
    private var batchCount = 0

    /** Non-zero while a batch runs: the host keeps a hidden WebView only then. */
    val activeBatch: StateFlow<Int> = _activeBatch.asStateFlow()

    private val loads = Channel<String>(Channel.CONFLATED)
    val loadFlow = loads.receiveAsFlow()
    private val scripts = Channel<String>(Channel.CONFLATED)
    val scriptFlow = scripts.receiveAsFlow()

    private var foreground = false
    private var suppressed = false
    private var doneThisSession = 0
    private var batch: Job? = null
    private var memberId: Long? = null
    private var current: String? = null
    private var outcome: CompletableDeferred<Pair<SamsLookup, String>>? = null
    private var injectJob: Job? = null
    private var pendingNotFound: Job? = null
    private val json = Json { ignoreUnknownKeys = true }

    init {
      // A Sam's Club import just saved purchases: look their savings up.
      viewModelScope.launch { results.last.drop(1).filterNotNull().collect { trigger() } }
    }

    fun onForeground(
      value: Boolean,
      changingConfigurations: Boolean = false,
    ) {
      if (value == foreground) return
      foreground = value
      if (value) {
        trigger()
      } else {
        if (!changingConfigurations) doneThisSession = 0
        stop()
      }
    }

    /** A visible store page (a receipt sync, a price page) is open: step aside. */
    fun setSuppressed(value: Boolean) {
      if (value == suppressed) return
      suppressed = value
      if (value) stop() else trigger()
    }

    private fun trigger() {
      if (!foreground || suppressed || batch?.isActive == true) return
      batch =
        viewModelScope.launch {
          val self = coroutineContext[Job]
          try {
            val now = Instant.now(clock)
            val plan =
              SamsSavingsPolicy.plan(
                // Sam's item numbers, or catalog ids (usItemId) until the detail gives one; never name keys.
                items = receipts.openItemNumbers(StoreIds.SAMS_CLUB).filter { n -> n.isNotEmpty() && n.all(Char::isDigit) },
                lastChecked = store::checkedAt,
                now = now,
                pausedUntil = store.pausedUntil(),
                foreground = foreground && !suppressed,
                doneThisSession = doneThisSession,
              )
            if (plan.isEmpty()) return@launch
            memberId = lookupMember() ?: return@launch
            if (!lookups.claim(this@SamsInstantSavingsViewModel)) return@launch
            _activeBatch.value = ++batchCount
            run(plan)
          } finally {
            if (batch === self) {
              batch = null
              finishBatch()
            }
          }
        }
    }

    /** The Sam's Club account whose profile is used: a connected one first. Never signs anyone out. */
    private suspend fun lookupMember(): Long? {
      val sams = accounts.all().filter { it.store == StoreIds.SAMS_CLUB }
      val chosen = (sams.firstOrNull { it.lastSyncAt != null && it.lastSyncOk } ?: sams.firstOrNull())?.id
      return if (sessions.isolated) chosen else sessions.sharedOwner ?: chosen
    }

    private suspend fun run(items: List<String>) {
      var saved = 0
      try {
        lookUp(items) { saved++ }
      } finally {
        // New deals reach suggestions once per batch.
        if (saved > 0) withContext(NonCancellable) { matching.recompute() }
      }
    }

    private suspend fun lookUp(
      items: List<String>,
      onSaved: () -> Unit,
    ) {
      for ((index, item) in items.withIndex()) {
        if (index > 0) delay(SamsSavingsPolicy.SPACING_MS)
        if (!foreground || suppressed) return
        val reading = lookup(item)
        doneThisSession++
        val now = Instant.now(clock)
        when (val r = reading?.first) {
          SamsLookup.Challenge -> {
            store.pauseUntil(SamsSavingsPolicy.pausedUntilAfterChallenge(now))
            return
          }
          is SamsLookup.Found -> {
            store.markChecked(item, now)
            if (r.hasSavings && saveDeal(item, r, reading.second)) onSaved()
          }
          SamsLookup.NotFound -> store.markChecked(item, now)
          null -> Unit // the page never answered: tried again another time
        }
      }
    }

    private suspend fun saveDeal(
      item: String,
      found: SamsLookup.Found,
      url: String,
    ): Boolean {
      val discount = found.savingsCents ?: return false
      // The same offer seen again (a later week) is not saved twice.
      val existing =
        deals.observeDeals().first().any {
          it.store == StoreIds.SAMS_CLUB && it.itemNumber == item && it.source == SOURCE && it.discountCents == discount && it.promoEnd == found.savingsEnd
        }
      if (existing) return false
      val regular = found.regularCents
      val price = found.priceCents
      return runCatching {
        deals.saveDeals(
          listOf(
            NewDeal(
              itemNumber = item,
              itemName = found.name.ifBlank { "Item $item" },
              source = SOURCE,
              promoType = PromoType.AMOUNT_OFF,
              discountCents = discount,
              promoPriceCents = null,
              promoStart = LocalDate.now(clock),
              promoEnd = found.savingsEnd,
              quantityLimit = null,
              sourceUrl = url,
              notes = NOTE,
              store = StoreIds.SAMS_CLUB,
              regularPriceCents = regular,
              finalPriceCents = price?.takeIf { regular != null && it == regular - discount },
            ),
          ),
        ) > 0
      }.getOrDefault(false)
    }

    private suspend fun lookup(item: String): Pair<SamsLookup, String>? {
      val result = CompletableDeferred<Pair<SamsLookup, String>>()
      outcome = result
      current = item
      loads.send(SEARCH_URL + item)
      return try {
        withTimeoutOrNull(ITEM_TIMEOUT_MS) { result.await() }
      } finally {
        injectJob?.cancel()
        pendingNotFound?.cancel()
        outcome = null
        current = null
      }
    }

    fun attachSession(view: WebView) {
      memberId?.let { sessions.attach(view, it) }
    }

    fun onPageFinished(host: String?) {
      if (!SamsProtocol.isSamsHost(host)) return
      val item = current ?: return
      pendingNotFound?.cancel()
      injectJob?.cancel()
      injectJob =
        viewModelScope.launch {
          delay(PAGE_SETTLE_MS)
          if (current != item) return@launch
          scripts.send(documents.asset("sams_prices.js").replace("__ITEMS__", JsonArray(listOf(JsonPrimitive(item))).toString()))
        }
    }

    fun onMessage(raw: String) {
      val item = current ?: return
      val result = outcome ?: return
      val reading = readSamsPrices(json, raw, item, LocalDate.now(clock)) ?: return
      pendingNotFound?.cancel()
      if (reading.first == SamsLookup.NotFound) {
        // A search can still redirect to the product page.
        pendingNotFound =
          viewModelScope.launch {
            delay(NOT_FOUND_GRACE_MS)
            result.complete(reading)
          }
      } else {
        result.complete(reading)
      }
    }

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

    companion object {
      const val SEARCH_URL = "https://www.samsclub.com/s/"
      const val SOURCE = "samsclub.com"

      /** Sam's Club adjustments are up to the club: the suggestion says so. */
      const val NOTE = "May be eligible, ask Member Services."
      private const val PAGE_SETTLE_MS = 1_200L
      private const val NOT_FOUND_GRACE_MS = 1_500L
      private const val ITEM_TIMEOUT_MS = 25_000L
    }
  }

/**
 * Keeps a hidden samsclub.com WebView in this window while [SamsInstantSavingsViewModel] runs a
 * batch: off screen, transparent, not focusable and hidden from accessibility. Released when the
 * batch ends or the app goes to the background. [suppressed] is true while a visible store page is open.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SamsInstantSavingsHost(
  suppressed: Boolean,
  viewModel: SamsInstantSavingsViewModel = hiltViewModel(),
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
        captureScript = activity.assets.open("sams_capture.js").bufferedReader().use { it.readText() },
        onMessage = viewModel::onMessage,
        onProgress = {},
        onNavigated = { v -> viewModel.onPageFinished(v.url?.toUri()?.host) },
        onExternal = {},
        onRendererGone = {
          viewModel.stop()
          content.post { release() }
        },
        allowedOrigins = StoreOrigins.SAMS,
        interceptNavigation = { uri -> ThirdPartySignIn.blocks(uri.host) },
      )
    view.apply {
      layoutParams = FrameLayout.LayoutParams(width, height)
      translationX = -(width + HIDDEN_MARGIN_PX).toFloat()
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

private const val HIDDEN_MARGIN_PX = 64
