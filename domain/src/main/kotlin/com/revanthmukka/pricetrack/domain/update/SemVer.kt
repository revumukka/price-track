package com.revanthmukka.pricetrack.domain.update

/**
 * Semantic version ("2.10.0", "v2.3.1", "2.3.0-beta.1"). Missing minor or patch parts count as 0;
 * build metadata ("+abc") is ignored; a version with a pre-release tag sorts below the same version
 * without one.
 */
data class SemVer(
  val major: Int,
  val minor: Int,
  val patch: Int,
  val preRelease: String = "",
) : Comparable<SemVer> {
  override fun compareTo(other: SemVer): Int =
    compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch).takeIf { it != 0 }
      ?: comparePre(preRelease, other.preRelease)

  override fun toString(): String = "$major.$minor.$patch" + if (preRelease.isNotEmpty()) "-$preRelease" else ""

  companion object {
    private val PATTERN = Regex("""^(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?$""")

    /** Parses a tag or versionName; returns null for anything that isn't a version. */
    fun parse(raw: String): SemVer? {
      val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('+')
      val m = PATTERN.matchEntire(cleaned) ?: return null
      return SemVer(
        major = m.groupValues[1].toIntOrNull() ?: return null,
        minor = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null,
        patch = m.groupValues[3].ifEmpty { "0" }.toIntOrNull() ?: return null,
        preRelease = m.groupValues[4],
      )
    }

    /** SemVer 2.0 pre-release precedence: none > any; numeric parts compare as numbers and sort before text. */
    private fun comparePre(
      a: String,
      b: String,
    ): Int {
      if (a == b) return 0
      if (a.isEmpty()) return 1
      if (b.isEmpty()) return -1
      val pa = a.split('.')
      val pb = b.split('.')
      for (i in 0 until minOf(pa.size, pb.size)) {
        val x = pa[i]
        val y = pb[i]
        val nx = x.toLongOrNull()
        val ny = y.toLongOrNull()
        val c =
          when {
            nx != null && ny != null -> nx.compareTo(ny)
            nx != null -> -1
            ny != null -> 1
            else -> x.compareTo(y)
          }
        if (c != 0) return c
      }
      return pa.size.compareTo(pb.size)
    }
  }
}
