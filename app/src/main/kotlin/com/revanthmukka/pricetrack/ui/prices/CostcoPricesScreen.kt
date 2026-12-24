package com.revanthmukka.pricetrack.ui.prices

import android.annotation.SuppressLint
import android.content.Intent
import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AccountSessions
import com.revanthmukka.pricetrack.data.repo.DealRepository
import com.revanthmukka.pricetrack.domain.price.CostcoComPrices
import com.revanthmukka.pricetrack.domain.price.CostcoLookup
import com.revanthmukka.pricetrack.domain.price.CostcoPageScan
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.CostcoPricesRoute
import com.revanthmukka.pricetrack.ui.common.DocumentReader
import com.revanthmukka.pricetrack.ui.sync.BridgeProtocol
import com.revanthmukka.pricetrack.ui.sync.createCostcoWebView
import com.revanthmukka.pricetrack.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

/** One deal to look up on costco.com. */
data class PriceJob(
  val dealId: Long,
  val itemNumber: String,
  val discountCents: Long?,
)

enum class PricesPhase { LOADING, RUNNING, NEEDS_USER, DONE }

data class PricesState(
  val phase: PricesPhase = PricesPhase.LOADING,
  val jobs: List<PriceJob> = emptyList(),
  val index: Int = 0,
  val found: Int = 0,
  val notFound: Int = 0,
  val skipped: Int = 0,
) {
  val current: PriceJob? get() = jobs.getOrNull(index)
}

/**
 * "Get prices from Costco.com": opens costco.com search for each item in a visible WebView, reads
 * what the site itself loaded (its API responses, JSON-LD, or the rendered page), and saves the
 * price when the item number matches. Spaced out, at most [MAX_ITEMS] per run; stops on any
 * challenge, queue or sign-in wall and lets the user continue on the page. Never automates them.
 */
@HiltViewModel
class CostcoPricesViewModel
  @Inject
  constructor(
    private val deals: DealRepository,
    private val accounts: AccountRepository,
    private val sessions: AccountSessions,
    private val documents: DocumentReader,
    private val clock: Clock,
    savedState: SavedStateHandle,
  ) : ViewModel() {
    private val route = savedState.toRoute<CostcoPricesRoute>()
    private val _state = MutableStateFlow(PricesState())
    val state: StateFlow<PricesState> = _state

    private val loads = Channel<String>(Channel.CONFLATED)
    val loadFlow = loads.receiveAsFlow()
    private val scripts = Channel<String>(Channel.CONFLATED)
    val scriptFlow = scripts.receiveAsFlow()

    private var pendingNotFound: Job? = null
    private var watchdog: Job? = null
    private var injectJob: Job? = null
    private var memberId: Long? = null
    private val json = Json { ignoreUnknownKeys = true }

    init {
      viewModelScope.launch {
        memberId = accounts.all().firstOrNull { it.store == StoreIds.COSTCO }?.id
        val ids = route.dealIds.split(',').mapNotNull { it.trim().toLongOrNull() }.toSet().ifEmpty { null }
        val jobs =
          deals
            .needingOnlinePrice(LocalDate.now(clock), ids)
            .take(MAX_ITEMS)
            .map { PriceJob(it.id, it.itemNumber, it.discountCents) }
        _state.update { it.copy(jobs = jobs, phase = if (jobs.isEmpty()) PricesPhase.DONE else PricesPhase.RUNNING) }
        if (jobs.isNotEmpty()) loadCurrent()
      }
    }

    /** Uses the Costco member's own WebView profile when there is one (sign-in is not required). */
    fun attachSession(view: WebView) {
      memberId?.let { sessions.attach(view, it) }
    }

    private fun loadCurrent() {
      val job = _state.value.current ?: return finish()
      pendingNotFound?.cancel()
      watchdog?.cancel()
      viewModelScope.launch { loads.send(SEARCH_URL + job.itemNumber) }
      // Give up on an item that never reports (slow page): skipped, not cached, so it's tried next time.
      watchdog =
        viewModelScope.launch {
          delay(ITEM_TIMEOUT_MS)
          if (_state.value.phase == PricesPhase.RUNNING && _state.value.current == job) {
            _state.update { it.copy(skipped = it.skipped + 1) }
            next()
          }
        }
    }

    fun onPageFinished(host: String?) {
      if (_state.value.phase != PricesPhase.RUNNING || host != BridgeProtocol.ALLOWED_HOST) return
      val job = _state.value.current ?: return
      // A search can redirect to the product page: a new page load cancels a pending "not found".
      pendingNotFound?.cancel()
      injectJob?.cancel()
      injectJob =
        viewModelScope.launch {
          delay(PAGE_SETTLE_MS)
          val template = documents.asset("costco_prices.js")
          scripts.send(template.replace("__ITEMS__", JsonArray(listOf(JsonPrimitive(job.itemNumber))).toString()))
        }
    }

    fun onMessage(raw: String) {
      val o = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return
      if ((o["type"] as? JsonPrimitive)?.contentOrNull != "prices") return
      val job = _state.value.current ?: return
      if (_state.value.phase != PricesPhase.RUNNING) return
      val scan =
        CostcoPageScan(
          url = o.str("url"),
          title = o.str("title"),
          apiTexts = (o["apiTexts"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
          pageText = o.str("pageText"),
          jsonLd = (o["jsonLd"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
          challenge = (o["challenge"] as? JsonPrimitive)?.booleanOrNull == true,
        )
      when (val r = CostcoComPrices.parse(scan, listOf(job.itemNumber))) {
        CostcoLookup.Challenge -> {
          watchdog?.cancel()
          _state.update { it.copy(phase = PricesPhase.NEEDS_USER) }
        }
        is CostcoLookup.Found -> {
          watchdog?.cancel()
          viewModelScope.launch {
            deals.saveOnlinePrice(job.dealId, r.onlineCents, r.finalCents(job.discountCents), scan.url, found = true)
            _state.update { it.copy(found = it.found + 1) }
            next()
          }
        }
        CostcoLookup.NotFound -> {
          pendingNotFound?.cancel()
          pendingNotFound =
            viewModelScope.launch {
              delay(NOT_FOUND_GRACE_MS)
              watchdog?.cancel()
              deals.saveOnlinePrice(job.dealId, null, null, scan.url, found = false)
              _state.update { it.copy(notFound = it.notFound + 1) }
              next()
            }
        }
      }
    }

    private fun next() {
      val nextIndex = _state.value.index + 1
      _state.update { it.copy(index = nextIndex) }
      if (nextIndex >= _state.value.jobs.size) return finish()
      viewModelScope.launch {
        delay(BETWEEN_ITEMS_MS)
        if (_state.value.phase == PricesPhase.RUNNING) loadCurrent()
      }
    }

    /** The user dealt with the page (challenge or sign-in): try the current item again. */
    fun continueAfterUser() {
      if (_state.value.phase != PricesPhase.NEEDS_USER) return
      _state.update { it.copy(phase = PricesPhase.RUNNING) }
      loadCurrent()
    }

    fun cancel() = finish()

    private fun finish() {
      pendingNotFound?.cancel()
      watchdog?.cancel()
      injectJob?.cancel()
      _state.update { it.copy(phase = PricesPhase.DONE) }
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    companion object {
      const val MAX_ITEMS = 40
      const val SEARCH_URL = "https://www.costco.com/s?keyword="
      private const val PAGE_SETTLE_MS = 1_200L
      private const val NOT_FOUND_GRACE_MS = 1_500L
      private const val BETWEEN_ITEMS_MS = 2_500L
      private const val ITEM_TIMEOUT_MS = 25_000L
    }
  }

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CostcoPricesScreen(
  onBack: () -> Unit,
  viewModel: CostcoPricesViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var webView by remember { mutableStateOf<WebView?>(null) }
  LaunchedEffect(webView) {
    val view = webView ?: return@LaunchedEffect
    launch { viewModel.loadFlow.collect { view.loadUrl(it) } }
    launch { viewModel.scriptFlow.collect { view.evaluateJavascript(it, null) } }
  }
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.prices_title)) },
        navigationIcon = {
          IconButton(onClick = {
            viewModel.cancel()
            onBack()
          }) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
        },
      )
    },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      Box(Modifier.weight(1f).fillMaxWidth()) {
        AndroidView(
          modifier = Modifier.fillMaxSize(),
          onRelease = { released ->
            if (webView === released) webView = null
            released.stopLoading()
            released.destroy()
          },
          factory = { ctx ->
            createCostcoWebView(
              ctx,
              onCreated = viewModel::attachSession,
              captureScript = ctx.assets.open("costco_capture.js").bufferedReader().use { it.readText() },
              onMessage = viewModel::onMessage,
              onProgress = {},
              onNavigated = { view -> viewModel.onPageFinished(view.url?.toUri()?.host) },
              onExternal = { uri -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) } },
              onRendererGone = { webView = null },
            ).also { webView = it }
          },
        )
      }
      PricesPanel(state, onCancel = viewModel::cancel, onContinue = viewModel::continueAfterUser, onDone = onBack)
    }
  }
}

@Composable
private fun PricesPanel(
  state: PricesState,
  onCancel: () -> Unit,
  onContinue: () -> Unit,
  onDone: () -> Unit,
) {
  Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
    Column(
      Modifier
        .fillMaxWidth()
        .wrapContentWidth()
        .widthIn(max = 640.dp)
        .navigationBarsPadding()
        .padding(Spacing.lg),
      verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
      when (state.phase) {
        PricesPhase.LOADING -> LinearProgressIndicator(Modifier.fillMaxWidth())
        PricesPhase.RUNNING -> {
          val total = state.jobs.size.coerceAtLeast(1)
          LinearProgressIndicator(progress = { state.index.toFloat() / total }, modifier = Modifier.fillMaxWidth())
          Text(
            stringResource(R.string.prices_checking, state.index + 1, state.jobs.size, state.current?.itemNumber.orEmpty()),
            style = MaterialTheme.typography.bodyMedium,
          )
          Counts(state)
          OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
        PricesPhase.NEEDS_USER -> {
          Text(stringResource(R.string.prices_needs_user), style = MaterialTheme.typography.titleSmall)
          Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = onContinue) { Text(stringResource(R.string.prices_continue)) }
            OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
          }
        }
        PricesPhase.DONE -> {
          if (state.jobs.isEmpty()) {
            Text(stringResource(R.string.prices_nothing), style = MaterialTheme.typography.bodyMedium)
          } else {
            Counts(state)
          }
          Button(onClick = onDone) { Text(stringResource(R.string.action_done)) }
        }
      }
    }
  }
}

@Composable
private fun Counts(state: PricesState) {
  Text(
    pluralStringResource(R.plurals.prices_found, state.found, state.found) + " · " +
      pluralStringResource(R.plurals.prices_not_found, state.notFound, state.notFound),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}
