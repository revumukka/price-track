package com.revanthmukka.pricetrack.domain.store

/**
 * Store icons drawn from what's on the user's own phone (nothing bundled): an installed icon pack's
 * drawable for the store app, the store app's own launcher icon, or the app's designed tile.
 */
object StoreIconSources {
  /** Store app packages (main id first, then known alternates). Only these are ever queried. */
  val packages: Map<String, List<String>> =
    mapOf(
      StoreIds.COSTCO to listOf("com.costco.app.android"),
      StoreIds.SAMS_CLUB to listOf("com.rfi.sams.android"),
      StoreIds.BEST_BUY to listOf("com.bestbuy.android"),
      StoreIds.TARGET to listOf("com.target.ui"),
      StoreIds.HOME_DEPOT to listOf("com.thehomedepot"),
      StoreIds.WALMART to listOf("com.walmart.android"),
      StoreIds.AMAZON to listOf("com.amazon.mShop.android.shopping", "in.amazon.mShop.android.shopping"),
    )

  /**
   * Cuscon (github.com/MiepHD/cuscon), the default source when installed. It has no license file, so
   * nothing of it is bundled: its drawables are only read from the installed pack at runtime.
   */
  val CUSCON: List<String> = listOf("com.froxot.cuscon", "com.froxot.cuscon.foss")

  /** Settings choice: "app" (default: Cuscon if installed, then the store app's icon), "tiles", "themed", or "pack:<package>". */
  const val STYLE_APP = "app"
  const val STYLE_TILES = "tiles"
  const val STYLE_THEMED = "themed"
  const val PACK_PREFIX = "pack:"

  enum class Source { CUSCON, PACK, APP, THEMED, TILE }

  /**
   * Where to look, in order; the designed tile always ends the list. Default: Cuscon, then the store
   * app's own icon. A pack the user picked comes first, then Cuscon, then the app icon.
   */
  fun order(style: String): List<Source> =
    when {
      style == STYLE_TILES -> listOf(Source.TILE)
      style == STYLE_THEMED -> listOf(Source.THEMED, Source.APP, Source.TILE)
      style.startsWith(PACK_PREFIX) -> listOf(Source.PACK, Source.CUSCON, Source.APP, Source.TILE)
      else -> listOf(Source.CUSCON, Source.APP, Source.TILE)
    }

  fun packOf(style: String): String? = style.removePrefix(PACK_PREFIX).takeIf { style.startsWith(PACK_PREFIX) && it.isNotBlank() }

  private val COMPONENT = Regex("""ComponentInfo\{([^/}]+)/([^}]*)\}""")
  private val ITEM = Regex("""<item\b([^>]*)/?>""")
  private val ATTR = Regex("""(\w+)\s*=\s*"([^"]*)"""")

  /**
   * appfilter entries as (component, drawable) pairs from the plain XML text of an icon pack's
   * assets/appfilter.xml (the compiled res/xml one is read with a pull parser into the same pairs).
   */
  fun parseAppFilter(xml: String): List<Pair<String, String>> =
    ITEM.findAll(xml).mapNotNull { m ->
      val attrs = ATTR.findAll(m.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
      val component = attrs["component"] ?: return@mapNotNull null
      val drawable = attrs["drawable"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
      component to drawable
    }.toList()

  /**
   * The pack's drawable for a store app: an entry for its launcher activity first, else any entry for
   * the package. Null when the pack doesn't theme that app.
   */
  fun drawableFor(
    entries: List<Pair<String, String>>,
    packageName: String,
    launcherActivity: String?,
  ): String? {
    val parsed = entries.mapNotNull { (component, drawable) -> COMPONENT.find(component)?.let { Triple(it.groupValues[1], it.groupValues[2], drawable) } }
    val mine = parsed.filter { it.first == packageName }
    return (mine.firstOrNull { launcherActivity != null && it.second == launcherActivity } ?: mine.firstOrNull())?.third
  }
}
