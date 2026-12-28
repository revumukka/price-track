package com.revanthmukka.pricetrack.data.repo

import android.util.Log
import com.revanthmukka.pricetrack.data.db.CouponPageEntity
import com.revanthmukka.pricetrack.data.net.BlockedException
import com.revanthmukka.pricetrack.data.net.Expect
import com.revanthmukka.pricetrack.data.net.HttpFetcher
import com.revanthmukka.pricetrack.data.net.PoliteDownloader
import com.revanthmukka.pricetrack.data.ocr.CouponOcr
import com.revanthmukka.pricetrack.data.settings.SettingsRepository
import com.revanthmukka.pricetrack.domain.DateRange
import com.revanthmukka.pricetrack.domain.MatchMode
import com.revanthmukka.pricetrack.domain.PromoType
import com.revanthmukka.pricetrack.domain.coupon.CostcoInsiderFeed
import com.revanthmukka.pricetrack.domain.coupon.CouponCardParser
import com.revanthmukka.pricetrack.domain.coupon.CouponDates
import com.revanthmukka.pricetrack.domain.coupon.FeedPost
import com.revanthmukka.pricetrack.domain.coupon.RawCouponCard
import com.revanthmukka.pricetrack.domain.match.MatchPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

data class DealSyncResult(
  val ok: Boolean,
  val message: String,
  val pagesScanned: Int = 0,
  val pagesCached: Int = 0,
  val dealsSaved: Int = 0,
  val pagesDeferred: Int = 0,
  val plan: MatchPlan? = null,
  /** URLs, HTTP codes and other specifics, shown behind a Details expander. */
  val details: String = "",
  /** Set when the coupon site refused automated downloads; no deal downloads before this time. */
  val backoffUntil: Instant? = null,
)

/**
 * On-device deal sync: Costco Insider RSS -> newest coupon book + weekly posts -> page images ->
 * ML Kit OCR -> coupon cards -> deals. Each page is OCR'd once; pages whose dates cannot be
 * determined are not marked scanned, so they are retried on the next sync.
 */
@Singleton
class DealSyncService
  @Inject
  constructor(
    private val http: HttpFetcher,
    private val ocr: CouponOcr,
    private val deals: DealRepository,
    private val matching: MatchingEngine,
    private val settings: SettingsRepository,
    private val clock: Clock,
  ) {
    private val mutex = Mutex()
    private val downloader = PoliteDownloader(concurrency = 2, pauseMs = PAGE_DELAY_MS)

    suspend fun sync(): DealSyncResult =
      mutex.withLock {
        val result =
          try {
            val backoff = settings.currentStatus().dealBackoffUntil
            if (backoff != null && Instant.now(clock).isBefore(backoff)) {
              DealSyncResult(true, BLOCKED_MESSAGE, details = "Paused until $backoff after the site refused downloads.", backoffUntil = backoff)
            } else {
              runSync()
            }
          } catch (e: CancellationException) {
            throw e
          } catch (e: BlockedException) {
            blockedResult(e, saved = 0, details = listOf(e.message.orEmpty()))
          } catch (e: IOException) {
            DealSyncResult(
              false,
              "Couldn't reach Costco Insider. Existing deals are kept; the app will try again later.",
              details = e.message?.take(300).orEmpty(),
            )
          } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
          ) {
            Log.w(TAG, "Deal sync failed", e)
            DealSyncResult(false, "Deal sync failed: ${e.javaClass.simpleName} ${e.message?.take(120).orEmpty()}")
          }
        val plan = runCatching { matching.recompute() }.getOrNull()
        settings.recordDealSync(result.ok, result.message, Instant.now(clock), result.details, result.backoffUntil)
        result.copy(plan = plan)
      }

    private fun blockedResult(
      e: BlockedException,
      saved: Int,
      details: List<String>,
    ): DealSyncResult {
      val wait = (e.retryAfterSeconds ?: DEFAULT_BACKOFF_S).coerceIn(MIN_BACKOFF_S, MAX_BACKOFF_S)
      val message = if (saved > 0) "$BLOCKED_MESSAGE Saved $saved new deal(s) before that." else BLOCKED_MESSAGE
      return DealSyncResult(
        ok = true,
        message = message,
        dealsSaved = saved,
        details = (details + "Refused: HTTP ${e.code} from ${e.host}. Next try after ${wait / 60} min.").joinToString("\n"),
        backoffUntil = Instant.now(clock).plusSeconds(wait),
      )
    }

    private suspend fun runSync(): DealSyncResult {
      val today = LocalDate.now(clock)
      val xml = http.text(CostcoInsiderFeed.FEED_URL) // conditional GET via the HTTP cache (ETag / Last-Modified)
      val posts = withContext(Dispatchers.Default) { CostcoInsiderFeed.parseFeed(xml) }

      var saved = 0
      // Deal lines written in post text ("1234567 Name - $5 off"), only when the post has dates.
      val textDeals =
        posts.flatMap { post ->
          val range = post.range ?: return@flatMap emptyList()
          post.textDeals.map { td ->
            NewDeal(
              itemNumber = td.itemNumber,
              itemName = td.itemName,
              source = post.source,
              promoType = td.promoType,
              discountCents = td.amountCents.takeIf { td.promoType == PromoType.AMOUNT_OFF },
              promoPriceCents = td.amountCents.takeIf { td.promoType == PromoType.FIXED_PRICE },
              promoStart = range.start,
              promoEnd = range.end,
              quantityLimit = null,
              sourceUrl = post.link,
              notes = "From Costco Insider post text",
            )
          }
        }
      if (textDeals.isNotEmpty()) saved += runCatching { deals.saveDeals(textDeals) }.getOrDefault(0)

      var scanned = 0
      var cached = 0
      var deferred = 0
      var failed = 0
      val notes = mutableListOf<String>()
      for (post in CostcoInsiderFeed.selectPostsToScan(posts, today)) {
        try {
          val r = scanPost(post)
          scanned += r.scanned
          cached += r.cached
          deferred += r.deferred
          saved += r.saved
          failed += r.failed.size
          r.failed.forEach { notes += "${post.title.take(40)}: couldn't download $it" }
          // Stop talking to the site for this run as soon as it refuses a download.
          r.blocked?.let { return blockedResult(it, saved, notes + "${post.title.take(40)}: ${it.message}") }
        } catch (e: BlockedException) {
          return blockedResult(e, saved, notes + "${post.title.take(40)}: ${e.message}")
        } catch (e: IOException) {
          notes += "${post.title.take(40)}: ${e.message?.take(160)}"
        }
      }
      val msg =
        buildString {
          append("Scanned $scanned new page(s) ($cached cached), saved $saved deal(s).")
          if (deferred > 0) append(" $deferred page(s) had no readable dates and will be retried.")
          if (failed > 0 || notes.isNotEmpty()) append(" Some pages couldn't be downloaded and will be retried.")
          if (posts.isEmpty()) append(" No coupon posts in the feed right now.")
        }
      return DealSyncResult(true, msg, scanned, cached, saved, deferred, details = notes.joinToString("\n"))
    }

    private data class PostScan(
      val scanned: Int,
      val cached: Int,
      val deferred: Int,
      val saved: Int,
      val blocked: BlockedException? = null,
      val failed: List<String> = emptyList(),
    )

    private data class ScannedPage(
      val url: String,
      val text: String,
      val range: DateRange?,
      val cards: List<RawCouponCard>,
    )

    private suspend fun scanPost(post: FeedPost): PostScan {
      // Feed first: content:encoded already lists the scans. The post page is only a fallback.
      val discovered =
        post.imageUrls.ifEmpty {
          CostcoInsiderFeed.discoverCouponPageImages(http.text(post.link), post.link)
        }
      val pageUrls = discovered.take(MAX_PAGES_PER_POST)
      val already = deals.scannedPages(post.link)
      val todo = pageUrls.filter { it !in already }
      val batch = downloader.download(todo) { url -> http.bytes(url, expect = Expect.IMAGE) }
      val pages = mutableListOf<ScannedPage>()
      for ((url, bytes) in batch.downloaded) {
        try {
          val page = ocr.recognize(bytes) ?: continue
          val pageRange = CouponDates.findRange(page.fullText)
          val refYear = (pageRange ?: post.range)?.end?.year
          val cards =
            withContext(Dispatchers.Default) { CouponCardParser.parse(page.words, page.width, page.height, refYear) }
          pages += ScannedPage(url, page.fullText, pageRange, cards)
        } catch (e: CancellationException) {
          throw e
        } catch (
          @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
          Log.w(TAG, "OCR failed for $url", e)
        }
      }

      // If a page has no readable range, use the most common range on other pages of this post.
      val common = CouponDates.mostCommon(pages.mapNotNull { it.range } + deals.knownPageRanges(post.link))
      var deferred = 0
      var saved = 0
      for (page in pages) {
        val resolved = page.cards.map { it to CouponDates.resolve(it.dateOverride, page.range, common, post.range) }
        val dealsForPage = resolved.flatMap { (card, range) -> if (range == null) emptyList() else card.toDeals(post, page.url, range) }
        val complete = resolved.all { it.second != null }
        val pageRow =
          if (complete) {
            CouponPageEntity(
              pageUrl = page.url,
              postUrl = post.link,
              postTitle = post.title.take(200),
              promoStart = page.range?.start,
              promoEnd = page.range?.end,
              source = post.source,
              ocrText = page.text.take(20_000),
              dealsExtracted = dealsForPage.size,
              scannedAt = Instant.now(clock),
              parserVersion = CouponPageVersions.CURRENT,
            )
          } else {
            deferred++
            null
          }
        saved += deals.savePage(pageRow, dealsForPage)
      }
      // Pages that failed to download (or were skipped after a refusal) were never saved, so they stay unscanned.
      return PostScan(
        scanned = pages.size - deferred,
        cached = already.size,
        deferred = deferred,
        saved = saved,
        blocked = batch.blocked,
        failed = batch.failed,
      )
    }

    private fun RawCouponCard.toDeals(
      post: FeedPost,
      pageUrl: String,
      range: DateRange,
    ): List<NewDeal> =
      if (itemNumbers.isNotEmpty()) {
        itemNumbers.map { num ->
          NewDeal(
            itemNumber = num,
            itemName = title,
            source = post.source,
            promoType = PromoType.AMOUNT_OFF,
            discountCents = discountCents,
            promoPriceCents = null,
            promoStart = range.start,
            promoEnd = range.end,
            quantityLimit = quantityLimit,
            sourceUrl = pageUrl,
            notes = if (amountUncertain) "Auto-extracted via coupon OCR " + DealNotes.CHECK_AMOUNT else "Auto-extracted via coupon OCR",
            ocrText = rawTitle,
            regularPriceCents = regularPriceCents,
            finalPriceCents = finalPriceCents,
          )
        }
      } else if (keywords.isNotEmpty()) {
        listOf(
          NewDeal(
            itemNumber = "VAR",
            itemName = title,
            source = post.source,
            promoType = PromoType.AMOUNT_OFF,
            discountCents = discountCents,
            promoPriceCents = null,
            promoStart = range.start,
            promoEnd = range.end,
            quantityLimit = quantityLimit,
            sourceUrl = pageUrl,
            notes = "Auto-extracted (Item numbers vary, verify scan)" + if (amountUncertain) " " + DealNotes.CHECK_AMOUNT else "",
            ocrText = rawTitle,
            regularPriceCents = regularPriceCents,
            finalPriceCents = finalPriceCents,
            matchMode = MatchMode.KEYWORD,
            keywords = keywords,
          ),
        )
      } else {
        emptyList()
      }

    private companion object {
      const val TAG = "DealSync"
      const val MAX_PAGES_PER_POST = 24
      const val PAGE_DELAY_MS = 300L
      const val DEFAULT_BACKOFF_S = 3L * 60 * 60
      const val MIN_BACKOFF_S = 15L * 60
      const val MAX_BACKOFF_S = 12L * 60 * 60
      const val BLOCKED_MESSAGE =
        "CostcoInsider is temporarily blocking automated downloads from this network. " +
          "Existing deals are kept; the app will try again later."
    }
  }
