package com.revanthmukka.pricetrack.domain.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Duration
import java.time.Instant

/** The subset of GitHub's "latest release" response that the updater reads. */
@Serializable
data class GitHubRelease(
  @SerialName("tag_name") val tagName: String,
  val name: String? = null,
  val body: String? = null,
  val draft: Boolean = false,
  val prerelease: Boolean = false,
  @SerialName("html_url") val htmlUrl: String = "",
  @SerialName("published_at") val publishedAt: String? = null,
  val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
data class GitHubAsset(
  val name: String,
  val size: Long = 0,
  @SerialName("browser_download_url") val downloadUrl: String,
  /** "sha256:<hex>", provided by GitHub for release assets. */
  val digest: String? = null,
  @SerialName("content_type") val contentType: String? = null,
)

/** The APK to download and what it must hash to. */
data class ApkAsset(
  val name: String,
  val sizeBytes: Long,
  val url: String,
  /** Lowercase hex SHA-256 from GitHub's asset digest, when present. */
  val sha256: String?,
)

/** A published release that carries an installable Price Track APK. */
data class AvailableRelease(
  val version: SemVer,
  val tag: String,
  val title: String,
  val notes: String,
  val htmlUrl: String,
  val apk: ApkAsset,
  /** A "<apk>.sha256" asset, used only when GitHub's digest is missing. */
  val checksumUrl: String?,
  /** versionCode when the notes mention one ("versionCode 5"), used as a tiebreak. */
  val versionCode: Long?,
)

object ReleaseParser {
  const val ASSET_PREFIX = "price-track-"
  private val json = Json { ignoreUnknownKeys = true }
  private val HEX64 = Regex("^[0-9a-f]{64}$")
  private val VERSION_CODE = Regex("""versionCode\s*[:=]?\s*(\d{1,9})""", RegexOption.IGNORE_CASE)

  /**
   * Reads GitHub's release JSON and returns the release if it can be offered: not a draft, not a
   * prerelease, a version tag, and an asset named "price-track-….apk". Returns null otherwise.
   */
  fun parse(
    text: String,
    assetPrefix: String = ASSET_PREFIX,
  ): AvailableRelease? {
    val release = runCatching { json.decodeFromString(GitHubRelease.serializer(), text) }.getOrNull() ?: return null
    return fromRelease(release, assetPrefix)
  }

  fun fromRelease(
    release: GitHubRelease,
    assetPrefix: String = ASSET_PREFIX,
  ): AvailableRelease? {
    if (release.draft || release.prerelease) return null
    val version = SemVer.parse(release.tagName) ?: return null
    if (version.preRelease.isNotEmpty()) return null
    val apk =
      release.assets
        .filter { it.name.startsWith(assetPrefix, ignoreCase = true) && it.name.endsWith(".apk", ignoreCase = true) }
        .maxByOrNull { it.size }
        ?: return null
    val checksum = release.assets.firstOrNull { it.name.equals(apk.name + ".sha256", ignoreCase = true) }
    val notes = release.body.orEmpty()
    return AvailableRelease(
      version = version,
      tag = release.tagName,
      title = release.name?.takeIf { it.isNotBlank() } ?: "Price Track $version",
      notes = notes,
      htmlUrl = release.htmlUrl,
      apk = ApkAsset(apk.name, apk.size, apk.downloadUrl, parseDigest(apk.digest)),
      checksumUrl = checksum?.downloadUrl,
      versionCode = VERSION_CODE.find(notes)?.groupValues?.get(1)?.toLongOrNull(),
    )
  }

  /** "sha256:ABC…" to lowercase hex, or null when missing or not a SHA-256. */
  fun parseDigest(digest: String?): String? {
    val value = digest?.trim() ?: return null
    if (!value.startsWith("sha256:", ignoreCase = true)) return null
    return value.substringAfter(':').lowercase().takeIf { HEX64.matches(it) }
  }

  /** A sha256sum-style file ("<hex>  <name>" or just "<hex>"); returns the hash for [fileName]. */
  fun parseChecksumFile(
    text: String,
    fileName: String,
  ): String? {
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    for (line in lines) {
      val parts = line.split(Regex("\\s+"), limit = 2)
      val hash = parts[0].lowercase()
      if (!HEX64.matches(hash)) continue
      val name = parts.getOrNull(1)?.trim()?.removePrefix("*")
      if (name == null || name == fileName) return hash
    }
    return null
  }
}

/** Whether to offer a release, and when to check again. Pure so the rules are unit tested. */
object UpdatePolicy {
  /** Newer by version, or the same version with a higher versionCode in the notes. */
  fun isNewer(
    release: AvailableRelease,
    currentVersionName: String,
    currentVersionCode: Long,
  ): Boolean {
    val current = SemVer.parse(currentVersionName.substringBefore("-debug")) ?: return false
    val c = release.version.copy(preRelease = "").compareTo(current.copy(preRelease = ""))
    return c > 0 || (c == 0 && (release.versionCode ?: 0) > currentVersionCode)
  }

  /** Offered unless the user chose "Skip this version" for exactly this version. */
  fun shouldOffer(
    release: AvailableRelease,
    currentVersionName: String,
    currentVersionCode: Long,
    skippedVersion: String?,
  ): Boolean = isNewer(release, currentVersionName, currentVersionCode) && !sameVersion(skippedVersion, release.version)

  /** The Home banner also hides once dismissed for this version (the notification and Settings still show it). */
  fun showBanner(
    release: AvailableRelease,
    currentVersionName: String,
    currentVersionCode: Long,
    skippedVersion: String?,
    dismissedVersion: String?,
  ): Boolean = shouldOffer(release, currentVersionName, currentVersionCode, skippedVersion) && !sameVersion(dismissedVersion, release.version)

  /** A check on app start runs when the last one is older than [minAge] (12 hours) and no rate-limit backoff applies. */
  fun checkDue(
    lastChecked: Instant?,
    backoffUntil: Instant?,
    now: Instant,
    minAge: Duration = Duration.ofHours(12),
  ): Boolean {
    if (backoffUntil != null && now.isBefore(backoffUntil)) return false
    return lastChecked == null || Duration.between(lastChecked, now) >= minAge
  }

  /** How long to leave GitHub alone after a 403/429: Retry-After, else the rate-limit reset time, else an hour. */
  fun backoffUntil(
    now: Instant,
    retryAfterSeconds: Long?,
    rateLimitResetEpochSeconds: Long?,
  ): Instant {
    retryAfterSeconds?.takeIf { it > 0 }?.let { return now.plusSeconds(it.coerceAtMost(MAX_BACKOFF_SECONDS)) }
    rateLimitResetEpochSeconds?.let { Instant.ofEpochSecond(it) }?.takeIf { it.isAfter(now) }?.let {
      return minOf(it, now.plusSeconds(MAX_BACKOFF_SECONDS))
    }
    return now.plus(Duration.ofHours(1))
  }

  private fun sameVersion(
    stored: String?,
    version: SemVer,
  ): Boolean = stored != null && SemVer.parse(stored) == version

  private const val MAX_BACKOFF_SECONDS = 6L * 60 * 60
}
