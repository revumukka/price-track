package com.revanthmukka.pricetrack.domain.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StoreIconSourcesTest {
  private val xml =
    """
    <?xml version="1.0" encoding="utf-8"?>
    <resources>
      <iconback img1="iconback" />
      <item component="ComponentInfo{com.walmart.android/com.walmart.android.app.main.MainActivity}" drawable="walmart" />
      <item component="ComponentInfo{com.walmart.android/com.walmart.android.Legacy}" drawable="walmart_alt"/>
      <item component="ComponentInfo{com.target.ui/com.target.ui.Main}" drawable="target_round" />
      <item component=":CALENDAR" drawable="calendar" />
      <item component="ComponentInfo{com.costco.app.android/x.Main}" drawable="" />
    </resources>
    """.trimIndent()

  @Test fun parses_app_filter_entries() {
    val entries = StoreIconSources.parseAppFilter(xml)
    assertEquals(4, entries.size)
    assertEquals("walmart", entries.first().second)
  }

  @Test fun launcher_activity_entry_wins_then_any_entry_for_the_package() {
    val entries = StoreIconSources.parseAppFilter(xml)
    assertEquals("walmart_alt", StoreIconSources.drawableFor(entries, "com.walmart.android", "com.walmart.android.Legacy"))
    assertEquals("walmart", StoreIconSources.drawableFor(entries, "com.walmart.android", "unknown.Activity"))
    assertEquals("target_round", StoreIconSources.drawableFor(entries, "com.target.ui", null))
    assertNull(StoreIconSources.drawableFor(entries, "com.costco.app.android", null))
    assertNull(StoreIconSources.drawableFor(entries, "com.bestbuy.android", null))
  }

  @Test fun cuscon_style_entries_match_by_package_and_miss_costco() {
    // Synthetic entries shaped like Cuscon's appfilter (component names change, so any activity counts).
    val entries =
      StoreIconSources.parseAppFilter(
        """
        <item component="ComponentInfo{com.bestbuy.android/com.bestbuy.android.activity.SplashActivity}" drawable="best_buy" />
        <item component="ComponentInfo{com.walmart.android/com.walmart.glass.integration.splash.SplashActivity}" drawable="walmart" />
        """.trimIndent(),
      )
    assertEquals("best_buy", StoreIconSources.drawableFor(entries, "com.bestbuy.android", "com.bestbuy.android.NewLauncher"))
    assertEquals("walmart", StoreIconSources.drawableFor(entries, "com.walmart.android", null))
    assertNull(StoreIconSources.drawableFor(entries, "com.costco.app.android", null))
    assertNull(StoreIconSources.drawableFor(entries, "com.rfi.sams.android", null))
  }

  @Test fun fallback_order_by_setting() {
    assertEquals(listOf(StoreIconSources.Source.CUSCON, StoreIconSources.Source.APP, StoreIconSources.Source.TILE), StoreIconSources.order("app"))
    assertEquals(
      listOf(StoreIconSources.Source.PACK, StoreIconSources.Source.CUSCON, StoreIconSources.Source.APP, StoreIconSources.Source.TILE),
      StoreIconSources.order("pack:com.example.icons"),
    )
    assertEquals(listOf(StoreIconSources.Source.TILE), StoreIconSources.order("tiles"))
    assertEquals(listOf(StoreIconSources.Source.THEMED, StoreIconSources.Source.APP, StoreIconSources.Source.TILE), StoreIconSources.order("themed"))
    assertEquals("com.example.icons", StoreIconSources.packOf("pack:com.example.icons"))
    assertNull(StoreIconSources.packOf("app"))
  }

  @Test fun every_store_has_art_or_a_package() {
    StoreIds.ALL.forEach { id -> assertEquals(true, id in StoreIconSources.packages) }
  }
}
