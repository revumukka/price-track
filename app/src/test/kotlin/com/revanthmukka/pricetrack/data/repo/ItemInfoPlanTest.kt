package com.revanthmukka.pricetrack.data.repo

import com.revanthmukka.pricetrack.data.db.ItemInfoEntity
import com.revanthmukka.pricetrack.data.db.ItemSummaryRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Names and categories per item number, in priority order (synthetic items). */
class ItemInfoPlanTest {
  private fun item(
    number: String,
    description: String,
    department: Int? = null,
    gas: Boolean = false,
  ) = ItemSummaryRow(number, description, department, spentCents = 1000, trips = 1, gas = gas)

  @Test
  fun `decoder, Costco dot com, learned departments, coupon titles and gas`() {
    val items =
      listOf(
        item("1000001", "KS ULF MLK", department = 17),
        item("1000002", "KS PPR TWL 12RL", department = 14),
        item("1000003", "KS BATH TISS 30RL", department = 14),
        item("1000004", "KS PAPER TOWEL", department = 14),
        item("1000005", "KS QXZ VBN", department = 14),
        item("1000006", "SAMPLE THING"),
        item("1000007", "ZZQ PDT"),
        item("300", "REGULAR", gas = true),
      )
    val known =
      mapOf(
        "1000006" to
          ItemInfoEntity(
            itemNumber = "1000006",
            costcoName = "Sample Wireless Earbuds",
            costcoBreadcrumb = "Electronics > Headphones",
            lookupStatus = ItemInfoRepository.FOUND,
            updatedAt = Instant.EPOCH,
          ),
      )
    val titles = mapOf("1000007" to "Sample Organic Strawberries 2 lb")
    val rows = ItemInfoRepository.plan(items, known, titles).associateBy { it.itemNumber }

    val milk = rows.getValue("1000001")
    assertEquals("Dairy & Eggs", milk.category)
    assertEquals("DECODER_HIGH", milk.categorySource)
    assertTrue(milk.readableName, milk.readableName.startsWith("Kirkland Signature Ultra Filtered Milk"))

    // Costco.com's own name and breadcrumb win.
    val buds = rows.getValue("1000006")
    assertEquals("Electronics", buds.category)
    assertEquals("COSTCO", buds.categorySource)
    assertEquals("Sample Wireless Earbuds", buds.readableName)

    // Three confidently named paper items in department 14 teach it: the unknown one follows.
    val unknown = rows.getValue("1000005")
    assertEquals("Paper Goods", unknown.category)
    assertEquals("LEARNED", unknown.categorySource)

    // A coupon title names an item the receipt only abbreviates.
    assertEquals("Sample Organic Strawberries 2 lb", rows.getValue("1000007").readableName)
    assertEquals("Gas", rows.getValue("300").category)
  }
}
