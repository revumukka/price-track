package com.revanthmukka.pricetrack.data.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

open class HttpException(
  val code: Int,
  url: String,
) : IOException("HTTP $code for $url")

/**
 * The site (or its CDN) refused an automated download: HTTP 403/429/503, a Cloudflare challenge
 * (`cf-mitigated`), or an HTML page where an image was expected. Callers stop talking to [host] for
 * the rest of the run and back off; nothing is retried hard and no challenge is ever attempted.
 */
class BlockedException(
  val host: String,
  code: Int,
  url: String,
  /** Seconds from a Retry-After header, when the server sent one. */
  val retryAfterSeconds: Long?,
) : HttpException(code, url)

/** What a download is expected to return; an HTML page instead of an image means a challenge page. */
enum class Expect { TEXT, IMAGE }

/**
 * Small HTTP facade with timeouts (set on the client), a disk cache that revalidates with ETag and
 * If-Modified-Since (set on the client), and retries with backoff for transient network errors.
 */
@Singleton
class HttpFetcher
  @Inject
  constructor(
    private val client: OkHttpClient,
  ) {
    suspend fun text(url: String): String = String(bytes(url, expect = Expect.TEXT), Charsets.UTF_8)

    suspend fun bytes(
      url: String,
      maxBytes: Long = MAX_BYTES,
      expect: Expect = Expect.IMAGE,
    ): ByteArray =
      withRetries {
        withContext(Dispatchers.IO) {
          client.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            classify(resp.code, resp.header("cf-mitigated"), resp.header("Content-Type"), resp.header("Retry-After"), expect, url)
              ?.let { throw it }
            val body = resp.body
            val length = body.contentLength()
            if (length > maxBytes) throw IOException("Response too large ($length bytes) for $url")
            body.bytes().also { if (it.size > maxBytes) throw IOException("Response too large for $url") }
          }
        }
      }

    private suspend fun <T> withRetries(block: suspend () -> T): T {
      var attempt = 0
      var wait = 800L
      while (true) {
        try {
          return block()
        } catch (e: IOException) {
          // Blocks and other HTTP errors are final for this run; only flaky networks and 5xx get another try.
          val retryable = e !is HttpException || (e !is BlockedException && e.code >= 500)
          attempt++
          if (!retryable || attempt >= MAX_ATTEMPTS) throw e
          delay(wait)
          wait *= 2
        }
      }
    }

    companion object {
      private const val MAX_ATTEMPTS = 3
      private const val MAX_BYTES = 15L * 1024 * 1024
      private val BLOCK_CODES = setOf(403, 429, 503)

      /**
       * Honest identification for every non-WebView request (deal feeds and coupon scans). It does
       * not pretend to be a browser, so CDN bot rules see a consistent, contactable client.
       */
      fun userAgent(versionName: String): String =
        "PriceTrack/$versionName (Android; personal price-adjustment tracker; +https://github.com/revumukka/price-track)"

      /** Returns the exception for a response that must not be used, or null when it is fine. */
      fun classify(
        code: Int,
        cfMitigated: String?,
        contentType: String?,
        retryAfter: String?,
        expect: Expect,
        url: String,
      ): IOException? {
        val host = runCatching { URI(url).host }.getOrNull().orEmpty()
        val retry = retryAfter?.trim()?.toLongOrNull()
        val htmlInsteadOfImage = expect == Expect.IMAGE && contentType?.lowercase()?.startsWith("text/html") == true
        return when {
          !cfMitigated.isNullOrBlank() -> BlockedException(host, code, url, retry)
          code in BLOCK_CODES -> BlockedException(host, code, url, retry)
          code !in 200..299 -> HttpException(code, url)
          htmlInsteadOfImage -> BlockedException(host, code, url, retry)
          else -> null
        }
      }
    }
  }
