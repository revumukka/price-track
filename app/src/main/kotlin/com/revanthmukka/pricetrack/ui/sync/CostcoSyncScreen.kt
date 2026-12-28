package com.revanthmukka.pricetrack.ui.sync

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.revanthmukka.pricetrack.BuildConfig
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.ui.theme.AppTheme
import com.revanthmukka.pricetrack.ui.theme.Spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "Sync from Costco": the user signs in to costco.com THEMSELVES in this WebView (including any
 * MFA or CAPTCHA, which the app never touches). Credentials are never read or stored. Once a
 * session exists, the importer script runs inside the costco.com page and posts receipts back
 * through a bridge that only the https://www.costco.com origin can reach.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CostcoSyncScreen(
  onBack: () -> Unit,
  onDone: () -> Unit,
  viewModel: CostcoSyncViewModel = hiltViewModel(),
) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var webView by remember { mutableStateOf<WebView?>(null) }
  var loadingProgress by remember { mutableIntStateOf(0) }
  var webGeneration by remember { mutableIntStateOf(0) }
  var canGoBack by remember { mutableStateOf(false) }
  var menuOpen by rememberSaveable { mutableStateOf(false) }
  val onMessage by rememberUpdatedState(viewModel::onBridgeMessage)
  val onPage: (String?, Boolean, Boolean, Boolean) -> Unit by rememberUpdatedState {
    host: String?,
    signedIn: Boolean,
    loaded: Boolean,
    confident: Boolean,
    ->
    viewModel.onPage(host, signedIn, loaded, confident)
  }

  val saveRaw =
    rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
      if (uri != null) viewModel.saveRawExport(uri)
    }
  val pickReceiptsFile =
    rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
      if (uri != null) viewModel.importReceiptsFile(uri)
    }

  LaunchedEffect(viewModel, webView) {
    val view = webView ?: return@LaunchedEffect
    viewModel.scriptFlow.collect { script -> view.evaluateJavascript(script, null) }
  }
  LaunchedEffect(viewModel, webView) {
    val view = webView ?: return@LaunchedEffect
    viewModel.navigationFlow.collect { url -> view.loadUrl(url) }
  }
  val clipboard = LocalClipboard.current
  val scope = rememberCoroutineScope()
  val copyDiagnostics: () -> Unit = {
    val text =
      viewModel.diagnostics(
        appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
        webViewVersion = WebViewCompat.getCurrentWebViewPackage(context)?.versionName ?: "unknown",
        features =
          mapOf(
            "documentStartScript" to WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT),
            "webMessageListener" to WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER),
            "multiProfile" to WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE),
          ),
      )
    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Price Track diagnostics", text))) }
  }
  // SPA navigations don't always fire page callbacks, so re-check the session periodically.
  LaunchedEffect(webView) {
    val view = webView ?: return@LaunchedEffect
    while (true) {
      probeSession(view) { host, signedIn, confident -> onPage(host, signedIn, false, confident) }
      delay(2_500)
    }
  }
  BackHandler(enabled = canGoBack) { webView?.goBack() }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(stringResource(R.string.sync_title), maxLines = 1)
            val account = state.account
            val subtitle =
              when {
                account == null -> stringResource(R.string.sync_subtitle)
                state.syncingAll -> stringResource(R.string.sync_account_n_of, state.queueIndex + 1, state.queue.size, account.label)
                state.accountCount > 1 -> stringResource(R.string.sync_account, account.label)
                else -> stringResource(R.string.sync_subtitle)
              }
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
          }
        },
        navigationIcon = {
          IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back)) }
        },
        actions = {
          IconButton(onClick = { webView?.reload() }) { Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.action_reload)) }
          IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.action_more)) }
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.open_orders_page)) },
              onClick = {
                menuOpen = false
                webView?.loadUrl(BridgeProtocol.ORDERS_URL)
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_copy_diagnostics)) },
              onClick = {
                menuOpen = false
                copyDiagnostics()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.save_raw_json)) },
              enabled = state.hasRawExport,
              onClick = {
                menuOpen = false
                saveRaw.launch("costco-receipts.json")
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.action_sign_out_costco)) },
              onClick = {
                menuOpen = false
                viewModel.signOutCurrent()
                webView?.loadUrl(BridgeProtocol.SIGN_IN_URL)
              },
            )
          }
        },
      )
    },
    bottomBar = {
      SyncPanel(
        state = state,
        onImport = viewModel::startImport,
        onRetry = viewModel::reset,
        onStop = viewModel::stopImport,
        onRetryImport = viewModel::retryImport,
        onDone = onDone,
        onCopyDiagnostics = copyDiagnostics,
        onSkip = viewModel::nextAccount,
        onImportFile = { pickReceiptsFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
      )
    },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      if (loadingProgress in 1..99) {
        LinearProgressIndicator(progress = { loadingProgress / 100f }, modifier = Modifier.fillMaxWidth())
      }
      val accountId = state.account?.id
      if (accountId == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return@Column
      }
      // One WebView per account: each is attached to that account's own profile (cookies + storage).
      key(webGeneration, accountId) {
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
              onMessage = { onMessage(it) },
              onProgress = { loadingProgress = it },
              onNavigated = { view ->
                canGoBack = view.canGoBack()
                probeSession(view) { host, signedIn, confident -> onPage(host, signedIn, true, confident) }
              },
              onExternal = { uri -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) } },
              onRendererGone = {
                webView?.let { dead ->
                  (dead.parent as? android.view.ViewGroup)?.removeView(dead)
                  dead.destroy()
                }
                webView = null
                webGeneration++
              },
            ).also {
              webView = it
              it.loadUrl(BridgeProtocol.SIGN_IN_URL)
            }
          },
        )
      }
    }
  }
}

@Composable
private fun SyncPanel(
  state: CostcoSyncState,
  onImport: () -> Unit,
  onRetry: () -> Unit,
  onStop: () -> Unit = {},
  onRetryImport: () -> Unit = {},
  onDone: () -> Unit,
  onCopyDiagnostics: () -> Unit,
  onSkip: () -> Unit,
  onImportFile: () -> Unit,
) {
  Surface(tonalElevation = 3.dp, shadowElevation = 8.dp) {
    Column(
      Modifier
        .fillMaxWidth()
        .wrapContentWidth()
        .widthIn(max = 640.dp)
        .navigationBarsPadding()
        .imePadding()
        .padding(Spacing.lg)
        .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
      when (val phase = state.phase) {
        SyncPhase.Browsing -> {
          if (!state.isolatedSessions && state.accountCount > 1) {
            Text(
              stringResource(if (state.sessionWasReset) R.string.sync_shared_session_reset else R.string.sync_shared_session_note),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(bottom = Spacing.sm),
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
              if (state.signedIn) Icons.Outlined.CheckCircle else Icons.Outlined.Lock,
              contentDescription = null,
              tint = if (state.signedIn) AppTheme.extended.savings else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(Spacing.sm))
            Text(
              stringResource(if (state.signedIn) R.string.sync_signed_in else R.string.sync_sign_in_hint),
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.weight(1f),
            )
          }
          Spacer(Modifier.height(Spacing.md))
          Button(onClick = onImport, enabled = state.onCostcoHost, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_import_receipts))
          }
          Text(
            stringResource(R.string.sync_privacy_note),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm),
          )
        }
        is SyncPhase.Importing -> {
          Text(phase.message, style = MaterialTheme.typography.bodyMedium)
          Spacer(Modifier.height(Spacing.sm))
          if (phase.progress != null) {
            LinearProgressIndicator(progress = { phase.progress }, modifier = Modifier.fillMaxWidth())
          } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
          }
          Text(
            pluralStringResource(R.plurals.sync_received, state.received, state.received),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm),
          )
          if (state.stalledSeconds >= 60) {
            // No progress for a minute: say so, with a way out (never a silent hang).
            Text(
              pluralStringResource(R.plurals.sync_stalled, state.stalledSeconds, state.stalledSeconds),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
              modifier = Modifier.padding(top = Spacing.sm),
            )
            Row {
              TextButton(onClick = onRetryImport, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_retry)) }
              TextButton(onClick = onCopyDiagnostics, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_copy_diagnostics)) }
            }
          }
          TextButton(onClick = onStop, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.action_stop_continue_later)) }
        }
        is SyncPhase.Done -> {
          if (state.syncingAll && state.results.size > 1) {
            state.results.dropLast(1).forEach { line ->
              Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
          }
          if (state.hasNext) {
            Text(
              stringResource(R.string.sync_next_account, state.queue[state.queueIndex + 1].label),
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = AppTheme.extended.savings)
            Spacer(Modifier.width(Spacing.sm))
            Text(phase.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
          }
          Spacer(Modifier.height(Spacing.md))
          Row {
            OutlinedButton(onClick = onRetry, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_sync_again)) }
            Spacer(Modifier.width(Spacing.sm))
            Button(onClick = onDone, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.action_see_adjustments)) }
          }
        }
        is SyncPhase.Failed -> {
          Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(Spacing.sm))
            Text(phase.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
          }
          AnimatedVisibility(state.log.isNotEmpty()) {
            Text(
              state.log.takeLast(3).joinToString("\n"),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.padding(top = Spacing.sm),
            )
          }
          Row {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.action_try_again)) }
            TextButton(onClick = onCopyDiagnostics) { Text(stringResource(R.string.action_copy_diagnostics)) }
            if (state.hasNext) TextButton(onClick = onSkip) { Text(stringResource(R.string.action_skip_account)) }
          }
          // Always keep the file alternative in reach when the costco.com import fails.
          OutlinedButton(onClick = onImportFile, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.action_import_receipts_file))
          }
        }
      }
    }
  }
}

private fun probeSession(
  view: WebView,
  onResult: (String?, Boolean, Boolean) -> Unit,
) {
  val host = view.url?.toUri()?.host
  if (host != BridgeProtocol.ALLOWED_HOST) {
    onResult(host, false, false)
    return
  }
  view.evaluateJavascript(BridgeProtocol.SESSION_PROBE) { result ->
    onResult(host, BridgeProtocol.probeSaysSignedIn(result), BridgeProtocol.probeIsConfident(result))
  }
}

/** Fallback bridge for WebView builds without WebMessageListener; verifies the page origin itself. */
private class LegacyBridge(
  private val currentUrl: () -> String?,
  private val allowedHosts: Set<String>,
  private val onMessage: (String) -> Unit,
) {
  private val main = Handler(Looper.getMainLooper())

  @JavascriptInterface
  fun postMessage(data: String) {
    main.post {
      val host = currentUrl()?.toUri()?.host
      if (host != null && host.lowercase() in allowedHosts) onMessage(data)
    }
  }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
internal fun createCostcoWebView(
  context: Context,
  onCreated: (WebView) -> Unit,
  captureScript: String,
  onMessage: (String) -> Unit,
  onProgress: (Int) -> Unit,
  onNavigated: (WebView) -> Unit,
  onExternal: (Uri) -> Unit,
  onRendererGone: () -> Unit,
  /** The only origins that get the document-start script and the bridge (see [StoreOrigins]). */
  allowedOrigins: Set<String> = StoreOrigins.COSTCO,
  /** Return true to keep a navigation from loading (e.g. [ThirdPartySignIn] pages). */
  interceptNavigation: (Uri) -> Boolean = { false },
): WebView {
  val view = WebView(context)
  onCreated(view) // attach the account's profile before anything else touches this WebView
  view.settings.apply {
    javaScriptEnabled = true // required by costco.com sign-in; the bridge is origin-restricted below
    domStorageEnabled = true
    allowFileAccess = false
    allowContentAccess = false
    javaScriptCanOpenWindowsAutomatically = false
    setSupportMultipleWindows(false)
    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    // A normal Chrome-like user agent (drops the WebView "wv" marker).
    userAgentString = userAgentString.replace("; wv", "").replace(" Version/4.0", "")
  }
  if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
    WebSettingsCompat.setSafeBrowsingEnabled(view.settings, true)
  }
  CookieManager.getInstance().apply {
    setAcceptCookie(true)
    setAcceptThirdPartyCookies(view, true)
  }

  // Records the API headers costco.com itself sends, so the importer can reuse the same session.
  if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
    WebViewCompat.addDocumentStartJavaScript(view, captureScript, allowedOrigins)
  }
  if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
    WebViewCompat.addWebMessageListener(
      view,
      BridgeProtocol.BRIDGE_NAME,
      allowedOrigins,
    ) { _, message, _, isMainFrame, _ ->
      if (isMainFrame) message.data?.let(onMessage)
    }
  } else {
    view.addJavascriptInterface(LegacyBridge({ view.url }, StoreOrigins.hosts(allowedOrigins), onMessage), BridgeProtocol.BRIDGE_NAME)
  }

  view.webViewClient =
    object : WebViewClient() {
      override fun shouldOverrideUrlLoading(
        v: WebView,
        request: WebResourceRequest,
      ): Boolean {
        val uri = request.url
        if (interceptNavigation(uri)) return true
        return when (uri.scheme) {
          "https" -> false
          else -> {
            onExternal(uri) // mailto:, tel:, intent:, http: etc. never load inside the WebView
            true
          }
        }
      }

      override fun onPageFinished(
        v: WebView,
        url: String?,
      ) {
        onNavigated(v)
      }

      override fun onRenderProcessGone(
        v: WebView,
        detail: android.webkit.RenderProcessGoneDetail?,
      ): Boolean {
        // The page crashed or was killed for memory: drop this WebView and let the UI build a new one.
        onRendererGone()
        return true
      }

      override fun doUpdateVisitedHistory(
        v: WebView,
        url: String?,
        isReload: Boolean,
      ) {
        onNavigated(v)
      }
    }
  view.webChromeClient =
    object : android.webkit.WebChromeClient() {
      override fun onProgressChanged(
        v: WebView,
        newProgress: Int,
      ) {
        onProgress(newProgress)
      }
    }
  return view
}
