package com.revanthmukka.pricetrack.domain.intake

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

/** Text clean-up shared by the purchase parsers: HTML to lines, OCR fixes and line splitting. */
internal object IntakeText {
  private val HTML_HINT = Regex("""<\s*(html|body|table|tr|td|div|p|br|a\s|span|img)\b""", RegexOption.IGNORE_CASE)
  private val BLOCK_TAGS =
    setOf(
      "address",
      "article",
      "aside",
      "blockquote",
      "br",
      "dd",
      "div",
      "dl",
      "dt",
      "footer",
      "h1",
      "h2",
      "h3",
      "h4",
      "h5",
      "h6",
      "header",
      "hr",
      "li",
      "main",
      "nav",
      "ol",
      "p",
      "pre",
      "section",
      "table",
      "tbody",
      "td",
      "tfoot",
      "th",
      "thead",
      "tr",
      "ul",
      "center",
      "caption",
      "figcaption",
      "form",
    )
  private val SKIP_TAGS = setOf("script", "style", "head", "title", "noscript", "template")

  fun looksLikeHtml(text: String): Boolean = HTML_HINT.containsMatchIn(text.take(20_000))

  /**
   * Converts an HTML email to plain lines. Block elements become line breaks, and every product
   * link is written as " <url> " right after its anchor so the parsers can tie links to nearby lines.
   */
  fun htmlToText(html: String): String =
    try {
      val doc = Jsoup.parse(html)
      val out = StringBuilder()
      NodeTraversor.traverse(
        object : NodeVisitor {
          var skipDepth = 0

          override fun head(
            node: Node,
            depth: Int,
          ) {
            if (node is Element) {
              val tag = node.normalName()
              if (tag in SKIP_TAGS) skipDepth++
              if (skipDepth == 0 && tag in BLOCK_TAGS) out.append('\n')
            } else if (node is TextNode && skipDepth == 0) {
              val t = node.text().replace('\u00A0', ' ')
              if (t.isNotBlank()) out.append(t.replace(Regex("\\s+"), " "))
            }
          }

          override fun tail(
            node: Node,
            depth: Int,
          ) {
            if (node !is Element) return
            val tag = node.normalName()
            if (tag in SKIP_TAGS) {
              skipDepth--
              return
            }
            if (skipDepth != 0) return
            if (tag == "a") {
              val href = node.attr("href")
              if (href.startsWith("http", ignoreCase = true) && ProductLinkParser.parse(href) != null) {
                out.append(" <").append(href.trim()).append("> ")
              }
            }
            if (tag in BLOCK_TAGS) out.append('\n')
          }
        },
        doc.body() ?: doc,
      )
      out.toString()
    } catch (e: Exception) {
      html.replace(Regex("<[^>]*>"), "\n")
    }

  private val SPACED_DOLLAR = Regex("""\$\s+(?=\d)""")
  private val OCR_S_DOLLAR = Regex("""(?<![A-Za-z0-9])[S§]\s?(?=\d{1,5}(?:,\d{3})*\.\d{2}(?!\d))""")
  private val SPACED_CENTS = Regex("""(\$\d{1,5}(?:,\d{3})*)\s?[.,]\s?(\d{2})(?![\d.,])""")
  private val LEADING_JUNK = Regex("""^[\s|•·*»><›‹~_=#@^`'"¦●◦▪■□►✓✔:;,.]+""")
  private val TRAILING_JUNK = Regex("""[\s|•·*»›~_=¦●◦▪■□►]+$""")
  private val SPACES = Regex("""[ \t\u00A0\u2007\u2009\u202F\u200B]+""")

  /** Splits text into trimmed, cleaned, non-blank lines. */
  fun lines(text: String): List<String> =
    text
      .replace("\r\n", "\n")
      .replace('\r', '\n')
      .split('\n')
      .map(::cleanLine)
      .filter { it.isNotEmpty() }

  fun cleanLine(raw: String): String {
    var s = SPACES.replace(raw, " ")
    s = s.replace('＄', '$').replace('−', '-').replace('–', '-').replace('—', '-')
    s = SPACED_DOLLAR.replace(s, "\\$")
    s = OCR_S_DOLLAR.replace(s, "\\$")
    s = SPACED_CENTS.replace(s) { m -> "${m.groupValues[1]}.${m.groupValues[2]}" }
    s = LEADING_JUNK.replace(s, "")
    s = TRAILING_JUNK.replace(s, "")
    return s.trim()
  }

  /** Lower-cased words of at least two characters, for fuzzy name matching. */
  fun words(s: String): Set<String> =
    s
      .lowercase()
      .split(Regex("[^a-z0-9]+"))
      .filter { it.length >= 2 }
      .toSet()
}
