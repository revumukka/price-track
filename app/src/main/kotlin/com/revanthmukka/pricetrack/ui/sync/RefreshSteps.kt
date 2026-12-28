package com.revanthmukka.pricetrack.ui.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import java.time.Clock
import java.time.Instant
import java.util.ArrayDeque

/** One refresh step as it ran: name, start, end, and how it ended (ok, timeout, error). */
data class StepRecord(
  val name: String,
  val startedAt: Instant,
  val endedAt: Instant? = null,
  val result: String = "running",
) {
  fun line(): String = "$name ${startedAt.epochSecond % 100_000}s → ${endedAt?.let { "${it.epochSecond % 100_000}s" } ?: "…"} $result"
}

/**
 * Runs refresh steps with a time limit each and records how they ended, so a stuck step is visible
 * in Copy diagnostics ("Refresh steps") and can never hold the spinner: a step past its limit is
 * cancelled and logged as a timeout; an error is logged and the next step still runs.
 */
class RefreshSteps(
  private val clock: Clock,
  private val keep: Int = 30,
) {
  private val log = ArrayDeque<StepRecord>()

  @Synchronized
  fun lines(): List<String> = log.map { it.line() }

  @Synchronized
  private fun record(r: StepRecord) {
    log.removeIf { it.name == r.name && it.startedAt == r.startedAt }
    log.addLast(r)
    while (log.size > keep) log.removeFirst()
  }

  /** Runs [block] for at most [limitMs]; returns false when it timed out or failed. */
  suspend fun step(
    name: String,
    limitMs: Long,
    block: suspend () -> Unit,
  ): Boolean {
    val start = StepRecord(name, Instant.now(clock))
    record(start)
    val result =
      try {
        supervisorScope { withTimeout(limitMs) { block() } }
        "ok"
      } catch (_: TimeoutCancellationException) {
        "timeout"
      } catch (e: CancellationException) {
        record(start.copy(endedAt = Instant.now(clock), result = "cancelled"))
        throw e
      } catch (e: Exception) {
        "error: ${e.javaClass.simpleName}"
      }
    record(start.copy(endedAt = Instant.now(clock), result = result))
    return result == "ok"
  }
}
