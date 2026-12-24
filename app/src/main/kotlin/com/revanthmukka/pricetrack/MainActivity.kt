package com.revanthmukka.pricetrack

import android.content.Intent
import android.net.Uri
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.revanthmukka.pricetrack.data.intake.IntakeInbox
import com.revanthmukka.pricetrack.data.intake.SharedPayload
import com.revanthmukka.pricetrack.notifications.Notifier
import com.revanthmukka.pricetrack.tile.publishCardShortcut
import com.revanthmukka.pricetrack.ui.AccountsViewModel
import com.revanthmukka.pricetrack.ui.AppRoot
import com.revanthmukka.pricetrack.ui.AppViewModel
import com.revanthmukka.pricetrack.ui.OpenTargets
import com.revanthmukka.pricetrack.ui.common.KeyboardShortcuts
import com.revanthmukka.pricetrack.ui.common.LocalShortcuts
import com.revanthmukka.pricetrack.ui.common.Shortcut
import com.revanthmukka.pricetrack.ui.members.MemberWizardHost
import com.revanthmukka.pricetrack.ui.onboarding.OnboardingMembers
import com.revanthmukka.pricetrack.ui.onboarding.OnboardingScreen
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
  private val appViewModel: AppViewModel by viewModels()
  private val shortcuts = KeyboardShortcuts()

  @Inject lateinit var inbox: IntakeInbox

  /** Stable id of this window (kept across rotation and folding), so shares open in the window that got them. */
  private lateinit var instanceId: String

  override fun onCreate(savedInstanceState: Bundle?) {
    val splash = installSplashScreen()
    super.onCreate(savedInstanceState)
    instanceId = savedInstanceState?.getString(KEY_INSTANCE) ?: java.util.UUID.randomUUID().toString()
    splash.setKeepOnScreenCondition { appViewModel.state.value.loading }
    enableEdgeToEdge()
    if (savedInstanceState == null) {
      handleIntent(intent)
      publishCardShortcut(this)
    }
    setContent {
      val state by appViewModel.state.collectAsStateWithLifecycle()
      CompositionLocalProvider(LocalShortcuts provides shortcuts) {
        PriceTrackTheme(dynamicColor = state.settings.dynamicColor) {
          if (!state.loading) {
            if (state.settings.onboardingDone) {
              AppRoot(instanceId)
            } else {
              OnboardingScreen(
                onFinish = appViewModel::finishOnboarding,
                onNotificationsChoice = appViewModel::setNotifications,
                accountsContent = {
                  val members: AccountsViewModel = hiltViewModel()
                  var wizard by rememberSaveable { mutableStateOf<Long?>(null) }
                  OnboardingMembers(members, onOpenWizard = { wizard = it })
                  MemberWizardHost(
                    target = wizard,
                    viewModel = members,
                    onTarget = { wizard = it },
                    // Finish onboarding and open that member's Costco sign-in in the app.
                    onConnectCostco = { id ->
                      inbox.requestOpen(OpenTargets.SYNC_PREFIX + id)
                      appViewModel.finishOnboarding()
                    },
                  )
                },
              )
            }
          }
        }
      }
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putString(KEY_INSTANCE, instanceId)
  }

  private companion object {
    const val KEY_INSTANCE = "instance_id"
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleIntent(intent)
  }

  /** Content shared from another app (order email, PDF, screenshot, product link) or a notification tap. */
  private fun handleIntent(intent: Intent?) {
    if (intent == null) return
    intent.getStringExtra(Notifier.EXTRA_OPEN)?.let { inbox.requestOpen(it) }
    if (intent.action != Intent.ACTION_SEND) return
    val type = intent.type ?: "text/plain"
    inbox.offer(
      SharedPayload(
        mimeType = type,
        text = intent.getStringExtra(Intent.EXTRA_TEXT),
        html = intent.getStringExtra(Intent.EXTRA_HTML_TEXT),
        subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
        streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java),
        target = instanceId,
      ),
    )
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
