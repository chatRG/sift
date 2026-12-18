package app.clearsms.domain.model

import kotlinx.serialization.Serializable

/**
 * The six user-facing groups the Message cleanup screen works in.
 *
 * They derive from data the categorizer already stored, never from an LLM:
 * category (OTP / SPAM / PROMOTIONAL / PERSONAL), sender shape (a phone
 * number is personal), and whether the message owns a derived transaction
 * or reminder (BANK_BILLS); everything else is BUSINESS.
 */
@Serializable
enum class CleanupGroup {
    OTP,
    SPAM,
    PROMOTIONAL,
    BUSINESS,
    BANK_BILLS,
    PERSONAL,
}

/**
 * How long a [CleanupGroup] keeps its raw messages before automatic cleanup.
 *
 * [KEEP] is the fallback for every group except OTP (the one default rule is
 * OTP codes after 2 days). [hours] is the retention age; [cutoffMs] turns it
 * into the `timestamp < cutoff` boundary used by queries.
 */
@Serializable
enum class CleanupRetention(
    val hours: Long?,
) {
    KEEP(null),
    HOURS_24(24),
    DAYS_2(48),
    DAYS_3(72),
    DAYS_7(168),
    DAYS_30(720),
    DAYS_90(2160),
    DAYS_180(4320),
    DAYS_365(8760),
    ;

    val isKeep: Boolean get() = hours == null

    /** Timestamp before which messages of this age are eligible, or null when keeping forever. */
    fun cutoffMs(nowMs: Long): Long? = hours?.let { nowMs - it * 3_600_000L }
}

/** Whether a recorded cleanup run was automatic (a rule) or manually confirmed. */
@Serializable
enum class CleanupTrigger { AUTO, MANUAL }

/**
 * One recorded cleanup run. Stored locally in the cleanup-local prefs store
 * (device-only, not part of settings backup): every deletion leaves a trace
 * the user can read in Cleanup history.
 */
@Serializable
data class CleanupHistoryEvent(
    val at: Long,
    val trigger: CleanupTrigger,
    val group: CleanupGroup,
    /** The retention rule for [CleanupTrigger.AUTO]; null for manual runs. */
    val retention: CleanupRetention? = null,
    val count: Int,
    val bytes: Long,
)

/**
 * Pure retention policy: option sets, defaults, sanitising and the
 * comma-separated storage codec for the non-OTP groups. OTP retention keeps
 * using the existing `otpAutoDeletePolicy` preference; the helpers here map
 * between that enum and [CleanupRetention] so both screens share one value.
 */
object CleanupPolicy {
    /** Groups that have a retention setting. PERSONAL is manual-review only. */
    val AUTO_GROUPS: List<CleanupGroup> =
        listOf(CleanupGroup.OTP, CleanupGroup.SPAM, CleanupGroup.PROMOTIONAL, CleanupGroup.BUSINESS, CleanupGroup.BANK_BILLS)

    val OTP_OPTIONS: List<CleanupRetention> =
        listOf(
            CleanupRetention.KEEP,
            CleanupRetention.HOURS_24,
            CleanupRetention.DAYS_2,
            CleanupRetention.DAYS_3,
            CleanupRetention.DAYS_7,
            CleanupRetention.DAYS_30,
            CleanupRetention.DAYS_90,
        )

    val GROUP_OPTIONS: List<CleanupRetention> =
        listOf(
            CleanupRetention.KEEP,
            CleanupRetention.DAYS_7,
            CleanupRetention.DAYS_30,
            CleanupRetention.DAYS_90,
            CleanupRetention.DAYS_180,
            CleanupRetention.DAYS_365,
        )

    /** Options offered for [group]; empty for PERSONAL (it can never auto-delete). */
    fun optionsFor(group: CleanupGroup): List<CleanupRetention> =
        when (group) {
            CleanupGroup.PERSONAL -> emptyList()
            CleanupGroup.OTP -> OTP_OPTIONS
            else -> GROUP_OPTIONS
        }

    fun defaultRetention(group: CleanupGroup): CleanupRetention =
        if (group == CleanupGroup.OTP) CleanupRetention.DAYS_2 else CleanupRetention.KEEP

    fun defaults(): Map<CleanupGroup, CleanupRetention> =
        CleanupGroup.entries.associateWith(::defaultRetention)

    /**
     * Constrains [retention] to what [group] allows: PERSONAL is always KEEP,
     * and a value not in [optionsFor] falls back to the group default.
     */
    fun sanitize(
        group: CleanupGroup,
        retention: CleanupRetention,
    ): CleanupRetention =
        when {
            group == CleanupGroup.PERSONAL -> CleanupRetention.KEEP
            retention in optionsFor(group) -> retention
            else -> defaultRetention(group)
        }

    /** Encodes every group's retention as `GROUP=RETENTION,...`. */
    fun encode(values: Map<CleanupGroup, CleanupRetention>): String =
        CleanupGroup.entries.joinToString(",") { group ->
            "${group.name}=${sanitize(group, values[group] ?: defaultRetention(group)).name}"
        }

    /** Lenient decode: unknown names, missing entries and malformed text fall back to defaults. */
    fun decode(stored: String?): Map<CleanupGroup, CleanupRetention> {
        val result = defaults().toMutableMap()
        if (stored.isNullOrBlank()) return result
        for (part in stored.split(',')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val group = CleanupGroup.entries.firstOrNull { it.name == part.substring(0, eq).trim() } ?: continue
            val retention = CleanupRetention.entries.firstOrNull { it.name == part.substring(eq + 1).trim() } ?: continue
            result[group] = sanitize(group, retention)
        }
        return result
    }

}

/** Maps the OTP preference enum into the cleanup retention vocabulary. */
fun OtpAutoDeletePolicy.toCleanupRetention(): CleanupRetention =
    when (this) {
        OtpAutoDeletePolicy.NEVER -> CleanupRetention.KEEP
        OtpAutoDeletePolicy.HOURS_24 -> CleanupRetention.HOURS_24
        OtpAutoDeletePolicy.DAYS_2 -> CleanupRetention.DAYS_2
        OtpAutoDeletePolicy.DAYS_3 -> CleanupRetention.DAYS_3
        OtpAutoDeletePolicy.DAYS_7 -> CleanupRetention.DAYS_7
        OtpAutoDeletePolicy.MONTH_1 -> CleanupRetention.DAYS_30
        OtpAutoDeletePolicy.MONTHS_3 -> CleanupRetention.DAYS_90
    }

/** Maps a cleanup OTP retention back to the OTP preference enum. */
fun CleanupRetention.toOtpAutoDeletePolicy(): OtpAutoDeletePolicy =
    when (this) {
        CleanupRetention.HOURS_24 -> OtpAutoDeletePolicy.HOURS_24
        CleanupRetention.DAYS_2 -> OtpAutoDeletePolicy.DAYS_2
        CleanupRetention.DAYS_3 -> OtpAutoDeletePolicy.DAYS_3
        CleanupRetention.DAYS_7 -> OtpAutoDeletePolicy.DAYS_7
        CleanupRetention.DAYS_30 -> OtpAutoDeletePolicy.MONTH_1
        CleanupRetention.DAYS_90 -> OtpAutoDeletePolicy.MONTHS_3
        else -> OtpAutoDeletePolicy.NEVER
    }
