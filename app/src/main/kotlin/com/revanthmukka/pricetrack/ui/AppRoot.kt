package com.revanthmukka.pricetrack.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.Savings
import androidx.compose.material.icons.outlined.Settings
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
import androidx.window.core.layout.WindowSizeClass
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsScreen
import com.revanthmukka.pricetrack.ui.common.LocalShortcuts
import com.revanthmukka.pricetrack.ui.common.Shortcut
import com.revanthmukka.pricetrack.ui.deals.DealsScreen
import com.revanthmukka.pricetrack.ui.history.HistoryScreen
import com.revanthmukka.pricetrack.ui.receipts.AddReceiptScreen
import com.revanthmukka.pricetrack.ui.receipts.ReceiptsScreen
import com.revanthmukka.pricetrack.ui.settings.SettingsScreen
import com.revanthmukka.pricetrack.ui.sync.CostcoSyncScreen
import com.revanthmukka.pricetrack.ui.sync.SyncAccountPicker
import kotlinx.serialization.Serializable
import kotlin.reflect.KClass

@Serializable data object AdjustmentsRoute

@Serializable data object ReceiptsRoute

@Serializable data object DealsRoute

@Serializable data object HistoryRoute

@Serializable data object SettingsRoute

/** [accountId] -1 means the first account; [all] walks through every account. */
@Serializable data class CostcoSyncRoute(
  val accountId: Long = -1,
  val all: Boolean = false,
)

@Serializable data object AddReceiptRoute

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
  SETTINGS(SettingsRoute, SettingsRoute::class, R.string.nav_settings, Icons.Outlined.Settings),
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

/** Stateless shell, used by [AppRoot] and by the adaptive layout tests. */
@Composable
fun AppNavigationShell(
  selected: TopLevel?,
  showNavigation: Boolean,
  onSelect: (TopLevel) -> Unit,
  content: @Composable () -> Unit,
) {
  val info = currentWindowAdaptiveInfoV2()
  NavigationSuiteScaffold(
    layoutType = if (showNavigation) navigationTypeFor(info) else NavigationSuiteType.None,
    navigationSuiteItems = {
      TopLevel.entries.forEach { tl ->
        item(
          selected = selected == tl,
          onClick = { onSelect(tl) },
          icon = { Icon(tl.icon, contentDescription = null) },
          label = {
            // Single line that shrinks in very narrow bars (pop-up view, split screen) instead of wrapping.
            Text(
              stringResource(tl.label),
              maxLines = 1,
              autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
            )
          },
        )
      }
    },
  ) {
    // Keep content out of display cutouts in landscape (cover screen) without double-padding bars.
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
      content()
    }
  }
}

@Composable
fun AppRoot() {
  val navController = rememberNavController()
  val snackbar = remember { SnackbarHostState() }
  val backStack by navController.currentBackStackEntryAsState()
  val destination = backStack?.destination
  val selected = TopLevel.entries.firstOrNull { tl -> destination?.hierarchy?.any { it.hasRoute(tl.routeClass) } == true }
  val shortcuts = LocalShortcuts.current
  val accountsViewModel: AccountsViewModel = hiltViewModel()
  val accounts by accountsViewModel.accounts.collectAsStateWithLifecycle()
  var pickingSyncAccount by rememberSaveable { mutableStateOf(false) }
  // One account: go straight to its sign-in. Several: ask which one (or sync them all).
  val openSync: () -> Unit = {
    if (accounts.size > 1) pickingSyncAccount = true else navController.navigate(CostcoSyncRoute(accounts.firstOrNull()?.id ?: -1))
  }
  if (pickingSyncAccount) {
    SyncAccountPicker(
      accounts = accounts,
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

  AppNavigationShell(
    selected = selected,
    showNavigation = selected != null || destination == null,
    onSelect = { navController.navigateTopLevel(it.route) },
  ) {
    NavHost(navController = navController, startDestination = AdjustmentsRoute, modifier = Modifier.fillMaxSize()) {
      composable<AdjustmentsRoute> {
        AdjustmentsScreen(
          snackbar = snackbar,
          onOpenSync = openSync,
          onOpenDeals = { navController.navigateTopLevel(DealsRoute) },
        )
      }
      composable<ReceiptsRoute> {
        ReceiptsScreen(
          snackbar = snackbar,
          onOpenSync = openSync,
          onAddReceipt = { navController.navigate(AddReceiptRoute) },
        )
      }
      composable<DealsRoute> { DealsScreen(snackbar = snackbar) }
      composable<HistoryRoute> { HistoryScreen(snackbar = snackbar) }
      composable<SettingsRoute> { SettingsScreen(snackbar = snackbar) }
      composable<CostcoSyncRoute> {
        CostcoSyncScreen(
          onBack = { navController.popBackStack() },
          onDone = {
            navController.popBackStack()
            navController.navigateTopLevel(AdjustmentsRoute)
          },
        )
      }
      composable<AddReceiptRoute> {
        AddReceiptScreen(onBack = { navController.popBackStack() })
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
