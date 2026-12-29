package com.revanthmukka.pricetrack.ui.sync.sams

import android.content.ClipData
import android.content.Intent
import android.webkit.WebView
import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.outlined.Info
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
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.revanthmukka.pricetrack.BuildConfig
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.ui.sync.StoreOrigins
import com.revanthmukka.pricetrack.ui.sync.ThirdPartySignIn
import com.revanthmukka.pricetrack.ui.sync.createCostcoWebView
import com.revanthmukka.pricetrack.ui.theme.AppTheme
import com.revanthmukka.pricetrack.ui.theme.Spacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Sam's Club purchase import for one store account. The user signs in to samsclub.com THEMSELVES
 * in this WebView (the account's own profile); the app never reads or stores credentials and never
 * touches a human check. "Sign in with Google / Apple" pages are not opened. Once signed in, the
 * importer reads the purchase history inside the page; [onDone] hands back after it finished
 * (see [SamsSyncResults] for what was saved).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SamsSyncScreen(
  accountId: Long,
  onBack: () -> Unit,
  onDone: () -> Unit,
  viewModel: SamsSyncViewModel = hiltViewModel(),
) {
  LaunchedEffect(accountId) { viewModel.bind(accountId) }
  val state by viewModel.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var webView by remember { mutableStateOf<WebView?>(null) }
  var loadingProgress by remember { mutableIntStateOf(0) }
  var webGeneration by remember { mutableIntStateOf(0) }
  var canGoBack by remember { mutableStateOf(false) }
  var menuOpen by rememberSaveable { mutableStateOf(false) }
  val onMessage by rememberUpdatedState(viewModel::onBridgeMessage)
  val onPage: (String?, String?, String?, Boolean) -> Unit by rememberUpdatedState { host: String?, path: String?, probe: String?, loaded: Boolean ->
    viewModel.onPage(host, path, probe, loaded)
  }

  LaunchedEffect(viewModel, webView) {
    val view = webView ?: return@LaunchedEffect
    launch { viewModel.scriptFlow.collect { s -> view.evaluateJavascript(s.js) { result -> viewModel.onInjectResult(s.tag, result) } } }
    launch { viewModel.navigationFlow.collect { view.loadUrl(it) } }
    // No receipt file: photograph what the order page shows, for on-device OCR (memory only).
    launch {
      viewModel.renderFlow.collect { trip ->
        // Draw the whole page in tiles on the main thread, then let the page move on; encode off it.
        val tiles = snapshotTiles(view)
        viewModel.onRenderDrawn(trip, tiles.size)
        viewModel.onRenderedTiles(trip, kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { tiles.map { pngOf(it) } })
      }
    }
    // Single-page navigations don't always fire page callbacks, so look again every few seconds.
    while (true) {
      probe(view) { host, path, result -> onPage(host, path, result, false) }
      delay(PROBE_MS)
    }
  }
  LaunchedEffect(state.thirdPartyBlocked) {
    if (state.thirdPartyBlocked) {
      delay(NOTICE_MS)
      viewModel.dismissNotice()
    }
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
  BackHandler(enabled = canGoBack) { webView?.goBack() }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
              Icon(Icons.Outlined.Lock, contentDescription = stringResource(R.string.sams_secure), modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(Spacing.xs))
              Text(state.host ?: SamsProtocol.HOST, maxLines = 1, style = MaterialTheme.typography.titleMedium)
            }
            Text(
              state.account?.label ?: stringResource(R.string.sams_title),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
            )
          }
        },
        navigationIcon = {
          IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.sams_back)) }
        },
        actions = {
          IconButton(onClick = { webView?.reload() }) { Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.sams_reload)) }
          IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.sams_more)) }
          DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
              text = { Text(stringResource(R.string.sams_copy_diagnostics)) },
              onClick = {
                menuOpen = false
                copyDiagnostics()
              },
            )
            DropdownMenuItem(
              text = { Text(stringResource(R.string.sams_sign_out)) },
              onClick = {
                menuOpen = false
                viewModel.signOut()
                webView?.loadUrl(SamsProtocol.HOME_URL)
              },
            )
          }
        },
      )
    },
    bottomBar = {
      SamsPanel(
        state = state,
        onImport = viewModel::startImport,
        onCancel = viewModel::cancel,
        onReset = viewModel::reset,
        onDone = onDone,
        onCopyDiagnostics = copyDiagnostics,
      )
    },
  ) { padding ->
    Column(Modifier.fillMaxSize().padding(padding)) {
      if (loadingProgress in 1..99) LinearProgressIndicator(progress = { loadingProgress / 100f }, modifier = Modifier.fillMaxWidth())
      val id = state.accountId
      if (id == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return@Column
      }
      key(webGeneration, id) {
        AndroidView(
          modifier = Modifier.fillMaxSize(),
          onRelease = { released ->
            if (webView === released) webView = null
            released.stopLoading()
            released.destroy()
          },
          factory = { ctx ->
            // Whole-page drawing for the OCR fallback (process-wide; must come before the WebView exists).
            WebView.enableSlowWholeDocumentDraw()
            createCostcoWebView(
              ctx,
              onCreated = viewModel::attachSession,
              captureScript = ctx.assets.open("sams_capture.js").bufferedReader().use { it.readText() },
              onMessage = { onMessage(it) },
              onProgress = { loadingProgress = it },
              onNavigated = { view ->
                canGoBack = view.canGoBack()
                probe(view) { host, path, result -> onPage(host, path, result, true) }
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
              allowedOrigins = StoreOrigins.SAMS,
              interceptNavigation = { uri -> ThirdPartySignIn.blocks(uri.host).also { if (it) viewModel.onThirdPartyBlocked() } },
            ).also {
              webView = it
              it.loadUrl(SamsProtocol.HOME_URL)
            }
          },
        )
      }
    }
  }
}

@Composable
private fun SamsPanel(
  state: SamsSyncState,
  onImport: () -> Unit,
  onCancel: () -> Unit,
  onReset: () -> Unit,
  onDone: () -> Unit,
  onCopyDiagnostics: () -> Unit,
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
      if (state.thirdPartyBlocked) {
        StatusRow(Icons.Outlined.Info, stringResource(R.string.sams_use_email), MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(Spacing.sm))
      }
      when (val phase = state.phase) {
        SamsPhase.Browsing -> {
          StatusRow(
            if (state.signedIn) Icons.Outlined.CheckCircle else Icons.Outlined.Lock,
            stringResource(if (state.signedIn) R.string.sams_signed_in else R.string.sams_sign_in_hint),
            if (state.signedIn) AppTheme.extended.savings else MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Spacer(Modifier.height(Spacing.md))
          Button(onClick = onImport, enabled = state.onSamsHost, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sams_import)) }
          Text(
            stringResource(R.string.sams_privacy),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm),
          )
        }
        is SamsPhase.Importing -> {
          val text =
            when {
              phase.saving -> stringResource(R.string.sams_saving)
              phase.stopping -> stringResource(R.string.sams_stopping)
              phase.steps > 0 -> pluralStringResource(R.plurals.sams_reading_n_of, phase.steps, phase.step, phase.steps)
              else -> phase.message.ifBlank { stringResource(R.string.sams_saving) }
            }
          Text(text, style = MaterialTheme.typography.bodyMedium)
          Spacer(Modifier.height(Spacing.sm))
          if (phase.steps > 0) {
            LinearProgressIndicator(progress = { phase.step.toFloat() / phase.steps }, modifier = Modifier.fillMaxWidth())
          } else {
            LinearProgressIndicator(Modifier.fillMaxWidth())
          }
          Text(
            pluralStringResource(R.plurals.sams_received, state.received, state.received),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.sm),
          )
          if (state.stalledSeconds >= STALL_SECONDS) {
            Text(
              pluralStringResource(R.plurals.sams_stalled, state.stalledSeconds, state.stalledSeconds),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.error,
              modifier = Modifier.padding(top = Spacing.sm),
            )
            TextButton(onClick = onCopyDiagnostics, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sams_copy_diagnostics)) }
          }
          if (!phase.saving && !phase.stopping) {
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sams_cancel)) }
          }
        }
        SamsPhase.NeedsYou -> {
          StatusRow(Icons.Outlined.Info, stringResource(R.string.sams_needs_you), MaterialTheme.colorScheme.primary)
          Spacer(Modifier.height(Spacing.md))
          Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sams_continue)) }
        }
        is SamsPhase.Done -> {
          val message =
            buildString {
              append(
                if (phase.imported > 0) {
                  pluralStringResource(R.plurals.sams_done_imported, phase.imported, phase.imported)
                } else {
                  stringResource(R.string.sams_done_none)
                },
              )
              if (phase.detailFailures > 0) append(' ').append(pluralStringResource(R.plurals.sams_detail_failures, phase.detailFailures, phase.detailFailures))
              if (phase.stopped) append(' ').append(stringResource(R.string.sams_done_stopped))
            }
          StatusRow(Icons.Outlined.CheckCircle, message, AppTheme.extended.savings)
          Spacer(Modifier.height(Spacing.md))
          Row {
            OutlinedButton(onClick = onReset, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.sams_sync_again)) }
            Spacer(Modifier.width(Spacing.sm))
            Button(onClick = onDone, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.sams_done)) }
          }
        }
        is SamsPhase.Failed -> {
          val message =
            when (phase.reason) {
              SamsFailure.SIGNED_OUT -> stringResource(R.string.sams_failed_signed_out)
              SamsFailure.SITE_CHANGED -> stringResource(R.string.sams_failed_site_changed)
              SamsFailure.NO_RESPONSE -> stringResource(R.string.sams_failed_no_response)
              SamsFailure.NOT_STARTED -> stringResource(R.string.sams_failed_not_started)
              SamsFailure.SAVE -> stringResource(R.string.sams_failed_save, phase.detail)
              SamsFailure.OTHER -> stringResource(R.string.sams_failed_other, phase.detail)
            }
          StatusRow(Icons.Outlined.ErrorOutline, message, MaterialTheme.colorScheme.error)
          Row {
            TextButton(onClick = onReset, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sams_try_again)) }
            TextButton(onClick = onCopyDiagnostics, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sams_copy_diagnostics)) }
          }
        }
      }
    }
  }
}

@Composable
private fun StatusRow(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  text: String,
  tint: androidx.compose.ui.graphics.Color,
) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(Spacing.sm))
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
  }
}

private fun probe(
  view: WebView,
  onResult: (host: String?, path: String?, probe: String?) -> Unit,
) {
  val uri = view.url?.toUri()
  val host = uri?.host
  if (!SamsProtocol.isSamsHost(host)) {
    onResult(host, uri?.path, null)
    return
  }
  view.evaluateJavascript(SamsProtocol.PAGE_PROBE) { result -> onResult(host, uri?.path, result?.trim('"')) }
}

/** The page from top to bottom in screen-sized tiles (at most [MAX_TILES]), restoring the scroll position. */
@androidx.annotation.MainThread
private suspend fun snapshotTiles(view: WebView): List<android.graphics.Bitmap> {
  if (view.width <= 0 || view.height <= 0) return emptyList()
  val contentPx = (view.contentHeight * view.resources.displayMetrics.density).toInt().coerceAtLeast(view.height)
  val startY = view.scrollY
  val out = mutableListOf<android.graphics.Bitmap>()
  try {
    for (top in com.revanthmukka.pricetrack.domain.receipt.OcrTiles.tops(contentPx, view.height, MAX_TILES)) {
      view.scrollTo(0, top)
      delay(TILE_SETTLE_MS)
      val bitmap = androidx.core.graphics.createBitmap(view.width, view.height)
      view.draw(android.graphics.Canvas(bitmap))
      out += bitmap
    }
  } finally {
    view.scrollTo(0, startY)
  }
  return out
}

private const val MAX_TILES = 8
private const val TILE_SETTLE_MS = 250L

@androidx.annotation.WorkerThread
private fun pngOf(bitmap: android.graphics.Bitmap): ByteArray =
  try {
    java.io.ByteArrayOutputStream().use { out ->
      bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, PNG_QUALITY, out)
      out.toByteArray()
    }
  } finally {
    bitmap.recycle()
  }

private const val PNG_QUALITY = 100
private const val PROBE_MS = 2_500L
private const val NOTICE_MS = 6_000L
private const val STALL_SECONDS = 60
