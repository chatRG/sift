package app.clearsms.data.repository

import androidx.paging.PagingSource
import app.clearsms.data.db.CleanupFactCounts
import app.clearsms.data.db.CleanupGroupSummaryRow
import app.clearsms.data.db.CleanupMessageRow
import app.clearsms.data.db.CleanupStatsRow
import app.clearsms.data.db.MessageDao
import app.clearsms.data.db.MessageEntity
import app.clearsms.data.prefs.SettingsRepository
import app.clearsms.domain.model.CleanupGroup
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/** Default [CleanupRepository] backed by Room queries and the message repository's delete path. */
class CleanupRepositoryImpl
    @Inject
    constructor(
        private val messageDao: MessageDao,
        private val messageRepository: MessageRepository,
        private val settingsRepository: SettingsRepository,
    ) : CleanupRepository {
        override suspend fun groupSummaries(): List<CleanupGroupSummaryRow> = messageDao.cleanupGroupSummaries()

        override suspend fun stats(
            group: CleanupGroup,
            cutoffMs: Long,
        ): CleanupStatsRow = messageDao.cleanupStats(group.name, cutoffMs)

        override fun pagingMessages(
            group: CleanupGroup,
            cutoffMs: Long,
        ): PagingSource<Int, CleanupMessageRow> = messageDao.pagingCleanupMessages(group.name, cutoffMs)

        override suspend fun messageIds(
            group: CleanupGroup,
            cutoffMs: Long,
        ): List<Long> = messageDao.cleanupMessageIds(group.name, cutoffMs)

        override suspend fun autoEligibleIds(
            group: CleanupGroup,
            cutoffMs: Long,
            keepSenders: Set<String>,
        ): List<Long> {
            val rows = messageDao.cleanupAutoCandidateRows(group.name, cutoffMs)
            if (rows.isEmpty()) return emptyList()
            // The database applies the pinned / draft / attachment / live-reminder
            // guards; keep-sender matching needs SenderNormalizer's route-variant
            // and phone-key rules, so it runs here over the candidate sender keys.
            val isKept = SenderNormalizer.matcher(keepSenders)
            return rows.filterNot { row -> isKept(row.normalizedSender) }.map { it.id }.distinct()
        }

        override suspend fun statsForIds(ids: List<Long>): CleanupStatsRow {
            if (ids.isEmpty()) return CleanupStatsRow(messageCount = 0, bodyBytes = 0)
            var messageCount = 0
            var bodyBytes = 0L
            for (chunk in SqliteChunker.chunk(ids)) {
                val row = messageDao.cleanupStatsForIds(chunk)
                messageCount += row.messageCount
                bodyBytes += row.bodyBytes
            }
            return CleanupStatsRow(messageCount = messageCount, bodyBytes = bodyBytes)
        }

        override suspend fun factCounts(ids: List<Long>): CleanupFactCounts {
            if (ids.isEmpty()) return CleanupFactCounts(transactions = 0, reminders = 0)
            var transactions = 0
            var reminders = 0
            for (chunk in SqliteChunker.chunk(ids)) {
                transactions += messageDao.countTransactionsForMessages(chunk)
                reminders += messageDao.countRemindersForMessages(chunk)
            }
            return CleanupFactCounts(transactions = transactions, reminders = reminders)
        }

        override suspend fun aiCandidates(
            group: CleanupGroup,
            cutoffMs: Long,
            limit: Int,
        ): List<MessageEntity> = messageDao.cleanupAiCandidates(group.name, cutoffMs, limit)

        override suspend fun binMessages(ids: List<Long>): Int {
            if (ids.isEmpty()) return 0
            val toBin = settingsRepository.recycleBinEnabled.first()
            var removed = 0
            for (chunk in SqliteChunker.chunk(ids)) {
                val staged = messageRepository.stageDeleteMessages(chunk)
                if (staged.isEmpty()) continue
                messageRepository.commitStagedDelete(staged, toBin = toBin)
                removed += staged.size
            }
            return removed
        }

        override suspend fun restoreFromBin(ids: List<Long>): Int {
            if (ids.isEmpty()) return 0
            return messageRepository.restoreFromBin(ids).restored
        }
    }
