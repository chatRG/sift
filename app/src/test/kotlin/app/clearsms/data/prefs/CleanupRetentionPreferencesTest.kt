package app.clearsms.data.prefs

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupPolicy
import app.clearsms.domain.model.CleanupRetention
import app.clearsms.domain.model.OtpAutoDeletePolicy
import app.clearsms.testing.InMemoryPreferencesDataStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/**
 * Settings-side contract of the cleanup retentions: defaults (OTP two days,
 * everything else keep forever), OTP staying in `otp_auto_delete_policy`,
 * non-OTP groups stored in `cleanup_retentions`, and PERSONAL never
 * auto-deleting.
 */
class CleanupRetentionPreferencesTest {
    private val dataStore = InMemoryPreferencesDataStore()
    private val repo = SettingsRepositoryImpl(dataStore)

    private val otpKey = stringPreferencesKey("otp_auto_delete_policy")
    private val cleanupKey = stringPreferencesKey("cleanup_retentions")

    @Test
    fun `defaults are OTP two days and keep for every other group`() =
        runBlocking<Unit> {
            assertThat(repo.otpAutoDeletePolicy.first()).isEqualTo(OtpAutoDeletePolicy.DAYS_2)
            val retentions = repo.cleanupRetentions.first()
            assertThat(retentions[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_2)
            assertThat(retentions[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions[CleanupGroup.PROMOTIONAL]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions[CleanupGroup.BUSINESS]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions[CleanupGroup.BANK_BILLS]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions[CleanupGroup.PERSONAL]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions).isEqualTo(CleanupPolicy.defaults())
            // Reading defaults never writes the keys.
            assertThat(dataStore.data.first()[otpKey]).isNull()
            assertThat(dataStore.data.first()[cleanupKey]).isNull()
        }

    @Test
    fun `non-OTP retention is persisted in cleanup_retentions only`() =
        runBlocking<Unit> {
            repo.setCleanupRetention(CleanupGroup.SPAM, CleanupRetention.DAYS_7)

            val stored = dataStore.data.first()
            assertThat(stored[cleanupKey]).contains("SPAM=DAYS_7")
            assertThat(stored[otpKey]).isNull()
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.DAYS_7)
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_2)
            assertThat(repo.otpAutoDeletePolicy.first()).isEqualTo(OtpAutoDeletePolicy.DAYS_2)

            repo.setCleanupRetention(CleanupGroup.PROMOTIONAL, CleanupRetention.DAYS_90)

            val both = dataStore.data.first()[cleanupKey]
            assertThat(both).contains("SPAM=DAYS_7")
            assertThat(both).contains("PROMOTIONAL=DAYS_90")
            val retentions = repo.cleanupRetentions.first()
            assertThat(retentions[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.DAYS_7)
            assertThat(retentions[CleanupGroup.PROMOTIONAL]).isEqualTo(CleanupRetention.DAYS_90)
        }

    @Test
    fun `OTP retention goes through otpAutoDeletePolicy and updates both flows`() =
        runBlocking<Unit> {
            repo.setCleanupRetention(CleanupGroup.OTP, CleanupRetention.DAYS_7)

            val stored = dataStore.data.first()
            assertThat(stored[otpKey]).isEqualTo("DAYS_7")
            // OTP never lands in the other groups' map.
            assertThat(stored[cleanupKey]).isNull()
            assertThat(repo.otpAutoDeletePolicy.first()).isEqualTo(OtpAutoDeletePolicy.DAYS_7)
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_7)

            // Writing the OTP policy directly is mirrored by cleanupRetentions too.
            repo.setOtpAutoDeletePolicy(OtpAutoDeletePolicy.MONTH_1)
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_30)

            // And a cleanup-side choice maps back to the OTP enum name on disk.
            repo.setCleanupRetention(CleanupGroup.OTP, CleanupRetention.DAYS_90)
            assertThat(dataStore.data.first()[otpKey]).isEqualTo("MONTHS_3")
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_90)
        }

    @Test
    fun `OTP KEEP maps to the NEVER policy while an invalid OTP option falls back to two days`() =
        runBlocking<Unit> {
            repo.setCleanupRetention(CleanupGroup.OTP, CleanupRetention.KEEP)

            assertThat(dataStore.data.first()[otpKey]).isEqualTo("NEVER")
            assertThat(repo.otpAutoDeletePolicy.first()).isEqualTo(OtpAutoDeletePolicy.NEVER)
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.OTP]).isEqualTo(CleanupRetention.KEEP)

            // DAYS_365 is not an OTP option: sanitised to OTP's default (2 days).
            repo.setCleanupRetention(CleanupGroup.OTP, CleanupRetention.DAYS_365)

            assertThat(dataStore.data.first()[otpKey]).isEqualTo("DAYS_2")
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_2)
        }

    @Test
    fun `PERSONAL can never be set to auto-delete`() =
        runBlocking<Unit> {
            repo.setCleanupRetention(CleanupGroup.PERSONAL, CleanupRetention.DAYS_30)

            assertThat(dataStore.data.first()[cleanupKey]).contains("PERSONAL=KEEP")
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.PERSONAL]).isEqualTo(CleanupRetention.KEEP)
        }

    @Test
    fun `a non-OTP option outside the group options falls back to KEEP`() =
        runBlocking<Unit> {
            repo.setCleanupRetention(CleanupGroup.SPAM, CleanupRetention.HOURS_24)

            assertThat(dataStore.data.first()[cleanupKey]).contains("SPAM=KEEP")
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.KEEP)
        }

    @Test
    fun `legacy NEVER and unknown stored OTP values decode into cleanup retentions`() =
        runBlocking<Unit> {
            dataStore.edit { it[otpKey] = "NEVER" }
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.OTP]).isEqualTo(CleanupRetention.KEEP)
            assertThat(repo.otpAutoDeletePolicy.first()).isEqualTo(OtpAutoDeletePolicy.NEVER)

            dataStore.edit { it[otpKey] = "SOME_FUTURE_POLICY" }
            assertThat(repo.cleanupRetentions.first()[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_2)
            assertThat(repo.otpAutoDeletePolicy.first()).isEqualTo(OtpAutoDeletePolicy.DAYS_2)
        }

    @Test
    fun `malformed stored cleanup_retentions keeps valid entries and defaults the rest`() =
        runBlocking<Unit> {
            dataStore.edit {
                it[cleanupKey] = "SPAM=DAYS_30,not-a-pair,PERSONAL=DAYS_30,BUSINESS=NOPE,=DAYS_7,PROMOTIONAL="
            }

            val retentions = repo.cleanupRetentions.first()

            assertThat(retentions[CleanupGroup.SPAM]).isEqualTo(CleanupRetention.DAYS_30)
            assertThat(retentions[CleanupGroup.PERSONAL]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions[CleanupGroup.BUSINESS]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions[CleanupGroup.PROMOTIONAL]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions[CleanupGroup.BANK_BILLS]).isEqualTo(CleanupRetention.KEEP)
            assertThat(retentions[CleanupGroup.OTP]).isEqualTo(CleanupRetention.DAYS_2)
        }
}
