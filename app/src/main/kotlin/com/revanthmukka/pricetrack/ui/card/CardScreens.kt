package com.revanthmukka.pricetrack.ui.card

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.barcode.Barcodes
import com.revanthmukka.pricetrack.domain.store.MembershipCards
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.BarcodeRoute
import com.revanthmukka.pricetrack.ui.MemberCardRoute
import com.revanthmukka.pricetrack.ui.common.EmptyState
import com.revanthmukka.pricetrack.ui.stores.MIN_CARD_DIGITS
import com.revanthmukka.pricetrack.ui.theme.Spacing
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A Code 128 barcode drawn crisp (whole-pixel modules, quiet zones) for register scanners. */
@Composable
fun BarcodeImage(
  value: String,
  modifier: Modifier = Modifier,
) {
  val modules = remember(value) { Barcodes.code128(value) }
  val description = stringResource(R.string.cd_barcode, value)
  Canvas(modifier.semantics { contentDescription = description }) {
    if (modules == null) return@Canvas
    val quiet = 10
    val total = modules.size + quiet * 2
    val unit = maxOf(1f, kotlin.math.floor(size.width / total))
    val start = kotlin.math.floor((size.width - unit * modules.size) / 2f)
    // One rectangle per run of dark modules, so wide bars have no hairline seams.
    var i = 0
    while (i < modules.size) {
      if (!modules[i]) {
        i++
        continue
      }
      var end = i
      while (end < modules.size && modules[end]) end++
      drawRect(Color.Black, topLeft = Offset(start + i * unit, 0f), size = Size(unit * (end - i), size.height))
      i = end
    }
  }
}

/** Makes the screen as bright as possible and keeps it on while a barcode is shown; restores both on exit. */
@Composable
fun BrightScreen() {
  val activity = LocalActivity.current
  DisposableEffect(activity) {
    val window = activity?.window
    val previous = window?.attributes?.screenBrightness
    window?.let {
      it.attributes = it.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
      it.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    onDispose {
      window?.let {
        it.attributes = it.attributes.apply { screenBrightness = previous ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        it.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      }
    }
  }
}

/** White, high-contrast barcode page: big bars, the number in large text, who and where. */
@Composable
fun BarcodePage(
  value: String,
  title: String,
  subtitle: String,
  note: String?,
  modifier: Modifier = Modifier,
  store: String? = null,
) {
  Column(
    modifier =
      modifier
        .fillMaxSize()
        .background(Color.White)
        .verticalScroll(rememberScrollState())
        .padding(Spacing.xl),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    store?.let { com.revanthmukka.pricetrack.ui.common.StoreIcon(it, size = 56.dp, dark = false) }
    Text(title, color = Color.Black, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
    if (subtitle.isNotBlank()) Text(subtitle, color = Color(0xFF333333), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.height(Spacing.xl))
    BarcodeImage(value, Modifier.widthIn(max = 560.dp).fillMaxWidth().height(140.dp))
    Spacer(Modifier.height(Spacing.lg))
    Text(
      value.chunked(4).joinToString(" "),
      color = Color.Black,
      fontFamily = FontFamily.Monospace,
      fontWeight = FontWeight.Bold,
      fontSize = 28.sp,
      textAlign = TextAlign.Center,
    )
    if (note != null) {
      Spacer(Modifier.height(Spacing.xl))
      Text(note, color = Color(0xFF555555), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 480.dp))
    }
  }
}

@Composable
private fun BackOverlay(onBack: () -> Unit) {
  Box(Modifier.fillMaxSize().safeDrawingPadding()) {
    IconButton(onClick = onBack, modifier = Modifier.align(Alignment.TopStart)) {
      Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = Color.Black)
    }
  }
}

/** Full-screen receipt or order barcode, for the returns desk. */
@Composable
fun BarcodeScreen(
  route: BarcodeRoute,
  onBack: () -> Unit,
) {
  BrightScreen()
  Box(Modifier.fillMaxSize().background(Color.White)) {
    BarcodePage(route.value, route.title, route.subtitle, note = null, modifier = Modifier.safeDrawingPadding())
    BackOverlay(onBack)
  }
}

@HiltViewModel
class MemberCardViewModel
  @Inject
  constructor(
    accounts: AccountRepository,
    private val settings: SettingsRepository,
    savedState: SavedStateHandle,
  ) : ViewModel() {
    private val requested = savedState.toRoute<MemberCardRoute>().accountId

    /** Members with a card number, in their usual order. */
    val members: StateFlow<List<AccountEntity>?> =
      accounts
        .observeAccounts()
        .map { list -> list.filter { MembershipCards.normalize(it.membershipNumber).length >= MIN_CARD_DIGITS } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    suspend fun startId(): Long = if (requested > 0) requested else settings.lastCardMember() ?: -1

    fun remember(id: Long) {
      viewModelScope.launch { settings.setLastCardMember(id) }
    }
  }

/** "Show card": swipe between members' cards; the screen is bright and stays on. */
@Composable
fun MemberCardScreen(
  onBack: () -> Unit,
  onAddCardNumber: () -> Unit,
  viewModel: MemberCardViewModel = hiltViewModel(),
) {
  val members by viewModel.members.collectAsStateWithLifecycle()
  val list = members ?: return
  if (list.isEmpty()) {
    Box(Modifier.fillMaxSize()) {
      EmptyState(
        illustration = R.drawable.illus_tag,
        title = stringResource(R.string.card_none_title),
        body = stringResource(R.string.card_none_body),
        actionLabel = stringResource(R.string.card_add_number),
        onAction = onAddCardNumber,
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
      )
      IconButton(onClick = onBack, modifier = Modifier.safeDrawingPadding()) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back))
      }
    }
    return
  }
  // Start on the requested member, else the one shown last time.
  val startId by produceState<Long?>(null) { value = viewModel.startId() }
  val start = startId ?: return
  BrightScreen()
  val pager = rememberPagerState(initialPage = list.indexOfFirst { it.id == start }.coerceAtLeast(0)) { list.size }
  LaunchedEffect(pager.currentPage, list) { list.getOrNull(pager.currentPage)?.let { viewModel.remember(it.id) } }
  val note = stringResource(R.string.card_note)
  Box(Modifier.fillMaxSize().background(Color.White)) {
    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize().safeDrawingPadding()) { page ->
      val m = list[page]
      BarcodePage(
        value = m.membershipNumber,
        title = m.label,
        subtitle = Stores.displayName(m.store) + if (list.size > 1) "  ·  ${page + 1} / ${list.size}" else "",
        note = note,
        store = m.store,
      )
    }
    BackOverlay(onBack)
  }
}
