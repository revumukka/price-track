package com.revanthmukka.pricetrack.domain.claims

import com.revanthmukka.pricetrack.domain.store.StoreIds
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ClaimGroupingTest {
  private data class Row(
    val id: Int,
    val info: ClaimInfo,
  )

  private fun row(
    id: Int,
    warehouse: String = "1227",
    name: String = "SAMPLE NORTH",
    days: Long = 10,
    cents: Long = 400,
    account: Long = 1,
    channel: String = "warehouse",
    store: String = StoreIds.COSTCO,
    ready: Boolean = true,
  ) = Row(id, ClaimInfo(store, channel, name, warehouse, LocalDate.of(2026, 12, 20).plusDays(days), cents, account, ready))

  private fun group(vararg rows: Row) = ClaimGrouping.group(rows.toList()) { it.info }

  @Test
  fun `one visit per warehouse with its total and member cards`() {
    val groups = group(row(1, cents = 400), row(2, cents = 1000, account = 2), row(3, warehouse = "1001", name = "SAMPLE SOUTH", days = 3))
    assertEquals(2, groups.size)
    // The warehouse with the soonest deadline first.
    assertEquals("1001", groups[0].warehouseNumber)
    val north = groups[1]
    assertEquals(listOf(1, 2), north.items.map { it.id }.sorted())
    assertEquals(1400L, north.totalCents)
    assertEquals(2, north.readyCount)
    // Cards in item order: the $10 saving (member 2) comes first on the same deadline.
    assertEquals(listOf(2L, 1L), north.accountIds)
    assertEquals(ClaimChannel.WAREHOUSE, north.channel)
  }

  @Test
  fun `costco dot com orders are claimed online, other stores their own way`() {
    val groups =
      group(
        row(1, warehouse = "", name = "Costco.com (Online)", channel = "online"),
        row(2, warehouse = "", name = "", channel = "online", days = 2),
        row(3, store = StoreIds.TARGET, warehouse = "", name = "", channel = "store"),
      )
    assertEquals(setOf(ClaimChannel.ONLINE, ClaimChannel.STORE), groups.map { it.channel }.toSet())
    assertEquals(2, groups.single { it.channel == ClaimChannel.ONLINE }.items.size)
    assertEquals(ClaimChannel.ONLINE, ClaimGrouping.channelOf(row(9, warehouse = "", name = "Costco.com (Online)", channel = "refund").info))
  }

  @Test
  fun `items inside a visit go by deadline then saving, and unready items do not count`() {
    val g = group(row(1, days = 9, cents = 100), row(2, days = 5, cents = 300), row(3, days = 5, cents = 900), row(4, days = 1, ready = false)).single()
    assertEquals(listOf(4, 3, 2, 1), g.items.map { it.id })
    assertEquals(1300L, g.totalCents)
    assertEquals(3, g.readyCount)
  }

  @Test
  fun `a visit with nothing ready goes last and blank numbers group by name`() {
    val groups = group(row(1, days = 1, ready = false, warehouse = "", name = "Sample East"), row(2, days = 20, warehouse = "", name = "SAMPLE EAST "), row(3, days = 30))
    assertEquals(2, groups.size)
    assertEquals(2, groups[0].items.size)
    assertEquals("1227", groups[1].warehouseNumber)
    assertEquals(emptyList<ClaimGroup<Row>>(), group())
  }
}
