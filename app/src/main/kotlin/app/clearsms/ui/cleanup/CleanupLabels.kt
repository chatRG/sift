package app.clearsms.ui.cleanup

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.clearsms.R
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupRetention
import java.util.Locale

/** User-visible label for a cleanup group, from string resources. */
@Composable
fun groupLabel(group: CleanupGroup): String =
    when (group) {
        CleanupGroup.OTP -> stringResource(R.string.cleanup_group_otp)
        CleanupGroup.SPAM -> stringResource(R.string.cleanup_group_spam)
        CleanupGroup.PROMOTIONAL -> stringResource(R.string.cleanup_group_promotional)
        CleanupGroup.BUSINESS -> stringResource(R.string.cleanup_group_business)
        CleanupGroup.BANK_BILLS -> stringResource(R.string.cleanup_group_bank_bills)
        CleanupGroup.PERSONAL -> stringResource(R.string.cleanup_group_personal)
    }

/** "24 hours", "7 days" - the age part of a retention or filter label. */
@Composable
fun durationLabel(hours: Long): String =
    when (hours) {
        24L -> stringResource(R.string.cleanup_duration_24_hours)
        48L -> stringResource(R.string.cleanup_duration_2_days)
        72L -> stringResource(R.string.cleanup_duration_3_days)
        168L -> stringResource(R.string.cleanup_duration_7_days)
        720L -> stringResource(R.string.cleanup_duration_30_days)
        2160L -> stringResource(R.string.cleanup_duration_90_days)
        4320L -> stringResource(R.string.cleanup_duration_180_days)
        8760L -> stringResource(R.string.cleanup_duration_365_days)
        else -> stringResource(R.string.cleanup_duration_hours, hours)
    }

/** "Keep forever" or "After 2 days" - the rule picker's option label. */
@Composable
fun retentionLabel(retention: CleanupRetention): String {
    val hours = retention.hours
    return if (hours == null) {
        stringResource(R.string.cleanup_retention_keep)
    } else {
        stringResource(R.string.cleanup_retention_after, durationLabel(hours))
    }
}

/**
 * Review-list age filter label: "All ages" for no filter, otherwise the same
 * wording as a retention option so the chip and the rule agree.
 */
@Composable
fun ageLabel(hours: Long?): String {
    if (hours == null) return stringResource(R.string.cleanup_age_all)
    val retention = CleanupRetention.entries.firstOrNull { it.hours == hours }
    return if (retention != null) {
        retentionLabel(retention)
    } else {
        stringResource(R.string.cleanup_age_hours, hours)
    }
}

/** "All ages" or "Older than 2 days" for the review summary and confirm sheet. */
@Composable
fun olderThanLabel(hours: Long?): String =
    if (hours == null) {
        stringResource(R.string.cleanup_age_all)
    } else {
        stringResource(R.string.cleanup_older_than, durationLabel(hours))
    }

/** Human-readable body size; pure so it can be unit-tested without a Context. */
fun formatBytes(
    bytes: Long,
    locale: Locale = Locale.getDefault(),
): String {
    val value = bytes.coerceAtLeast(0L)
    if (value < 1024L) return "$value B"
    val kilobytes = value / 1024.0
    if (kilobytes < 1024.0) return String.format(locale, "%.1f KB", kilobytes)
    val megabytes = kilobytes / 1024.0
    if (megabytes < 1024.0) return String.format(locale, "%.1f MB", megabytes)
    return String.format(locale, "%.1f GB", megabytes / 1024.0)
}
