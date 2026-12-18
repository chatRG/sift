package app.clearsms.testing

import app.clearsms.domain.cleanup.CleanupAiAssistant
import app.clearsms.domain.cleanup.CleanupAiDownload
import app.clearsms.domain.cleanup.CleanupAiPromptMessage
import app.clearsms.domain.cleanup.CleanupAiStatus
import app.clearsms.domain.cleanup.CleanupAiSuggestion
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Test double for the on-device AI cleanup assistant. */
class FakeCleanupAiAssistant(
    var status: CleanupAiStatus = CleanupAiStatus.UNAVAILABLE,
    var suggestions: (List<CleanupAiPromptMessage>) -> List<CleanupAiSuggestion> = { emptyList() },
) : CleanupAiAssistant {
    val calls = mutableListOf<List<CleanupAiPromptMessage>>()
    var downloadCount = 0
    var downloadFlow: Flow<CleanupAiDownload> = flowOf(CleanupAiDownload.Complete)

    override suspend fun status(): CleanupAiStatus = status

    override suspend fun suggest(messages: List<CleanupAiPromptMessage>): List<CleanupAiSuggestion> {
        calls += messages
        return suggestions(messages)
    }

    override fun download(): Flow<CleanupAiDownload> {
        downloadCount++
        return downloadFlow
    }
}
