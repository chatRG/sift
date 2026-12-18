package app.clearsms.work

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Enqueues the always-on periodic background jobs as unique work, keeping any
 * schedule that already exists.
 *
 * Message cleanup replaced the legacy OTP-only auto-delete worker, so its
 * unique work is cancelled here to prevent two cleanup schedules running.
 * The automatic backup is deliberately NOT here: its schedule is derived from
 * the user's backup frequency, whose only writer is
 * [BackupWorker.applyFrequency]. Enqueuing it unconditionally re-created a
 * 24-hour wake-up at every boot that the user had explicitly switched off
 * (the worker then cancelled itself on each run, every day, forever).
 */
object WorkScheduler {
    fun scheduleAll(context: Context) {
        val workManager = WorkManager.getInstance(context)
        workManager.cancelUniqueWork(OtpAutoDeleteWorker.WORK_NAME)
        workManager.enqueueUniquePeriodicWork(
            CleanupWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<CleanupWorker>(6, TimeUnit.HOURS).build(),
        )
    }
}
