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

/**
 * A message the database guards allow an automatic rule to remove, before
 * the "always keep this sender" filter is applied in Kotlin.
 */
data class CleanupAutoCandidateRow(
    val id: Long,
    /** Sender key checked against the keep-sender list. */
    val normalizedSender: String,
)

/**
 * THE one definition of which cleanup group a message belongs to, shared by
 * every cleanup query so the group picker, review list and automatic rules
 * can never disagree.
 *
 * Category decides first (SPAM, OTP, PROMOTIONAL, PERSONAL); otherwise a
 * phone-number sender (7+ digits, digits only) is PERSONAL, a message owning
 * a derived transaction or reminder is BANK_BILLS, and everything else is
 * BUSINESS. Expects the messages table aliased as `m`.
 */
internal object CleanupGroupSql {
    const val EXPRESSION =
        "CASE" +
            " WHEN m.category = 'SPAM' THEN 'SPAM'" +
            " WHEN m.category = 'OTP' THEN 'OTP'" +
            " WHEN m.category = 'PROMOTIONAL' THEN 'PROMOTIONAL'" +
            " WHEN m.category = 'PERSONAL' OR (m.normalizedSender GLOB '[0-9]*'" +
            " AND m.normalizedSender NOT GLOB '*[^0-9]*' AND LENGTH(m.normalizedSender) >= 7) THEN 'PERSONAL'" +
            " WHEN EXISTS (SELECT 1 FROM transactions t WHERE t.rawSmsId = m.id)" +
            " OR EXISTS (SELECT 1 FROM reminders r WHERE r.rawSmsId = m.id) THEN 'BANK_BILLS'" +
            " ELSE 'BUSINESS' END"
}
