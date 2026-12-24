package com.revanthmukka.pricetrack.domain.update

/** What an APK says about itself (read with PackageManager.getPackageArchiveInfo on the phone). */
data class ArchiveFacts(
  val packageName: String,
  val versionCode: Long,
  /** Lowercase hex SHA-256 of each current signing certificate. */
  val signerSha256: Set<String>,
)

/** The installed app the update must match. */
data class InstalledFacts(
  val packageName: String,
  val versionCode: Long,
  val signerSha256: Set<String>,
)

sealed interface Verdict {
  data object Ok : Verdict

  data class Rejected(
    val reason: String,
  ) : Verdict
}

/**
 * The security checks before an update may be installed: the file hashes to the published SHA-256,
 * and the APK is Price Track, newer than what is installed, and signed with exactly the same
 * certificates. Any failure rejects; callers delete the file and never install it.
 */
object UpdateVerifier {
  fun checkDigest(
    actualSha256: String,
    expectedSha256: String?,
  ): Verdict =
    when {
      expectedSha256.isNullOrBlank() -> Verdict.Rejected("The release has no checksum, so the download can't be verified.")
      !actualSha256.equals(expectedSha256.trim(), ignoreCase = true) ->
        Verdict.Rejected("The download doesn't match the published checksum. It was deleted.")
      else -> Verdict.Ok
    }

  fun checkArchive(
    archive: ArchiveFacts?,
    installed: InstalledFacts,
  ): Verdict =
    when {
      archive == null -> Verdict.Rejected("The download isn't a readable Android app. It was deleted.")
      archive.packageName != installed.packageName ->
        Verdict.Rejected("The download is a different app (${archive.packageName}). It was deleted.")
      archive.versionCode <= installed.versionCode ->
        Verdict.Rejected("The download isn't newer than the installed version. It was deleted.")
      archive.signerSha256.isEmpty() || installed.signerSha256.isEmpty() ->
        Verdict.Rejected("The app signature couldn't be read. The download was deleted.")
      archive.signerSha256.map { it.lowercase() }.toSet() != installed.signerSha256.map { it.lowercase() }.toSet() ->
        Verdict.Rejected("The download is signed with a different key than this app. It was deleted.")
      else -> Verdict.Ok
    }
}
