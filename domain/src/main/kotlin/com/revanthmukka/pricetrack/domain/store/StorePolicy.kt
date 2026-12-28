package com.revanthmukka.pricetrack.domain.store

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.ChronoUnit

object StoreIds {
  const val COSTCO = "costco"
  const val BEST_BUY = "bestbuy"
  const val TARGET = "target"
  const val HOME_DEPOT = "homedepot"
  const val SAMS_CLUB = "samsclub"
  const val WALMART = "walmart"
  const val AMAZON = "amazon"

  val ALL = listOf(COSTCO, BEST_BUY, TARGET, HOME_DEPOT, SAMS_CLUB, WALMART, AMAZON)
}

/** Kinds of product ids stored with a purchase item. */
object IdTypes {
  const val COSTCO_ITEM = "costco_item"
  const val SKU = "sku"
  const val TCIN = "tcin"
  const val WALMART_ITEM = "itemId"
  const val ASIN = "asin"
  const val UPC = "upc"
  const val HOME_DEPOT = "homedepot_id"
  const val SAMS_ITEM = "samsclub_item"

  /** A samsclub.com catalog id (usItemId / offerId) when the Sam's item number is not known yet. */
  const val SAMS_USITEM = "sams_usitem"
  const val OTHER = "other"
}

/** What the store does when the price drops after you bought something. */
enum class AdjustmentKind {
  /** Refunds the difference when its own price drops within the window. */
  OWN_PRICE_DROP,

  /** No price adjustments; the only option is to return the item and buy it again within the return window. */
  RETURN_AND_REBUY,
}

/** How Price Track learns today's price for this store. */
enum class PriceSource {
  /** Coupon books read on the device (Costco via Costco Insider). */
  COUPON_BOOK,

  /** Best Buy's official Products API with the user's own key; tap to check without one. */
  BEST_BUY_API,

  /** One polite page request now and then; tap to check when the store blocks it. */
  PRODUCT_PAGE,
}

@Serializable
data class PolicyTier(
  val id: String,
  val label: String,
  val windowDays: Int,
)

/**
 * A dated extension, e.g. Target's holiday rule: bought between [purchaseFrom] and [purchaseTo]
 * (MM-dd), claim until [claimUntil] (MM-dd of the purchase year). [years] limits it to specific
 * years; empty means every year.
 */
@Serializable
data class SeasonalRule(
  val label: String,
  val purchaseFrom: String,
  val purchaseTo: String,
  val claimUntil: String,
  val years: List<Int> = emptyList(),
) {
  fun appliesTo(purchaseDate: LocalDate): Boolean {
    if (years.isNotEmpty() && purchaseDate.year !in years) return false
    val md = MonthDay.from(purchaseDate)
    return !md.isBefore(MonthDay.parse("--$purchaseFrom")) && !md.isAfter(MonthDay.parse("--$purchaseTo"))
  }

  fun claimUntilFor(purchaseDate: LocalDate): LocalDate = MonthDay.parse("--$claimUntil").atYear(purchaseDate.year)
}

@Serializable
data class StorePolicy(
  val storeId: String,
  val displayName: String,
  val kind: AdjustmentKind,
  /** Default claim window in days for price adjustments (or the return window for return-and-rebuy stores). */
  val windowDays: Int,
  val tiers: List<PolicyTier> = emptyList(),
  val seasonal: List<SeasonalRule> = emptyList(),
  val returnWindowDays: Int? = null,
  val returnNotes: String = "",
  val competitorMatching: Boolean = false,
  val exclusions: String = "",
  val claimInstructions: String = "",
  /** Shown next to the window, e.g. "No official policy; club manager discretion". */
  val windowNote: String = "",
  val priceSource: PriceSource = PriceSource.PRODUCT_PAGE,
  /** ISO date the policy text was last checked against the store's site. */
  val lastVerified: String = "",
  val sourceUrl: String = "",
) {
  val ownPriceDrops: Boolean get() = kind == AdjustmentKind.OWN_PRICE_DROP
}

@Serializable
private data class PolicyFile(
  val version: Int = 1,
  val policies: List<StorePolicy>,
)

/** The built-in policy table (policies.json) plus the user's per-store overrides. */
class PolicyTable(
  private val policies: Map<String, StorePolicy>,
) {
  operator fun get(storeId: String): StorePolicy = policies[storeId] ?: unknown(storeId)

  fun all(): List<StorePolicy> = StoreIds.ALL.mapNotNull { policies[it] } + policies.values.filter { it.storeId !in StoreIds.ALL }

  companion object {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): PolicyTable = PolicyTable(json.decodeFromString(PolicyFile.serializer(), text).policies.associateBy { it.storeId })

    /** Loads the policy table bundled with the domain module. */
    fun builtIn(): PolicyTable {
      val text =
        PolicyTable::class.java.getResourceAsStream("/policies.json")?.bufferedReader()?.use { it.readText() }
          ?: error("policies.json missing from the domain module")
      return parse(text)
    }

    private fun unknown(storeId: String) =
      StorePolicy(storeId = storeId, displayName = storeId.replaceFirstChar { it.uppercase() }, kind = AdjustmentKind.RETURN_AND_REBUY, windowDays = 14)
  }
}

/** User choices that change a store's window (from Settings). */
data class PolicyOverride(
  val windowDays: Int? = null,
  val tierId: String? = null,
)

object ClaimWindows {
  /** Window length in days after applying the user's override or tier. */
  fun windowDays(
    policy: StorePolicy,
    override: PolicyOverride? = null,
  ): Int =
    override?.windowDays?.takeIf { it > 0 }
      ?: policy.tiers.firstOrNull { it.id == override?.tierId }?.windowDays
      ?: policy.windowDays

  /** Last day to claim (or to return and rebuy) for something bought on [purchaseDate]. */
  fun deadline(
    policy: StorePolicy,
    purchaseDate: LocalDate,
    override: PolicyOverride? = null,
  ): LocalDate {
    var end = purchaseDate.plusDays(windowDays(policy, override).toLong())
    // Seasonal rules only ever extend the window, never shorten it.
    if (override?.windowDays == null) {
      for (rule in policy.seasonal) if (rule.appliesTo(purchaseDate)) end = maxOf(end, rule.claimUntilFor(purchaseDate))
    }
    return end
  }

  /** Days left to claim; 0 on the last day, negative once the window has closed. */
  fun daysLeft(
    deadline: LocalDate,
    today: LocalDate,
  ): Long = ChronoUnit.DAYS.between(today, deadline)

  /** Reminder thresholds: one notification 3 days before the deadline and one the day before. */
  val REMINDER_DAYS = listOf(3, 1)

  /**
   * The reminder to send today, if any: the smallest threshold that [daysLeft] has reached and that
   * has not been sent yet ([alreadySent] is the smallest threshold sent so far).
   */
  fun reminderDue(
    daysLeft: Long,
    alreadySent: Int?,
  ): Int? {
    if (daysLeft < 0) return null
    val due = REMINDER_DAYS.filter { daysLeft <= it }.minOrNull() ?: return null
    return if (alreadySent != null && alreadySent <= due) null else due
  }
}
