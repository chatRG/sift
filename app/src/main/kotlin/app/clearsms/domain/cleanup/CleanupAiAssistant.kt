package app.clearsms.domain.cleanup

import kotlinx.coroutines.flow.Flow

/** Whether on-device Gemini Nano (AICore) can serve cleanup suggestions on this phone. */
enum class CleanupAiStatus {
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
}

/** What the on-device model thinks one old message is; advice only, never an action. */
enum class CleanupAiVerdict { JUNK, KEEP, UNSURE }

/** One old message snippet sent to the model for a suggestion. */
data class CleanupAiPromptMessage(
    val id: Long,
    val sender: String,
    val body: String,
)

/** The model's suggestion for one message: a verdict and a short reason. */
data class CleanupAiSuggestion(
    val messageId: Long,
    val verdict: CleanupAiVerdict,
    val reason: String? = null,
)

/** Progress of the one-time on-device model download, when AICore offers one. */
sealed interface CleanupAiDownload {
    data class Progress(
        val downloadedBytes: Long,
    ) : CleanupAiDownload

    data object Complete : CleanupAiDownload

    data class Failed(
        val reason: String? = null,
    ) : CleanupAiDownload
}

/**
 * Optional on-device LLM assist for the cleanup review screen (Gemini Nano
 * through ML Kit GenAI / AICore).
 *
 * Contract:
 * - advice only: callers show the suggestions as labelled chips and still
 *   require the user's tick + confirm before any message is touched;
 * - only grey-zone groups (PROMOTIONAL, BUSINESS) may call [suggest];
 * - no background calls: the user presses the button while the review screen
 *   is in front of them;
 * - unsupported devices report [CleanupAiStatus.UNAVAILABLE]; the screen works
 *   identically without this interface.
 */
interface CleanupAiAssistant {
    /** Current capability; safe to call on any device. */
    suspend fun status(): CleanupAiStatus

    /**
     * Classifies one small batch (about 10-15) of message snippets and returns
     * a suggestion per recognised id. May throw on quota/availability errors;
     * callers catch and show a "couldn't sort" message.
     */
    suspend fun suggest(messages: List<CleanupAiPromptMessage>): List<CleanupAiSuggestion>

    /** Starts/observes the AICore model download for [CleanupAiStatus.DOWNLOADABLE]. */
    fun download(): Flow<CleanupAiDownload>
}
