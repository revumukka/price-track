package com.revanthmukka.pricetrack.domain.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/** In-app updates: versions, GitHub release parsing, skip/dismiss rules and the security checks (synthetic data). */
class UpdateTest {
  private val sha = "a3f1c2d4e5b60718293a4b5c6d7e8f90112233445566778899aabbccddeeff00"

  private fun releaseJson(
    tag: String = "v2.3.1",
    draft: Boolean = false,
    prerelease: Boolean = false,
    digest: String? = "sha256:${sha.uppercase()}",
    body: String = "## New\\n\\n- Faster sync\\n\\nversionCode 6",
    extraAssets: String = "",
  ) = """
    {
      "url": "https://api.github.com/repos/revumukka/price-track/releases/1",
      "html_url": "https://github.com/revumukka/price-track/releases/tag/$tag",
      "tag_name": "$tag",
      "name": "Price Track ${tag.removePrefix("v")}",
      "draft": $draft,
      "prerelease": $prerelease,
      "published_at": "2027-01-05T10:00:00Z",
      "body": "$body",
      "assets": [
        {"name": "price-track-${tag.removePrefix("v")}.apk.sha256", "size": 90,
         "browser_download_url": "https://github.com/revumukka/price-track/releases/download/$tag/price-track-${tag.removePrefix("v")}.apk.sha256"},
        {"name": "source-notes.txt", "size": 10, "browser_download_url": "https://example.invalid/notes.txt"},
        {"name": "price-track-${tag.removePrefix("v")}.apk", "size": 31812931, "content_type": "application/vnd.android.package-archive",
         ${if (digest != null) "\"digest\": \"$digest\"," else ""}
         "browser_download_url": "https://github.com/revumukka/price-track/releases/download/$tag/price-track-${tag.removePrefix("v")}.apk"}
        $extraAssets
      ]
    }
    """.trimIndent()

  @Test
  fun `semver comparison`() {
    assertTrue(SemVer.parse("2.10.0")!! > SemVer.parse("2.9.9")!!)
    assertTrue(SemVer.parse("v2.3.0")!! > SemVer.parse("2.2.99")!!)
    assertEquals(SemVer.parse("v2.3"), SemVer.parse("2.3.0"))
    assertEquals(0, SemVer.parse("V2.3.0+build7")!!.compareTo(SemVer.parse("2.3.0")!!))
    assertTrue(SemVer.parse("2.3.0")!! > SemVer.parse("2.3.0-beta.2")!!)
    assertTrue(SemVer.parse("2.3.0-beta.10")!! > SemVer.parse("2.3.0-beta.2")!!)
    assertTrue(SemVer.parse("10.0.0")!! > SemVer.parse("9.99.99")!!)
    assertNull(SemVer.parse("latest"))
    assertNull(SemVer.parse(""))
  }

  @Test
  fun `release json picks the apk asset and its digest`() {
    val r = ReleaseParser.parse(releaseJson())!!
    assertEquals(SemVer(2, 3, 1), r.version)
    assertEquals("price-track-2.3.1.apk", r.apk.name)
    assertEquals(31812931L, r.apk.sizeBytes)
    assertEquals(sha, r.apk.sha256)
    assertTrue(r.apk.url.endsWith("/v2.3.1/price-track-2.3.1.apk"))
    assertTrue(r.checksumUrl!!.endsWith(".apk.sha256"))
    assertEquals(6L, r.versionCode)
    assertEquals("Price Track 2.3.1", r.title)
  }

  @Test
  fun `drafts, prereleases, bad tags and releases without an apk are ignored`() {
    assertNull(ReleaseParser.parse(releaseJson(draft = true)))
    assertNull(ReleaseParser.parse(releaseJson(prerelease = true)))
    assertNull(ReleaseParser.parse(releaseJson(tag = "nightly")))
    assertNull(ReleaseParser.parse(releaseJson(tag = "v2.4.0-rc.1")))
    assertNull(ReleaseParser.parse("""{"tag_name":"v2.3.1","assets":[{"name":"other-app.apk","browser_download_url":"https://x.invalid/a.apk"}]}"""))
    assertNull(ReleaseParser.parse("not json"))
  }

  @Test
  fun `digest parsing and checksum files`() {
    assertNull(ReleaseParser.parse(releaseJson(digest = null))!!.apk.sha256)
    assertNull(ReleaseParser.parseDigest("md5:abc"))
    assertNull(ReleaseParser.parseDigest("sha256:1234"))
    assertEquals(sha, ReleaseParser.parseChecksumFile("$sha  price-track-2.3.1.apk\n", "price-track-2.3.1.apk"))
    assertEquals(sha, ReleaseParser.parseChecksumFile(sha.uppercase(), "price-track-2.3.1.apk"))
    assertNull(ReleaseParser.parseChecksumFile("$sha  some-other.apk", "price-track-2.3.1.apk"))
  }

  @Test
  fun `newer, skip and dismiss rules`() {
    val r = ReleaseParser.parse(releaseJson())!!
    assertTrue(UpdatePolicy.isNewer(r, "2.3.0", 5))
    assertFalse(UpdatePolicy.isNewer(r, "2.3.1", 6))
    assertFalse(UpdatePolicy.isNewer(r, "2.4.0", 7))
    // Same version, higher versionCode in the notes: still an update.
    assertTrue(UpdatePolicy.isNewer(r, "2.3.1", 5))
    assertTrue(UpdatePolicy.isNewer(r, "2.3.0-debug", 5))
    // Komi Store installed it first: equal versions, nothing to offer.
    assertFalse(UpdatePolicy.shouldOffer(r, "2.3.1", 6, skippedVersion = null))
    // Skip this version hides exactly that version; a later one is offered again.
    assertFalse(UpdatePolicy.shouldOffer(r, "2.3.0", 5, skippedVersion = "2.3.1"))
    assertTrue(UpdatePolicy.shouldOffer(r, "2.3.0", 5, skippedVersion = "2.3.0"))
    val next = ReleaseParser.parse(releaseJson(tag = "v2.3.2"))!!
    assertTrue(UpdatePolicy.shouldOffer(next, "2.3.0", 5, skippedVersion = "v2.3.1"))
    // Dismissing the banner keeps the update available elsewhere.
    assertFalse(UpdatePolicy.showBanner(r, "2.3.0", 5, null, dismissedVersion = "2.3.1"))
    assertTrue(UpdatePolicy.showBanner(next, "2.3.0", 5, null, dismissedVersion = "2.3.1"))
  }

  @Test
  fun `checks are due after twelve hours and wait out rate limits`() {
    val now = Instant.parse("2027-01-05T12:00:00Z")
    assertTrue(UpdatePolicy.checkDue(null, null, now))
    assertFalse(UpdatePolicy.checkDue(now.minus(Duration.ofHours(11)), null, now))
    assertTrue(UpdatePolicy.checkDue(now.minus(Duration.ofHours(13)), null, now))
    assertFalse(UpdatePolicy.checkDue(null, now.plusSeconds(60), now))
    assertEquals(now.plusSeconds(120), UpdatePolicy.backoffUntil(now, 120, null))
    assertEquals(now.plusSeconds(900), UpdatePolicy.backoffUntil(now, null, now.epochSecond + 900))
    assertEquals(now.plus(Duration.ofHours(1)), UpdatePolicy.backoffUntil(now, null, null))
  }

  @Test
  fun `digest mismatch or missing checksum rejects`() {
    assertEquals(Verdict.Ok, UpdateVerifier.checkDigest(sha, sha.uppercase()))
    assertTrue(UpdateVerifier.checkDigest(sha, "0".repeat(64)) is Verdict.Rejected)
    assertTrue(UpdateVerifier.checkDigest(sha, null) is Verdict.Rejected)
  }

  @Test
  fun `archive must be this app, newer and signed with the same key`() {
    val key = "535e38465c82411b2de1bff174d55e4a18793c6edec205791c4cf02dd24cc50e"
    val installed = InstalledFacts("com.revanthmukka.pricetrack", 5, setOf(key))
    val good = ArchiveFacts("com.revanthmukka.pricetrack", 6, setOf(key.uppercase()))
    assertEquals(Verdict.Ok, UpdateVerifier.checkArchive(good, installed))
    assertTrue(UpdateVerifier.checkArchive(null, installed) is Verdict.Rejected)
    assertTrue(UpdateVerifier.checkArchive(good.copy(packageName = "com.example.fake"), installed) is Verdict.Rejected)
    assertTrue(UpdateVerifier.checkArchive(good.copy(versionCode = 5), installed) is Verdict.Rejected)
    val otherKey = good.copy(signerSha256 = setOf("f".repeat(64)))
    val rejected = UpdateVerifier.checkArchive(otherKey, installed)
    assertTrue(rejected is Verdict.Rejected && rejected.reason.contains("different key"))
    // An extra signer is a different signing set too.
    assertTrue(UpdateVerifier.checkArchive(good.copy(signerSha256 = setOf(key, "f".repeat(64))), installed) is Verdict.Rejected)
    assertTrue(UpdateVerifier.checkArchive(good.copy(signerSha256 = emptySet()), installed) is Verdict.Rejected)
  }

  @Test
  fun `release notes markdown`() {
    val blocks =
      MarkdownLite.parse(
        """
        # Price Track 2.3.1

        Updates now **install inside the app**.

        ## New
        - In-app updates, checked against
          GitHub Releases
        - Fixes for the [member wizard](https://example.invalid)
        """.trimIndent(),
      )
    assertEquals(
      listOf(
        MarkdownLite.Block.Heading(1, "Price Track 2.3.1"),
        MarkdownLite.Block.Paragraph("Updates now install inside the app."),
        MarkdownLite.Block.Heading(2, "New"),
        MarkdownLite.Block.Bullet("In-app updates, checked against GitHub Releases"),
        MarkdownLite.Block.Bullet("Fixes for the member wizard"),
      ),
      blocks,
    )
  }
}
