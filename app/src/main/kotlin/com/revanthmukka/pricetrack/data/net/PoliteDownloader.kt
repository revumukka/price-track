package com.revanthmukka.pricetrack.data.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/** Outcome of downloading a batch of coupon scans. Only [downloaded] pages may be OCR'd and marked scanned. */
data class DownloadBatch(
  val downloaded: List<Pair<String, ByteArray>>,
  /** Set when the host refused a download; every page after it was skipped for this run. */
  val blocked: BlockedException?,
  /** Pages that failed for other reasons (network, 404); they are retried on the next sync. */
  val failed: List<String>,
)

/**
 * Downloads coupon page scans politely: at most [concurrency] requests in flight, a short pause
 * before each one, and a full stop for the host as soon as one request is refused. Results keep the
 * input order. Nothing here retries a refusal or tries to get around it.
 */
class PoliteDownloader(
  private val concurrency: Int = 2,
  private val pauseMs: Long = 250,
) {
  suspend fun download(
    urls: List<String>,
    fetch: suspend (String) -> ByteArray,
  ): DownloadBatch =
    coroutineScope {
      val gate = Semaphore(concurrency)
      val blocked = AtomicReference<BlockedException?>(null)
      val results =
        urls
          .map { url ->
            async {
              gate.withPermit {
                if (blocked.get() != null) return@withPermit Result.Skipped
                delay(pauseMs)
                if (blocked.get() != null) return@withPermit Result.Skipped
                try {
                  Result.Ok(fetch(url))
                } catch (e: CancellationException) {
                  throw e
                } catch (e: BlockedException) {
                  blocked.compareAndSet(null, e)
                  Result.Skipped
                } catch (
                  @Suppress("TooGenericExceptionCaught") e: Exception,
                ) {
                  if (e is IOException || e is RuntimeException) Result.Failed else throw e
                }
              }
            }
          }.awaitAll()
      DownloadBatch(
        downloaded = urls.zip(results).mapNotNull { (u, r) -> (r as? Result.Ok)?.let { u to it.bytes } },
        blocked = blocked.get(),
        failed = urls.zip(results).filter { it.second == Result.Failed }.map { it.first },
      )
    }

  private sealed interface Result {
    class Ok(
      val bytes: ByteArray,
    ) : Result

    data object Skipped : Result

    data object Failed : Result
  }
}
