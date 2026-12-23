package com.revanthmukka.pricetrack.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PriceExtractorTest {
  private fun page(
    head: String,
    body: String = "",
  ) = "<html><head>$head</head><body>$body</body></html>"

  private fun ld(json: String) = """<script type="application/ld+json">$json</script>"""

  private fun extract(html: String): ExtractedPrice = PriceExtractor.extract(html) ?: throw AssertionError("no price in $html")

  @Test
  fun `json-ld product with a single offer`() {
    val p =
      extract(
        page(
          ld(
            """{"@context":"https://schema.org","@type":"Product","name":"Sample Blender",
            "offers":{"@type":"Offer","price":"49.99","priceCurrency":"USD","availability":"https://schema.org/InStock"}}""",
          ),
        ),
      )
    assertEquals(ExtractedPrice(4999, "USD", "Sample Blender", "json-ld"), p)
  }

  @Test
  fun `json-ld offers array prefers in stock and skips zero prices`() {
    val p =
      extract(
        page(
          ld(
            """{"@type":"Product","name":"Sample Kettle","offers":[
              {"@type":"Offer","price":0,"priceCurrency":"USD","availability":"InStock"},
              {"@type":"Offer","price":31.5,"priceCurrency":"USD","availability":"https://schema.org/OutOfStock"},
              {"@type":"Offer","price":29.99,"priceCurrency":"USD","availability":"https://schema.org/InStock"}]}""",
          ),
        ),
      )
    assertEquals(2999L, p.cents)
    assertEquals("Sample Kettle", p.name)
  }

  @Test
  fun `json-ld aggregate offer uses lowPrice then price`() {
    val low = extract(page(ld("""{"@type":"Product","name":"Sample Rug","offers":{"@type":"AggregateOffer","lowPrice":"89.00","highPrice":"149.00","priceCurrency":"USD"}}""")))
    assertEquals(8900L, low.cents)
    val price = extract(page(ld("""{"@type":"Product","name":"Sample Rug","offers":{"@type":"AggregateOffer","price":99,"priceCurrency":"USD"}}""")))
    assertEquals(9900L, price.cents)
  }

  @Test
  fun `json-ld graph, top level array and price specification`() {
    val graph =
      extract(
        page(
          ld(
            """{"@context":"https://schema.org","@graph":[{"@type":"WebPage","name":"Sample page"},
            {"@type":"BreadcrumbList","itemListElement":[]},
            {"@type":["Product"],"name":"Sample Drill","offers":{"@type":"Offer",
              "priceSpecification":{"@type":"UnitPriceSpecification","price":129.0,"priceCurrency":"USD"}}}]}""",
          ),
        ),
      )
    assertEquals(ExtractedPrice(12900, "USD", "Sample Drill", "json-ld"), graph)

    val array = extract(page(ld("""[{"@type":"Organization","name":"Shop"},{"@type":"Product","name":"Sample Lamp","offers":{"price":"15","priceCurrency":"USD"}}]""")))
    assertEquals(1500L, array.cents)
    assertEquals("Sample Lamp", array.name)
  }

  @Test
  fun `json-ld string price with dollar sign and comma`() {
    val p = extract(page(ld("""{"@type":"Product","name":"Sample Laptop","offers":{"@type":"Offer","price":"$1,299.99","priceCurrency":"USD"}}""")))
    assertEquals(129999L, p.cents)
  }

  @Test
  fun `json-ld is skipped when malformed and the next source is used`() {
    val html =
      page(
        ld("""{"@type":"Product","name":"Broken" "offers":{""") +
          """<meta property="product:price:amount" content="19.99"><meta property="product:price:currency" content="USD">""" +
          """<meta property="og:title" content="Sample Mug">""",
      )
    assertEquals(ExtractedPrice(1999, "USD", "Sample Mug", "meta"), extract(html))
  }

  @Test
  fun `og price meta fallback`() {
    val p = extract(page("""<meta property="og:price:amount" content="1,049.00"><meta property="og:price:currency" content="USD">"""))
    assertEquals(104900L, p.cents)
    assertEquals("meta", p.source)
  }

  @Test
  fun `itemprop price fallback`() {
    val html =
      page(
        "",
        """<div itemscope itemtype="https://schema.org/Product"><h1 itemprop="name">Sample Chair</h1>
          <div itemprop="offers" itemscope itemtype="https://schema.org/Offer">
            <meta itemprop="priceCurrency" content="USD"><span itemprop="price" content="74.50">$74.50</span>
          </div></div>""",
      )
    assertEquals(ExtractedPrice(7450, "USD", "Sample Chair", "itemprop"), extract(html))

    val textOnly = extract(page("", """<span itemprop="price">$ 8.99</span>"""))
    assertEquals(899L, textOnly.cents)
  }

  @Test
  fun `next data fallback`() {
    val walmart =
      page(
        """<script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"initialData":{"data":{"product":
          {"name":"Sample Towels","priceInfo":{"currentPrice":{"price":15.94,"currencyUnit":"USD"}}}}}}}}</script>""",
      )
    assertEquals(ExtractedPrice(1594, "USD", "Sample Towels", "next-data"), extract(walmart))

    val current = page("""<script id="__NEXT_DATA__">{"a":[{"b":{"currentPrice":{"price":"22.00"}}}]}</script>""")
    assertEquals(2200L, extract(current).cents)

    val finalPrice = page("""<script id="__NEXT_DATA__">{"x":{"finalPrice":7.25,"name":"Sample Soap"}}</script>""")
    assertEquals(ExtractedPrice(725, "USD", "Sample Soap", "next-data"), extract(finalPrice))
  }

  @Test
  fun `embedded price fields in other scripts`() {
    val html = page("""<script>window.__STATE__ = {"item":{"currentPrice":{"currency":"USD","price":12.34}}};</script>""")
    val p = extract(html)
    assertEquals(1234L, p.cents)
    assertEquals("embedded", p.source)
  }

  @Test
  fun `no price gives null and bad input never throws`() {
    assertNull(PriceExtractor.extract(page("<title>Sample</title>", "<p>Out of stock</p>")))
    assertNull(PriceExtractor.extract(""))
    assertNull(PriceExtractor.extract(page(ld("{{{{"), "")))
    assertNull(PriceExtractor.extract(page(ld("""{"@type":"Product","name":"Free thing","offers":{"price":"0.00"}}"""))))
    assertNull(PriceExtractor.extract(page("""<script id="__NEXT_DATA__">not json</script>""")))
    assertNull(PriceExtractor.extract(page(ld("[".repeat(5000)))))
    assertNull(PriceExtractor.extract("<<<>>> \u0000 garbage </script>"))
  }
}
