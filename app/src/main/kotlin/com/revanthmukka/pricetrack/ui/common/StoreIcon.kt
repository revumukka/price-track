package com.revanthmukka.pricetrack.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Handyman
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.Warehouse
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.revanthmukka.pricetrack.domain.store.StoreIds
import com.revanthmukka.pricetrack.domain.store.StorePicker
import com.revanthmukka.pricetrack.domain.store.Stores
import com.revanthmukka.pricetrack.ui.theme.Spacing

/**
 * Original store artwork: a glyph from Material Symbols (Apache-2.0, bundled) on a two-stop gradient
 * inspired by each store's colors. Never a logo, wordmark or trademarked mark.
 */
data class StoreArt(
  val glyph: ImageVector?,
  val light: Pair<Color, Color>,
  val dark: Pair<Color, Color>,
  /** A small dot in the corner for stores whose colors pair a second accent (Best Buy, Walmart). */
  val accent: Color? = null,
) {
  /** Outline color for a selected tile. */
  fun accentFor(dark: Boolean): Color = accent ?: (if (dark) this.dark.first else light.first)
}

object StoreArtwork {
  private val yellow = Color(0xFFFFD23F)

  /** Art for every store the app knows; unknown stores get [fallback] (monogram on slate). */
  val byStore: Map<String, StoreArt> =
    mapOf(
      StoreIds.COSTCO to StoreArt(Icons.Outlined.Warehouse, Color(0xFFC62828) to Color(0xFF1A3A78), Color(0xFFE05252) to Color(0xFF3557A0)),
      StoreIds.SAMS_CLUB to StoreArt(Icons.Outlined.Storefront, Color(0xFF0B63B5) to Color(0xFF0E9AA7), Color(0xFF3D8FDB) to Color(0xFF2BB7C2)),
      StoreIds.BEST_BUY to StoreArt(Icons.Outlined.Tv, Color(0xFF1D3FBF) to Color(0xFF0A2A8A), Color(0xFF4A68DE) to Color(0xFF2846B0), accent = yellow),
      StoreIds.TARGET to StoreArt(Icons.Outlined.ShoppingBag, Color(0xFFD32F2F) to Color(0xFFFF7A6B), Color(0xFFE85A5A) to Color(0xFFFF9A8E)),
      StoreIds.HOME_DEPOT to StoreArt(Icons.Outlined.Handyman, Color(0xFFE8650E) to Color(0xFFFFA726), Color(0xFFF2853A) to Color(0xFFFFBC52)),
      StoreIds.WALMART to StoreArt(Icons.Outlined.ShoppingCart, Color(0xFF0B5FC7) to Color(0xFF1A86E8), Color(0xFF3B86E0) to Color(0xFF5AA8F2), accent = yellow),
      StoreIds.AMAZON to StoreArt(Icons.Outlined.Inventory2, Color(0xFF232F3E) to Color(0xFFE88A1A), Color(0xFF3E4B5C) to Color(0xFFF2A440)),
      StorePicker.OTHER to StoreArt(Icons.Outlined.CreditCard, Color(0xFF4A5568) to Color(0xFF8A94A6), Color(0xFF6B7587) to Color(0xFFA7B0BF)),
    )

  val fallback = StoreArt(null, Color(0xFF4A5568) to Color(0xFF8A94A6), Color(0xFF6B7587) to Color(0xFFA7B0BF))

  fun art(store: String): StoreArt = byStore[store] ?: fallback
}

/** Loads store icons from this phone (store apps, icon packs); null in previews and tests (tiles only). */
val LocalStoreIcons = staticCompositionLocalOf<com.revanthmukka.pricetrack.data.icons.StoreIconLoader?> { null }

/**
 * A store's icon: the store app's own icon from this phone (or an icon pack's, per Settings), clipped
 * to our tile shape; else the designed tile. 24, 40 or 56 dp.
 */
@Composable
fun StoreIcon(
  store: String,
  modifier: Modifier = Modifier,
  size: Dp = 40.dp,
  name: String = Stores.displayName(store),
  dark: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
) {
  val loader = LocalStoreIcons.current
  if (loader != null) {
    val style by loader.style.collectAsState()
    val px = with(LocalDensity.current) { size.roundToPx() }
    val tint = MaterialTheme.colorScheme.onPrimaryContainer.toArgb()
    val background = MaterialTheme.colorScheme.primaryContainer.toArgb()
    val bitmap by produceState<ImageBitmap?>(null, store, px, style, tint, background) {
      value = loader.icon(store, px, tint, background)?.asImageBitmap()
    }
    bitmap?.let { b ->
      Image(
        bitmap = b,
        contentDescription = name.ifEmpty { null },
        modifier = modifier.size(size).clip(RoundedCornerShape(size * CORNER)),
      )
      return
    }
    // Next to Cuscon's borderless outline icons, stores it doesn't cover get a matching outline glyph.
    val cuscon by loader.cuscon.collectAsState()
    if (cuscon != null && style != com.revanthmukka.pricetrack.domain.store.StoreIconSources.STYLE_TILES) {
      StoreOutline(store, modifier, size, name)
      return
    }
  }
  StoreTile(store, modifier, size, name, dark)
}

/** A borderless outline glyph (no background), in the text color, sized like the icon-pack drawings. */
@Composable
fun StoreOutline(
  store: String,
  modifier: Modifier = Modifier,
  size: Dp = 40.dp,
  name: String = Stores.displayName(store),
) {
  val glyph = StoreArtwork.art(store).glyph ?: Icons.Outlined.Storefront
  Box(
    modifier.size(size).then(if (name.isNotEmpty()) Modifier.semantics { contentDescription = name } else Modifier),
    contentAlignment = Alignment.Center,
  ) {
    Icon(glyph, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(size * OUTLINE_GLYPH))
  }
}

/** The designed tile: rounded square, gradient, soft top-left highlight, white glyph; unknown stores show a monogram. */
@Composable
fun StoreTile(
  store: String,
  modifier: Modifier = Modifier,
  size: Dp = 40.dp,
  name: String = Stores.displayName(store),
  dark: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
) {
  val art = StoreArtwork.art(store)
  val (from, to) = if (dark) art.dark else art.light
  Box(
    modifier
      .size(size)
      .clip(RoundedCornerShape(size * CORNER))
      .background(Brush.linearGradient(listOf(from, to), start = Offset.Zero, end = Offset.Infinite))
      .background(Brush.radialGradient(listOf(Color.White.copy(alpha = HIGHLIGHT), Color.Transparent), center = Offset.Zero, radius = size.value * 2f))
      .then(if (name.isNotEmpty()) Modifier.semantics { contentDescription = name } else Modifier),
    contentAlignment = Alignment.Center,
  ) {
    val glyph = art.glyph
    if (glyph != null) {
      Icon(glyph, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * GLYPH))
    } else {
      Text(
        StorePicker.monogram(store, name),
        color = Color.White,
        style = if (size >= 40.dp) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelSmall,
        maxLines = 1,
      )
    }
    art.accent?.let { dot ->
      Box(
        Modifier
          .align(Alignment.TopEnd)
          .padding(size * DOT_INSET)
          .size(size * DOT)
          .clip(RoundedCornerShape(50))
          .background(dot),
      )
    }
  }
}

/** A small store tag for cards and lists: tile plus name. */
@Composable
fun StorePill(
  store: String,
  modifier: Modifier = Modifier,
) {
  val name = Stores.displayName(store)
  Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = modifier) {
    Row(
      Modifier.padding(start = Spacing.xs, end = Spacing.sm, top = 2.dp, bottom = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
      StoreIcon(store, size = 18.dp, name = "")
      Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
  }
}

private const val CORNER = 0.3f
private const val GLYPH = 0.56f
private const val OUTLINE_GLYPH = 0.82f
private const val HIGHLIGHT = 0.28f
private const val DOT = 0.18f
private const val DOT_INSET = 0.12f
