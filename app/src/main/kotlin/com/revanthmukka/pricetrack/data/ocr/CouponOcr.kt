package com.revanthmukka.pricetrack.data.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.scale
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.revanthmukka.pricetrack.domain.coupon.CouponCardParser
import com.revanthmukka.pricetrack.domain.coupon.OcrSymbol
import com.revanthmukka.pricetrack.domain.coupon.OcrWord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt

data class OcrPage(
  val words: List<OcrWord>,
  val fullText: String,
  /** Normalized page size the word boxes are expressed in (width = [CouponCardParser.TARGET_WIDTH]). */
  val width: Int,
  val height: Int,
)

/**
 * On-device ML Kit text recognition (bundled Latin model, no network). Word boxes are rescaled to
 * the ~2550 px page width that the coupon card parser's pixel constants were calibrated for.
 */
@Singleton
class CouponOcr
  @Inject
  constructor() {
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun recognize(imageBytes: ByteArray): OcrPage? {
      val bitmap = withContext(Dispatchers.Default) { decode(imageBytes) } ?: return null
      try {
        val text = process(bitmap)
        val scale = CouponCardParser.TARGET_WIDTH.toDouble() / bitmap.width
        val words = mutableListOf<OcrWord>()
        val lines = mutableListOf<String>()
        for (block in text.textBlocks) {
          for (line in block.lines) {
            lines += line.text
            for (element in line.elements) {
              val box = element.boundingBox ?: continue
              val t = element.text.trim()
              if (t.isEmpty()) continue
              words +=
                OcrWord(
                  text = t,
                  left = (box.left * scale).roundToInt(),
                  top = (box.top * scale).roundToInt(),
                  width = (box.width() * scale).roundToInt(),
                  height = (box.height() * scale).roundToInt(),
                  // Character boxes: superscript cents ("$3³⁰") are smaller, raised digits.
                  symbols =
                    element.symbols.mapNotNull { sym ->
                      val b = sym.boundingBox ?: return@mapNotNull null
                      OcrSymbol(
                        sym.text,
                        (b.left * scale).roundToInt(),
                        (b.top * scale).roundToInt(),
                        (b.width() * scale).roundToInt(),
                        (b.height() * scale).roundToInt(),
                      )
                    },
                )
            }
          }
        }
        return OcrPage(
          words = words,
          fullText = lines.joinToString("\n"),
          width = CouponCardParser.TARGET_WIDTH,
          height = (bitmap.height * scale).roundToInt(),
        )
      } finally {
        bitmap.recycle()
      }
    }

    /** Plain text of [bitmap] in reading order (lines joined with newlines), for receipts and screenshots. */
    suspend fun recognizeText(bitmap: Bitmap): String {
      val text = process(bitmap)
      return text.textBlocks
        .sortedWith(compareBy({ it.boundingBox?.top ?: 0 }, { it.boundingBox?.left ?: 0 }))
        .flatMap { b -> b.lines.map { it.text } }
        .joinToString("\n")
    }

    /** OCR text of an encoded image (PNG/JPEG screenshot), or null when it can't be decoded. */
    suspend fun recognizeText(imageBytes: ByteArray): String? {
      val bitmap = withContext(Dispatchers.Default) { decode(imageBytes) } ?: return null
      return try {
        recognizeText(bitmap)
      } finally {
        bitmap.recycle()
      }
    }

    private suspend fun process(bitmap: Bitmap): Text =
      suspendCancellableCoroutine { cont ->
        recognizer
          .process(InputImage.fromBitmap(bitmap, 0))
          .addOnSuccessListener { cont.resume(it) }
          .addOnFailureListener { cont.resumeWithException(it) }
      }

    /** Decodes, downsampling huge scans and upscaling small ones so fine print is readable. */
    private fun decode(bytes: ByteArray): Bitmap? {
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
      var sample = 1
      while (bounds.outWidth / (sample * 2) >= MAX_OCR_WIDTH) sample *= 2
      val decoded =
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
          ?: return null
      if (decoded.width >= MIN_OCR_WIDTH) return decoded
      val factor = MIN_OCR_WIDTH.toFloat() / decoded.width
      val scaled = decoded.scale((decoded.width * factor).roundToInt(), (decoded.height * factor).roundToInt())
      if (scaled != decoded) decoded.recycle()
      return scaled
    }

    private companion object {
      const val MIN_OCR_WIDTH = 2000
      const val MAX_OCR_WIDTH = 3000
    }
  }
