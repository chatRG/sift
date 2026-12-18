package app.clearsms.data.cleanup

import app.clearsms.domain.cleanup.CleanupAiAssistant
import app.clearsms.domain.cleanup.CleanupAiDownload
import app.clearsms.domain.cleanup.CleanupAiPromptMessage
import app.clearsms.domain.cleanup.CleanupAiStatus
import app.clearsms.domain.cleanup.CleanupAiSuggestion
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On-device Gemini Nano (AICore) implementation of [CleanupAiAssistant] via
 * ML Kit GenAI Prompt.
 *
 * Suggestion errors deliberately propagate so the caller can show its generic
 * "couldn't sort" notice; no fallback or fabricated suggestion is produced.
 * Message bodies are only sent to the on-device model and are never logged.
 */
@Singleton
class MlKitCleanupAiAssistant
    @Inject
    constructor() : CleanupAiAssistant {
        private val model: GenerativeModel by lazy { Generation.getClient() }

        override suspend fun status(): CleanupAiStatus =
            try {
                when (model.checkStatus()) {
                    FeatureStatus.AVAILABLE -> CleanupAiStatus.AVAILABLE
                    FeatureStatus.DOWNLOADABLE -> CleanupAiStatus.DOWNLOADABLE
                    FeatureStatus.DOWNLOADING -> CleanupAiStatus.DOWNLOADING
                    else -> CleanupAiStatus.UNAVAILABLE
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No AICore / GenAiException on unsupported devices: degrade quietly.
                CleanupAiStatus.UNAVAILABLE
            }

        override suspend fun suggest(messages: List<CleanupAiPromptMessage>): List<CleanupAiSuggestion> {
            if (messages.isEmpty()) return emptyList()
            val request =
                generateContentRequest(TextPart(CleanupAiPrompt.build(messages))) {
                    temperature = 0.0f
                    maxOutputTokens = MAX_OUTPUT_TOKENS
                    topK = 1
                }
            val text =
                model
                    .generateContent(request)
                    .candidates
                    .firstOrNull()
                    ?.text
            return CleanupAiPrompt.parseSuggestions(text, messages.map { it.id }.toSet())
        }

        override fun download(): Flow<CleanupAiDownload> =
            flow {
                model.download().collect { status ->
                    when (status) {
                        is DownloadStatus.DownloadStarted -> emit(CleanupAiDownload.Progress(0L))
                        is DownloadStatus.DownloadProgress -> emit(CleanupAiDownload.Progress(status.totalBytesDownloaded))
                        DownloadStatus.DownloadCompleted -> emit(CleanupAiDownload.Complete)
                        is DownloadStatus.DownloadFailed -> emit(CleanupAiDownload.Failed(status.e.message))
                    }
                }
            }.catch { error ->
                if (error is CancellationException) throw error
                emit(CleanupAiDownload.Failed(error.message))
            }.flowOn(Dispatchers.IO)

        private companion object {
            const val MAX_OUTPUT_TOKENS = 512
        }
    }
