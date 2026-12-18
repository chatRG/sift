package app.clearsms.ui.cleanup

import androidx.paging.PagingSource
import androidx.paging.PagingState
import app.clearsms.data.db.CleanupFactCounts
import app.clearsms.data.db.CleanupGroupSummaryRow
import app.clearsms.data.db.CleanupMessageRow
import app.clearsms.data.db.CleanupStatsRow
import app.clearsms.data.db.MessageEntity
import app.clearsms.data.repository.CleanupRepository
import app.clearsms.domain.model.CleanupGroup

/** Configurable in-memory [CleanupRepository] for cleanup view-model tests. */
internal class FakeCleanupRepository : CleanupRepository {
    var summaries: List<CleanupGroupSummaryRow> = emptyList()
    var statsProvider: (CleanupGroup, Long) -> CleanupStatsRow = { _, _ -> CleanupStatsRow(0, 0L) }
    var messagesByGroup: Map<CleanupGroup, List<CleanupMessageRow>> = emptyMap()
    var selectableIdsProvider: (CleanupGroup, Long) -> List<Long> = { group, _ ->
        messagesByGroup[group].orEmpty().filterNot { it.hasLiveReminder }.map { it.message.id }
    }
    var statsForIdsProvider: ((List<Long>) -> CleanupStatsRow)? = null
    var factsProvider: (List<Long>) -> CleanupFactCounts = { CleanupFactCounts(0, 0) }
    var candidatesProvider: (CleanupGroup, Long, Int) -> List<MessageEntity> = { _, _, _ -> emptyList() }
    var binResult: (List<Long>) -> Int = { it.size }
    var restoreResult: (List<Long>) -> Int = { it.size }

    val statsCalls = mutableListOf<Pair<CleanupGroup, Long>>()
    val selectableIdsCalls = mutableListOf<Pair<CleanupGroup, Long>>()
    val statsForIdsCalls = mutableListOf<List<Long>>()
    val factCountCalls = mutableListOf<List<Long>>()
    val aiCandidateCalls = mutableListOf<Triple<CleanupGroup, Long, Int>>()
    val binCalls = mutableListOf<List<Long>>()
    val restoreCalls = mutableListOf<List<Long>>()
    val pagingCalls = mutableListOf<Pair<CleanupGroup, Long>>()

    override suspend fun groupSummaries(): List<CleanupGroupSummaryRow> = summaries

    override suspend fun stats(
        group: CleanupGroup,
        cutoffMs: Long,
    ): CleanupStatsRow {
        statsCalls += group to cutoffMs
        return statsProvider(group, cutoffMs)
    }

    override fun pagingMessages(
        group: CleanupGroup,
        cutoffMs: Long,
    ): PagingSource<Int, CleanupMessageRow> {
        pagingCalls += group to cutoffMs
        return ListCleanupPagingSource(messagesByGroup[group].orEmpty().filter { it.message.timestamp < cutoffMs })
    }

    override suspend fun messageIds(
        group: CleanupGroup,
        cutoffMs: Long,
    ): List<Long> {
        selectableIdsCalls += group to cutoffMs
        return selectableIdsProvider(group, cutoffMs)
    }

    override suspend fun autoEligibleIds(
        group: CleanupGroup,
        cutoffMs: Long,
        keepSenders: Set<String>,
    ): List<Long> = emptyList()

    override suspend fun statsForIds(ids: List<Long>): CleanupStatsRow {
        statsForIdsCalls += ids
        statsForIdsProvider?.let { return it(ids) }
        val rows =
            messagesByGroup.values
                .flatten()
                .distinctBy { it.message.id }
                .filter { it.message.id in ids }
        return CleanupStatsRow(
            rows.size,
            rows.sumOf {
                it.message.body
                    .toByteArray(Charsets.UTF_8)
                    .size
                    .toLong()
            },
        )
    }

    override suspend fun factCounts(ids: List<Long>): CleanupFactCounts {
        factCountCalls += ids
        return factsProvider(ids)
    }

    override suspend fun aiCandidates(
        group: CleanupGroup,
        cutoffMs: Long,
        limit: Int,
    ): List<MessageEntity> {
        aiCandidateCalls += Triple(group, cutoffMs, limit)
        return candidatesProvider(group, cutoffMs, limit)
    }

    override suspend fun binMessages(ids: List<Long>): Int {
        binCalls += ids
        return binResult(ids)
    }

    override suspend fun restoreFromBin(ids: List<Long>): Int {
        restoreCalls += ids
        return restoreResult(ids)
    }
}

/** Single-page source over a fixed list for paging tests. */
internal class ListCleanupPagingSource(
    private val items: List<CleanupMessageRow>,
) : PagingSource<Int, CleanupMessageRow>() {
    override fun getRefreshKey(state: PagingState<Int, CleanupMessageRow>): Int? = null

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, CleanupMessageRow> =
        LoadResult.Page(data = items, prevKey = null, nextKey = null)
}
