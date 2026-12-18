package app.clearsms.ui.cleanup

import app.clearsms.data.db.CleanupGroupSummaryRow
import app.clearsms.data.db.CleanupStatsRow
import app.clearsms.data.prefs.CleanupLocalStore
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupHistoryEvent
import app.clearsms.domain.model.CleanupPolicy
import app.clearsms.domain.model.CleanupRetention
import app.clearsms.domain.model.CleanupTrigger
import app.clearsms.domain.model.OtpAutoDeletePolicy
import app.clearsms.testing.FakeSettingsRepository
import app.clearsms.testing.InMemoryPreferencesDataStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MessageCleanupViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun summary(
        group: CleanupGroup,
        count: Int,
        bytes: Long,
        oldest: Long? = 100L,
    ) = CleanupGroupSummaryRow(group.name, count, bytes, oldest)

    private fun viewModel(
        settings: FakeSettingsRepository = FakeSettingsRepository(),
        repository: FakeCleanupRepository = FakeCleanupRepository(),
        store: CleanupLocalStore = CleanupLocalStore(InMemoryPreferencesDataStore()),
    ) = MessageCleanupViewModel(
        settingsRepository = settings,
        cleanupRepository = repository,
        cleanupLocalStore = store,
        ioDispatcher = dispatcher,
    )

    @Test
    fun `init loads all groups in enum order with summaries and timed rule stats`() =
        runTest(dispatcher) {
            val repository =
                FakeCleanupRepository().apply {
                    summaries =
                        listOf(
                            summary(CleanupGroup.OTP, count = 3, bytes = 300L, oldest = 50L),
                            summary(CleanupGroup.SPAM, count = 2, bytes = 200L, oldest = 40L),
                        )
                    statsProvider = { group, _ ->
                        if (group == CleanupGroup.OTP) CleanupStatsRow(2, 120L) else CleanupStatsRow(0, 0L)
                    }
                }
            val viewModel = viewModel(repository = repository)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.loaded).isTrue()
            assertThat(state.retentions).isEqualTo(CleanupPolicy.defaults())
            assertThat(state.groups.map { it.group }).containsExactlyElementsIn(CleanupGroup.entries).inOrder()

            val otp = state.groups.first { it.group == CleanupGroup.OTP }
            assertThat(otp.messageCount).isEqualTo(3)
            assertThat(otp.bodyBytes).isEqualTo(300L)
            assertThat(otp.oldestTimestamp).isEqualTo(50L)
            assertThat(otp.retention).isEqualTo(CleanupRetention.DAYS_2)
            assertThat(otp.ruleStats).isEqualTo(CleanupStatsRow(2, 120L))

            val spam = state.groups.first { it.group == CleanupGroup.SPAM }
            assertThat(spam.messageCount).isEqualTo(2)
            assertThat(spam.bodyBytes).isEqualTo(200L)
            assertThat(spam.retention).isEqualTo(CleanupRetention.KEEP)
            assertThat(spam.ruleStats).isNull()

            val personal = state.groups.first { it.group == CleanupGroup.PERSONAL }
            assertThat(personal.messageCount).isEqualTo(0)
            assertThat(personal.retention).isEqualTo(CleanupRetention.KEEP)
            assertThat(personal.ruleStats).isNull()

            // Only OTP starts with a timed rule, so only OTP's stats are queried on init.
            assertThat(repository.statsCalls.map { it.first }).containsExactly(CleanupGroup.OTP)
        }

    @Test
    fun `setRetention stores the rule, recomputes rule stats and keeps OTP policy in sync`() =
        runTest(dispatcher) {
            val settings = FakeSettingsRepository()
            val repository =
                FakeCleanupRepository().apply {
                    statsProvider = { group, _ ->
                        when (group) {
                            CleanupGroup.SPAM -> CleanupStatsRow(5, 500L)
                            CleanupGroup.OTP -> CleanupStatsRow(4, 400L)
                            else -> CleanupStatsRow(0, 0L)
                        }
                    }
                }
            val viewModel = viewModel(settings = settings, repository = repository)
            advanceUntilIdle()

            val before = System.currentTimeMillis()
            viewModel.setRetention(CleanupGroup.SPAM, CleanupRetention.DAYS_7)
            advanceUntilIdle()
            val after = System.currentTimeMillis()

            assertThat(settings.cleanupRetentions.value[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.DAYS_7)
            val state = viewModel.uiState.value
            assertThat(state.retentions[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.DAYS_7)
            val spam = state.groups.first { it.group == CleanupGroup.SPAM }
            assertThat(spam.retention).isEqualTo(CleanupRetention.DAYS_7)
            assertThat(spam.ruleStats).isEqualTo(CleanupStatsRow(5, 500L))
            val cutoff = repository.statsCalls.last { it.first == CleanupGroup.SPAM }.second
            assertThat(cutoff).isAtLeast(before - 168L * 3_600_000L)
            assertThat(cutoff).isAtMost(after - 168L * 3_600_000L)

            viewModel.setRetention(CleanupGroup.OTP, CleanupRetention.DAYS_3)
            advanceUntilIdle()
            assertThat(settings.otpAutoDeletePolicy.value).isEqualTo(OtpAutoDeletePolicy.DAYS_3)
            assertThat(viewModel.uiState.value.retentions[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_3)
            assertThat(
                viewModel.uiState.value.groups
                    .first { it.group == CleanupGroup.OTP }
                    .retention,
            ).isEqualTo(CleanupRetention.DAYS_3)
        }

    @Test
    fun `previewRule shows zero for KEEP and queries stats for a timed option`() =
        runTest(dispatcher) {
            val repository =
                FakeCleanupRepository().apply {
                    statsProvider = { group, _ ->
                        if (group == CleanupGroup.SPAM) CleanupStatsRow(4, 400L) else CleanupStatsRow(0, 0L)
                    }
                }
            val viewModel = viewModel(repository = repository)
            advanceUntilIdle()

            viewModel.previewRule(CleanupGroup.SPAM, CleanupRetention.KEEP)
            assertThat(viewModel.uiState.value.preview)
                .isEqualTo(CleanupRulePreview(CleanupGroup.SPAM, CleanupRetention.KEEP, count = 0, bytes = 0L, computing = false))

            viewModel.previewRule(CleanupGroup.SPAM, CleanupRetention.DAYS_7)
            val computing = viewModel.uiState.value.preview
            assertThat(computing?.group).isEqualTo(CleanupGroup.SPAM)
            assertThat(computing?.retention).isEqualTo(CleanupRetention.DAYS_7)
            assertThat(computing?.computing).isTrue()

            advanceUntilIdle()
            val done = viewModel.uiState.value.preview
            assertThat(done?.computing).isFalse()
            assertThat(done?.count).isEqualTo(4)
            assertThat(done?.bytes).isEqualTo(400L)
        }

    @Test
    fun `local history, kept senders and recycle-bin setting flow into the state`() =
        runTest(dispatcher) {
            val settings = FakeSettingsRepository()
            val store = CleanupLocalStore(InMemoryPreferencesDataStore())
            val event =
                CleanupHistoryEvent(
                    at = 1_000L,
                    trigger = CleanupTrigger.AUTO,
                    group = CleanupGroup.OTP,
                    retention = CleanupRetention.DAYS_2,
                    count = 5,
                    bytes = 500L,
                )
            store.append(event)
            store.addKeepSender("ACME")
            settings.recycleBinEnabled.value = false

            val viewModel = viewModel(settings = settings, store = store)
            advanceUntilIdle()

            val state = viewModel.uiState.value
            assertThat(state.history).containsExactly(event)
            assertThat(state.keepSenders).containsExactly("ACME")
            assertThat(state.recycleBinEnabled).isFalse()
        }

    @Test
    fun `refresh reloads summaries after messages were deleted in a review list`() =
        runTest(dispatcher) {
            val repository =
                FakeCleanupRepository().apply {
                    summaries = listOf(summary(CleanupGroup.OTP, count = 4, bytes = 400L))
                }
            val viewModel = viewModel(repository = repository)
            advanceUntilIdle()
            assertThat(
                viewModel.uiState.value.groups
                    .first { it.group == CleanupGroup.OTP }
                    .messageCount,
            ).isEqualTo(4)

            repository.summaries = listOf(summary(CleanupGroup.OTP, count = 1, bytes = 100L))
            viewModel.refresh()
            advanceUntilIdle()

            val otp =
                viewModel.uiState.value.groups
                    .first { it.group == CleanupGroup.OTP }
            assertThat(otp.messageCount).isEqualTo(1)
            assertThat(otp.bodyBytes).isEqualTo(100L)
        }
}
