package com.revanthmukka.pricetrack

import android.os.Bundle
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.ui.AppRoot
import com.revanthmukka.pricetrack.ui.AppViewModel
import com.revanthmukka.pricetrack.ui.common.KeyboardShortcuts
import com.revanthmukka.pricetrack.ui.common.LocalShortcuts
import com.revanthmukka.pricetrack.ui.common.Shortcut
import com.revanthmukka.pricetrack.ui.onboarding.OnboardingAccounts
import com.revanthmukka.pricetrack.ui.onboarding.OnboardingScreen
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
  private val appViewModel: AppViewModel by viewModels()
  private val shortcuts = KeyboardShortcuts()

  override fun onCreate(savedInstanceState: Bundle?) {
    val splash = installSplashScreen()
    super.onCreate(savedInstanceState)
    splash.setKeepOnScreenCondition { appViewModel.state.value.loading }
    enableEdgeToEdge()
    setContent {
      val state by appViewModel.state.collectAsStateWithLifecycle()
      CompositionLocalProvider(LocalShortcuts provides shortcuts) {
        PriceTrackTheme(dynamicColor = state.settings.dynamicColor) {
          if (!state.loading) {
            if (state.settings.onboardingDone) {
              AppRoot()
            } else {
              OnboardingScreen(
                onFinish = appViewModel::finishOnboarding,
                onNotificationsChoice = appViewModel::setNotifications,
                accountsContent = { OnboardingAccounts(hiltViewModel()) },
              )
            }
          }
        }
      }
    }
  }

  /** Ctrl+key shortcuts from a hardware keyboard (Fold with a Bluetooth keyboard, DeX, desktop windows). */
  override fun onKeyShortcut(
    keyCode: Int,
    event: KeyEvent,
  ): Boolean {
    val shortcut =
      when (keyCode) {
        KeyEvent.KEYCODE_R -> Shortcut.REFRESH
        KeyEvent.KEYCODE_F -> Shortcut.SEARCH
        KeyEvent.KEYCODE_N -> Shortcut.NEW
        KeyEvent.KEYCODE_O -> Shortcut.IMPORT
        KeyEvent.KEYCODE_1 -> Shortcut.TAB_1
        KeyEvent.KEYCODE_2 -> Shortcut.TAB_2
        KeyEvent.KEYCODE_3 -> Shortcut.TAB_3
        KeyEvent.KEYCODE_4 -> Shortcut.TAB_4
        KeyEvent.KEYCODE_5 -> Shortcut.TAB_5
        else -> null
      }
    return (shortcut != null && shortcuts.dispatch(shortcut)) || super.onKeyShortcut(keyCode, event)
  }

  /** Lists the shortcuts in the system keyboard shortcuts helper (Meta + /). */
  override fun onProvideKeyboardShortcuts(
    data: MutableList<KeyboardShortcutGroup>,
    menu: Menu?,
    deviceId: Int,
  ) {
    val ctrl = KeyEvent.META_CTRL_ON
    data +=
      KeyboardShortcutGroup(
        getString(R.string.app_name),
        listOf(
          KeyboardShortcutInfo(getString(R.string.shortcut_refresh), KeyEvent.KEYCODE_R, ctrl),
          KeyboardShortcutInfo(getString(R.string.shortcut_search), KeyEvent.KEYCODE_F, ctrl),
          KeyboardShortcutInfo(getString(R.string.shortcut_new), KeyEvent.KEYCODE_N, ctrl),
          KeyboardShortcutInfo(getString(R.string.shortcut_import), KeyEvent.KEYCODE_O, ctrl),
          KeyboardShortcutInfo(getString(R.string.shortcut_tabs), KeyEvent.KEYCODE_1, ctrl),
        ),
      )
    super.onProvideKeyboardShortcuts(data, menu, deviceId)
  }
}
