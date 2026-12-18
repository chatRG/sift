package app.clearsms.data.repository

import androidx.paging.PagingSource
import app.clearsms.data.db.CleanupFactCounts
import app.clearsms.data.db.CleanupGroupSummaryRow
import app.clearsms.data.db.CleanupMessageRow
import app.clearsms.data.db.CleanupStatsRow
import app.clearsms.data.db.MessageEntity
import app.clearsms.domain.model.CleanupGroup

/**
 * Database side of Message cleanup. All queries operate on live incoming
 * messages (`deletedAt IS NULL AND isOutgoing = 0`); outgoing/sent messages
 * are never cleanup candidates.
 */
interface CleanupRepository {
    /** Count, byte size and oldest timestamp per group over all live incoming messages. */
    suspend fun groupSummaries(): List<CleanupGroupSummaryRow>

    /** Count and bytes of [group]'s incoming messages older than [cutoffMs] (any age when Long.MAX_VALUE). */
    suspend fun stats(
        group: CleanupGroup,
        cutoffMs: Long,
    ): CleanupStatsRow

    /** Paged review list for [group] older than [cutoffMs], newest first, with the UI's badge facts. */
    fun pagingMessages(
        group: CleanupGroup,
        cutoffMs: Long,
    ): PagingSource<Int, CleanupMessageRow>

    /** Selectable ids in [group] older than [cutoffMs] for manual "select all": excludes messages owning a live (undismissed) reminder. */
    suspend fun messageIds(
        group: CleanupGroup,
        cutoffMs: Long,
    ): List<Long>

    /**
     * Ids an AUTOMATIC rule may remove: eligible messages that are not pinned,
     * not in a thread with a draft, carry no attachments, own no live
     * (undismissed) reminder, and come from none of [keepSenders]
     * (normalized-sender match).
     */
    suspend fun autoEligibleIds(
        group: CleanupGroup,
        cutoffMs: Long,
        keepSenders: Set<String>,
    ): List<Long>

    /** Count and bytes for an explicit selection (used for the confirm sheet). */
    suspend fun statsForIds(ids: List<Long>): CleanupStatsRow

    /** Linked transactions and reminders for [ids] (what stays in Finance/Alerts after cleanup). */
    suspend fun factCounts(ids: List<Long>): CleanupFactCounts

    /** Up to [limit] newer incoming messages of [group] older than [cutoffMs], for the on-device AI suggestions. */
    suspend fun aiCandidates(
        group: CleanupGroup,
        cutoffMs: Long,
        limit: Int,
    ): List<MessageEntity>

    /**
     * Moves [ids] to the recycle bin (or deletes permanently when the user
     * turned the bin off) through the repository's staged delete path so the
     * system SMS provider stays in sync. Returns the number actually removed.
     */
    suspend fun binMessages(ids: List<Long>): Int

    /** Restores recycle-bin rows (the Undo after a cleanup). Returns the number restored in the app. */
    suspend fun restoreFromBin(ids: List<Long>): Int
}
