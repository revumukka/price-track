package com.revanthmukka.pricetrack.data.intake

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import androidx.core.graphics.createBitmap
import com.revanthmukka.pricetrack.data.ocr.CouponOcr
import com.revanthmukka.pricetrack.domain.coupon.CostcoInsiderFeed
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Something shared to Price Track from another app (Gmail, Samsung Email, a store app, Files...). */
data class SharedPayload(
  val mimeType: String,
  val text: String? = null,
  val html: String? = null,
  val subject: String? = null,
  val streamUri: Uri? = null,
  /**
   * The activity instance that received the share. Sharing from another app can start a second
   * Price Track window while the first is still on screen; only the receiving one opens the editor.
   */
  val target: String = "",
)

/** Hands shared content from the activity to the purchase editor (kept out of nav args; it can be large). */
@Singleton
class IntakeInbox
  @Inject
  constructor() {
    private val pending = MutableStateFlow<SharedPayload?>(null)
    val payload: StateFlow<SharedPayload?> = pending.asStateFlow()

    fun offer(payload: SharedPayload) {
      pending.value = payload
    }

    /** Takes the pending payload so it is processed once. */
    fun take(): SharedPayload? = pending.value.also { pending.value = null }

    private var bookText: String? = null

    /** Text of shared Instant Savings pages, handed from the purchase editor to the savings book screen. */
    fun offerBook(text: String) {
      bookText = text
    }

    fun takeBook(): String? = bookText.also { bookText = null }

    private val open = MutableStateFlow<String?>(null)

    /** A screen a notification asked to open (for example the "check prices" queue). */
    val openRequest: StateFlow<String?> = open.asStateFlow()

    fun requestOpen(target: String?) {
      open.value = target
    }
  }

/**
 * Turns a shared payload into text for the purchase parsers: email text as is, HTML converted to text
 * (links kept separately), and PDFs or screenshots read with on-device text recognition.
 */
@Singleton
class TextExtractor
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
    private val ocr: CouponOcr,
  ) {
    data class Extracted(
      val text: String,
      /** Raw HTML when available, so product links can be found in hrefs. */
      val html: String = "",
      val kind: String,
    )

    suspend fun extract(payload: SharedPayload): Extracted {
      val mime = payload.mimeType.lowercase()
      val subject = payload.subject?.let { "$it\n" }.orEmpty()
      return when {
        payload.html != null -> Extracted(subject + CostcoInsiderFeed.htmlToText(payload.html), payload.html, "email")
        payload.streamUri != null && mime == "application/pdf" -> Extracted(subject + pdfText(payload.streamUri), kind = "pdf")
        payload.streamUri != null && mime.startsWith("image/") -> Extracted(subject + imageText(payload.streamUri), kind = "screenshot")
        payload.streamUri != null && (mime.startsWith("text/html")) -> {
          val html = readText(payload.streamUri)
          Extracted(subject + CostcoInsiderFeed.htmlToText(html), html, "email")
        }
        payload.streamUri != null && mime.startsWith("text/") -> Extracted(subject + readText(payload.streamUri), kind = "text")
        else -> Extracted(subject + payload.text.orEmpty(), kind = "text")
      }
    }

    private suspend fun readText(uri: Uri): String =
      withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { input ->
          val bytes = input.readLimited(MAX_TEXT_BYTES)
          String(bytes, Charsets.UTF_8)
        } ?: throw IOException("Couldn't open the shared file")
      }

    private suspend fun imageText(uri: Uri): String {
      val bytes =
        withContext(Dispatchers.IO) {
          context.contentResolver.openInputStream(uri)?.use { it.readLimited(MAX_IMAGE_BYTES) }
        } ?: throw IOException("Couldn't open the shared image")
      return ocr.recognizeText(bytes) ?: throw IOException("That image couldn't be read")
    }

    /** Renders up to [MAX_PDF_PAGES] pages at a readable resolution and reads them on the device. */
    private suspend fun pdfText(uri: Uri): String {
      val pages = mutableListOf<String>()
      val opened = context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("Couldn't open the shared PDF")
      opened.use { pfd ->
        PdfRenderer(pfd).use { renderer ->
          for (i in 0 until minOf(renderer.pageCount, MAX_PDF_PAGES)) {
            val bitmap =
              withContext(Dispatchers.Default) {
                renderer.openPage(i).use { page ->
                  val scale = PDF_RENDER_WIDTH.toFloat() / page.width
                  val bmp = createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888)
                  bmp.eraseColor(Color.WHITE)
                  page.render(bmp, null, android.graphics.Matrix().apply { setScale(scale, scale) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                  bmp
                }
              }
            try {
              pages += ocr.recognizeText(bitmap)
            } finally {
              bitmap.recycle()
            }
          }
        }
      }
      return pages.joinToString("\n")
    }

    /** Reads at most [max] bytes (InputStream.readNBytes needs API 33). */
    private fun java.io.InputStream.readLimited(max: Int): ByteArray {
      val out = java.io.ByteArrayOutputStream()
      val buf = ByteArray(BUFFER)
      while (out.size() < max) {
        val n = read(buf, 0, minOf(buf.size, max - out.size()))
        if (n < 0) break
        out.write(buf, 0, n)
      }
      return out.toByteArray()
    }

    private companion object {
      const val BUFFER = 64 * 1024
      const val MAX_TEXT_BYTES = 2 * 1024 * 1024
      const val MAX_IMAGE_BYTES = 25 * 1024 * 1024
      const val MAX_PDF_PAGES = 6
      const val PDF_RENDER_WIDTH = 1700
    }
  }
