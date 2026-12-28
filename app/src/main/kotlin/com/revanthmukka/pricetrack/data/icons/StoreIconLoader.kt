package com.revanthmukka.pricetrack.data.icons

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.XmlResourceParser
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import androidx.core.content.edit
import androidx.core.graphics.createBitmap
import com.revanthmukka.pricetrack.domain.store.StoreIconSources
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import javax.inject.Inject
import javax.inject.Singleton

/** An installed icon pack the user can pick for store icons. */
data class IconPack(
  val packageName: String,
  val label: String,
)

/**
 * Store icons from the user's own phone: an installed icon pack's drawable for the store app, the
 * store app's own (launcher-themed) icon, or its monochrome layer tinted with our colors. Nothing is
 * bundled or sent anywhere; only the store packages in [StoreIconSources.packages] and icon packs
 * found through their standard intents are looked at (declared in the manifest's <queries>).
 */
@Singleton
class StoreIconLoader
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val pm: PackageManager get() = context.packageManager
    private val cache = LruCache<String, Bitmap>(CACHE_ENTRIES)
    private val missing = HashSet<String>()
    private val packEntries = HashMap<String, List<Pair<String, String>>>()

    private val _style = MutableStateFlow(prefs.getString(KEY_STYLE, StoreIconSources.STYLE_APP) ?: StoreIconSources.STYLE_APP)

    /** Settings choice; StoreIcon redraws when it changes. */
    val style: StateFlow<String> = _style.asStateFlow()

    /** "Get matching store icons" card in Settings, until dismissed. */
    fun cusconPromptDismissed(): Boolean = prefs.getBoolean(KEY_CUSCON_DISMISSED, false)

    fun dismissCusconPrompt() = prefs.edit { putBoolean(KEY_CUSCON_DISMISSED, true) }

    fun setStyle(value: String) {
      prefs.edit { putString(KEY_STYLE, value) }
      clear()
      _style.value = value
    }

    private val _cuscon = MutableStateFlow(findCuscon())

    /** The installed Cuscon pack's package, if any (the default icon source). */
    val cuscon: StateFlow<String?> = _cuscon.asStateFlow()

    private fun findCuscon(): String? = StoreIconSources.CUSCON.firstOrNull { installed(it) }

    /** Drop cached icons (app updated, icon pack changed, app resumed). */
    @Synchronized
    fun clear() {
      cache.evictAll()
      missing.clear()
      packEntries.clear()
      _cuscon.value = findCuscon()
    }

    /** Icon packs installed on the phone (by the common launcher theme intents, plus Cuscon by id). */
    fun iconPacks(): List<IconPack> =
      (
        PACK_INTENTS.flatMap { (action, category) ->
          val intent = Intent(action).apply { category?.let(::addCategory) }
          runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList()).map { it.activityInfo.packageName }
        } + StoreIconSources.CUSCON.filter { installed(it) }
      ).distinct()
        .mapNotNull { pkg -> runCatching { IconPack(pkg, pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()) }.getOrNull() }
        .sortedBy { it.label.lowercase() }

    /** The store's icon at [sizePx] for the current style (or null: draw the designed tile). [tint] colors a themed icon. */
    suspend fun icon(
      store: String,
      sizePx: Int,
      tint: Int,
      background: Int,
    ): Bitmap? {
      val style = _style.value
      val key = "$store|$sizePx|$style|$tint|$background"
      synchronized(this) {
        cache.get(key)?.let { return it }
        if (key in missing) return null
      }
      val bitmap = withContext(Dispatchers.IO) { runCatching { load(store, sizePx, style, tint, background) }.getOrNull() }
      synchronized(this) { if (bitmap != null) cache.put(key, bitmap) else missing += key }
      return bitmap
    }

    private fun load(
      store: String,
      sizePx: Int,
      style: String,
      tint: Int,
      background: Int,
    ): Bitmap? {
      // Icon packs theme a store by its app's package, even when the app itself isn't installed.
      val candidates = StoreIconSources.packages[store] ?: return null
      val pkg = candidates.firstOrNull { installed(it) } ?: candidates.first()
      for (source in StoreIconSources.order(style)) {
        val drawable =
          when (source) {
            StoreIconSources.Source.PACK -> StoreIconSources.packOf(style)?.let { packDrawable(it, pkg) }
            StoreIconSources.Source.APP -> if (installed(pkg)) appIcon(pkg) else null
            StoreIconSources.Source.THEMED -> if (installed(pkg)) themed(pkg, tint, background, sizePx)?.let { return it } else null
            StoreIconSources.Source.TILE -> return null
          }
        if (drawable != null) return render(drawable, sizePx)
      }
      return null
    }

    private fun installed(pkg: String): Boolean = runCatching { pm.getApplicationInfo(pkg, 0) }.isSuccess

    /** The icon the launcher shows for the app (LauncherApps, at this screen's density), else the app icon. */
    private fun appIcon(pkg: String): Drawable? {
      val launcher = context.getSystemService(android.content.pm.LauncherApps::class.java)
      val density = context.resources.displayMetrics.densityDpi
      return runCatching { launcher?.getActivityList(pkg, android.os.Process.myUserHandle())?.firstOrNull()?.getIcon(density) }.getOrNull()
        ?: runCatching { pm.getApplicationIcon(pkg) }.getOrNull()
    }

    /** Material You style: the icon's monochrome layer in our colors (Android 13+, when the app has one). */
    private fun themed(
      pkg: String,
      tint: Int,
      background: Int,
      sizePx: Int,
    ): Bitmap? {
      if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
      val adaptive = appIcon(pkg) as? AdaptiveIconDrawable ?: return null
      val mono = adaptive.monochrome ?: return null
      val bitmap = createBitmap(sizePx, sizePx)
      val canvas = Canvas(bitmap)
      canvas.drawColor(background)
      // Adaptive layers are 108dp with the visible 72dp in the middle: draw the layer 1.5x and centered.
      val inset = sizePx / 4
      mono.setBounds(-inset, -inset, sizePx + inset, sizePx + inset)
      mono.colorFilter = PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN)
      mono.draw(canvas)
      return bitmap
    }

    private fun packDrawable(
      pack: String,
      pkg: String,
    ): Drawable? {
      val entries = synchronized(this) { packEntries[pack] } ?: readAppFilter(pack).also { synchronized(this) { packEntries[pack] = it } }
      val launcher = pm.getLaunchIntentForPackage(pkg)?.component?.className
      val name = StoreIconSources.drawableFor(entries, pkg, launcher) ?: return null
      val res = runCatching { pm.getResourcesForApplication(pack) }.getOrNull() ?: return null

      @Suppress("DiscouragedApi") // icon packs are looked up by name: that's the appfilter contract
      val id = res.getIdentifier(name, "drawable", pack).takeIf { it != 0 } ?: return null
      return runCatching { androidx.core.content.res.ResourcesCompat.getDrawable(res, id, null) }.getOrNull()
    }

    /** res/xml/appfilter.xml (compiled) or assets/appfilter.xml of an icon pack, as (component, drawable) pairs. */
    private fun readAppFilter(pack: String): List<Pair<String, String>> {
      val packContext = runCatching { context.createPackageContext(pack, 0) }.getOrNull() ?: return emptyList()
      val res = packContext.resources

      @Suppress("DiscouragedApi")
      val xmlId = res.getIdentifier("appfilter", "xml", pack)
      if (xmlId != 0) {
        return runCatching { res.getXml(xmlId).use(::pairs) }.getOrDefault(emptyList())
      }
      return runCatching { packContext.assets.open("appfilter.xml").bufferedReader().use { StoreIconSources.parseAppFilter(it.readText()) } }.getOrDefault(emptyList())
    }

    private fun pairs(parser: XmlResourceParser): List<Pair<String, String>> {
      val out = ArrayList<Pair<String, String>>()
      var event = parser.eventType
      while (event != XmlPullParser.END_DOCUMENT) {
        if (event == XmlPullParser.START_TAG && parser.name == "item") {
          val component = parser.getAttributeValue(null, "component")
          val drawable = parser.getAttributeValue(null, "drawable")
          if (!component.isNullOrBlank() && !drawable.isNullOrBlank()) out += component to drawable
        }
        event = parser.next()
      }
      return out
    }

    private fun render(
      drawable: Drawable,
      sizePx: Int,
    ): Bitmap {
      val bitmap = createBitmap(sizePx, sizePx)
      val canvas = Canvas(bitmap)
      if (drawable is AdaptiveIconDrawable) {
        // Full-bleed layers, clipped to our own tile shape by the caller.
        val inset = sizePx / 4
        drawable.background?.apply { setBounds(-inset, -inset, sizePx + inset, sizePx + inset) }?.draw(canvas)
        drawable.foreground?.apply { setBounds(-inset, -inset, sizePx + inset, sizePx + inset) }?.draw(canvas)
      } else {
        drawable.setBounds(0, 0, sizePx, sizePx)
        drawable.draw(canvas)
      }
      return bitmap
    }

    private companion object {
      const val PREFS = "store_icons"
      const val KEY_STYLE = "style"
      const val KEY_CUSCON_DISMISSED = "cuscon_dismissed"
      const val CACHE_ENTRIES = 64

      /** Launcher theme intents icon packs answer (action to optional category). */
      val PACK_INTENTS: List<Pair<String, String?>> =
        listOf(
          "org.adw.launcher.THEMES" to null,
          "com.novalauncher.THEME" to null,
          "com.gau.go.launcherex.theme" to null,
          "com.teslacoilsw.launcher.THEME" to null,
          "com.anddoes.launcher.THEME" to null,
          Intent.ACTION_MAIN to "com.anddoes.launcher.THEME",
          "app.lawnchair.icons.THEMED_ICON" to null,
        )
    }
  }
