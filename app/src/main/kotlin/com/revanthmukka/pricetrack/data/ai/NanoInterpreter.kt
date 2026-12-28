package com.revanthmukka.pricetrack.data.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Where the phone's on-device model stands. */
enum class NanoStatus { UNKNOWN, AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }

/**
 * The phone's own Gemini Nano through the ML Kit GenAI Prompt API (AICore). Text in, text out, on
 * the device only. Downloads the model only when [download] is called (after the user says yes).
 */
@Singleton
class NanoInterpreter
  @Inject
  constructor() {
    @Volatile private var model: GenerativeModel? = null

    private val _status = MutableStateFlow(NanoStatus.UNKNOWN)
    val status: StateFlow<NanoStatus> = _status.asStateFlow()

    /** 0..1 while downloading, else null. */
    private val _download = MutableStateFlow<Float?>(null)
    val downloadProgress: StateFlow<Float?> = _download.asStateFlow()

    private fun client(): GenerativeModel = model ?: Generation.getClient().also { model = it }

    suspend fun refreshStatus(): NanoStatus {
      val s =
        try {
          // AICore can hang on some builds: never wait more than 5 s for the status.
          when (kotlinx.coroutines.withTimeoutOrNull(STATUS_MS) { client().checkStatus() }) {
            FeatureStatus.AVAILABLE -> NanoStatus.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> NanoStatus.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> NanoStatus.DOWNLOADING
            else -> NanoStatus.UNAVAILABLE
          }
        } catch (e: CancellationException) {
          throw e
        } catch (_: Throwable) {
          NanoStatus.UNAVAILABLE
        }
      _status.value = s
      return s
    }

    /** Downloads the model once (the user agreed). Returns true when it's ready. */
    suspend fun download(): Boolean {
      var ok = false
      try {
        client().download().collect { st ->
          when (st) {
            is DownloadStatus.DownloadStarted -> {
              _status.value = NanoStatus.DOWNLOADING
              _download.value = 0f
              total = st.bytesToDownload
            }
            is DownloadStatus.DownloadProgress -> _download.value = if (total > 0) (st.totalBytesDownloaded.toFloat() / total).coerceIn(0f, 1f) else null
            DownloadStatus.DownloadCompleted -> ok = true
            is DownloadStatus.DownloadFailed -> ok = false
          }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        ok = false
      } finally {
        _download.value = null
      }
      refreshStatus()
      return ok && _status.value == NanoStatus.AVAILABLE
    }

    @Volatile private var total = 0L

    /** The model's reply to [prompt], or null when it isn't available or failed. Low temperature: answers, not stories. */
    suspend fun generate(
      prompt: String,
      maxOutputTokens: Int = 512,
    ): String? {
      if (_status.value != NanoStatus.AVAILABLE && refreshStatus() != NanoStatus.AVAILABLE) return null
      return try {
        val response =
          kotlinx.coroutines.withTimeoutOrNull(GENERATE_MS) {
            client().generateContent(
              generateContentRequest(TextPart(prompt)) {
                temperature = 0.1f
                topK = 1
                this.maxOutputTokens = maxOutputTokens
              },
            )
          } ?: return null
        response.candidates.firstOrNull()?.text
      } catch (e: CancellationException) {
        throw e
      } catch (_: Throwable) {
        null
      }
    }

    /** Tag for cached answers; bump [com.revanthmukka.pricetrack.domain.insights.ItemUnderstanding.PROMPT_VERSION] to ask again. */
    val modelTag: String = "nano-prompt"

    private companion object {
      const val STATUS_MS = 5_000L
      const val GENERATE_MS = 20_000L
    }
  }
