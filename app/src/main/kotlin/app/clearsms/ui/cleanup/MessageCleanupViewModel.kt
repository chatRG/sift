package app.clearsms.ui.cleanup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.clearsms.data.db.CleanupGroupSummaryRow
import app.clearsms.data.db.CleanupStatsRow
import app.clearsms.data.prefs.CleanupLocalStore
import app.clearsms.data.prefs.SettingsRepository
import app.clearsms.data.repository.CleanupRepository
import app.clearsms.di.IoDispatcher
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupHistoryEvent
import app.clearsms.domain.model.CleanupPolicy
import app.clearsms.domain.model.CleanupRetention
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One cleanup group in the overview: totals, retention rule and the rule's current match. */
data class CleanupGroupUi(
    val group: CleanupGroup,
    val messageCount: Int,
    val bodyBytes: Long,
    val oldestTimestamp: Long?,
    val retention: CleanupRetention,
    /** Count and bytes the saved rule would delete now; null when the rule is KEEP. */
    val ruleStats: CleanupStatsRow? = null,
)

/** Live preview of what [retention] for [group] would delete on the next automatic run. */
data class CleanupRulePreview(
    val group: CleanupGroup,
    val retention: CleanupRetention,
    val count: Int = 0,
    val bytes: Long = 0L,
    val computing: Boolean = false,
)

data class MessageCleanupUiState(
    val loaded: Boolean = false,
    val groups: List<CleanupGroupUi> = emptyList(),
    val retentions: Map<CleanupGroup, CleanupRetention> = CleanupPolicy.defaults(),
    val preview: CleanupRulePreview? = null,
    val history: List<CleanupHistoryEvent> = emptyList(),
    val keepSenders: Set<String> = emptySet(),
    val recycleBinEnabled: Boolean = true,
)

/**
 * Overview screen for Message cleanup: per-category totals and rules, the
 * rule picker's live preview, always-kept senders and the cleanup history.
 */
@HiltViewModel
class MessageCleanupViewModel
    @Inject
    constructor(
        private val settingsRepository: SettingsRepository,
        private val cleanupRepository: CleanupRepository,
        private val cleanupLocalStore: CleanupLocalStore,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(MessageCleanupUiState())
        val uiState: StateFlow<MessageCleanupUiState> = _uiState.asStateFlow()

        /** Bumped by [refresh] to re-run the group totals and rule stats. */
        private val refreshTrigger = MutableStateFlow(0)

        private var summariesCache: Map<CleanupGroup, CleanupGroupSummaryRow> = emptyMap()
        private var previewJob: Job? = null

        init {
            viewModelScope.launch(ioDispatcher) {
                cleanupLocalStore.history.collect { history ->
                    _uiState.update { it.copy(history = history.take(MAX_HISTORY)) }
                }
            }
            viewModelScope.launch(ioDispatcher) {
                cleanupLocalStore.keepSenders.collect { senders ->
                    _uiState.update { it.copy(keepSenders = senders) }
                }
            }
            viewModelScope.launch(ioDispatcher) {
                settingsRepository.recycleBinEnabled.collect { enabled ->
                    _uiState.update { it.copy(recycleBinEnabled = enabled) }
                }
            }
            viewModelScope.launch(ioDispatcher) {
                combine(settingsRepository.cleanupRetentions, refreshTrigger) { retentions, _ -> retentions }
                    .collectLatest { raw -> loadOverview(raw) }
            }
        }

        private suspend fun loadOverview(raw: Map<CleanupGroup, CleanupRetention>) {
            val retentions = sanitizeRetentions(raw)
            val summaries = summariesFrom(cleanupRepository.groupSummaries())
            val ruleStats = computeRuleStats(retentions, System.currentTimeMillis())
            summariesCache = summaries
            _uiState.update { state ->
                state.copy(
                    loaded = true,
                    retentions = retentions,
                    groups = buildGroups(summaries, retentions, ruleStats),
                )
            }
        }

        /** Re-reads group totals and rule previews (called when returning from a review list). */
        fun refresh() {
            refreshTrigger.value = refreshTrigger.value + 1
        }

        fun setRetention(
            group: CleanupGroup,
            retention: CleanupRetention,
        ) {
            val clean = CleanupPolicy.sanitize(group, retention)
            viewModelScope.launch(ioDispatcher) {
                settingsRepository.setCleanupRetention(group, clean)
                val retentions = _uiState.value.retentions + (group to clean)
                val ruleStats = computeRuleStats(retentions, System.currentTimeMillis())
                _uiState.update { state ->
                    state.copy(
                        retentions = retentions,
                        groups = buildGroups(summariesCache, retentions, ruleStats),
                    )
                }
            }
        }

        /**
         * Loads the preview for the rule option the user is considering. A
         * newer call cancels the previous query; KEEP needs no query because
         * nothing would be deleted.
         */
        fun previewRule(
            group: CleanupGroup,
            retention: CleanupRetention,
        ) {
            previewJob?.cancel()
            if (retention.isKeep) {
                _uiState.update {
                    it.copy(
                        preview =
                            CleanupRulePreview(
                                group = group,
                                retention = retention,
                                count = 0,
                                bytes = 0L,
                                computing = false,
                            ),
                    )
                }
                return
            }
            _uiState.update {
                it.copy(preview = CleanupRulePreview(group = group, retention = retention, computing = true))
            }
            previewJob =
                viewModelScope.launch(ioDispatcher) {
                    val cutoff = retention.cutoffMs(System.currentTimeMillis()) ?: return@launch
                    val stats =
                        try {
                            cleanupRepository.stats(group, cutoff)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            null
                        }
                    _uiState.update { state ->
                        val preview = state.preview
                        if (preview != null && preview.group == group && preview.retention == retention) {
                            state.copy(
                                preview =
                                    CleanupRulePreview(
                                        group = group,
                                        retention = retention,
                                        count = stats?.messageCount ?: 0,
                                        bytes = stats?.bodyBytes ?: 0L,
                                        computing = false,
                                    ),
                            )
                        } else {
                            state
                        }
                    }
                }
        }

        private fun sanitizeRetentions(raw: Map<CleanupGroup, CleanupRetention>): Map<CleanupGroup, CleanupRetention> =
            CleanupGroup.entries.associateWith { group ->
                CleanupPolicy.sanitize(group, raw[group] ?: CleanupPolicy.defaultRetention(group))
            }

        private fun summariesFrom(rows: List<CleanupGroupSummaryRow>): Map<CleanupGroup, CleanupGroupSummaryRow> {
            val byGroup = rows.associateBy { row -> CleanupGroup.entries.firstOrNull { it.name == row.cleanupGroup } }
            return CleanupGroup.entries.associateWith { group ->
                byGroup[group] ?: CleanupGroupSummaryRow(group.name, messageCount = 0, bodyBytes = 0L, oldestTimestamp = null)
            }
        }

        private suspend fun computeRuleStats(
            retentions: Map<CleanupGroup, CleanupRetention>,
            nowMs: Long,
        ): Map<CleanupGroup, CleanupStatsRow> {
            val result = mutableMapOf<CleanupGroup, CleanupStatsRow>()
            for (group in CleanupPolicy.AUTO_GROUPS) {
                val retention = retentions[group] ?: continue
                val cutoff = retention.cutoffMs(nowMs) ?: continue
                result[group] = cleanupRepository.stats(group, cutoff)
            }
            return result
        }

        private fun buildGroups(
            summaries: Map<CleanupGroup, CleanupGroupSummaryRow>,
            retentions: Map<CleanupGroup, CleanupRetention>,
            ruleStats: Map<CleanupGroup, CleanupStatsRow>,
        ): List<CleanupGroupUi> =
            CleanupGroup.entries.map { group ->
                val summary =
                    summaries[group] ?: CleanupGroupSummaryRow(group.name, messageCount = 0, bodyBytes = 0L, oldestTimestamp = null)
                CleanupGroupUi(
                    group = group,
                    messageCount = summary.messageCount,
                    bodyBytes = summary.bodyBytes,
                    oldestTimestamp = summary.oldestTimestamp,
                    retention = retentions[group] ?: CleanupPolicy.defaultRetention(group),
                    ruleStats = ruleStats[group],
                )
            }

        private companion object {
            const val MAX_HISTORY = 50
        }
    }
