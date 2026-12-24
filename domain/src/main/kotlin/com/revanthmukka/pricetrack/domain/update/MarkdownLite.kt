package com.revanthmukka.pricetrack.domain.update

/** A tiny Markdown reader for release notes: headings, bullet lists and paragraphs, with inline marks removed. */
object MarkdownLite {
  sealed interface Block {
    data class Heading(
      val level: Int,
      val text: String,
    ) : Block

    data class Bullet(
      val text: String,
    ) : Block

    data class Paragraph(
      val text: String,
    ) : Block
  }

  private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
  private val BULLET = Regex("""^\s*(?:[-*+]|\d+[.)])\s+(.*)$""")

  fun parse(markdown: String): List<Block> {
    val blocks = mutableListOf<Block>()
    val paragraph = StringBuilder()

    fun flush() {
      if (paragraph.isNotBlank()) blocks += Block.Paragraph(inline(paragraph.toString().trim()))
      paragraph.clear()
    }
    for (raw in markdown.replace("\r\n", "\n").lines()) {
      val line = raw.trimEnd()
      val heading = HEADING.matchEntire(line.trim())
      val bullet = BULLET.matchEntire(line)
      when {
        line.isBlank() -> flush()
        heading != null -> {
          flush()
          blocks += Block.Heading(heading.groupValues[1].length, inline(heading.groupValues[2]))
        }
        bullet != null -> {
          flush()
          blocks += Block.Bullet(inline(bullet.groupValues[1]))
        }
        // A wrapped bullet line continues the bullet before it.
        raw.startsWith("  ") && blocks.lastOrNull() is Block.Bullet && paragraph.isEmpty() -> {
          val last = blocks.removeAt(blocks.lastIndex) as Block.Bullet
          blocks += Block.Bullet(last.text + " " + inline(line.trim()))
        }
        else -> paragraph.append(if (paragraph.isEmpty()) "" else " ").append(line.trim())
      }
    }
    flush()
    return blocks
  }

  /** Removes emphasis, code ticks and link syntax, keeping the visible text. */
  fun inline(text: String): String =
    text
      .replace(Regex("""!\[([^\]]*)]\([^)]*\)"""), "$1")
      .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")
      .replace(Regex("""(\*\*|__)(.+?)\1"""), "$2")
      .replace(Regex("""(?<![\w*])[*_](\S(?:.*?\S)?)[*_](?![\w*])"""), "$1")
      .replace("`", "")
      .trim()
}
