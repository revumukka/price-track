package com.revanthmukka.pricetrack.ui.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.icons.IconPack
import com.revanthmukka.pricetrack.domain.store.StoreIconSources
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.ui.common.LocalStoreIcons
import com.revanthmukka.pricetrack.ui.common.StoreIcon
import com.revanthmukka.pricetrack.ui.theme.Spacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Settings > Appearance > Store icons: app icons from this phone, an installed icon pack, themed, or simple tiles. */
@Composable
fun StoreIconsSetting() {
  val loader = LocalStoreIcons.current ?: return
  val style by loader.style.collectAsState()
  val cuscon by loader.cuscon.collectAsState()
  val packs by produceState(emptyList<IconPack>(), cuscon) { value = withContext(Dispatchers.IO) { loader.iconPacks() } }
  var promptHidden by rememberSaveable { mutableStateOf(loader.cusconPromptDismissed()) }
  val uri = LocalUriHandler.current
  val options =
    buildList {
      add(StoreIconSources.STYLE_APP to stringResource(if (cuscon != null) R.string.store_icons_cuscon else R.string.store_icons_app))
      packs.filter { it.packageName !in StoreIconSources.CUSCON }.forEach { add(StoreIconSources.PACK_PREFIX + it.packageName to it.label) }
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(StoreIconSources.STYLE_THEMED to stringResource(R.string.store_icons_themed))
      add(StoreIconSources.STYLE_TILES to stringResource(R.string.store_icons_tiles))
    }
  Column(Modifier.fillMaxWidth()) {
    Text(stringResource(R.string.store_icons_title), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = Spacing.sm))
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm), modifier = Modifier.padding(vertical = Spacing.sm)) {
      listOf(StoreIds.COSTCO, StoreIds.SAMS_CLUB, StoreIds.TARGET, StoreIds.WALMART, StoreIds.AMAZON).forEach { StoreIcon(it, size = 40.dp) }
    }
    if (cuscon == null && !promptHidden) {
      OutlinedCard(Modifier.fillMaxWidth().padding(bottom = Spacing.sm)) {
        Column(Modifier.padding(Spacing.md)) {
          Text(stringResource(R.string.store_icons_get_cuscon), style = MaterialTheme.typography.bodyMedium)
          FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            TextButton(onClick = { uri.openUri(KOMI) }) { Text(stringResource(R.string.store_icons_komi)) }
            TextButton(onClick = { uri.openUri(FDROID) }) { Text(stringResource(R.string.store_icons_fdroid)) }
            TextButton(onClick = { uri.openUri(GITHUB) }) { Text(stringResource(R.string.store_icons_github)) }
            TextButton(onClick = {
              loader.dismissCusconPrompt()
              promptHidden = true
            }) { Text(stringResource(R.string.action_no_thanks)) }
          }
        }
      }
    }
    Column(Modifier.selectableGroup()) {
      options.forEach { (value, label) ->
        Row(
          Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = style == value, role = Role.RadioButton, onClick = { loader.setStyle(value) }),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          RadioButton(selected = style == value, onClick = null)
          Spacer(Modifier.width(Spacing.sm))
          Text(label, style = MaterialTheme.typography.bodyLarge)
        }
      }
    }
  }
}

private const val KOMI = "https://github-store.org/app/?repo=MiepHD/cuscon"
private const val FDROID = "https://f-droid.org/packages/com.froxot.cuscon.foss/"
private const val GITHUB = "https://github.com/MiepHD/cuscon/releases"
