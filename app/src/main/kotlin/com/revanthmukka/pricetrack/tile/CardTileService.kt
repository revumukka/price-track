package com.revanthmukka.pricetrack.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.revanthmukka.pricetrack.MainActivity
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.notifications.Notifier
import com.revanthmukka.pricetrack.ui.OpenTargets

/** Intent that opens "Show card" (the last used member's membership barcode). */
fun showCardIntent(context: Context): Intent =
  Intent(context, MainActivity::class.java)
    .setAction(Intent.ACTION_VIEW)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    .putExtra(Notifier.EXTRA_OPEN, OpenTargets.CARD)

/** Launcher long-press shortcut "Show my card" (dynamic, so it also works for the debug build's package). */
fun publishCardShortcut(context: Context) {
  runCatching {
    ShortcutManagerCompat.pushDynamicShortcut(
      context,
      ShortcutInfoCompat
        .Builder(context, "show_card")
        .setShortLabel(context.getString(R.string.card_shortcut_short))
        .setLongLabel(context.getString(R.string.card_shortcut_long))
        .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_card))
        .setIntent(showCardIntent(context))
        .build(),
    )
  }
}

/** Quick Settings tile: one tap at the register shows the membership barcode. */
class CardTileService : TileService() {
  override fun onStartListening() {
    super.onStartListening()
    qsTile?.apply {
      state = Tile.STATE_INACTIVE
      label = getString(R.string.card_tile_label)
      updateTile()
    }
  }

  // The Intent overload is only used below Android 14, where it is the supported way to collapse.
  @SuppressLint("StartActivityAndCollapseDeprecated")
  override fun onClick() {
    super.onClick()
    val intent = showCardIntent(this)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
      @Suppress("DEPRECATION")
      startActivityAndCollapse(intent)
    }
  }
}
