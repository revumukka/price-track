package com.revanthmukka.pricetrack.data.ai

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.decision.Content
import com.google.mlkit.genai.decision.DecisionMaker
import com.google.mlkit.genai.decision.DecisionMaking
import com.google.mlkit.genai.decision.TextPart
import com.google.mlkit.genai.decision.choiceQuestion
import com.google.mlkit.genai.decision.decisionRequest
import com.revanthmukka.pricetrack.domain.insights.Categories
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/** One category answer from the on-device model, with its probability. */
data class AiCategory(
  val category: String,
  val probability: Double,
)

/**
 * Sorts an item into one of our categories with the phone's own Gemini Nano (ML Kit GenAI Decisions,
 * through AICore). Nothing leaves the phone. Only used when the model is already on the device
 * (never downloads it); on phones without it every call returns null and the app carries on.
 */
@Singleton
class OnDeviceCategorizer
  @Inject
  constructor() {
    @Volatile private var client: DecisionMaker? = null

    @Volatile private var unavailable = false

    private val choices: List<String> = Categories.ALL.filter { it != Categories.OTHER && it != GAS }.take(MAX_OPTIONS - 1)

    /** True when the on-device model is ready right now. */
    suspend fun available(): Boolean {
      if (unavailable) return false
      return try {
        val c = client ?: DecisionMaking.getClient().also { client = it }
        val ok = c.checkStatus() == FeatureStatus.AVAILABLE
        if (!ok) unavailable = true
        ok
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        unavailable = true
        false
      }
    }

    /** The best category for [name] (readable name plus receipt text), or null when unsure or unavailable. */
    suspend fun categorize(name: String): AiCategory? {
      val c = client ?: return null
      val request =
        decisionRequest(Content(TextPart("Store purchase: ${name.take(MAX_TEXT)}"))) {
          choiceQuestion(id = QUESTION, question = "Which shopping category does this item belong to?") {
            choices.forEachIndexed { i, cat -> option("c$i", cat) }
            option(NONE, "None of these, or not a product")
          }
        }
      return try {
        val result = c.decide(request).choiceResult(QUESTION) ?: return null
        val label = result.selectedLabel
        if (label == NONE) return null
        val category = label.removePrefix("c").toIntOrNull()?.let { choices.getOrNull(it) } ?: return null
        AiCategory(category, (result.probabilities[label] ?: 0f).toDouble())
      } catch (e: CancellationException) {
        throw e
      } catch (e: GenAiException) {
        // Busy, quota or not available: stop for this run; tried again another time.
        if (e.errorCode == GenAiException.ErrorCode.NOT_AVAILABLE || e.errorCode == GenAiException.ErrorCode.AICORE_INCOMPATIBLE) unavailable = true
        null
      } catch (_: Throwable) {
        null
      }
    }

    private companion object {
      const val QUESTION = "category"
      const val NONE = "none"
      const val GAS = "Gas"
      const val MAX_OPTIONS = 26
      const val MAX_TEXT = 300
    }
  }
