package com.revanthmukka.pricetrack.ui.sync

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
import com.revanthmukka.pricetrack.data.db.ReceiptSources
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AccountSessions
import com.revanthmukka.pricetrack.data.repo.MatchingEngine
import com.revanthmukka.pricetrack.data.repo.ReceiptRepository
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.price.PriceTrigger
import com.revanthmukka.pricetrack.domain.refresh.MemberOutcome
import com.revanthmukka.pricetrack.domain.refresh.MemberRefreshInfo
import com.revanthmukka.pricetrack.domain.refresh.RefreshPolicy
import com.revanthmukka.pricetrack.domain.refresh.RefreshScope
import com.revanthmukka.pricetrack.domain.refresh.RefreshSource
import com.revanthmukka.pricetrack.domain.refresh.RefreshSummary
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import com.revanthmukka.pricetrack.ui.prices.CostcoPriceLookups
import com.revanthmukka.pricetrack.work.SyncScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/** What a refresh tells the user afterwards (shown as snackbars by the app shell). */
sealed interface RefreshEvent {
  data class Summary(
    val summary: RefreshSummary,
  ) : RefreshEvent

  data class SignInNeeded(
    val memberId: Long,
    val name: String,
  ) : RefreshEvent

  data class Challenge(
    val memberId: Long,
  ) : RefreshEvent
}

/** One hidden receipt sync request: the members to sync, in order, and where their outcomes go. */
class HiddenReceiptJob(
  val memberIds: List<Long>,
  val result: CompletableDeferred<List<MemberOutcome>> = CompletableDeferred(),
)

/**
 * Pull to refresh for every screen: one refresh at a time (pulls while it runs are ignored), the
 * steps from [RefreshPolicy], and Costco receipt syncs for members whose costco.com session may still
 * be valid, run by [HiddenReceiptSyncViewModel] in a hidden page while the app is in the foreground.
 */
@Singleton
class RefreshCoordinator
  @Inject
  constructor(
    private val scheduler: SyncScheduler,
    private val matching: MatchingEngine,
    private val lookups: CostcoPriceLookups,
    private val accounts: AccountRepository,
    private val clock: Clock,
    private val updates: com.revanthmukka.pricetrack.data.update.UpdateRepository,
  ) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val busy = AtomicBoolean(false)
    private val _running = MutableStateFlow(false)

    /**
     * The pull/toolbar indicator: only the fast steps (update check, starting the deal sync,
     * recompute), at most [FAST_CAP_MS]. Receipt syncs, lookups and the AI run in the background
     * with their own progress, so the spinner never waits on them.
     */
    val refreshing: StateFlow<Boolean> = _running

    private val receiptsBusy = AtomicBoolean(false)

    /** Start, end and result of recent refresh steps, for Copy diagnostics. */
    val steps = RefreshSteps(clock)

    private val _events = MutableSharedFlow<RefreshEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<RefreshEvent> = _events.asSharedFlow()

    private val jobs = Channel<HiddenReceiptJob>(Channel.BUFFERED)
    val jobFlow: Flow<HiddenReceiptJob> = jobs.receiveAsFlow()

    private val started = ConcurrentHashMap<Long, Instant>()
    private val finished = ConcurrentHashMap<Long, Instant>()

    /** Ignored while a refresh runs. [memberId] is the receipt's member for [RefreshScope.RECEIPT]. */
    fun refresh(
      what: RefreshScope,
      memberId: Long? = null,
      source: RefreshSource = RefreshSource.PULL,
    ) {
      if (!busy.compareAndSet(false, true)) return
      _running.value = true
      scope.launch {
        var plan: com.revanthmukka.pricetrack.domain.refresh.RefreshPlan? = null
        try {
          withTimeoutOrNull(FAST_CAP_MS) {
            val members =
              accounts.all().filter { it.store == StoreIds.COSTCO }.map {
                MemberRefreshInfo(it.id, accounts.isCostcoConnected(it), started[it.id], finished[it.id])
              }
            val p = RefreshPolicy.plan(what, members, Instant.now(clock), running = false, source, memberId) ?: return@withTimeoutOrNull
            plan = p
            if (p.updateCheck) steps.step("update", STEP_MS) { updates.checkIfDue(com.revanthmukka.pricetrack.domain.update.CheckTrigger.PULL_REFRESH) }
            if (p.dealSync) steps.step("deal sync start", STEP_MS) { scheduler.syncNow() }
            if (p.recompute) steps.step("recompute", FAST_CAP_MS) { matching.recompute() }
          }
        } finally {
          // Always ends: a stuck step can't hold the indicator.
          _running.value = false
          busy.set(false)
        }
        val p = plan ?: return@launch
        if (p.priceLookup) lookups.request(PriceTrigger.MANUAL_REFRESH)
        if (p.receiptMembers.isNotEmpty() && receiptsBusy.compareAndSet(false, true)) {
          scope.launch {
            try {
              steps.step("receipts", p.receiptMembers.size * MEMBER_TIMEOUT_MS + QUEUE_GRACE_MS) { syncReceipts(p.receiptMembers) }
            } finally {
              receiptsBusy.set(false)
            }
          }
        }
      }
    }

    private suspend fun syncReceipts(ids: List<Long>) {
      val now = Instant.now(clock)
      ids.forEach { started[it] = now }
      val job = HiddenReceiptJob(ids)
      jobs.send(job)
      val outcomes = withTimeoutOrNull(ids.size * MEMBER_TIMEOUT_MS + QUEUE_GRACE_MS) { job.result.await() } ?: ids.map { MemberOutcome.Failed(it) }
      val end = Instant.now(clock)
      ids.forEach { finished[it] = end }
      val names = accounts.all().associate { it.id to it.label }
      refreshEvents(outcomes, names).forEach { _events.emit(it) }
    }

    companion object {
      /** One member's hidden sync: page load, the site's own receipts calls, details, saving. */
      const val MEMBER_TIMEOUT_MS = 240_000L
      private const val QUEUE_GRACE_MS = 15_000L

      /** The refresh indicator never spins longer than this. */
      const val FAST_CAP_MS = 20_000L
      private const val STEP_MS = 8_000L
    }
  }

/**
 * What to tell the user after hidden receipt syncs: one summary line when anyone synced, then a
 * "Sign in to Costco to sync <name>" per expired member, and a challenge notice (once).
 */
internal fun refreshEvents(
  outcomes: List<MemberOutcome>,
  names: Map<Long, String>,
): List<RefreshEvent> =
  buildList {
    RefreshPolicy.summary(outcomes)?.let { add(RefreshEvent.Summary(it)) }
    outcomes.filterIsInstance<MemberOutcome.SignInNeeded>().forEach { add(RefreshEvent.SignInNeeded(it.memberId, names[it.memberId].orEmpty())) }
    outcomes.filterIsInstance<MemberOutcome.Challenge>().firstOrNull()?.let { add(RefreshEvent.Challenge(it.memberId)) }
  }

/** Screens use this to pull to refresh and to show the indicator. */
@HiltViewModel
class RefreshViewModel
  @Inject
  constructor(
    private val coordinator: RefreshCoordinator,
  ) : ViewModel() {
    val refreshing: StateFlow<Boolean> = coordinator.refreshing
    val events: SharedFlow<RefreshEvent> = coordinator.events

    fun refresh(
      what: RefreshScope,
      memberId: Long? = null,
    ) = coordinator.refresh(what, memberId)
  }

/** How the hidden page ended for one member, before saving. */
internal sealed interface PageResult {
  data class Receipts(
    val receipts: List<JsonElement>,
  ) : PageResult

  data object SignInNeeded : PageResult

  data object Challenge : PageResult

  data object Failed : PageResult
}

/**
 * Classifies a page the hidden receipt sync landed on: the sign-in host or form means the session
 * expired; any page outside www.costco.com is not ours to read.
 */
internal fun hiddenPageKind(url: String?): String {
  val uri = url?.toUri() ?: return "other"
  val host = uri.host.orEmpty().lowercase()
  val path = uri.path.orEmpty().lowercase()
  return when {
    host.contains("signin") || host.contains("b2clogin") || host.contains("login") -> "signin"
    host == BridgeProtocol.ALLOWED_HOST && (path.contains("logonform") || path.contains("/login")) -> "signin"
    host == BridgeProtocol.ALLOWED_HOST -> "costco"
    else -> "other"
  }
}

/** Reads the page for a challenge or a signed-out header before the importer runs (no values leave the page). */
internal const val PAGE_PROBE_JS =
  "(function(){try{var t=(document.title||'')+' '+((document.body&&document.body.innerText)||'').slice(0,4000);" +
    "if(/captcha|are you a robot|access denied|pardon our interruption|queue-it|you are now in line|unusual traffic|verify you are human|request unsuccessful/i.test(t))return 'challenge';" +
    "if(/sign\\s*in\\s*\\/\\s*register/i.test(t)||document.querySelector('input[type=\"password\"]'))return 'signedout';return 'ok';}catch(e){return 'ok';}})()"

/**
 * Runs Costco receipt syncs in a hidden page of the app's own WebView, with each member's own
 * session, exactly like the visible sync screen (the same importer and bridge), only while the app
 * is in the foreground. It never types or submits anything: an expired session, a challenge or a
 * sign-in form ends that member's sync and the user is asked to continue on the visible page.
 */
@HiltViewModel
class HiddenReceiptSyncViewModel
  @Inject
  constructor(
    private val coordinator: RefreshCoordinator,
    private val receipts: ReceiptRepository,
    private val accounts: AccountRepository,
    private val sessions: AccountSessions,
    private val settings: SettingsRepository,
    private val documents: DocumentReader,
    private val lookups: CostcoPriceLookups,
    private val itemInfo: com.revanthmukka.pricetrack.data.repo.ItemInfoRepository,
  ) : ViewModel() {
    private val _active = MutableStateFlow(0)
    private var runs = 0

    /** Non-zero while a member's hidden page should exist. */
    val active: StateFlow<Int> = _active.asStateFlow()

    private val loads = Channel<String>(Channel.CONFLATED)
    val loadFlow = loads.receiveAsFlow()
    private val scripts = Channel<String>(Channel.CONFLATED)
    val scriptFlow = scripts.receiveAsFlow()
    private val probes = Channel<String>(Channel.CONFLATED)
    val probeFlow = probes.receiveAsFlow()

    private var foreground = false
    private var suppressed = false
    private var memberId: Long? = null
    private var page: CompletableDeferred<PageResult>? = null
    private val collected = mutableListOf<JsonElement>()
    private var batcher: ImportBatcher? = null
    private var injectJob: Job? = null
    private var injected = false
    private var lastMessageAt = 0L

    init {
      viewModelScope.launch { coordinator.jobFlow.collect { run(it) } }
    }

    fun onForeground(value: Boolean) {
      foreground = value
      if (!value) page?.complete(PageResult.Failed)
    }

    /** A visible costco.com page is open: it owns the session, so the hidden page steps aside. */
    fun setSuppressed(value: Boolean) {
      suppressed = value
      if (value) page?.complete(PageResult.Failed)
    }

    private suspend fun run(job: HiddenReceiptJob) {
      val outcomes = mutableListOf<MemberOutcome>()
      lookups.visibleStarted() // hidden price lookups wait while receipts sync
      try {
        for (id in job.memberIds) {
          outcomes +=
            if (!foreground || suppressed) {
              MemberOutcome.Failed(id)
            } else if (!sessions.isolated && sessions.sharedOwner.let { it != null && it != id }) {
              // One shared session on this WebView: syncing would sign the other member out.
              MemberOutcome.SignInNeeded(id)
            } else {
              syncMember(id)
            }
        }
      } finally {
        lookups.visibleEnded()
        job.result.complete(outcomes + job.memberIds.drop(outcomes.size).map { MemberOutcome.Failed(it) })
      }
    }

    private suspend fun syncMember(id: Long): MemberOutcome {
      memberId = id
      collected.clear()
      batcher = ImportBatcher(receipts, id) { itemInfo.recategorizeInBackground() }
      injected = false
      val result = CompletableDeferred<PageResult>()
      page = result
      _active.value = ++runs
      accounts.markSyncing(id, true)
      loads.send(BridgeProtocol.ORDERS_URL)
      val watchdog =
        viewModelScope.launch {
          while (true) {
            delay(WATCHDOG_TICK_MS)
            if (injected && System.currentTimeMillis() - lastMessageAt > INACTIVITY_MS) {
              result.complete(if (collected.isEmpty()) PageResult.Failed else PageResult.Receipts(collected.toList()))
            }
          }
        }
      val pageResult = withTimeoutOrNull(RefreshCoordinator.MEMBER_TIMEOUT_MS - SAVE_MARGIN_MS) { result.await() } ?: PageResult.Failed
      watchdog.cancel()
      injectJob?.cancel()
      page = null
      _active.value = 0
      accounts.markSyncing(id, false)
      return when (pageResult) {
        is PageResult.Receipts -> save(id, pageResult.receipts)
        PageResult.SignInNeeded -> {
          accounts.recordSync(id, false, "Sign in to Costco again", com.revanthmukka.pricetrack.domain.store.StoreAccountStatus.NEEDS_SIGN_IN)
          MemberOutcome.SignInNeeded(id)
        }
        PageResult.Challenge -> {
          // Never retried silently: the store shows "Needs you" until the user continues the check.
          accounts.setStatus(id, com.revanthmukka.pricetrack.domain.store.StoreAccountStatus.NEEDS_YOU)
          MemberOutcome.Challenge(id)
        }
        PageResult.Failed -> MemberOutcome.Failed(id)
      }
    }

    private suspend fun save(
      id: Long,
      list: List<JsonElement>,
    ): MemberOutcome {
      val summary =
        batcher?.finish() ?: receipts.importJson(BridgeProtocol.wrap(BridgeProtocol.preferDetailed(list)), ReceiptSources.COSTCO_SYNC, id)
      batcher = null
      accounts.recordSync(id, true, summary.message)
      return MemberOutcome.Synced(id, summary.imported, summary.updated, summary.claimed)
    }

    fun attachSession(view: WebView) {
      memberId?.let { sessions.attach(view, it) }
    }

    fun onPageFinished(url: String?) {
      val result = page ?: return
      when (hiddenPageKind(url)) {
        "signin" -> result.complete(PageResult.SignInNeeded)
        "costco" ->
          if (!injected) {
            injectJob?.cancel()
            injectJob =
              viewModelScope.launch {
                delay(PAGE_SETTLE_MS)
                probes.send(PAGE_PROBE_JS)
              }
          }
        else -> Unit
      }
    }

    /** The probe's answer: a quoted JS string. */
    fun onProbe(raw: String?) {
      val result = page ?: return
      when (raw?.trim('"')) {
        "challenge" -> result.complete(PageResult.Challenge)
        "signedout" -> result.complete(PageResult.SignInNeeded)
        else ->
          if (!injected) {
            injected = true
            lastMessageAt = System.currentTimeMillis()
            viewModelScope.launch {
              val template = documents.asset("costco_receipts.js")
              val plan = receipts.syncPlan(memberId ?: return@launch)
              // Already on Orders & Purchases: the importer waits for the site's own receipts call.
              scripts.send(BridgeProtocol.script(template, settings.current().receiptLookbackMonths, 2, plan.plan.mode, plan.plan.since, plan.known))
            }
          }
      }
    }

    fun onMessage(raw: String) {
      val result = page ?: return
      lastMessageAt = System.currentTimeMillis()
      when (val msg = BridgeProtocol.parse(raw)) {
        is BridgeMessage.Receipts -> {
          collected += msg.receipts
          batcher?.let { b -> viewModelScope.launch { b.add(msg.receipts) } }
        }
        is BridgeMessage.History -> {
          val id = memberId
          if (id != null) viewModelScope.launch { accounts.recordHistory(id, msg.oldest.takeIf { it.isNotEmpty() }?.let(java.time.LocalDate::parse), msg.complete) }
        }
        is BridgeMessage.Done -> result.complete(PageResult.Receipts(collected.toList()))
        is BridgeMessage.Error ->
          result.complete(
            when {
              msg.message.startsWith("NOT_SIGNED_IN") || msg.message.startsWith("AUTH_EXPIRED") -> PageResult.SignInNeeded
              collected.isNotEmpty() -> PageResult.Receipts(collected.toList())
              else -> PageResult.Failed
            },
          )
        is BridgeMessage.Navigate -> {
          injected = false
          viewModelScope.launch { loads.send(msg.url) }
        }
        is BridgeMessage.Progress ->
          if (msg.message.startsWith("Costco needs you")) result.complete(PageResult.Challenge)
        else -> Unit
      }
    }

    fun onRendererGone() {
      page?.complete(PageResult.Failed)
    }

    override fun onCleared() {
      page?.complete(PageResult.Failed)
    }

    private companion object {
      const val PAGE_SETTLE_MS = 2_500L
      const val WATCHDOG_TICK_MS = 5_000L
      const val INACTIVITY_MS = 120_000L
      const val SAVE_MARGIN_MS = 20_000L
    }
  }

/**
 * Keeps a hidden costco.com WebView while [HiddenReceiptSyncViewModel] syncs a member: off screen,
 * transparent, not focusable and hidden from accessibility, removed as soon as it ends or the app
 * goes to the background.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HiddenReceiptSyncHost(
  suppressed: Boolean,
  viewModel: HiddenReceiptSyncViewModel = hiltViewModel(),
) {
  val activity = LocalActivity.current ?: return
  val lifecycleOwner = LocalLifecycleOwner.current
  val active by viewModel.active.collectAsStateWithLifecycle()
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
            viewModel.onForeground(false)
            release()
          }
          else -> Unit
        }
      }
    lifecycleOwner.lifecycle.addObserver(observer)
    if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) viewModel.onForeground(true)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      viewModel.onForeground(false)
      release()
    }
  }
  LaunchedEffect(suppressed) { viewModel.setSuppressed(suppressed) }
  LaunchedEffect(active) {
    // A new member gets a new page with its own profile.
    release()
    if (active == 0 || !lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@LaunchedEffect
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
        onNavigated = { v -> viewModel.onPageFinished(v.url) },
        onExternal = {},
        onRendererGone = {
          viewModel.onRendererGone()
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
    launch { viewModel.probeFlow.collect { js -> view.evaluateJavascript(js) { viewModel.onProbe(it) } } }
  }
}

private const val OFFSCREEN_MARGIN_PX = 64
