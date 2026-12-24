package com.revanthmukka.pricetrack.domain.barcode

import com.google.zxing.oned.Code128Writer

/** Code 128 barcodes for membership cards and receipts, generated on the device with ZXing core. */
object Barcodes {
  private const val MAX_LENGTH = 80

  /**
   * Module pattern (true = bar) for [text] in Code 128, or null when it can't be encoded: blank
   * text, more than 80 characters, or characters Code 128 can't carry. The pattern has no quiet
   * zone; the renderer adds its own margins.
   */
  fun code128(text: String): BooleanArray? {
    if (text.isBlank() || text.length > MAX_LENGTH) return null
    return try {
      Code128Writer().encode(text)?.takeIf { it.isNotEmpty() }
    } catch (e: IllegalArgumentException) {
      null
    } catch (e: RuntimeException) {
      null
    }
  }
}
