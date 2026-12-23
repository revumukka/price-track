package com.revanthmukka.pricetrack.domain.intake

import com.revanthmukka.pricetrack.domain.store.IdTypes
import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductLinksTest {
  private fun ref(url: String): ProductRef = ProductLinks.parse(url) ?: throw AssertionError("expected a product for $url")

  @Test
  fun `target tcin links`() {
    val r = ref("https://www.target.com/p/threshold-ceramic-vase/-/A-54191097?ref=tgt_adv_xsp&AFID=google#lnk=sametab")
    assertEquals(StoreIds.TARGET, r.store)
    assertEquals("54191097", r.productId)
    assertEquals(IdTypes.TCIN, r.idType)
    assertEquals("https://www.target.com/p/threshold-ceramic-vase/-/A-54191097", r.url)

    val v = ref("https://www.target.com/p/kids-hoodie/-/A-12345678?preselect=87654321&clkid=abc")
    assertEquals("87654321", v.productId)
    assertEquals("https://www.target.com/p/kids-hoodie/-/A-12345678?preselect=87654321", v.url)

    assertEquals("123456789", ref("https://intl.target.com/p/-/A-123456789").productId)
  }

  @Test
  fun `best buy sku and product code links`() {
    val r = ref("https://www.bestbuy.com/site/apple-airpods-pro-2/6447382.p?skuId=6447382&intl=nosplash&utm_source=email")
    assertEquals(StoreIds.BEST_BUY, r.store)
    assertEquals("6447382", r.productId)
    assertEquals(IdTypes.SKU, r.idType)
    assertEquals("https://www.bestbuy.com/site/apple-airpods-pro-2/6447382.p?skuId=6447382", r.url)

    assertEquals("6505727", ref("https://www.bestbuy.com/site/some-tv/6505727.p").productId)
    assertEquals("6505727", ref("https://www.bestbuy.com/site/some-tv/1111111.p?skuId=6505727").productId)

    val code = ref("https://www.bestbuy.com/product/sample-wireless-headphones/J7XK2QZ9RT?cmp=RMX")
    assertEquals("J7XK2QZ9RT", code.productId)
    assertEquals(IdTypes.OTHER, code.idType)
    assertEquals("https://www.bestbuy.com/product/sample-wireless-headphones/J7XK2QZ9RT", code.url)

    val withSku = ref("https://www.bestbuy.com/product/sample-wireless-headphones/J7XK2QZ9RT/sku/6501234")
    assertEquals("6501234", withSku.productId)
    assertEquals(IdTypes.SKU, withSku.idType)
  }

  @Test
  fun `home depot walmart sams club and costco links`() {
    val hd = ref("https://www.homedepot.com/p/DEWALT-20V-MAX-Cordless-Drill-DCD771C2/312345678?MERCH=REC-_-pip")
    assertEquals(StoreIds.HOME_DEPOT, hd.store)
    assertEquals("312345678", hd.productId)
    assertEquals(IdTypes.HOME_DEPOT, hd.idType)
    assertEquals("https://www.homedepot.com/p/DEWALT-20V-MAX-Cordless-Drill-DCD771C2/312345678", hd.url)

    val wm = ref("https://www.walmart.com/ip/Great-Value-Paper-Towels/123456789?athbdg=L1600&from=/search")
    assertEquals(StoreIds.WALMART, wm.store)
    assertEquals("123456789", wm.productId)
    assertEquals(IdTypes.WALMART_ITEM, wm.idType)
    assertEquals("https://www.walmart.com/ip/Great-Value-Paper-Towels/123456789", wm.url)
    assertEquals("987654321", ref("https://walmart.com/ip/987654321").productId)

    val sams = ref("https://www.samsclub.com/ip/members-mark-paper-towels/prod24512345?xid=plp")
    assertEquals(StoreIds.SAMS_CLUB, sams.store)
    assertEquals("prod24512345", sams.productId)
    assertEquals(IdTypes.SAMS_ITEM, sams.idType)
    assertEquals("980012345", ref("https://www.samsclub.com/ip/members-mark-water/980012345").productId)

    val costco = ref("https://www.costco.com/sample-55-inch-tv.product.4000123456.html?langId=-1#reviews")
    assertEquals(StoreIds.COSTCO, costco.store)
    assertEquals("4000123456", costco.productId)
    assertEquals(IdTypes.OTHER, costco.idType)
    assertEquals("https://www.costco.com/sample-55-inch-tv.product.4000123456.html", costco.url)
  }

  @Test
  fun `amazon asin links on every host and short links`() {
    val urls =
      listOf(
        "https://www.amazon.com/Sample-Smart-Speaker/dp/B0TEST1234/ref=sr_1_1?keywords=speaker&tag=aff-20",
        "https://amazon.com/gp/product/B0TEST1234?psc=1",
        "https://smile.amazon.com/gp/aw/d/B0TEST1234",
        "http://www.amazon.com/dp/B0TEST1234",
      )
    for (u in urls) {
      val r = ref(u)
      assertEquals(u, StoreIds.AMAZON, r.store)
      assertEquals(u, "B0TEST1234", r.productId)
      assertEquals(u, IdTypes.ASIN, r.idType)
      assertEquals(u, "https://www.amazon.com/dp/B0TEST1234", r.url)
    }
    for (u in listOf("https://a.co/d/3xAmPlE", "https://amzn.to/4SaMpLe")) {
      val r = ref(u)
      assertEquals(StoreIds.AMAZON, r.store)
      assertEquals("", r.productId)
      assertEquals(IdTypes.OTHER, r.idType)
    }
  }

  @Test
  fun `non product links are ignored`() {
    val urls =
      listOf(
        "https://www.target.com/s?searchTerm=vase",
        "https://www.target.com/cart",
        "https://www.target.com/c/home-decor/-/N-5xtnr",
        "https://www.bestbuy.com/site/searchpage.jsp?st=airpods",
        "https://www.bestbuy.com/cart",
        "https://www.homedepot.com/b/Tools/N-5yc1vZc1xy",
        "https://www.walmart.com/search?q=towels",
        "https://www.walmart.com/cp/electronics/3944",
        "https://www.amazon.com/s?k=speaker",
        "https://www.amazon.com/gp/cart/view.html",
        "https://www.samsclub.com/c/electronics/1086",
        "https://www.costco.com/televisions.html",
        "https://www.example.com/p/thing/-/A-12345678",
        "not a url",
        "",
      )
    for (u in urls) assertNull(u, ProductLinks.parse(u))
  }

  @Test
  fun `findAll reads hrefs and plain urls and dedupes`() {
    val html =
      """
      <p>Thanks! <a href="https://www.target.com/p/vase/-/A-54191097?ref=email&amp;cid=1">Vase</a>
      <a href="https://www.target.com/p/vase/-/A-54191097">Vase again</a></p>
      See also https://www.walmart.com/ip/Towels/123456789, or <https://www.amazon.com/dp/B0TEST1234>.
      Wrapped: https://www.google.com/url?q=https%3A%2F%2Fwww.bestbuy.com%2Fsite%2Fx%2F6447382.p%3FskuId%3D6447382&sa=D
      Search: https://www.target.com/s?searchTerm=vase
      """.trimIndent()
    val refs = ProductLinks.findAll(html)
    assertEquals(listOf("54191097", "123456789", "B0TEST1234", "6447382"), refs.map { it.productId })
    assertEquals(listOf(StoreIds.TARGET, StoreIds.WALMART, StoreIds.AMAZON, StoreIds.BEST_BUY), refs.map { it.store })
    assertEquals(emptyList<ProductRef>(), ProductLinks.findAll(""))
  }
}
