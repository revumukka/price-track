package com.revanthmukka.pricetrack.domain

import com.revanthmukka.pricetrack.domain.export.ExportAccount
import com.revanthmukka.pricetrack.domain.export.ExportBundle
import com.revanthmukka.pricetrack.domain.export.ExportCodec
import com.revanthmukka.pricetrack.domain.export.ExportFormatException
import com.revanthmukka.pricetrack.domain.export.ExportItem
import com.revanthmukka.pricetrack.domain.export.ExportPurchase
import com.revanthmukka.pricetrack.domain.export.ExportResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportCodecTest {
  private val bundle =
    ExportBundle(
      exportedAt = "2026-12-23T20:00:00Z",
      app = "Costco Price Watch 1.2.0",
      accounts = listOf(ExportAccount(1, "costco", "Primary", "PRIMARY"), ExportAccount(2, "costco", "Household", "HOUSEHOLD", 1, 1)),
      purchases =
        listOf(
          ExportPurchase(
            store = "costco",
            accountId = 2,
            orderId = "21134300501862412011",
            purchaseDate = "2026-12-12",
            location = "MAIN STREET",
            locationNumber = "1001",
            totalCents = 6993,
            source = "costco_sync",
            alsoSeenIn = listOf(1),
            items = listOf(ExportItem("1648200", "costco_item", "HUGGIES PLUS SZ4", 1, 4699, 0, 4699)),
          ),
        ),
      history = listOf(ExportResolution("costco", "21134300501862412011", "1648200", "ADJUSTED", 1000, 1000, "2026-12-20T18:00:00Z", "Huggies")),
    )

  @Test
  fun `round trip keeps every field`() {
    val text = ExportCodec.encode(bundle)
    assertTrue(text.contains("\"format\": \"price-track-export\""))
    assertEquals(bundle, ExportCodec.decode(text))
  }

  @Test
  fun `unknown fields from newer minor writers are ignored`() {
    val text = ExportCodec.encode(bundle).replaceFirst("{", "{\n  \"futureField\": 42,")
    assertEquals(bundle, ExportCodec.decode(text))
  }

  @Test
  fun `other files and newer versions are rejected with a readable message`() {
    assertThrows(ExportFormatException::class.java) { ExportCodec.decode("{\"hello\": 1}") }
    assertThrows(ExportFormatException::class.java) { ExportCodec.decode("not json") }
    val newer = ExportCodec.encode(bundle.copy(version = 99))
    val e = assertThrows(ExportFormatException::class.java) { ExportCodec.decode(newer) }
    assertTrue(e.message!!.contains("newer"))
  }
}
