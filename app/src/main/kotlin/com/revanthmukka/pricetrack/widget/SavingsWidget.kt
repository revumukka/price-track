package com.revanthmukka.pricetrack.widget

import android.content.Context
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.revanthmukka.pricetrack.MainActivity
import com.revanthmukka.pricetrack.R
import com.revanthmukka.pricetrack.data.db.AdjustmentRow
import com.revanthmukka.pricetrack.data.repo.AccountRepository
import com.revanthmukka.pricetrack.data.repo.AdjustmentRepository
import com.revanthmukka.pricetrack.data.repo.DashboardSummary
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.AdjustmentStatus
import com.revanthmukka.pricetrack.domain.Money
import com.revanthmukka.pricetrack.domain.store.Stores
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
  fun adjustments(): AdjustmentRepository

  fun settings(): SettingsRepository

  fun accounts(): AccountRepository
}

/** Home-screen widget: "$ ready to claim", item count and the soonest expiry. Responsive to its size. */
class SavingsWidget : GlanceAppWidget() {
  override val sizeMode: SizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM, LARGE))

  override suspend fun provideGlance(
    context: Context,
    id: GlanceId,
  ) {
    val entry = EntryPointAccessors.fromApplication(context, WidgetEntryPoint::class.java)
    val today = LocalDate.now()
    val prefs = entry.settings().current()
    val rows = entry.adjustments().currentBestOpen()
    val summary = AdjustmentRepository.summarize(rows, today, prefs.expiringSoonDays)
    val eligible = rows.filter { it.status == AdjustmentStatus.ELIGIBLE }
    val accounts = entry.accounts().all()
    // With purchases from several stores, show a line per store; otherwise per member (which card to bring).
    val stores = eligible.map { it.store }.distinct()
    val perAccount =
      when {
        stores.size > 1 ->
          stores
            .map { st -> Stores.displayName(st) to eligible.filter { it.store == st }.sumOf { it.totalSavingsCents } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
        accounts.size > 1 ->
          accounts.map { a -> a.label to eligible.filter { it.accountId == a.id }.sumOf { it.totalSavingsCents } }.filter { it.second > 0 }
        else -> emptyList()
      }
    val top = eligible.sortedBy { it.expiresOn }.take(if (perAccount.isEmpty()) 3 else 2)
    provideContent { GlanceTheme { Content(context, summary, top, perAccount, today) } }
  }

  @androidx.compose.runtime.Composable
  private fun Content(
    context: Context,
    summary: DashboardSummary,
    top: List<AdjustmentRow>,
    perAccount: List<Pair<String, Long>>,
    today: LocalDate,
  ) {
    val size = LocalSize.current
    val amount = Money.format(summary.readyCents)
    val detail =
      when {
        summary.readyCount == 0 -> context.getString(R.string.widget_nothing)
        else -> {
          val days = summary.soonestExpiry?.let { ChronoUnit.DAYS.between(today, it) } ?: 0
          context.resources.getQuantityString(R.plurals.widget_items, summary.readyCount, summary.readyCount) + " · " +
            context.resources.getQuantityString(R.plurals.widget_expires, days.toInt(), days.toInt())
        }
      }
    val compact = size.width < MEDIUM.width || size.height < MEDIUM.height
    Column(
      modifier =
        GlanceModifier
          .fillMaxSize()
          .background(GlanceTheme.colors.primaryContainer)
          .cornerRadius(24.dp)
          .padding(if (compact) 10.dp else 16.dp)
          .clickable(actionStartActivity<MainActivity>())
          .semantics { contentDescription = context.getString(R.string.widget_cd, amount, detail) },
      verticalAlignment = Alignment.CenterVertically,
      horizontalAlignment = Alignment.Start,
    ) {
      if (!compact) {
        Text(
          text = context.getString(R.string.widget_label),
          style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 13.sp),
        )
      }
      Text(
        text = amount,
        style =
          TextStyle(
            color = GlanceTheme.colors.onPrimaryContainer,
            fontSize = if (compact) 22.sp else 30.sp,
            fontWeight = FontWeight.Bold,
          ),
      )
      Spacer(GlanceModifier.height(4.dp))
      Text(
        text = detail,
        style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 12.sp),
        maxLines = if (compact) 1 else 2,
      )
      if (!compact && perAccount.isNotEmpty()) {
        Spacer(GlanceModifier.height(6.dp))
        val lines = if (size.height >= LARGE.height) perAccount else perAccount.take(2)
        lines.forEach { (label, cents) ->
          Row(GlanceModifier.fillMaxWidth()) {
            Text(
              text = label,
              style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 12.sp),
              maxLines = 1,
              modifier = GlanceModifier.defaultWeight(),
            )
            Text(
              text = Money.format(cents),
              style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
            )
          }
        }
      }
      if (size.height >= LARGE.height && top.isNotEmpty()) {
        Spacer(GlanceModifier.height(8.dp))
        top.forEach { row ->
          Row(GlanceModifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(
              text = row.description,
              style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 12.sp),
              maxLines = 1,
              modifier = GlanceModifier.defaultWeight(),
            )
            Text(
              text = Money.format(row.totalSavingsCents),
              style = TextStyle(color = GlanceTheme.colors.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold),
            )
          }
        }
      }
    }
  }

  private companion object {
    val SMALL = DpSize(110.dp, 60.dp)
    val MEDIUM = DpSize(180.dp, 110.dp)
    val LARGE = DpSize(250.dp, 200.dp)
  }
}

class SavingsWidgetReceiver : GlanceAppWidgetReceiver() {
  override val glanceAppWidget: GlanceAppWidget = SavingsWidget()
}

@Singleton
class WidgetUpdater
  @Inject
  constructor(
    @param:ApplicationContext private val context: Context,
  ) {
    suspend fun updateAll() {
      if (GlanceAppWidgetManager(context).getGlanceIds(SavingsWidget::class.java).isNotEmpty()) {
        SavingsWidget().updateAll(context)
      }
    }
  }
