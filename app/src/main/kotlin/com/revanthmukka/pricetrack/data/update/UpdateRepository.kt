package com.revanthmukka.pricetrack.data.update

import android.content.Context
import android.net.ConnectivityManager
import com.revanthmukka.pricetrack.BuildConfig
import com.revanthmukka.pricetrack.domain.update.AvailableRelease
import com.revanthmukka.pricetrack.domain.update.ReleaseParser
import com.revanthmukka.pricetrack.domain.update.UpdatePolicy
import com.revanthmukka.pricetrack.domain.update.UpdateVerifier
import com.revanthmukka.pricetrack.domain.update.Verdict
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Where an update is in its life: from checking to the system install confirmation. */
sealed interface UpdatePhase {
  data object Idle : UpdatePhase

  data object Checking : UpdatePhase

  /** On a metered network with "Wi-Fi only" on: ask before downloading. */
  data object ConfirmMetered : UpdatePhase

  data class Downloading(
    val bytes: Long,
    val total: Long,
  ) : UpdatePhase {
    val fraction: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
  }

  data object Verifying : UpdatePhase

  /** Verified; Android needs "Install unknown apps" for Price Track first. */
  data object NeedsInstallPermission : UpdatePhase

  data object Installing : UpdatePhase

  data class Failed(
    val message: String,
  ) : UpdatePhase
}

data class UpdateUiState(
  val currentVersion: String = BuildConfig.VERSION_NAME,
  val release: AvailableRelease? = null,
  /** A newer version that wasn't skipped. */
  val available: Boolean = false,
  val showBanner: Boolean = false,
  val phase: UpdatePhase = UpdatePhase.Idle,
  val prefs: UpdatePrefs = UpdatePrefs(),
)

sealed interface CheckOutcome {
  data object UpToDate : CheckOutcome

  data class Available(
    val release: AvailableRelease,
  ) : CheckOutcome

  data class Blocked(
    val until: Instant,
  ) : CheckOutcome

  data class Failed(
    val message: String,
  ) : CheckOutcome
}

/**
 * In-app updates from GitHub Releases: a polite check (ETag, rate-limit backoff, only GitHub is
 * contacted and nothing is sent), a download to app-private storage, SHA-256 and signature
 * verification, and installation with PackageInstaller. Unverified files are deleted, never installed.
 */
@Singleton
class UpdateRepository
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    client: OkHttpClient,
    private val store: UpdateStore,
    private val facts: PackageFactsReader,
    private val installer: ApkInstaller,
    private val clock: Clock,
  ) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val apiClient = client.newBuilder().cache(null).build()

    /** No HTTP cache (a 30 MB APK must not fill it) and no overall call timeout for slow networks. */
    private val downloadClient = client.newBuilder().cache(null).callTimeout(0, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    private val phase = MutableStateFlow<UpdatePhase>(UpdatePhase.Idle)
    private var job: Job? = null
    private var verifiedFile: File? = null

    private val updatesDir get() = File(context.cacheDir, "updates")

    val state: StateFlow<UpdateUiState> =
      combine(store.flow, phase) { prefs, p ->
        val release = ReleaseParser.parse(prefs.releaseJson)
        val code = BuildConfig.VERSION_CODE.toLong()
        UpdateUiState(
          release = release,
          available = release != null && UpdatePolicy.shouldOffer(release, BuildConfig.VERSION_NAME, code, prefs.skippedVersion),
          showBanner =
            release != null &&
              UpdatePolicy.showBanner(release, BuildConfig.VERSION_NAME, code, prefs.skippedVersion, prefs.dismissedVersion),
          phase = p,
          prefs = prefs,
        )
      }.stateIn(scope, SharingStarted.Eagerly, UpdateUiState())

    fun isCheckDue(): Boolean {
      val p = store.current()
      return p.autoCheck && UpdatePolicy.checkDue(p.lastCheckedAt, p.backoffUntil, Instant.now(clock))
    }

    /** Asks GitHub for the latest release (304 when unchanged). [manual] ignores nothing but reports errors. */
    suspend fun check(): CheckOutcome =
      withContext(Dispatchers.IO) {
        val now = Instant.now(clock)
        val prefs = store.current()
        prefs.backoffUntil?.takeIf { now.isBefore(it) }?.let { return@withContext CheckOutcome.Blocked(it) }
        val request =
          Request
            .Builder()
            .url(BuildConfig.UPDATE_LATEST_URL)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
            .apply { if (prefs.etag.isNotBlank() && prefs.releaseJson.isNotBlank()) header("If-None-Match", prefs.etag) }
            .get()
            .build()
        val outcome =
          try {
            apiClient.newCall(request).execute().use { resp ->
              when (resp.code) {
                200 -> {
                  val text = resp.body.string()
                  store.update { it.copy(etag = resp.header("ETag").orEmpty(), releaseJson = text, lastCheckedAt = now, backoffUntil = null) }
                  null
                }
                304 -> {
                  store.update { it.copy(lastCheckedAt = now, backoffUntil = null) }
                  null
                }
                403, 429 -> {
                  val until =
                    UpdatePolicy.backoffUntil(
                      now,
                      resp.header("Retry-After")?.trim()?.toLongOrNull(),
                      resp.header("X-RateLimit-Reset")?.trim()?.toLongOrNull(),
                    )
                  store.update { it.copy(backoffUntil = until, lastCheckedAt = now) }
                  CheckOutcome.Blocked(until)
                }
                404 -> {
                  // No published release yet.
                  store.update { it.copy(lastCheckedAt = now, releaseJson = "", etag = "") }
                  CheckOutcome.UpToDate
                }
                else -> CheckOutcome.Failed("GitHub answered with HTTP ${resp.code}.")
              }
            }
          } catch (e: IOException) {
            CheckOutcome.Failed("Couldn't reach GitHub (${e.message ?: e.javaClass.simpleName}).")
          }
        outcome ?: run {
          val s = state.value
          val release = ReleaseParser.parse(store.current().releaseJson)
          if (release != null && UpdatePolicy.isNewer(release, s.currentVersion, BuildConfig.VERSION_CODE.toLong())) {
            CheckOutcome.Available(release)
          } else {
            CheckOutcome.UpToDate
          }
        }
      }

    /** Offered right now (newer and not skipped), computed from the store so it never lags a check. */
    fun offers(release: AvailableRelease): Boolean =
      UpdatePolicy.shouldOffer(release, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong(), store.current().skippedVersion)

    /** True once per version: the background check notifies a new version only one time. */
    fun claimNotification(release: AvailableRelease): Boolean {
      val v = release.version.toString()
      val p = store.current()
      if (p.notifiedVersion == v || p.skippedVersion == v) return false
      store.update { it.copy(notifiedVersion = v) }
      return true
    }

    fun setAutoCheck(on: Boolean) = store.update { it.copy(autoCheck = on) }

    fun setWifiOnly(on: Boolean) = store.update { it.copy(wifiOnly = on) }

    fun dismissBanner() {
      state.value.release?.let { r -> store.update { it.copy(dismissedVersion = r.version.toString()) } }
    }

    fun skipVersion() {
      state.value.release?.let { r -> store.update { it.copy(skippedVersion = r.version.toString(), dismissedVersion = r.version.toString()) } }
      resetPhase()
    }

    fun markInstallPermissionExplained() = store.update { it.copy(explainedInstallPermission = true) }

    fun resetPhase() {
      if (phase.value !is UpdatePhase.Downloading && phase.value !is UpdatePhase.Verifying) phase.value = UpdatePhase.Idle
    }

    /** "Update now": download, verify, then install (asking for the install permission first when needed). */
    fun startUpdate(allowMetered: Boolean = false) {
      val release = state.value.release ?: return
      if (job?.isActive == true) return
      val metered = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: false
      if (store.current().wifiOnly && metered && !allowMetered) {
        phase.value = UpdatePhase.ConfirmMetered
        return
      }
      job =
        scope.launch {
          try {
            // A file verified earlier for this release (for example after Android's own check stopped
            // the install) is installed again without downloading; it is re-verified first.
            val reusable = verifiedFile?.takeIf { it.exists() && it.name == safeName(release) }
            val file = reusable ?: downloadAndVerify(release)
            verifiedFile = file
            installVerified()
          } catch (e: CancellationException) {
            phase.value = UpdatePhase.Idle
            clearDownloads()
            throw e
          } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
          ) {
            clearDownloads()
            phase.value = UpdatePhase.Failed(e.message ?: "The update failed (${e.javaClass.simpleName}).")
          }
        }
    }

    fun cancel() {
      job?.cancel()
      phase.value = UpdatePhase.Idle
    }

    /** Back from "Install unknown apps" settings: install the file verified earlier. */
    fun continueInstall() {
      if (phase.value != UpdatePhase.NeedsInstallPermission) return
      scope.launch {
        runCatching { installVerified() }.onFailure { phase.value = UpdatePhase.Failed(it.message ?: "The update couldn't be installed.") }
      }
    }

    private suspend fun installVerified() {
      val file = verifiedFile?.takeIf { it.exists() } ?: throw IOException("The downloaded update is gone. Try again.")
      if (!installer.canInstall()) {
        phase.value = UpdatePhase.NeedsInstallPermission
        return
      }
      // Re-check right before installing, in case the file changed since it was verified.
      val verdict = UpdateVerifier.checkArchive(facts.archive(file), facts.installed())
      if (verdict is Verdict.Rejected) {
        clearDownloads()
        throw IOException(verdict.reason)
      }
      phase.value = UpdatePhase.Installing
      installer.install(file)
    }

    fun onConfirmationShown() {
      phase.value = UpdatePhase.Installing
    }

    fun onInstallOutcome(outcome: InstallOutcome) {
      when (outcome) {
        InstallOutcome.Success -> {
          clearDownloads()
          phase.value = UpdatePhase.Idle
        }
        // The verified file is kept so "Update now" can try the install again.
        is InstallOutcome.Failure -> phase.value = UpdatePhase.Failed(outcome.message)
      }
    }

    /** Leftover downloads from an earlier run (installed, cancelled or interrupted) are deleted on start. */
    fun cleanUpOnStart() {
      if (job?.isActive != true) scope.launch { clearDownloads() }
    }

    private fun clearDownloads() {
      verifiedFile = null
      updatesDir.listFiles()?.forEach { it.delete() }
    }

    private suspend fun downloadAndVerify(release: AvailableRelease): File {
      val dir = updatesDir.apply { mkdirs() }
      val name = safeName(release)
      val part = File(dir, "$name.part")
      val target = File(dir, name)
      phase.value = UpdatePhase.Downloading(0, release.apk.sizeBytes)
      val digest = MessageDigest.getInstance("SHA-256")
      val call = downloadClient.newCall(Request.Builder().url(release.apk.url).header("Accept", "application/octet-stream").get().build())
      currentCoroutineContext()[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
      call.execute().use { resp ->
        if (!resp.isSuccessful) throw IOException("The download failed (HTTP ${resp.code}).")
        val body = resp.body
        val total = body.contentLength().takeIf { it > 0 } ?: release.apk.sizeBytes
        if (total > MAX_APK_BYTES) throw IOException("The update is unexpectedly large.")
        var read = 0L
        var lastReported = 0L
        body.byteStream().use { input ->
          part.outputStream().use { out ->
            val buffer = ByteArray(BUFFER)
            while (true) {
              currentCoroutineContext().ensureActive()
              val n = input.read(buffer)
              if (n < 0) break
              out.write(buffer, 0, n)
              digest.update(buffer, 0, n)
              read += n
              if (read > MAX_APK_BYTES) throw IOException("The update is unexpectedly large.")
              if (read - lastReported >= REPORT_EVERY || read == total) {
                lastReported = read
                phase.value = UpdatePhase.Downloading(read, total)
              }
            }
          }
        }
      }
      phase.value = UpdatePhase.Verifying
      val actual = digest.digest().joinToString("") { "%02x".format(it) }
      val expected = release.apk.sha256 ?: release.checksumUrl?.let { url -> fetchChecksum(url, release.apk.name) }
      val digestVerdict = UpdateVerifier.checkDigest(actual, expected)
      if (digestVerdict is Verdict.Rejected) {
        part.delete()
        throw IOException(digestVerdict.reason)
      }
      if (!part.renameTo(target)) throw IOException("Couldn't save the update.")
      val archiveVerdict = UpdateVerifier.checkArchive(facts.archive(target), facts.installed())
      if (archiveVerdict is Verdict.Rejected) {
        target.delete()
        throw IOException(archiveVerdict.reason)
      }
      return target
    }

    private fun safeName(release: AvailableRelease) = release.apk.name.replace(Regex("[^A-Za-z0-9._-]"), "_")

    private fun fetchChecksum(
      url: String,
      fileName: String,
    ): String? =
      runCatching {
        apiClient.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
          if (!resp.isSuccessful) null else ReleaseParser.parseChecksumFile(resp.body.string().take(MAX_CHECKSUM_CHARS), fileName)
        }
      }.getOrNull()

    private companion object {
      const val GITHUB_API_VERSION = "2022-11-28"
      const val BUFFER = 64 * 1024
      const val REPORT_EVERY = 256L * 1024
      const val MAX_APK_BYTES = 200L * 1024 * 1024
      const val MAX_CHECKSUM_CHARS = 4096
    }
  }
