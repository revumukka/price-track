package com.revanthmukka.pricetrack.ui.pricecheck

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.OpenItemRow
import com.revanthmukka.pricetrack.data.repo.PriceCheckService
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.price.PriceExtractor
import com.revanthmukka.pricetrack.domain.store.ClaimWindows
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.PriceCheckRoute
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.theme.MoneyTextStyle
import com.revanthmukka.pricetrack.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

/** Items whose price the user can check on the store's own page. */
@HiltViewModel
class CheckQueueViewModel
  @Inject
  constructor(
    prices: PriceCheckService,
    clock: Clock,
  ) : ViewModel() {
    val today: LocalDate = LocalDate.now(clock)
    val items: StateFlow<List<OpenItemRow>?> =
      prices.observeNeedsCheck(today).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
  }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CheckQueueScreen(
  onBack: () -> Unit,
  onOpen: (Long) -> Unit,
  viewModel: CheckQueueViewModel = hiltViewModel(),
) {
  val items by viewModel.items.collectAsStateWithLifecycle()
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(stringResource(R.string.check_queue_title)) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) } },
      )
    },
  ) { padding ->
    val list = items
    when {
      list == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
      list.isEmpty() ->
        EmptyState(
          illustration = R.drawable.illus_tag,
          title = stringResource(R.string.check_queue_empty_title),
          body = stringResource(R.string.check_queue_empty_body),
          modifier = Modifier.fillMaxSize().padding(padding),
        )
      else ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(vertical = Spacing.sm), horizontalAlignment = Alignment.CenterHorizontally) {
          item {
            Text(
              stringResource(R.string.check_queue_help),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm),
            )
          }
          items(list, key = { it.id }) { item ->
            val left = ClaimWindows.daysLeft(item.expiresOn, viewModel.today).toInt()
            ListItem(
              modifier = Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().clickable(role = Role.Button) { onOpen(item.id) },
              overlineContent = { Text(Stores.displayName(item.store)) },
              supportingContent = {
                Text(
                  stringResource(R.string.check_paid, Money.format(item.netUnitCents)) + " · " + pluralStringResource(R.plurals.days_left_short, left, left),
                  style = MaterialTheme.typography.bodySmall.merge(MoneyTextStyle),
                )
              },
            ) { Text(item.description, maxLines = 2, overflow = TextOverflow.Ellipsis) }
          }
        }
    }
  }
}

data class PriceCheckUi(
  val item: OpenItemRow? = null,
  /** Price read from the page the user is looking at (JSON-LD, meta tags...). */
  val found: Long? = null,
  val saving: Boolean = false,
  val saved: String? = null,
)

/** Shows the product page as the user would see it; the price is read from what the page renders. */
@HiltViewModel
class PriceCheckViewModel
  @Inject
  constructor(
    private val prices: PriceCheckService,
    private val db: com.revanthmukka.pricetrack.data.db.AppDatabase,
    savedState: SavedStateHandle,
  ) : ViewModel() {
    private val itemId = savedState.toRoute<PriceCheckRoute>().itemId
    private val _state = MutableStateFlow(PriceCheckUi())
    val state: StateFlow<PriceCheckUi> = _state

    init {
      viewModelScope.launch { _state.value = _state.value.copy(item = db.receiptDao().openItem(itemId)) }
    }

    /** [snippet] is the page's structured data (JSON-LD, price meta tags), collected after it loads. */
    fun onPageData(snippet: String?) {
      val html = snippet?.let { runCatching { (Json.parseToJsonElement(it) as? JsonPrimitive)?.content }.getOrNull() } ?: return
      PriceExtractor.extract(html)?.let { _state.value = _state.value.copy(found = it.cents) }
    }

    fun save(cents: Long) {
      if (_state.value.saving) return
      _state.value = _state.value.copy(saving = true)
      viewModelScope.launch {
        val dropped = prices.record(itemId, cents, "tap")
        val paid = _state.value.item?.netUnitCents ?: 0
        _state.value =
          _state.value.copy(
            saving = false,
            saved = if (dropped) "Saved. It dropped ${Money.format(paid - cents)} below what you paid." else "Saved. No drop below what you paid.",
          )
      }
    }
  }

/** JavaScript that returns only the page's price data (structured data and price meta tags), never personal content. */
private const val PRICE_DATA_JS =
  "(function(){try{var out=[];" +
    "document.querySelectorAll('script[type=\"application/ld+json\"]').forEach(function(s){out.push(s.outerHTML)});" +
    "document.querySelectorAll('meta[property*=\"price\"],meta[itemprop*=\"price\"],[itemprop=\"price\"]').forEach(function(m){out.push(m.outerHTML)});" +
    "var n=document.getElementById('__NEXT_DATA__');if(n&&n.textContent.length<2000000)out.push(n.outerHTML);" +
    "return out.join('\\n').slice(0,3000000);}catch(e){return ''}})()"

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PriceCheckScreen(
  onBack: () -> Unit,
  viewModel: PriceCheckViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val snackbar = remember { SnackbarHostState() }
  val scope = rememberCoroutineScope()
  var progress by remember { mutableFloatStateOf(0f) }
  var typed by rememberSaveable { mutableStateOf("") }
  LaunchedEffect(state.saved) { state.saved?.let { snackbar.showSnackbar(it) } }
  val item = state.item
  Scaffold(
    snackbarHost = { SnackbarHost(snackbar) },
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(stringResource(R.string.check_title), maxLines = 1)
            if (item != null) Text(Stores.displayName(item.store), style = MaterialTheme.typography.bodySmall)
          }
        },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) } },
      )
    },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      if (progress in 0.01f..0.99f) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
      if (item == null || item.productUrl.isBlank()) {
        EmptyState(
          illustration = R.drawable.illus_tag,
          title = stringResource(R.string.check_no_link_title),
          body = stringResource(R.string.check_no_link_body),
          modifier = Modifier.weight(1f),
        )
      } else {
        val url = item.productUrl
        AndroidView(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          factory = { ctx ->
            WebView(ctx).apply {
              settings.javaScriptEnabled = true
              settings.domStorageEnabled = true
              settings.allowFileAccess = false
              settings.allowContentAccess = false
              if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
              webViewClient =
                object : WebViewClient() {
                  override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                  ): Boolean = !request.url.scheme.orEmpty().startsWith("http")

                  override fun onPageStarted(
                    view: WebView,
                    url: String?,
                    favicon: Bitmap?,
                  ) {
                    progress = 0.1f
                  }

                  override fun onRenderProcessGone(
                    view: WebView,
                    detail: android.webkit.RenderProcessGoneDetail,
                  ): Boolean {
                    // The page's renderer crashed or was reclaimed: drop this WebView instead of the whole app.
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    view.destroy()
                    return true
                  }

                  override fun onPageFinished(
                    view: WebView,
                    url: String?,
                  ) {
                    progress = 1f
                    view.evaluateJavascript(PRICE_DATA_JS) { viewModel.onPageData(it) }
                    // Single-page stores render prices late; read once more shortly after.
                    view.postDelayed({ view.evaluateJavascript(PRICE_DATA_JS) { viewModel.onPageData(it) } }, LATE_READ_MS)
                  }
                }
              loadUrl(url)
            }
          },
          onRelease = { it.destroy() },
        )
      }
      if (item != null) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
          Column(Modifier.fillMaxWidth().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(item.description, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.check_paid, Money.format(item.netUnitCents)), style = MaterialTheme.typography.bodyMedium.merge(MoneyTextStyle))
            val found = state.found
            if (found != null) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                  stringResource(R.string.check_found, Money.format(found)),
                  style = MaterialTheme.typography.titleMedium.merge(MoneyTextStyle),
                  modifier = Modifier.weight(1f),
                )
                Button(onClick = { viewModel.save(found) }, enabled = !state.saving) { Text(stringResource(R.string.check_save_price)) }
              }
            } else {
              Text(stringResource(R.string.check_not_found), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              OutlinedTextField(
                value = typed,
                onValueChange = { typed = it.take(10) },
                label = { Text(stringResource(R.string.check_type_price)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
              )
              Spacer(Modifier.width(Spacing.sm))
              val cents = Money.parseCents(typed)
              Button(onClick = { cents?.let { scope.launch { viewModel.save(it) } } }, enabled = cents != null && cents > 0 && !state.saving) {
                Text(stringResource(R.string.action_save))
              }
            }
          }
        }
      }
    }
  }
}

private const val LATE_READ_MS = 2_500L
