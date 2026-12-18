package app.clearsms.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.clearsms.data.prefs.CleanupLocalStore
import app.clearsms.data.prefs.SettingsRepository
import app.clearsms.data.repository.CleanupRepository
import app.clearsms.domain.model.CleanupHistoryEvent
import app.clearsms.domain.model.CleanupPolicy
import app.clearsms.domain.model.CleanupTrigger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * Periodic Message cleanup: applies the user's per-group retention rules to
 * live incoming messages, moving eligible messages to the recycle bin (or
 * deleting them permanently when the bin is off) and recording each run in
 * the cleanup history.
 *
 * Guards (pinned threads, drafts, attachments, live reminders and "always
 * keep this sender") are enforced by [CleanupRepository.autoEligibleIds].
 */
@HiltWorker
class CleanupWorker
    @AssistedInject
    constructor(
        @Assisted appContext: Context,
        @Assisted params: WorkerParameters,
        private val cleanupRepository: CleanupRepository,
        private val settingsRepository: SettingsRepository,
        private val cleanupLocalStore: CleanupLocalStore,
    ) : CoroutineWorker(appContext, params) {
        override suspend fun doWork(): Result =
            try {
                runCleanup()
                Result.success()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.retry()
            }

        private suspend fun runCleanup() {
            val retentions = settingsRepository.cleanupRetentions.first()
            val keepSenders = cleanupLocalStore.keepSenders.first()
            val now = System.currentTimeMillis()
            for (group in CleanupPolicy.AUTO_GROUPS) {
                val retention = retentions[group] ?: CleanupPolicy.defaultRetention(group)
                val cutoffMs = retention.cutoffMs(now) ?: continue
                val ids = cleanupRepository.autoEligibleIds(group, cutoffMs, keepSenders)
                if (ids.isEmpty()) continue
                val stats = cleanupRepository.statsForIds(ids)
                val moved = cleanupRepository.binMessages(ids)
                if (moved > 0) {
                    cleanupLocalStore.append(
                        CleanupHistoryEvent(
                            at = now,
                            trigger = CleanupTrigger.AUTO,
                            group = group,
                            retention = retention,
                            count = moved,
                            bytes = stats.bodyBytes,
                        ),
                    )
                }
            }
        }

        companion object {
            const val WORK_NAME = "message_cleanup"
        }
    }
