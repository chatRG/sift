package app.clearsms.data.db

import androidx.room.Embedded

/** Aggregated live incoming messages for one cleanup group (group picker / settings). */
data class CleanupGroupSummaryRow(
    /** [app.clearsms.domain.model.CleanupGroup] name. */
    val cleanupGroup: String,
    val messageCount: Int,
    /** UTF-8 byte length of the bodies. */
    val bodyBytes: Long,
    val oldestTimestamp: Long?,
)

/** Count and body size of a set of messages (rule preview / selection summary). */
data class CleanupStatsRow(
    val messageCount: Int,
    val bodyBytes: Long,
)

/** Derived facts that survive raw-SMS cleanup for a set of messages. */
data class CleanupFactCounts(
    val transactions: Int,
    val reminders: Int,
)

/**
 * One row of the cleanup review list: the message plus every fact the UI
 * shows as a badge, computed in the same query so the list never guesses.
 */
data class CleanupMessageRow(
    @Embedded val message: MessageEntity,
    /** [app.clearsms.domain.model.CleanupGroup] name this message belongs to. */
    val cleanupGroup: String,
    val hasTransaction: Boolean,
    val hasReminder: Boolean,
    /** An undismissed reminder exists for this message (bill still actionable). */
    val hasLiveReminder: Boolean,
    /** The message's sender is a pinned thread. */
    val pinned: Boolean,
    /** The message's thread has a saved draft. */
    val hasDraft: Boolean,
    /** MMS attachment flag (attachmentKinds non-blank). */
    val hasAttachment: Boolean,
)
