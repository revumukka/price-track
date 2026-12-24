package com.revanthmukka.pricetrack.ui.savings

import com.revanthmukka.pricetrack.data.db.AccountEntity
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.db.MembershipRole
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** History rows to Savings numbers: only adjusted claims with a refund, dated in the device's zone. */
class SavingsStateTest {
  private val zone = ZoneId.of("America/Los_Angeles")
  private val today = LocalDate.of(2027, 1, 2)

  private fun row(
    id: Long,
    status: AdjustmentStatus,
    refund: Long?,
    resolvedAt: Instant?,
    account: Long = 1,
    warehouseNumber: String = "1001",
  ) = AdjustmentRow(
    id = id,
    receiptItemId = id,
    dealId = id,
    savingsPerUnitCents = 500,
    totalSavingsCents = 500,
    estimatedSaleCents = null,
    status = status,
    matchType = MatchType.EXACT,
    supersededById = null,
    actualRefundCents = refund,
    resolvedAt = resolvedAt,
    itemNumber = "99$id",
    description = "SAMPLE ITEM $id",
    qty = 1,
    unitPriceCents = 2000,
    instantSavingsCents = 0,
    netUnitCents = 2000,
    expiresOn = LocalDate.of(2026, 12, 30),
    receiptId = 1,
    purchaseDate = LocalDate.of(2026, 12, 1),
    warehouseName = "MAIN STREET",
    warehouseNumber = warehouseNumber,
    dealTitle = "SAMPLE ITEM $id",
    dealSource = DealSources.COUPON_BOOK,
    sourceUrl = "",
    quantityLimit = null,
    promoStart = LocalDate.of(2026, 12, 1),
    promoEnd = null,
    promoType = PromoType.AMOUNT_OFF,
    discountCents = 500,
    promoPriceCents = null,
    accountId = account,
  )

  @Test
  fun `only adjusted rows with a refund count, dated by the local resolved day`() {
    // 2027-01-01T03:00Z is still Dec 31, 2026 in Los Angeles: last year, not this year.
    val newYearsEveLocal = Instant.parse("2027-01-01T03:00:00Z")
    val rows =
      listOf(
        row(1, AdjustmentStatus.ADJUSTED, 700, newYearsEveLocal),
        row(2, AdjustmentStatus.ADJUSTED, 300, Instant.parse("2027-01-02T18:00:00Z")),
        row(3, AdjustmentStatus.DISMISSED, null, Instant.parse("2027-01-02T18:00:00Z")),
        row(4, AdjustmentStatus.ADJUSTED, null, Instant.parse("2027-01-02T18:00:00Z")),
        // No resolved time (old import): falls back to the purchase day.
        row(5, AdjustmentStatus.ADJUSTED, 200, null, account = 2, warehouseNumber = ""),
      )
    val me = AccountEntity(1, "Me", 0, MembershipRole.PRIMARY, 0, createdAt = Instant.EPOCH)
    val state = savingsState(rows, listOf(me), today, zone)
    val stats = state.stats!!
    assertFalse(state.loading)
    assertEquals(3, stats.claimCount)
    assertEquals(1200, stats.lifetimeCents)
    assertEquals(300, stats.thisYearCents)
    assertEquals(LocalDate.of(2026, 12, 31), stats.bestClaims.first().date)
    // Dec 31 at 1001, Jan 2 at 1001, Dec 1 at MAIN STREET (no number).
    assertEquals(3, stats.trips)
    assertEquals(listOf(1L, 2L), stats.byMember.map { it.key })
    // Only one member set up, but claims belong to two: still worth a breakdown.
    assertTrue(state.showMembers)
  }

  @Test
  fun `loading until the first history arrives`() {
    assertTrue(SavingsUiState().loading)
  }
}
