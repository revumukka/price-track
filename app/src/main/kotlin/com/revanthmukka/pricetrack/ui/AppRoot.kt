package com.revanthmukka.pricetrack.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.WindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.window.core.layout.WindowSizeClass
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsScreen
import com.revanthmukka.pricetrack.ui.card.BarcodeScreen
import com.revanthmukka.pricetrack.ui.card.MemberCardScreen
import com.revanthmukka.pricetrack.ui.common.LocalShortcuts
import com.revanthmukka.pricetrack.ui.common.Shortcut
import com.revanthmukka.pricetrack.ui.deals.DealsScreen
import com.revanthmukka.pricetrack.ui.history.HistoryScreen
import com.revanthmukka.pricetrack.ui.intake.PurchaseEditorScreen
import com.revanthmukka.pricetrack.ui.intake.SavingsBookScreen
import com.revanthmukka.pricetrack.ui.members.MemberWizardHost
import com.revanthmukka.pricetrack.ui.pricecheck.CheckQueueScreen
import com.revanthmukka.pricetrack.ui.pricecheck.PriceCheckScreen
import com.revanthmukka.pricetrack.ui.receipts.ReceiptsScreen
import com.revanthmukka.pricetrack.ui.savings.SavingsScreen
import com.revanthmukka.pricetrack.ui.settings.SettingsScreen
import com.revanthmukka.pricetrack.ui.sync.CostcoSyncScreen
import com.revanthmukka.pricetrack.ui.sync.SyncAccountPicker
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

/** Open requests from notifications, the app shortcut, the Quick Settings tile and onboarding. */
object OpenTargets {
  const val CARD = "card"
  const val SYNC_PREFIX = "sync:"
  const val ADD_STORE = "add_store"
}

@Serializable data object AdjustmentsRoute

@Serializable data object ReceiptsRoute

@Serializable data object DealsRoute

@Serializable data object HistoryRoute

@Serializable data object SettingsRoute

/** Stores: every store account (sign-ins and cards). A top-level tab; Settings opens from its gear. */
@Serializable data object StoresRoute

/**
 * The one "Add a store" flow. [store] set skips the picker ("Connect Sam's Club"); [accountId] > 0 is
 * Fix (that account's website again, never a new account); [cardOnly] is "Just add a card".
 */
@Serializable data class AddStoreRoute(
  val store: String = "",
  val accountId: Long = -1,
  val cardOnly: Boolean = false,
)

/** The visible samsclub.com sign-in and purchase history import for one store account. */
@Serializable data class SamsSyncRoute(
  val accountId: Long,
)

/** Savings: opened from History on compact windows, also a rail/drawer destination on wider ones. */
@Serializable data object SavingsRoute

/** [accountId] -1 means the first account; [all] walks through every account. */
@Serializable data class CostcoSyncRoute(
  val accountId: Long = -1,
  val all: Boolean = false,
)

/** Review or add a purchase: [mode] is manual, shared (from the share sheet), barcode or link. */
@Serializable data class PurchaseEditorRoute(
  val mode: String = MODE_MANUAL,
  val upc: String = "",
  val url: String = "",
  val store: String = "",
) {
  companion object {
    const val MODE_MANUAL = "manual"
    const val MODE_SHARED = "shared"
    const val MODE_BARCODE = "barcode"
    const val MODE_LINK = "link"
  }
}

@Serializable data object CheckQueueRoute

/** "Show card": a member's membership barcode, full screen and bright ([accountId] -1 = last used). */
@Serializable data class MemberCardRoute(
  val accountId: Long = -1,
)

/** A receipt or order barcode, full screen and bright, for the returns desk. */
@Serializable data class BarcodeRoute(
  val value: String,
  val title: String,
  val subtitle: String = "",
)

/**
 * The visible Costco.com prices page (after a challenge paused the automatic lookups, the user
 * continues here): [dealIds] comma-separated, empty = every Costco deal missing a price.
 */
@Serializable data class CostcoPricesRoute(
  val dealIds: String = "",
)

/** Add Sam's Club Instant Savings from shared screenshots or a pasted list ([fromShare] = take the shared text). */
@Serializable data class SavingsBookRoute(
  val fromShare: Boolean = false,
)

@Serializable data class PriceCheckRoute(
  val itemId: Long,
)

enum class TopLevel(
  val route: Any,
  val routeClass: KClass<*>,
  val label: Int,
  val icon: ImageVector,
) {
  ADJUSTMENTS(AdjustmentsRoute, AdjustmentsRoute::class, R.string.nav_adjustments, Icons.Outlined.Savings),
  RECEIPTS(ReceiptsRoute, ReceiptsRoute::class, R.string.nav_receipts, Icons.AutoMirrored.Outlined.ReceiptLong),
  DEALS(DealsRoute, DealsRoute::class, R.string.nav_deals, Icons.Outlined.LocalOffer),
  HISTORY(HistoryRoute, HistoryRoute::class, R.string.nav_history, Icons.Outlined.History),
  STORES(StoresRoute, StoresRoute::class, R.string.nav_stores, Icons.Outlined.Storefront),
}

/**
 * Navigation chrome for every window size class (including the newer Large and Extra-large widths):
 * bottom bar on compact windows (Fold cover screen, split screen, pop-up view) and in tabletop
 * posture, navigation rail on medium/expanded windows (Fold inner screen), and a permanent
 * navigation drawer from 1200 dp wide (desktop windows, external displays).
 */
fun navigationTypeFor(info: WindowAdaptiveInfo): NavigationSuiteType {
  val size = info.windowSizeClass
  return when {
    info.windowPosture.isTabletop -> NavigationSuiteType.NavigationBar
    size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_LARGE_LOWER_BOUND) -> NavigationSuiteType.NavigationDrawer
    size.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND) -> NavigationSuiteType.NavigationRail
    else -> NavigationSuiteType.NavigationBar
  }
}

/**
 * Savings is an extra destination only where there is room (rail and drawer); the bottom bar on
 * the cover screen keeps five tabs and Savings opens from History instead.
 */
fun showsSavingsDestination(type: NavigationSuiteType): Boolean =
  type == NavigationSuiteType.NavigationRail || type == NavigationSuiteType.NavigationDrawer

/** Stateless shell, used by [AppRoot] and by the adaptive layout tests. */
@Composable
fun AppNavigationShell(
  selected: TopLevel?,
  showNavigation: Boolean,
  onSelect: (TopLevel) -> Unit,
  savingsSelected: Boolean = false,
  onSelectSavings: (() -> Unit)? = null,
  content: @Composable () -> Unit,
) {
  val info = currentWindowAdaptiveInfoV2()
  val type = navigationTypeFor(info)
  val savingsLabel = stringResource(R.string.nav_savings)
  NavigationSuiteScaffold(
    layoutType = if (showNavigation) type else NavigationSuiteType.None,
    navigationSuiteItems = {
      TopLevel.entries.forEach { tl ->
        item(
          selected = selected == tl && !savingsSelected,
          onClick = { onSelect(tl) },
          icon = { Icon(tl.icon, contentDescription = null) },
          label = { NavLabel(stringResource(tl.label)) },
        )
        if (tl == TopLevel.HISTORY && onSelectSavings != null && showsSavingsDestination(type)) {
          item(
            selected = savingsSelected,
            onClick = onSelectSavings,
            icon = { Icon(Icons.Outlined.BarChart, contentDescription = null) },
            label = { NavLabel(savingsLabel) },
          )
        }
      }
    },
  ) {
    // Keep content out of display cutouts in landscape (cover screen) without double-padding bars.
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
      content()
    }
  }
}

/** Single line that shrinks in very narrow bars (pop-up view, split screen) instead of wrapping. */
@Composable
private fun NavLabel(text: String) {
  Text(
    text,
    maxLines = 1,
    autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
  )
}

@Composable
fun AppRoot(instanceId: String = "") {
  val navController = rememberNavController()
  val snackbar = remember { SnackbarHostState() }
  val external: ExternalRequestsViewModel = hiltViewModel()
  LaunchedEffect(external) { external.announcements.collect { snackbar.showSnackbar(it) } }
  val backStack by navController.currentBackStackEntryAsState()
  val destination = backStack?.destination
  val selected = TopLevel.entries.firstOrNull { tl -> destination?.hierarchy?.any { it.hasRoute(tl.routeClass) } == true }
  val shortcuts = LocalShortcuts.current
  val accountsViewModel: AccountsViewModel = hiltViewModel()
  val shared by external.shared.collectAsStateWithLifecycle()
  val openRequest by external.openRequest.collectAsStateWithLifecycle()
  // Something was shared to Price Track (email, PDF, screenshot, link): open the purchase editor for it.
  LaunchedEffect(shared) {
    val payload = shared ?: return@LaunchedEffect
    // Only the window that received the share opens it (another Price Track window may be on screen too).
    if (payload.target.isEmpty() || payload.target == instanceId) {
      navController.navigate(PurchaseEditorRoute(mode = PurchaseEditorRoute.MODE_SHARED))
    }
  }
  var showUpdate by rememberSaveable { mutableStateOf(false) }
  LaunchedEffect(openRequest) {
    val request = openRequest ?: return@LaunchedEffect
    when {
      request == com.revanthmukka.pricetrack.notifications.Notifier.OPEN_CHECK_QUEUE -> navController.navigate(CheckQueueRoute)
      request == OpenTargets.CARD -> navController.navigate(MemberCardRoute()) { launchSingleTop = true }
      request == com.revanthmukka.pricetrack.notifications.Notifier.OPEN_UPDATE -> showUpdate = true
      request == OpenTargets.ADD_STORE -> navController.navigate(AddStoreRoute()) { launchSingleTop = true }
      request.startsWith(OpenTargets.SYNC_PREFIX) ->
        request.removePrefix(OpenTargets.SYNC_PREFIX).toLongOrNull()?.let { navController.navigate(CostcoSyncRoute(accountId = it)) }
      else -> return@LaunchedEffect
    }
    external.consumeOpenRequest()
  }
  // In-app updates: the sheet opens from the Home banner, the notification and Settings.
  val updateViewModel: com.revanthmukka.pricetrack.ui.update.UpdateViewModel = hiltViewModel()
  val update by updateViewModel.state.collectAsStateWithLifecycle()
  // Check for updates on every open or resume (15 min rule); a ready update installs once the app is in the background.
  val updateLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
  androidx.compose.runtime.DisposableEffect(updateLifecycle, updateViewModel) {
    val observer =
      androidx.lifecycle.LifecycleEventObserver { _, event ->
        when (event) {
          androidx.lifecycle.Lifecycle.Event.ON_START -> updateViewModel.onStart()
          androidx.lifecycle.Lifecycle.Event.ON_STOP -> updateViewModel.onStop()
          else -> Unit
        }
      }
    updateLifecycle.lifecycle.addObserver(observer)
    onDispose { updateLifecycle.lifecycle.removeObserver(observer) }
  }
  // "Updated to 2.4.2" once, with the release notes behind "What's new".
  var whatsNew by rememberSaveable { mutableStateOf<String?>(null) }
  val updatedResources = androidx.compose.ui.platform.LocalResources.current
  LaunchedEffect(updateViewModel) {
    val version = updateViewModel.consumeUpdatedVersion() ?: return@LaunchedEffect
    val result =
      snackbar.showSnackbar(
        updatedResources.getString(R.string.updated_to, version),
        actionLabel = updatedResources.getString(R.string.action_whats_new),
        duration = androidx.compose.material3.SnackbarDuration.Long,
      )
    if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) whatsNew = version
  }
  whatsNew?.let { v ->
    com.revanthmukka.pricetrack.ui.update.WhatsNewDialog(version = v, notes = updateViewModel.notesForCurrent(), onDismiss = { whatsNew = null })
  }
  if (showUpdate && update.release != null) {
    com.revanthmukka.pricetrack.ui.update.UpdateSheet(
      state = update,
      onUpdate = updateViewModel::update,
      onCancel = updateViewModel::cancel,
      onLater = {
        updateViewModel.later()
        showUpdate = false
      },
      onSkip = {
        updateViewModel.skip()
        showUpdate = false
      },
      onContinueInstall = updateViewModel::continueInstall,
      onPermissionExplained = updateViewModel::permissionExplained,
      onDismiss = { showUpdate = false },
    )
  }
  val accounts by accountsViewModel.accounts.collectAsStateWithLifecycle()
  val costcoMembers = accounts.filter { it.store == StoreIds.COSTCO }
  var pickingSyncAccount by rememberSaveable { mutableStateOf(false) }
  // The member wizard (null = hidden, 0 = new member, otherwise the member being edited).
  var wizard by rememberSaveable { mutableStateOf<Long?>(null) }
  MemberWizardHost(
    target = wizard,
    viewModel = accountsViewModel,
    onTarget = { wizard = it },
    onConnectCostco = { id -> navController.navigate(AddStoreRoute(store = StoreIds.COSTCO, accountId = id)) },
  )
  // A store account's website: Costco or Sam's Club (the only stores with a sign-in import).
  val openStoreSite: (String, Long) -> Unit = { store, id ->
    navController.navigate(if (store == StoreIds.SAMS_CLUB) SamsSyncRoute(id) else CostcoSyncRoute(accountId = id))
  }
  // One Costco member: go straight to its sign-in. Several: ask which one (or sync them all).
  val openSync: () -> Unit = {
    if (costcoMembers.size > 1) pickingSyncAccount = true else navController.navigate(CostcoSyncRoute(costcoMembers.firstOrNull()?.id ?: -1))
  }
  if (pickingSyncAccount) {
    SyncAccountPicker(
      accounts = costcoMembers,
      onPick = { id ->
        pickingSyncAccount = false
        navController.navigate(if (id == null) CostcoSyncRoute(all = true) else CostcoSyncRoute(accountId = id))
      },
      onDismiss = { pickingSyncAccount = false },
    )
  }

  // Ctrl+1 ... Ctrl+5 switch tabs from a hardware keyboard.
  LaunchedEffect(shortcuts) {
    shortcuts.events.collect { s ->
      val index =
        when (s) {
          Shortcut.TAB_1 -> 0
          Shortcut.TAB_2 -> 1
          Shortcut.TAB_3 -> 2
          Shortcut.TAB_4 -> 3
          Shortcut.TAB_5 -> 4
          else -> null
        }
      if (index != null) navController.navigateTopLevel(TopLevel.entries[index].route)
    }
  }

  // Costco.com prices, looked up in a hidden page while the app is open (never on a visible Costco page).
  val onCostcoPage =
    destination?.hasRoute(CostcoSyncRoute::class) == true ||
      destination?.hasRoute(CostcoPricesRoute::class) == true ||
      destination?.hasRoute(SamsSyncRoute::class) == true
  com.revanthmukka.pricetrack.ui.prices.AutoCostcoPricesHost(suppressed = onCostcoPage)
  com.revanthmukka.pricetrack.ui.prices.SamsInstantSavingsHost(suppressed = onCostcoPage)
  com.revanthmukka.pricetrack.ui.sync.HiddenReceiptSyncHost(suppressed = onCostcoPage)
  RefreshSnackbars(snackbar, onSignIn = { navController.navigate(CostcoSyncRoute(accountId = it)) })

  // Savings: a rail/drawer destination on wide windows; on compact ones a full screen (with Back) opened from History.
  val onSavings = destination?.hasRoute(SavingsRoute::class) == true
  val savingsInNavigation = showsSavingsDestination(navigationTypeFor(currentWindowAdaptiveInfoV2()))
  AppNavigationShell(
    selected = selected,
    showNavigation = selected != null || destination == null || (onSavings && savingsInNavigation),
    onSelect = {
      // Leave Savings first so its entry isn't saved into (and restored with) another tab's stack.
      if (onSavings) navController.popBackStack()
      navController.navigateTopLevel(it.route)
    },
    savingsSelected = onSavings,
    onSelectSavings = { navController.navigateTopLevel(SavingsRoute) },
  ) {
    NavHost(navController = navController, startDestination = AdjustmentsRoute, modifier = Modifier.fillMaxSize()) {
      composable<AdjustmentsRoute> {
        AdjustmentsScreen(
          snackbar = snackbar,
          onOpenSync = openSync,
          onOpenDeals = { navController.navigateTopLevel(DealsRoute) },
          onOpenCheckQueue = { navController.navigate(CheckQueueRoute) },
          onAddPurchase = { navController.navigate(PurchaseEditorRoute()) },
          onShowCard = { navController.navigate(MemberCardRoute()) },
          onAddMembers = { navController.navigate(AddStoreRoute()) },
          onOpenSettings = { navController.navigate(SettingsRoute) { launchSingleTop = true } },
          onSyncMember = { id -> navController.navigate(CostcoSyncRoute(accountId = id)) },
          onShowMemberCard = { navController.navigate(MemberCardRoute(accountId = it)) },
          onShowBarcode = { value, title, subtitle -> navController.navigate(BarcodeRoute(value, title, subtitle)) },
          topBanner = {
            val release = update.release
            val ready = update.phase as? com.revanthmukka.pricetrack.data.update.UpdatePhase.Ready
            if (ready != null) {
              com.revanthmukka.pricetrack.ui.update.UpdateReadyBanner(
                version = ready.version,
                onRestart = updateViewModel::installReady,
                modifier = Modifier.padding(horizontal = com.revanthmukka.pricetrack.ui.theme.Spacing.lg, vertical = com.revanthmukka.pricetrack.ui.theme.Spacing.xs),
              )
            } else if (update.showBanner && release != null) {
              com.revanthmukka.pricetrack.ui.update.UpdateBanner(
                version = release.version.toString(),
                onOpen = { showUpdate = true },
                onDismiss = updateViewModel::dismissBanner,
                modifier = Modifier.padding(horizontal = com.revanthmukka.pricetrack.ui.theme.Spacing.lg, vertical = com.revanthmukka.pricetrack.ui.theme.Spacing.xs),
              )
            }
          },
        )
      }
      composable<ReceiptsRoute> {
        ReceiptsScreen(
          snackbar = snackbar,
          onOpenSync = openSync,
          onAddReceipt = { navController.navigate(PurchaseEditorRoute()) },
          onScanned = { upc -> navController.navigate(PurchaseEditorRoute(mode = PurchaseEditorRoute.MODE_BARCODE, upc = upc)) },
          onCheckPrice = { itemId -> navController.navigate(PriceCheckRoute(itemId)) },
          onShowBarcode = { value, title, subtitle -> navController.navigate(BarcodeRoute(value, title, subtitle)) },
        )
      }
      composable<DealsRoute> {
        DealsScreen(
          snackbar = snackbar,
          onAddSavingsBook = { navController.navigate(SavingsBookRoute()) },
          onContinueCostcoPrices = { navController.navigate(CostcoPricesRoute()) },
          onConnectSams =
            if (accounts.none { it.store == StoreIds.SAMS_CLUB }) ({ navController.navigate(AddStoreRoute(store = StoreIds.SAMS_CLUB)) }) else null,
        )
      }
      composable<CostcoPricesRoute> { com.revanthmukka.pricetrack.ui.prices.CostcoPricesScreen(onBack = { navController.popBackStack() }) }
      composable<HistoryRoute> {
        HistoryScreen(snackbar = snackbar, onOpenSavings = { navController.navigate(SavingsRoute) { launchSingleTop = true } })
      }
      composable<SavingsRoute> {
        SavingsScreen(onBack = if (savingsInNavigation) null else ({ navController.popBackStack() }))
      }
      composable<SettingsRoute> {
        SettingsScreen(
          snackbar = snackbar,
          onBack = { navController.popBackStack() },
          onOpenUpdate = { showUpdate = true },
        )
      }
      composable<StoresRoute> {
        com.revanthmukka.pricetrack.ui.stores.StoresScreen(
          snackbar = snackbar,
          viewModel = accountsViewModel,
          actions =
            com.revanthmukka.pricetrack.ui.stores.StoresActions(
              onAdd = { navController.navigate(AddStoreRoute()) },
              onAddCard = { navController.navigate(AddStoreRoute(cardOnly = true)) },
              onSettings = { navController.navigate(SettingsRoute) { launchSingleTop = true } },
              onShowCard = { navController.navigate(MemberCardRoute(accountId = it)) },
              onSync = { a -> openStoreSite(a.store, a.id) },
              onFix = { a -> navController.navigate(AddStoreRoute(store = a.store, accountId = a.id)) },
              onEdit = { wizard = it },
              onMove = accountsViewModel::move,
              onReimport = { a ->
                accountsViewModel.reimportHistory(a.id)
                openStoreSite(a.store, a.id)
              },
              onDisconnect = accountsViewModel::signOut,
              onSaveSuggestion = accountsViewModel::acceptCardSuggestion,
              onDismissSuggestion = accountsViewModel::dismissCardSuggestion,
            ),
        )
      }
      composable<AddStoreRoute> {
        com.revanthmukka.pricetrack.ui.stores.AddStoreScreen(
          onClose = { navController.popBackStack() },
          onOpenSignIn = openStoreSite,
        )
      }
      composable<SamsSyncRoute> { entry ->
        com.revanthmukka.pricetrack.ui.sync.sams.SamsSyncScreen(
          accountId = entry.toRoute<SamsSyncRoute>().accountId,
          onBack = { navController.popBackStack() },
          onDone = { navController.popBackStack() },
        )
      }
      composable<MemberCardRoute> {
        MemberCardScreen(
          onBack = { navController.popBackStack() },
          onAddCardNumber = { navController.navigate(AddStoreRoute(cardOnly = true)) },
        )
      }
      composable<BarcodeRoute> { entry -> BarcodeScreen(entry.toRoute(), onBack = { navController.popBackStack() }) }
      composable<CostcoSyncRoute> {
        CostcoSyncScreen(
          onBack = { navController.popBackStack() },
          onDone = {
            val fromFlow = navController.previousBackStackEntry?.destination?.hasRoute(AddStoreRoute::class) == true
            navController.popBackStack()
            if (!fromFlow) navController.navigateTopLevel(AdjustmentsRoute)
          },
        )
      }
      composable<PurchaseEditorRoute> {
        PurchaseEditorScreen(
          onBack = { navController.popBackStack() },
          onSaved = { message ->
            navController.popBackStack()
            navController.navigateTopLevel(ReceiptsRoute)
            external.announce(message)
          },
          onOpenSavingsBook = {
            navController.popBackStack()
            navController.navigate(SavingsBookRoute(fromShare = true))
          },
        )
      }
      composable<SavingsBookRoute> {
        SavingsBookScreen(
          onBack = { navController.popBackStack() },
          onSaved = { message ->
            navController.popBackStack()
            navController.navigateTopLevel(DealsRoute)
            external.announce(message)
          },
        )
      }
      composable<CheckQueueRoute> {
        CheckQueueScreen(onBack = { navController.popBackStack() }, onOpen = { navController.navigate(PriceCheckRoute(it)) })
      }
      composable<PriceCheckRoute> {
        PriceCheckScreen(onBack = { navController.popBackStack() })
      }
    }
  }
}

private fun NavHostController.navigateTopLevel(route: Any) {
  navigate(route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
  }
}

/** After a pull to refresh: the one-line summary, "Sign in to Costco to sync <name>", or a challenge to continue. */
@Composable
private fun RefreshSnackbars(
  snackbar: SnackbarHostState,
  onSignIn: (Long) -> Unit,
  refreshVm: com.revanthmukka.pricetrack.ui.sync.RefreshViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel(),
) {
  val resources = androidx.compose.ui.platform.LocalResources.current
  LaunchedEffect(refreshVm) {
    refreshVm.events.collect { event ->
      when (event) {
        is com.revanthmukka.pricetrack.ui.sync.RefreshEvent.Summary -> {
          val s = event.summary
          val text =
            buildString {
              append(if (s.receipts > 0) resources.getQuantityString(R.plurals.refresh_updated, s.receipts, s.receipts) else resources.getString(R.string.refresh_up_to_date))
              if (s.movedToHistory > 0) append(' ').append(resources.getQuantityString(R.plurals.refresh_moved, s.movedToHistory, s.movedToHistory))
            }
          snackbar.showSnackbar(text)
        }
        is com.revanthmukka.pricetrack.ui.sync.RefreshEvent.SignInNeeded -> {
          val text =
            if (event.name.isBlank()) resources.getString(R.string.refresh_sign_in_unnamed) else resources.getString(R.string.refresh_sign_in, event.name)
          val result = snackbar.showSnackbar(text, actionLabel = resources.getString(R.string.action_sign_in), duration = androidx.compose.material3.SnackbarDuration.Long)
          if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) onSignIn(event.memberId)
        }
        is com.revanthmukka.pricetrack.ui.sync.RefreshEvent.Challenge -> {
          val result =
            snackbar.showSnackbar(
              resources.getString(R.string.prices_needs_user),
              actionLabel = resources.getString(R.string.action_continue),
              duration = androidx.compose.material3.SnackbarDuration.Long,
            )
          if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) onSignIn(event.memberId)
        }
      }
    }
  }
}
