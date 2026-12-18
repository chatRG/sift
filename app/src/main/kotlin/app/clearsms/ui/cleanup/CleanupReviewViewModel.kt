package app.clearsms.ui.cleanup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import app.clearsms.data.db.CleanupFactCounts
import app.clearsms.data.db.CleanupMessageRow
import app.clearsms.data.db.CleanupStatsRow
import app.clearsms.data.prefs.CleanupLocalStore
import app.clearsms.data.prefs.SettingsRepository
import app.clearsms.data.repository.CleanupRepository
import app.clearsms.di.IoDispatcher
import app.clearsms.domain.cleanup.CleanupAiAssistant
import app.clearsms.domain.cleanup.CleanupAiDownload
import app.clearsms.domain.cleanup.CleanupAiPromptMessage
import app.clearsms.domain.cleanup.CleanupAiStatus
import app.clearsms.domain.cleanup.CleanupAiSuggestion
import app.clearsms.domain.cleanup.CleanupAiVerdict
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupHistoryEvent
import app.clearsms.domain.model.CleanupPolicy
import app.clearsms.domain.model.CleanupRetention
import app.clearsms.domain.model.CleanupTrigger
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Timestamp before which [hours]-old messages are selectable; all ages when null. */
internal fun cleanupCutoffMs(
    hours: Long?,
    nowMs: Long = System.currentTimeMillis(),
): Long = hours?.let { nowMs - it * 3_600_000L } ?: Long.MAX_VALUE

/** One-shot "moved to bin / deleted" outcome the screen shows with Undo. */
data class CleanupDeletionEvent(
    val id: Long,
    val movedCount: Int,
    val toBin: Boolean,
    val bytes: Long,
)

data class CleanupReviewUiState(
    val group: CleanupGroup = CleanupGroup.OTP,
    /** The group's saved cleanup rule, when settings have loaded. */
    val retention: CleanupRetention? = null,
    /** Age filter; null = all ages. */
    val hours: Long? = null,
    val availableAgeOptions: List<Long?> = listOf(null),
    val selection: Set<Long> = emptySet(),
    val selectedBytes: Long = 0L,
    val selectAllCount: Int = 0,
    val selectAllBytes: Long = 0L,
    val totalCount: Int = 0,
    val totalBytes: Long = 0L,
    val showConfirm: Boolean = false,
    val confirmFacts: CleanupFactCounts = CleanupFactCounts(transactions = 0, reminders = 0),
    val recycleBinEnabled: Boolean = true,
    val deleting: Boolean = false,
    val aiStatus: CleanupAiStatus = CleanupAiStatus.UNAVAILABLE,
    val aiRunning: Boolean = false,
    val aiDone: Int = 0,
    val aiTotal: Int = 0,
    val aiSuggestions: Map<Long, CleanupAiSuggestion> = emptyMap(),
    val aiError: Boolean = false,
    val aiDownloadingBytes: Long = 0L,
    val deletionEvent: CleanupDeletionEvent? = null,
    val keepSenders: Set<String> = emptySet(),
) {
    val selectedCount: Int get() = selection.size
}

/**
 * Manual review list for one cleanup group: age-filtered, paged message list
 * with live selection, fact-aware confirmation, undo, the "Always keep this
 * sender" action and the optional on-device AI suggestion strip for the
 * grey-zone groups (PROMOTIONAL / BUSINESS).
 */
@HiltViewModel
class CleanupReviewViewModel
    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        private val cleanupRepository: CleanupRepository,
        private val settingsRepository: SettingsRepository,
        private val cleanupLocalStore: CleanupLocalStore,
        private val aiAssistant: CleanupAiAssistant,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        private val group: CleanupGroup =
            savedStateHandle.get<String>("group")?.let { name ->
                CleanupGroup.entries.firstOrNull { it.name == name }
            } ?: CleanupGroup.OTP

        private val navHours: Long = savedStateHandle.get<Long>("hours") ?: NO_HOURS

        private val _uiState =
            MutableStateFlow(
                CleanupReviewUiState(
                    group = group,
                    hours = navHours.takeIf { it > 0L },
                    availableAgeOptions = buildAgeOptions(null),
                ),
            )
        val uiState: StateFlow<CleanupReviewUiState> = _uiState.asStateFlow()

        @Volatile
        private var aiCandidateSenders: Map<Long, String> = emptyMap()

        @Volatile
        private var lastDeletedIds: List<Long> = emptyList()

        private var deletionEventId = 0L
        private var aiJob: Job? = null

        /**
         * Paged rows for the selected group and age filter. The cutoff is
         * computed when a filter/group pair is applied; `cachedIn` keeps the
         * loaded pages across recompositions.
         */
        @OptIn(ExperimentalCoroutinesApi::class)
        val pagingMessages: Flow<PagingData<CleanupMessageRow>> =
            uiState
                .map { it.group to it.hours }
                .distinctUntilChanged()
                .flatMapLatest { (currentGroup, hours) ->
                    val cutoffMs = cleanupCutoffMs(hours)
                    Pager(
                        config = PagingConfig(pageSize = PAGE_SIZE, initialLoadSize = PAGE_SIZE * 2, enablePlaceholders = false),
                        pagingSourceFactory = { cleanupRepository.pagingMessages(currentGroup, cutoffMs) },
                    ).flow
                }.cachedIn(viewModelScope)

        init {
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
                val retentions = settingsRepository.cleanupRetentions.first()
                val retention =
                    retentions[group]?.let { CleanupPolicy.sanitize(group, it) }
                        ?: CleanupPolicy.defaultRetention(group)
                val initialHours = if (navHours > 0L) navHours else retention.hours
                _uiState.update {
                    it.copy(
                        retention = retention,
                        hours = initialHours,
                        availableAgeOptions = buildAgeOptions(retention.hours),
                    )
                }
                loadAgeData(group, initialHours)
                val status =
                    try {
                        aiAssistant.status()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        CleanupAiStatus.UNAVAILABLE
                    }
                _uiState.update { it.copy(aiStatus = status) }
            }
        }

        fun setHours(hours: Long?) {
            if (hours == _uiState.value.hours) return
            aiJob?.cancel()
            aiJob = null
            _uiState.update { state ->
                state.copy(
                    hours = hours,
                    selection = emptySet(),
                    selectedBytes = 0L,
                    showConfirm = false,
                    confirmFacts = CleanupFactCounts(transactions = 0, reminders = 0),
                    aiRunning = false,
                    aiDone = 0,
                    aiTotal = 0,
                    aiSuggestions = emptyMap(),
                    aiError = false,
                )
            }
            viewModelScope.launch(ioDispatcher) { loadAgeData(_uiState.value.group, hours) }
        }

        fun toggle(
            messageId: Long,
            byteSize: Long,
            locked: Boolean,
        ) {
            if (locked) return
            _uiState.update { state ->
                if (messageId in state.selection) {
                    state.copy(
                        selection = state.selection - messageId,
                        selectedBytes = (state.selectedBytes - byteSize).coerceAtLeast(0L),
                    )
                } else {
                    state.copy(
                        selection = state.selection + messageId,
                        selectedBytes = state.selectedBytes + byteSize,
                    )
                }
            }
        }

        fun selectAll() {
            val snapshot = _uiState.value
            viewModelScope.launch(ioDispatcher) {
                val cutoff = cleanupCutoffMs(snapshot.hours)
                val ids = cleanupRepository.messageIds(snapshot.group, cutoff)
                if (ids.isEmpty()) {
                    _uiState.update { state ->
                        if (state.group == snapshot.group && state.hours == snapshot.hours) {
                            state.copy(selection = emptySet(), selectedBytes = 0L, selectAllCount = 0, selectAllBytes = 0L)
                        } else {
                            state
                        }
                    }
                    return@launch
                }
                val stats = cleanupRepository.statsForIds(ids)
                _uiState.update { state ->
                    if (state.group == snapshot.group && state.hours == snapshot.hours) {
                        state.copy(
                            selection = ids.toSet(),
                            selectedBytes = stats.bodyBytes,
                            selectAllCount = ids.size,
                            selectAllBytes = stats.bodyBytes,
                        )
                    } else {
                        state
                    }
                }
            }
        }

        fun clearSelection() {
            _uiState.update {
                it.copy(
                    selection = emptySet(),
                    selectedBytes = 0L,
                    showConfirm = false,
                    confirmFacts = CleanupFactCounts(transactions = 0, reminders = 0),
                )
            }
        }

        fun requestDelete() {
            val snapshot = _uiState.value
            if (snapshot.selection.isEmpty() || snapshot.deleting) return
            val ids = snapshot.selection.toList()
            viewModelScope.launch(ioDispatcher) {
                val facts = cleanupRepository.factCounts(ids)
                _uiState.update { state ->
                    if (state.selection == ids.toSet() && !state.deleting) {
                        state.copy(showConfirm = true, confirmFacts = facts)
                    } else {
                        state
                    }
                }
            }
        }

        fun dismissConfirm() {
            _uiState.update { it.copy(showConfirm = false, confirmFacts = CleanupFactCounts(transactions = 0, reminders = 0)) }
        }

        fun confirmDelete() {
            val snapshot = _uiState.value
            if (snapshot.selection.isEmpty() || snapshot.deleting) return
            val ids = snapshot.selection.toList()
            val bytes = snapshot.selectedBytes
            val group = snapshot.group
            val toBinEnabled = snapshot.recycleBinEnabled
            _uiState.update { it.copy(showConfirm = false, deleting = true) }
            viewModelScope.launch(ioDispatcher) {
                val moved =
                    try {
                        cleanupRepository.binMessages(ids)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        0
                    }
                val event =
                    if (moved > 0) {
                        cleanupLocalStore.append(
                            CleanupHistoryEvent(
                                at = System.currentTimeMillis(),
                                trigger = CleanupTrigger.MANUAL,
                                group = group,
                                retention = null,
                                count = moved,
                                bytes = bytes,
                            ),
                        )
                        lastDeletedIds = ids
                        deletionEventId += 1
                        CleanupDeletionEvent(
                            id = deletionEventId,
                            movedCount = moved,
                            toBin = toBinEnabled,
                            bytes = bytes,
                        )
                    } else {
                        lastDeletedIds = emptyList()
                        null
                    }
                _uiState.update { state ->
                    state.copy(
                        deleting = false,
                        showConfirm = false,
                        selection = emptySet(),
                        selectedBytes = 0L,
                        confirmFacts = CleanupFactCounts(transactions = 0, reminders = 0),
                        deletionEvent = event,
                    )
                }
                val current = _uiState.value
                loadAgeData(current.group, current.hours)
            }
        }

        fun undoLastDeletion() {
            val ids = lastDeletedIds
            if (ids.isEmpty()) return
            lastDeletedIds = emptyList()
            viewModelScope.launch(ioDispatcher) {
                cleanupRepository.restoreFromBin(ids)
                val current = _uiState.value
                loadAgeData(current.group, current.hours)
            }
        }

        fun onDeletionEventShown() {
            _uiState.update { it.copy(deletionEvent = null) }
        }

        /** Starts the on-device suggestion pass; advice only, never selects anything. */
        fun runAiSort() {
            val snapshot = _uiState.value
            if (snapshot.aiRunning || !isAiGroup(snapshot.group)) return
            val group = snapshot.group
            val hours = snapshot.hours
            aiJob?.cancel()
            _uiState.update {
                it.copy(
                    aiRunning = true,
                    aiDone = 0,
                    aiTotal = 0,
                    aiSuggestions = emptyMap(),
                    aiError = false,
                )
            }
            aiJob =
                viewModelScope.launch(ioDispatcher) {
                    try {
                        val cutoff = cleanupCutoffMs(hours)
                        val keep = cleanupLocalStore.keepSenders.first() + _uiState.value.keepSenders
                        val candidates = cleanupRepository.aiCandidates(group, cutoff, AI_CANDIDATE_LIMIT)
                        aiCandidateSenders = candidates.associate { it.id to it.normalizedSender }
                        val eligible = candidates.filterNot { it.normalizedSender in keep }
                        val total = eligible.size
                        _uiState.update { state ->
                            if (state.group == group && state.hours == hours) state.copy(aiTotal = total) else state
                        }
                        val merged = mutableMapOf<Long, CleanupAiSuggestion>()
                        var done = 0
                        for (batch in eligible.chunked(AI_BATCH_SIZE)) {
                            val prompt =
                                batch.map { message ->
                                    CleanupAiPromptMessage(id = message.id, sender = message.sender, body = message.body)
                                }
                            val suggestions = aiAssistant.suggest(prompt)
                            val allowed = batch.associate { it.id to it.normalizedSender }
                            for (suggestion in suggestions) {
                                val sender = allowed[suggestion.messageId] ?: continue
                                if (sender in keep) continue
                                merged[suggestion.messageId] = suggestion
                            }
                            done += batch.size
                            val progress = done
                            val snapshotSuggestions = merged.toMap()
                            _uiState.update { state ->
                                if (state.group == group && state.hours == hours) {
                                    state.copy(aiDone = progress, aiSuggestions = snapshotSuggestions)
                                } else {
                                    state
                                }
                            }
                        }
                        _uiState.update { state ->
                            if (state.group == group && state.hours == hours) {
                                state.copy(aiRunning = false, aiDone = total, aiTotal = total, aiSuggestions = merged.toMap())
                            } else {
                                state
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        _uiState.update { state ->
                            if (state.group == group && state.hours == hours) {
                                state.copy(aiRunning = false, aiError = true)
                            } else {
                                state
                            }
                        }
                    }
                }
        }

        /**
         * Selects only messages the model marked JUNK that are still
         * selectable (no live reminder) and whose sender is not always-kept.
         * The user still has to press Delete and confirm.
         */
        fun selectAiSuggestedJunk() {
            val snapshot = _uiState.value
            if (snapshot.aiSuggestions.isEmpty()) return
            viewModelScope.launch(ioDispatcher) {
                val current = _uiState.value
                val keep = cleanupLocalStore.keepSenders.first() + current.keepSenders
                val candidateSenders = aiCandidateSenders
                val junkIds =
                    current.aiSuggestions.values
                        .filter { it.verdict == CleanupAiVerdict.JUNK }
                        .map { it.messageId }
                        .filter { id ->
                            val sender = candidateSenders[id]
                            sender == null || sender !in keep
                        }.toSet()
                if (junkIds.isEmpty()) return@launch
                val cutoff = cleanupCutoffMs(current.hours)
                val selectable = cleanupRepository.messageIds(current.group, cutoff).toSet()
                val ids = junkIds.filter { it in selectable }
                if (ids.isEmpty()) return@launch
                val stats = cleanupRepository.statsForIds(ids)
                _uiState.update { state ->
                    if (state.group == current.group && state.hours == current.hours) {
                        state.copy(selection = ids.toSet(), selectedBytes = stats.bodyBytes)
                    } else {
                        state
                    }
                }
            }
        }

        fun downloadAi() {
            if (_uiState.value.aiStatus != CleanupAiStatus.DOWNLOADABLE) return
            _uiState.update { it.copy(aiStatus = CleanupAiStatus.DOWNLOADING, aiDownloadingBytes = 0L, aiError = false) }
            viewModelScope.launch(ioDispatcher) {
                try {
                    aiAssistant.download().collect { update ->
                        when (update) {
                            is CleanupAiDownload.Progress -> {
                                _uiState.update {
                                    it.copy(aiStatus = CleanupAiStatus.DOWNLOADING, aiDownloadingBytes = update.downloadedBytes)
                                }
                            }

                            CleanupAiDownload.Complete -> {
                                _uiState.update { it.copy(aiStatus = CleanupAiStatus.AVAILABLE, aiDownloadingBytes = 0L) }
                            }

                            is CleanupAiDownload.Failed -> {
                                _uiState.update {
                                    it.copy(aiStatus = CleanupAiStatus.DOWNLOADABLE, aiDownloadingBytes = 0L, aiError = true)
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.update {
                        it.copy(aiStatus = CleanupAiStatus.DOWNLOADABLE, aiDownloadingBytes = 0L, aiError = true)
                    }
                }
            }
        }

        fun keepSender(normalizedSender: String) {
            val value = normalizedSender.trim()
            if (value.isEmpty()) return
            _uiState.update { it.copy(keepSenders = it.keepSenders + value) }
            viewModelScope.launch(ioDispatcher) { cleanupLocalStore.addKeepSender(value) }
        }

        private suspend fun loadAgeData(
            group: CleanupGroup,
            hours: Long?,
        ) {
            val cutoff = cleanupCutoffMs(hours)
            val total: CleanupStatsRow = cleanupRepository.stats(group, cutoff)
            val ids = cleanupRepository.messageIds(group, cutoff)
            val selectAllBytes = if (ids.isEmpty()) 0L else cleanupRepository.statsForIds(ids).bodyBytes
            _uiState.update { state ->
                if (state.group == group && state.hours == hours) {
                    state.copy(
                        totalCount = total.messageCount,
                        totalBytes = total.bodyBytes,
                        selectAllCount = ids.size,
                        selectAllBytes = selectAllBytes,
                    )
                } else {
                    state
                }
            }
        }

        private fun isAiGroup(group: CleanupGroup): Boolean =
            group == CleanupGroup.PROMOTIONAL || group == CleanupGroup.BUSINESS

        private fun buildAgeOptions(ruleHours: Long?): List<Long?> {
            val values = listOfNotNull(ruleHours, 24L * 7, 24L * 30, 24L * 90, 24L * 365).distinct().sorted()
            return listOf<Long?>(null) + values
        }

        private companion object {
            const val NO_HOURS = -1L
            const val AI_CANDIDATE_LIMIT = 60
            const val AI_BATCH_SIZE = 10
            const val PAGE_SIZE = 30
        }
    }
