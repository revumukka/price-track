package com.revanthmukka.pricetrack.ui.screenshots

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.data.settings.SyncStatus
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.DealSources
import com.revanthmukka.pricetrack.domain.MatchType
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentGrid
import com.revanthmukka.pricetrack.ui.adjustments.AdjustmentsUiState
import com.revanthmukka.pricetrack.ui.onboarding.OnboardingScreen
import com.revanthmukka.pricetrack.ui.theme.PriceTrackTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * JVM screenshot tests (Robolectric native graphics + Roborazzi). Images are written to
 * docs/screenshots/ when run with `-Proborazzi.record=true` (see app/build.gradle.kts).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = android.app.Application::class)
class ScreenshotTest {
  @get:Rule val compose = createComposeRule()

  private val today = LocalDate.of(2026, 12, 23)

  private fun row(
    id: Long,
    desc: String,
    number: String,
    paid: Long,
    off: Long,
    qty: Int = 1,
    expires: LocalDate,
    type: MatchType = MatchType.EXACT,
    limit: Int? = null,
    status: AdjustmentStatus = AdjustmentStatus.ELIGIBLE,
  ): AdjustmentRow {
    val perUnit = minOf(off, paid)
    val units = minOf(qty, limit ?: qty)
    return AdjustmentRow(
      id = id,
      receiptItemId = id,
      dealId = id,
      savingsPerUnitCents = perUnit,
      totalSavingsCents = perUnit * units,
      estimatedSaleCents = paid - off,
      status = status,
      matchType = type,
      supersededById = null,
      actualRefundCents = null,
      resolvedAt = null,
      itemNumber = number,
      description = desc,
      qty = qty,
      unitPriceCents = paid,
      instantSavingsCents = 0,
      netUnitCents = paid,
      expiresOn = expires,
      receiptId = 1,
      purchaseDate = expires.minusDays(30),
      warehouseName = "MAIN STREET",
      warehouseNumber = "1001",
      dealTitle = desc.lowercase().replaceFirstChar { it.uppercase() },
      dealSource = DealSources.COUPON_BOOK,
      sourceUrl = if (type == MatchType.EXACT) "" else "https://www.costcoinsider.com/scan.jpg",
      quantityLimit = limit,
      promoStart = today.minusDays(5),
      promoEnd = today.plusDays(20),
      promoType = PromoType.AMOUNT_OFF,
      discountCents = off,
      promoPriceCents = null,
    )
  }

  private val rows =
    listOf(
      row(1, "HUGGIES PLUS SZ4 DIAPERS", "1648210", 4999, 1000, qty = 2, expires = today.plusDays(3), limit = 2),
      row(2, "KS ORGANIC MAPLE SYRUP", "1172800", 1599, 300, expires = today.plusDays(12)),
      row(3, "DYSON V12 DETECT SLIM", "1599281", 52999, 10000, expires = today.plusDays(19)),
      row(4, "TIDE PODS 156CT", "1234567", 3299, 600, expires = today.plusDays(25), type = MatchType.KEYWORD),
    )

  private val state =
    AdjustmentsUiState(
      loading = false,
      rows = rows,
      summary = AdjustmentRepository.summarize(rows, today, 5),
      today = today,
      expiringSoonDays = 5,
      syncStatus = SyncStatus(lastDealSyncMessage = "Scanned 14 new page(s) (0 cached), saved 212 deal(s)."),
      receiptCount = 9,
    )

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun AdjustmentsPreview() {
    Scaffold(topBar = { TopAppBar(title = { Text("Costco Price Watch") }) }) { padding ->
      AdjustmentGrid(
        state = state,
        modifier = Modifier.fillMaxSize().padding(padding),
        showSummary = true,
        onCopy = {},
        onAdjust = {},
        onDismiss = {},
        onOpenUrl = {},
        onOpenSync = {},
        onOpenDeals = {},
      )
    }
  }

  private fun capture(name: String) {
    compose.onRoot().captureRoboImage("../docs/screenshots/$name.png")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun adjustments_cover_screen_light() {
    compose.setContent { PriceTrackTheme(darkTheme = false) { AdjustmentsPreview() } }
    capture("adjustments-cover-light")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
  fun adjustments_cover_screen_dark() {
    compose.setContent { PriceTrackTheme(darkTheme = true) { AdjustmentsPreview() } }
    capture("adjustments-cover-dark")
  }

  @Test
  @Config(qualifiers = "w884dp-h832dp-xhdpi")
  fun adjustments_inner_screen() {
    compose.setContent { PriceTrackTheme(darkTheme = false) { AdjustmentsPreview() } }
    capture("adjustments-inner-light")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun empty_state() {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Surface {
          AdjustmentGrid(
            state = state.copy(rows = emptyList(), summary = AdjustmentRepository.summarize(emptyList(), today, 5), receiptCount = 0),
            modifier = Modifier.fillMaxSize(),
            showSummary = true,
            onCopy = {},
            onAdjust = {},
            onDismiss = {},
            onOpenUrl = {},
            onOpenSync = {},
            onOpenDeals = {},
          )
        }
      }
    }
    capture("empty-state")
  }

  @Test
  @Config(qualifiers = "w200dp-h200dp-xxhdpi")
  fun app_icon() {
    compose.setContent {
      androidx.compose.foundation.layout.Box(
        Modifier.padding(36.dp).size(128.dp).clip(androidx.compose.foundation.shape.CircleShape),
      ) {
        androidx.compose.foundation.Image(
          painterResource(R.drawable.ic_launcher_background),
          contentDescription = null,
          modifier = Modifier.fillMaxSize().scale(1.5f),
        )
        androidx.compose.foundation.Image(
          painterResource(R.drawable.ic_launcher_foreground),
          contentDescription = null,
          modifier = Modifier.fillMaxSize().scale(1.5f),
        )
      }
    }
    capture("app-icon")
  }

  @Test
  @Config(qualifiers = "w411dp-h891dp-xxhdpi")
  fun onboarding() {
    compose.setContent {
      PriceTrackTheme(darkTheme = false) {
        Column { OnboardingScreen(onFinish = {}, onNotificationsChoice = {}) }
      }
    }
    capture("onboarding")
  }
}
