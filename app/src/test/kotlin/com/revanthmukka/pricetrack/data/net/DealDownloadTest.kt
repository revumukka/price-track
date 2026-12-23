package com.revanthmukka.pricetrack.data.net

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class DealDownloadTest {
  private val img = "https://www.costcoinsider.com/wp-content/uploads/2026/12/Costco-January-2027-Coupon-Book-Page-1.jpg"

  @Test
  fun `user agent is honest and identifies the app`() {
    val ua = HttpFetcher.userAgent("1.0.2")
    assertEquals(
      "PriceTrack/1.0.2 (Android; personal price-adjustment tracker; +https://github.com/revumukka/price-track)",
      ua,
    )
    assertFalse(ua.contains("Mozilla"))
    assertFalse(ua.contains("Chrome"))
  }

  @Test
  fun `refusals and challenge pages are classified as blocked`() {
    val forbidden = HttpFetcher.classify(403, null, "text/html", null, Expect.TEXT, img)
    assertTrue(forbidden is BlockedException)
    assertEquals("www.costcoinsider.com", (forbidden as BlockedException).host)

    val limited = HttpFetcher.classify(429, null, null, "120", Expect.IMAGE, img) as BlockedException
    assertEquals(120L, limited.retryAfterSeconds)
    assertTrue(HttpFetcher.classify(503, null, null, null, Expect.IMAGE, img) is BlockedException)
    // Cloudflare challenge served with 200 and a cf-mitigated header, or HTML where an image belongs.
    assertTrue(HttpFetcher.classify(200, "challenge", "text/html", null, Expect.TEXT, img) is BlockedException)
    assertTrue(HttpFetcher.classify(200, null, "text/html; charset=UTF-8", null, Expect.IMAGE, img) is BlockedException)

    val notFound = HttpFetcher.classify(404, null, null, null, Expect.IMAGE, img)
    assertTrue(notFound is HttpException && notFound !is BlockedException)
    assertNull(HttpFetcher.classify(200, null, "image/jpeg", null, Expect.IMAGE, img))
    assertNull(HttpFetcher.classify(200, null, "text/html", null, Expect.TEXT, "https://www.costcoinsider.com/feed/"))
  }

  @Test
  fun `a refusal stops the batch and refused or skipped pages are never returned as downloaded`() =
    runTest {
      val urls = (1..6).map { img.replace("Page-1", "Page-$it") }
      val calls = mutableListOf<String>()
      val batch =
        PoliteDownloader(concurrency = 1, pauseMs = 0).download(urls) { url ->
          calls += url
          if (url.contains("Page-3")) throw BlockedException("www.costcoinsider.com", 403, url, null)
          byteArrayOf(1, 2, 3)
        }
      assertEquals(urls.take(2), batch.downloaded.map { it.first })
      assertNotNull(batch.blocked)
      // Nothing after the refusal was requested, so the site is left alone for the rest of the run.
      assertEquals(urls.take(3), calls)
      assertTrue(batch.failed.isEmpty())
    }

  @Test
  fun `ordinary failures are reported for retry and never counted as downloaded`() =
    runTest {
      val urls = (1..3).map { img.replace("Page-1", "Page-$it") }
      val batch =
        PoliteDownloader(concurrency = 2, pauseMs = 0).download(urls) { url ->
          if (url.contains("Page-2")) throw IOException("timeout")
          byteArrayOf(9)
        }
      assertEquals(listOf(urls[0], urls[2]), batch.downloaded.map { it.first })
      assertEquals(listOf(urls[1]), batch.failed)
      assertNull(batch.blocked)
    }

  @Test
  fun `never more than two downloads at once`() =
    runTest {
      val inFlight = AtomicInteger(0)
      val peak = AtomicInteger(0)
      val urls = (1..8).map { img.replace("Page-1", "Page-$it") }
      PoliteDownloader(concurrency = 2, pauseMs = 10).download(urls) {
        val now = inFlight.incrementAndGet()
        peak.updateAndGet { maxOf(it, now) }
        delay(50)
        inFlight.decrementAndGet()
        byteArrayOf(0)
      }
      assertEquals(2, peak.get())
    }
}
