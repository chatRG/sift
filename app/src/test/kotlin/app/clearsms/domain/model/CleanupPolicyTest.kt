package app.clearsms.domain.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Pure retention policy: defaults, option sets, sanitising, codec and cutoff arithmetic. */
class CleanupPolicyTest {
    @Test
    fun `defaults are OTP two days and keep everything else`() {
        val defaults = CleanupPolicy.defaults()

        assertThat(defaults[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_2)
        assertThat(defaults[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.KEEP)
        assertThat(defaults[CleanupGroup.PROMOTIONAL]).isEqualTo(CleanupRetention.KEEP)
        assertThat(defaults[CleanupGroup.BUSINESS]).isEqualTo(CleanupRetention.KEEP)
        assertThat(defaults[CleanupGroup.BANK_BILLS]).isEqualTo(CleanupRetention.KEEP)
        assertThat(defaults[CleanupGroup.PERSONAL]).isEqualTo(CleanupRetention.KEEP)
        assertThat(defaults.keys).containsExactlyElementsIn(CleanupGroup.entries)
        assertThat(CleanupPolicy.AUTO_GROUPS)
            .containsExactly(
                CleanupGroup.OTP,
                CleanupGroup.SPAM,
                CleanupGroup.PROMOTIONAL,
                CleanupGroup.BUSINESS,
                CleanupGroup.BANK_BILLS,
            ).inOrder()
    }

    @Test
    fun `optionsFor offers OTP options, group options and nothing for personal`() {
        assertThat(CleanupPolicy.optionsFor(CleanupGroup.PERSONAL)).isEmpty()
        assertThat(CleanupPolicy.optionsFor(CleanupGroup.OTP))
            .containsExactly(
                CleanupRetention.KEEP,
                CleanupRetention.HOURS_24,
                CleanupRetention.DAYS_2,
                CleanupRetention.DAYS_3,
                CleanupRetention.DAYS_7,
                CleanupRetention.DAYS_30,
                CleanupRetention.DAYS_90,
            ).inOrder()
        assertThat(CleanupPolicy.optionsFor(CleanupGroup.SPAM))
            .containsExactly(
                CleanupRetention.KEEP,
                CleanupRetention.DAYS_7,
                CleanupRetention.DAYS_30,
                CleanupRetention.DAYS_90,
                CleanupRetention.DAYS_180,
                CleanupRetention.DAYS_365,
            ).inOrder()
        for (group in CleanupPolicy.AUTO_GROUPS.filterNot { it == CleanupGroup.OTP }) {
            assertThat(CleanupPolicy.optionsFor(group)).isEqualTo(CleanupPolicy.GROUP_OPTIONS)
        }
    }

    @Test
    fun `sanitize keeps personal at KEEP and falls back to the group default for invalid options`() {
        assertThat(CleanupPolicy.sanitize(CleanupGroup.PERSONAL, CleanupRetention.DAYS_7))
            .isEqualTo(CleanupRetention.KEEP)
        assertThat(CleanupPolicy.sanitize(CleanupGroup.PERSONAL, CleanupRetention.DAYS_2))
            .isEqualTo(CleanupRetention.KEEP)

        assertThat(CleanupPolicy.sanitize(CleanupGroup.SPAM, CleanupRetention.DAYS_30))
            .isEqualTo(CleanupRetention.DAYS_30)
        // Not an option for a non-OTP group: falls back to that group's default (KEEP).
        assertThat(CleanupPolicy.sanitize(CleanupGroup.SPAM, CleanupRetention.HOURS_24))
            .isEqualTo(CleanupRetention.KEEP)
        assertThat(CleanupPolicy.sanitize(CleanupGroup.BUSINESS, CleanupRetention.DAYS_2))
            .isEqualTo(CleanupRetention.KEEP)

        assertThat(CleanupPolicy.sanitize(CleanupGroup.OTP, CleanupRetention.HOURS_24))
            .isEqualTo(CleanupRetention.HOURS_24)
        assertThat(CleanupPolicy.sanitize(CleanupGroup.OTP, CleanupRetention.DAYS_30))
            .isEqualTo(CleanupRetention.DAYS_30)
        // Not an OTP option: falls back to OTP's default (2 days).
        assertThat(CleanupPolicy.sanitize(CleanupGroup.OTP, CleanupRetention.DAYS_365))
            .isEqualTo(CleanupRetention.DAYS_2)
    }

    @Test
    fun `encode and decode round trip every group`() {
        val values =
            mapOf(
                CleanupGroup.OTP to CleanupRetention.DAYS_7,
                CleanupGroup.SPAM to CleanupRetention.DAYS_30,
                CleanupGroup.PROMOTIONAL to CleanupRetention.DAYS_90,
                CleanupGroup.BUSINESS to CleanupRetention.DAYS_180,
                CleanupGroup.BANK_BILLS to CleanupRetention.DAYS_365,
                CleanupGroup.PERSONAL to CleanupRetention.KEEP,
            )

        val encoded = CleanupPolicy.encode(values)

        assertThat(encoded).contains("OTP=DAYS_7")
        assertThat(encoded).contains("SPAM=DAYS_30")
        assertThat(encoded).contains("PERSONAL=KEEP")
        assertThat(CleanupPolicy.decode(encoded)).isEqualTo(values)
    }

    @Test
    fun `encode sanitises personal and out-of-range options before writing`() {
        val encoded =
            CleanupPolicy.encode(
                mapOf(
                    CleanupGroup.PERSONAL to CleanupRetention.DAYS_30,
                    CleanupGroup.SPAM to CleanupRetention.HOURS_24,
                ),
            )

        val decoded = CleanupPolicy.decode(encoded)

        assertThat(encoded).contains("PERSONAL=KEEP")
        assertThat(encoded).contains("SPAM=KEEP")
        assertThat(decoded[CleanupGroup.PERSONAL]).isEqualTo(CleanupRetention.KEEP)
        assertThat(decoded[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.KEEP)
        assertThat(decoded[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_2)
    }

    @Test
    fun `decode falls back to defaults for null, blank and malformed input`() {
        val defaults = CleanupPolicy.defaults()

        assertThat(CleanupPolicy.decode(null)).isEqualTo(defaults)
        assertThat(CleanupPolicy.decode("")).isEqualTo(defaults)
        assertThat(CleanupPolicy.decode("   ")).isEqualTo(defaults)
        assertThat(CleanupPolicy.decode("not a retention map")).isEqualTo(defaults)
        assertThat(CleanupPolicy.decode("SPAM")).isEqualTo(defaults)
        assertThat(CleanupPolicy.decode("=DAYS_30")).isEqualTo(defaults)
        assertThat(CleanupPolicy.decode("SPAM=")).isEqualTo(defaults)
    }

    @Test
    fun `decode keeps known entries and ignores unknown or invalid ones`() {
        val decoded =
            CleanupPolicy.decode(
                "SPAM=DAYS_30,NOT_A_GROUP=DAYS_7,BUSINESS=NOT_A_RETENTION,OTP=,PROMOTIONAL=DAYS_30,PERSONAL=DAYS_30",
            )

        assertThat(decoded[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.DAYS_30)
        assertThat(decoded[CleanupGroup.PROMOTIONAL]).isEqualTo(CleanupRetention.DAYS_30)
        // PERSONAL is always sanitised to KEEP, whatever was stored.
        assertThat(decoded[CleanupGroup.PERSONAL]).isEqualTo(CleanupRetention.KEEP)
        // Invalid and missing entries land on their defaults.
        assertThat(decoded[CleanupGroup.BUSINESS]).isEqualTo(CleanupRetention.KEEP)
        assertThat(decoded[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_2)
        assertThat(decoded[CleanupGroup.BANK_BILLS]).isEqualTo(CleanupRetention.KEEP)
    }

    @Test
    fun `otp policies map into cleanup retentions and back`() {
        assertThat(OtpAutoDeletePolicy.NEVER.toCleanupRetention()).isEqualTo(CleanupRetention.KEEP)
        assertThat(OtpAutoDeletePolicy.HOURS_24.toCleanupRetention()).isEqualTo(CleanupRetention.HOURS_24)
        assertThat(OtpAutoDeletePolicy.DAYS_2.toCleanupRetention()).isEqualTo(CleanupRetention.DAYS_2)
        assertThat(OtpAutoDeletePolicy.DAYS_3.toCleanupRetention()).isEqualTo(CleanupRetention.DAYS_3)
        assertThat(OtpAutoDeletePolicy.DAYS_7.toCleanupRetention()).isEqualTo(CleanupRetention.DAYS_7)
        assertThat(OtpAutoDeletePolicy.MONTH_1.toCleanupRetention()).isEqualTo(CleanupRetention.DAYS_30)
        assertThat(OtpAutoDeletePolicy.MONTHS_3.toCleanupRetention()).isEqualTo(CleanupRetention.DAYS_90)

        assertThat(CleanupRetention.KEEP.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.NEVER)
        assertThat(CleanupRetention.HOURS_24.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.HOURS_24)
        assertThat(CleanupRetention.DAYS_2.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.DAYS_2)
        assertThat(CleanupRetention.DAYS_3.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.DAYS_3)
        assertThat(CleanupRetention.DAYS_7.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.DAYS_7)
        assertThat(CleanupRetention.DAYS_30.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.MONTH_1)
        assertThat(CleanupRetention.DAYS_90.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.MONTHS_3)
        // Retentions with no OTP-policy counterpart can never auto-delete OTPs.
        assertThat(CleanupRetention.DAYS_180.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.NEVER)
        assertThat(CleanupRetention.DAYS_365.toOtpAutoDeletePolicy()).isEqualTo(OtpAutoDeletePolicy.NEVER)

        for (policy in OtpAutoDeletePolicy.entries) {
            assertThat(policy.toCleanupRetention().toOtpAutoDeletePolicy()).isEqualTo(policy)
        }
        for (retention in CleanupPolicy.OTP_OPTIONS) {
            assertThat(retention.toOtpAutoDeletePolicy().toCleanupRetention()).isEqualTo(retention)
        }
    }

    @Test
    fun `cutoffMs subtracts the retention age and KEEP has no cutoff`() {
        val now = 1_753_500_000_000L
        val hour = 3_600_000L
        val day = 24 * hour

        assertThat(CleanupRetention.KEEP.isKeep).isTrue()
        assertThat(CleanupRetention.KEEP.cutoffMs(now)).isNull()
        assertThat(CleanupRetention.DAYS_2.isKeep).isFalse()
        assertThat(CleanupRetention.DAYS_2.hours).isEqualTo(48)
        assertThat(CleanupRetention.DAYS_30.hours).isEqualTo(720)
        assertThat(CleanupRetention.HOURS_24.cutoffMs(now)).isEqualTo(now - day)
        assertThat(CleanupRetention.DAYS_2.cutoffMs(now)).isEqualTo(now - 2 * day)
        assertThat(CleanupRetention.DAYS_3.cutoffMs(now)).isEqualTo(now - 3 * day)
        assertThat(CleanupRetention.DAYS_7.cutoffMs(now)).isEqualTo(now - 7 * day)
        assertThat(CleanupRetention.DAYS_30.cutoffMs(now)).isEqualTo(now - 30 * day)
        assertThat(CleanupRetention.DAYS_90.cutoffMs(now)).isEqualTo(now - 90 * day)
        assertThat(CleanupRetention.DAYS_180.cutoffMs(now)).isEqualTo(now - 180 * day)
        assertThat(CleanupRetention.DAYS_365.cutoffMs(now)).isEqualTo(now - 365 * day)
    }
}
