package app.clearsms.ui.cleanup

import androidx.lifecycle.SavedStateHandle
import app.clearsms.data.db.CleanupFactCounts
import app.clearsms.data.db.CleanupMessageRow
import app.clearsms.data.db.CleanupStatsRow
import app.clearsms.data.db.MessageEntity
import app.clearsms.data.prefs.CleanupLocalStore
import app.clearsms.domain.cleanup.CleanupAiDownload
import app.clearsms.domain.cleanup.CleanupAiStatus
import app.clearsms.domain.cleanup.CleanupAiSuggestion
import app.clearsms.domain.cleanup.CleanupAiVerdict
import app.clearsms.domain.model.Category
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupPolicy
import app.clearsms.domain.model.CleanupRetention
import app.clearsms.domain.model.CleanupTrigger
import app.clearsms.testing.FakeCleanupAiAssistant
import app.clearsms.testing.FakeSettingsRepository
import app.clearsms.testing.InMemoryPreferencesDataStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CleanupReviewViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun row(
        id: Long,
        sender: String = "AD-$id",
        normalized: String = sender,
        body: String = "Message body $id",
        timestamp: Long = 1_000L,
        hasLiveReminder: Boolean = false,
    ) = CleanupMessageRow(
        message =
            MessageEntity(
                id = id,
                threadId = id,
                sender = sender,
                normalizedSender = normalized,
                body = body,
                timestamp = timestamp,
                category = Category.PROMOTIONAL,
            ),
        cleanupGroup = CleanupGroup.PROMOTIONAL.name,
        hasTransaction = false,
        hasReminder = false,
        hasLiveReminder = hasLiveReminder,
        pinned = false,
        hasDraft = false,
        hasAttachment = false,
    )

    private fun viewModel(
        group: CleanupGroup = CleanupGroup.PROMOTIONAL,
        hours: Long = -1L,
        settings: FakeSettingsRepository = FakeSettingsRepository(),
        repository: FakeCleanupRepository = FakeCleanupRepository(),
        store: CleanupLocalStore = CleanupLocalStore(InMemoryPreferencesDataStore()),
        ai: FakeCleanupAiAssistant = FakeCleanupAiAssistant(),
    ) = CleanupReviewViewModel(
        savedStateHandle = SavedStateHandle(mapOf("group" to group.name, "hours" to hours)),
        cleanupRepository = repository,
        settingsRepository = settings,
        cleanupLocalStore = store,
        aiAssistant = ai,
        ioDispatcher = dispatcher,
    )

    @Test
    fun `init uses the saved rule's age for OTP and loads totals, age options and select-all count`() =
        runTest(dispatcher) {
            val repository =
                FakeCleanupRepository().apply {
                    statsProvider = { _, _ -> CleanupStatsRow(7, 700L) }
                    selectableIdsProvider = { _, _ -> listOf(1L, 2L) }
                    statsForIdsProvider = { CleanupStatsRow(2, 300L) }
                }
            val before = System.currentTimeMillis()
            val viewModel = viewModel(group = CleanupGroup.OTP, repository = repository)
            advanceUntilIdle()
            val after = System.currentTimeMillis()

            val state = viewModel.uiState.value
            assertThat(state.group).isEqualTo(CleanupGroup.OTP)
            assertThat(state.retention).isEqualTo(CleanupRetention.DAYS_2)
            assertThat(state.hours).isEqualTo(48L)
            assertThat(state.availableAgeOptions)
                .containsExactly(null, 48L, 168L, 720L, 2160L, 8760L)
                .inOrder()
            assertThat(state.totalCount).isEqualTo(7)
            assertThat(state.totalBytes).isEqualTo(700L)
            assertThat(state.selectAllCount).isEqualTo(2)
            assertThat(state.selectAllBytes).isEqualTo(300L)
            assertThat(state.aiStatus).isEqualTo(CleanupAiStatus.UNAVAILABLE)

            val statsCall = repository.statsCalls.first()
            assertThat(statsCall.first).isEqualTo(CleanupGroup.OTP)
            assertThat(statsCall.second).isAtLeast(before - 48L * 3_600_000L)
            assertThat(statsCall.second).isAtMost(after - 48L * 3_600_000L)
            assertThat(repository.selectableIdsCalls.first().second).isEqualTo(statsCall.second)
        }

    @Test
    fun `a positive hours argument overrides the saved rule and KEEP defaults to all ages`() =
        runTest(dispatcher) {
            val repository = FakeCleanupRepository()
            val viewModel = viewModel(group = CleanupGroup.PROMOTIONAL, hours = 72L, repository = repository)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.retention).isEqualTo(CleanupRetention.KEEP)
            assertThat(state.hours).isEqualTo(72L)
            assertThat(state.availableAgeOptions).containsExactly(null, 168L, 720L, 2160L, 8760L).inOrder()
            assertThat(repository.statsCalls.single().second).isLessThan(Long.MAX_VALUE)

            val metadata = viewModel.uiState.value
            assertThat(metadata.selection).isEmpty()
        }

    @Test
    fun `setHours resets selection and queries totals at the new cutoff`() =
        runTest(dispatcher) {
            val repository =
                FakeCleanupRepository().apply {
                    statsProvider = { _, _ -> CleanupStatsRow(9, 900L) }
                    selectableIdsProvider = { _, _ -> listOf(1L, 2L) }
                    statsForIdsProvider = { CleanupStatsRow(2, 300L) }
                }
            val viewModel = viewModel(group = CleanupGroup.OTP, repository = repository)
            advanceUntilIdle()
            viewModel.toggle(messageId = 1L, byteSize = 100L, locked = false)
            assertThat(viewModel.uiState.value.selection).containsExactly(1L)
            assertThat(viewModel.uiState.value.selectedBytes).isEqualTo(100L)

            val before = System.currentTimeMillis()
            viewModel.setHours(168L)
            val immediate = viewModel.uiState.value
            assertThat(immediate.hours).isEqualTo(168L)
            assertThat(immediate.selection).isEmpty()
            assertThat(immediate.selectedBytes).isEqualTo(0L)
            advanceUntilIdle()
            val after = System.currentTimeMillis()

            val cutoff = repository.statsCalls.last().second
            assertThat(cutoff).isAtLeast(before - 168L * 3_600_000L)
            assertThat(cutoff).isAtMost(after - 168L * 3_600_000L)
            assertThat(repository.selectableIdsCalls.last().second).isEqualTo(cutoff)
            assertThat(viewModel.uiState.value.totalCount).isEqualTo(9)
        }

    @Test
    fun `toggle tracks selection bytes and ignores locked rows`() =
        runTest(dispatcher) {
            val viewModel = viewModel()
            advanceUntilIdle()

            viewModel.toggle(messageId = 10L, byteSize = 100L, locked = false)
            viewModel.toggle(messageId = 11L, byteSize = 250L, locked = false)
            assertThat(viewModel.uiState.value.selection).containsExactly(10L, 11L)
            assertThat(viewModel.uiState.value.selectedBytes).isEqualTo(350L)
            assertThat(viewModel.uiState.value.selectedCount).isEqualTo(2)

            viewModel.toggle(messageId = 10L, byteSize = 100L, locked = false)
            assertThat(viewModel.uiState.value.selection).containsExactly(11L)
            assertThat(viewModel.uiState.value.selectedBytes).isEqualTo(250L)

            viewModel.toggle(messageId = 12L, byteSize = 400L, locked = true)
            assertThat(viewModel.uiState.value.selection).containsExactly(11L)
            assertThat(viewModel.uiState.value.selectedBytes).isEqualTo(250L)

            viewModel.clearSelection()
            assertThat(viewModel.uiState.value.selection).isEmpty()
            assertThat(viewModel.uiState.value.selectedBytes).isEqualTo(0L)
        }

    @Test
    fun `selectAll loads the selectable ids and their byte size`() =
        runTest(dispatcher) {
            val repository =
                FakeCleanupRepository().apply {
                    selectableIdsProvider = { _, _ -> listOf(1L, 2L, 3L) }
                    statsForIdsProvider = { ids -> CleanupStatsRow(ids.size, ids.sumOf { it * 10 }) }
                }
            val viewModel = viewModel(repository = repository)
            advanceUntilIdle()

            viewModel.selectAll()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.selection).containsExactly(1L, 2L, 3L)
            assertThat(state.selectedBytes).isEqualTo(60L)
            assertThat(state.selectAllCount).isEqualTo(3)
            assertThat(state.selectAllBytes).isEqualTo(60L)
            assertThat(repository.statsForIdsCalls.last()).containsExactly(1L, 2L, 3L).inOrder()
        }

    @Test
    fun `requestDelete loads facts, confirm moves to bin, records manual history and undo restores`() =
        runTest(dispatcher) {
            val settings = FakeSettingsRepository()
            val store = CleanupLocalStore(InMemoryPreferencesDataStore())
            val repository =
                FakeCleanupRepository().apply {
                    factsProvider = { CleanupFactCounts(transactions = 1, reminders = 2) }
                    binResult = { 2 }
                }
            val viewModel = viewModel(settings = settings, repository = repository, store = store)
            advanceUntilIdle()
            viewModel.toggle(messageId = 1L, byteSize = 200L, locked = false)
            viewModel.toggle(messageId = 2L, byteSize = 300L, locked = false)

            viewModel.requestDelete()
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.showConfirm).isTrue()
            assertThat(viewModel.uiState.value.confirmFacts).isEqualTo(CleanupFactCounts(transactions = 1, reminders = 2))
            assertThat(repository.factCountCalls.last()).containsExactly(1L, 2L).inOrder()
            viewModel.dismissConfirm()
            assertThat(viewModel.uiState.value.showConfirm).isFalse()
            assertThat(viewModel.uiState.value.selection).containsExactly(1L, 2L)

            viewModel.requestDelete()
            advanceUntilIdle()
            viewModel.confirmDelete()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(repository.binCalls).containsExactly(listOf(1L, 2L))
            assertThat(state.selection).isEmpty()
            assertThat(state.selectedBytes).isEqualTo(0L)
            assertThat(state.showConfirm).isFalse()
            assertThat(state.deleting).isFalse()
            val event = state.deletionEvent
            assertThat(event).isNotNull()
            assertThat(event?.movedCount).isEqualTo(2)
            assertThat(event?.toBin).isTrue()
            assertThat(event?.bytes).isEqualTo(500L)

            val history = store.history.first()
            assertThat(history).hasSize(1)
            val recorded = history.single()
            assertThat(recorded.trigger).isEqualTo(CleanupTrigger.MANUAL)
            assertThat(recorded.group).isEqualTo(CleanupGroup.PROMOTIONAL)
            assertThat(recorded.retention).isNull()
            assertThat(recorded.count).isEqualTo(2)
            assertThat(recorded.bytes).isEqualTo(500L)
            assertThat(recorded.at).isGreaterThan(0L)

            viewModel.onDeletionEventShown()
            assertThat(viewModel.uiState.value.deletionEvent).isNull()

            viewModel.undoLastDeletion()
            advanceUntilIdle()
            assertThat(repository.restoreCalls).containsExactly(listOf(1L, 2L))
            viewModel.undoLastDeletion()
            advanceUntilIdle()
            assertThat(repository.restoreCalls).hasSize(1)
        }

    @Test
    fun `permanent delete event says bin is off when recycle bin is disabled`() =
        runTest(dispatcher) {
            val settings = FakeSettingsRepository()
            settings.recycleBinEnabled.value = false
            val repository = FakeCleanupRepository().apply { binResult = { 1 } }
            val viewModel = viewModel(settings = settings, repository = repository)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.recycleBinEnabled).isFalse()

            viewModel.toggle(messageId = 5L, byteSize = 50L, locked = false)
            viewModel.requestDelete()
            advanceUntilIdle()
            viewModel.confirmDelete()
            advanceUntilIdle()

            val event = viewModel.uiState.value.deletionEvent
            assertThat(event?.toBin).isFalse()
            assertThat(event?.movedCount).isEqualTo(1)
        }

    @Test
    fun `AI sort batches sixty candidates for PROMOTIONAL and never selects suggestions`() =
        runTest(dispatcher) {
            val messages = (1L..12L).map { row(it, normalized = "PROMO") } + row(13L, normalized = "KEEPME")
            val store = CleanupLocalStore(InMemoryPreferencesDataStore())
            store.addKeepSender("KEEPME")
            val repository =
                FakeCleanupRepository().apply {
                    candidatesProvider = { _, _, _ -> messages.map { it.message } }
                }
            val ai =
                FakeCleanupAiAssistant(status = CleanupAiStatus.AVAILABLE).apply {
                    suggestions = { batch ->
                        batch.map { message ->
                            CleanupAiSuggestion(
                                messageId = message.id,
                                verdict = if (message.id % 3L == 0L) CleanupAiVerdict.KEEP else CleanupAiVerdict.JUNK,
                                reason = if (message.id == 1L) "offer" else null,
                            )
                        }
                    }
                }
            val viewModel = viewModel(repository = repository, store = store, ai = ai)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.aiStatus).isEqualTo(CleanupAiStatus.AVAILABLE)

            viewModel.runAiSort()
            assertThat(viewModel.uiState.value.aiRunning).isTrue()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(repository.aiCandidateCalls).containsExactly(Triple(CleanupGroup.PROMOTIONAL, Long.MAX_VALUE, 60))
            assertThat(ai.calls).hasSize(2)
            assertThat(ai.calls[0]).hasSize(10)
            assertThat(ai.calls[1]).hasSize(2)
            assertThat(ai.calls.flatten().map { it.id }).doesNotContain(13L)
            assertThat(state.aiRunning).isFalse()
            assertThat(state.aiError).isFalse()
            assertThat(state.aiTotal).isEqualTo(12)
            assertThat(state.aiDone).isEqualTo(12)
            assertThat(state.aiSuggestions).hasSize(12)
            assertThat(state.aiSuggestions[1L]?.reason).isEqualTo("offer")
            // Suggestions are advice only: nothing is selected until the user asks.
            assertThat(state.selection).isEmpty()
        }

    @Test
    fun `AI sort is refused for every group except PROMOTIONAL and BUSINESS`() =
        runTest(dispatcher) {
            val repository =
                FakeCleanupRepository().apply {
                    candidatesProvider = { _, _, _ -> listOf(row(1L).message) }
                }
            val ai = FakeCleanupAiAssistant(status = CleanupAiStatus.AVAILABLE)

            for (group in listOf(CleanupGroup.OTP, CleanupGroup.SPAM, CleanupGroup.BANK_BILLS, CleanupGroup.PERSONAL)) {
                val viewModel = viewModel(group = group, repository = repository, ai = ai)
                advanceUntilIdle()
                viewModel.runAiSort()
                advanceUntilIdle()
                assertThat(viewModel.uiState.value.aiRunning).isFalse()
            }
            assertThat(ai.calls).isEmpty()
            assertThat(repository.aiCandidateCalls).isEmpty()

            val business = viewModel(group = CleanupGroup.BUSINESS, repository = repository, ai = ai)
            advanceUntilIdle()
            business.runAiSort()
            advanceUntilIdle()
            assertThat(repository.aiCandidateCalls).hasSize(1)
            assertThat(repository.aiCandidateCalls.single().first).isEqualTo(CleanupGroup.BUSINESS)
            assertThat(business.uiState.value.aiTotal).isEqualTo(1)
        }

    @Test
    fun `an AI failure after a batch keeps earlier suggestions and sets the error flag`() =
        runTest(dispatcher) {
            val messages = (1L..11L).map { row(it) }
            val repository = FakeCleanupRepository().apply { candidatesProvider = { _, _, _ -> messages.map { it.message } } }
            var call = 0
            val ai =
                FakeCleanupAiAssistant(status = CleanupAiStatus.AVAILABLE).apply {
                    suggestions = { batch ->
                        call += 1
                        if (call == 2) error("quota")
                        batch.map { CleanupAiSuggestion(it.id, CleanupAiVerdict.JUNK) }
                    }
                }
            val viewModel = viewModel(repository = repository, ai = ai)
            advanceUntilIdle()

            viewModel.runAiSort()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.aiRunning).isFalse()
            assertThat(state.aiError).isTrue()
            assertThat(state.aiDone).isEqualTo(10)
            assertThat(state.aiSuggestions.keys).containsExactlyElementsIn((1L..10L).toList())
            assertThat(state.selection).isEmpty()
        }

    @Test
    fun `select suggested junk keeps only JUNK rows that are selectable and not always-kept senders`() =
        runTest(dispatcher) {
            val messages =
                listOf(
                    row(1L, sender = "OFFER"),
                    row(2L, sender = "BILL", hasLiveReminder = true),
                    row(3L, sender = "OFFER"),
                    row(4L, sender = "KEEPME"),
                    row(5L, sender = "OFFER"),
                    row(6L, sender = "OFFER"),
                )
            val store = CleanupLocalStore(InMemoryPreferencesDataStore())
            val repository =
                FakeCleanupRepository().apply {
                    messagesByGroup = mapOf(CleanupGroup.PROMOTIONAL to messages)
                    candidatesProvider = { _, _, _ -> messages.map { it.message } }
                    statsForIdsProvider = { ids -> CleanupStatsRow(ids.size, ids.sumOf { it * 100 }) }
                }
            val ai =
                FakeCleanupAiAssistant(status = CleanupAiStatus.AVAILABLE).apply {
                    suggestions = { _ ->
                        listOf(
                            CleanupAiSuggestion(1L, CleanupAiVerdict.JUNK),
                            CleanupAiSuggestion(2L, CleanupAiVerdict.JUNK),
                            CleanupAiSuggestion(3L, CleanupAiVerdict.UNSURE),
                            CleanupAiSuggestion(4L, CleanupAiVerdict.JUNK),
                            CleanupAiSuggestion(5L, CleanupAiVerdict.KEEP),
                            CleanupAiSuggestion(6L, CleanupAiVerdict.JUNK),
                        )
                    }
                }
            val viewModel = viewModel(repository = repository, store = store, ai = ai)
            advanceUntilIdle()
            viewModel.runAiSort()
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.selection).isEmpty()

            // Kept AFTER the model ran: selection must still skip that sender's JUNK row.
            viewModel.keepSender("KEEPME")
            advanceUntilIdle()
            viewModel.selectAiSuggestedJunk()
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.selection).containsExactly(1L, 6L)
            assertThat(state.selectedBytes).isEqualTo(700L)
            assertThat(repository.statsForIdsCalls.last()).containsExactly(1L, 6L)
        }

    @Test
    fun `downloadAi maps progress and completion, failure returns to downloadable with error`() =
        runTest(dispatcher) {
            val ai =
                FakeCleanupAiAssistant(status = CleanupAiStatus.DOWNLOADABLE).apply {
                    downloadFlow =
                        flow {
                            emit(CleanupAiDownload.Progress(1_024L))
                            emit(CleanupAiDownload.Complete)
                        }
                }
            val viewModel = viewModel(ai = ai)
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.aiStatus).isEqualTo(CleanupAiStatus.DOWNLOADABLE)

            viewModel.downloadAi()
            advanceUntilIdle()
            assertThat(ai.downloadCount).isEqualTo(1)
            assertThat(viewModel.uiState.value.aiStatus).isEqualTo(CleanupAiStatus.AVAILABLE)
            assertThat(viewModel.uiState.value.aiDownloadingBytes).isEqualTo(0L)
            assertThat(viewModel.uiState.value.aiError).isFalse()
        }

    @Test
    fun `failed AI download keeps the download option with an error and unavailable is a no-op`() =
        runTest(dispatcher) {
            val failing =
                FakeCleanupAiAssistant(status = CleanupAiStatus.DOWNLOADABLE).apply {
                    downloadFlow = flowOf(CleanupAiDownload.Progress(10L), CleanupAiDownload.Failed("no model"))
                }
            val first = viewModel(ai = failing)
            advanceUntilIdle()
            first.downloadAi()
            advanceUntilIdle()
            assertThat(first.uiState.value.aiStatus).isEqualTo(CleanupAiStatus.DOWNLOADABLE)
            assertThat(first.uiState.value.aiDownloadingBytes).isEqualTo(0L)
            assertThat(first.uiState.value.aiError).isTrue()

            val unavailable = FakeCleanupAiAssistant(status = CleanupAiStatus.UNAVAILABLE)
            val second = viewModel(ai = unavailable)
            advanceUntilIdle()
            second.downloadAi()
            advanceUntilIdle()
            assertThat(unavailable.downloadCount).isEqualTo(0)
            assertThat(second.uiState.value.aiStatus).isEqualTo(CleanupAiStatus.UNAVAILABLE)
        }

    @Test
    fun `keepSender stores the normalized sender and ignores blank input`() =
        runTest(dispatcher) {
            val store = CleanupLocalStore(InMemoryPreferencesDataStore())
            val viewModel = viewModel(store = store)
            advanceUntilIdle()

            viewModel.keepSender(" ACME ")
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.keepSenders).containsExactly("ACME")
            assertThat(store.keepSenders.first()).containsExactly("ACME")

            viewModel.keepSender("   ")
            advanceUntilIdle()
            assertThat(store.keepSenders.first()).containsExactly("ACME")
        }

    @Test
    fun `saved non-KEEP group rule supplies the initial filter when hours is absent`() =
        runTest(dispatcher) {
            val settings = FakeSettingsRepository()
            settings.cleanupRetentions.value =
                CleanupPolicy.defaults() + (CleanupGroup.PROMOTIONAL to CleanupRetention.DAYS_30)
            val viewModel = viewModel(group = CleanupGroup.PROMOTIONAL, settings = settings)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.retention).isEqualTo(CleanupRetention.DAYS_30)
            assertThat(state.hours).isEqualTo(720L)
            assertThat(state.availableAgeOptions).containsExactly(null, 168L, 720L, 2160L, 8760L).inOrder()
        }
}
