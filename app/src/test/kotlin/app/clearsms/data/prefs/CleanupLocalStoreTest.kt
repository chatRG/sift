package app.clearsms.data.prefs

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.clearsms.domain.model.CleanupGroup
import app.clearsms.domain.model.CleanupHistoryEvent
import app.clearsms.domain.model.CleanupRetention
import app.clearsms.domain.model.CleanupTrigger
import app.clearsms.testing.InMemoryPreferencesDataStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Device-local cleanup state: keep senders and the capped, lenient history log. */
class CleanupLocalStoreTest {
    private val dataStore = InMemoryPreferencesDataStore()
    private val store = CleanupLocalStore(dataStore)

    private val keepSendersKey = stringSetPreferencesKey("cleanup_keep_senders")
    private val historyKey = stringPreferencesKey("cleanup_history")

    private fun event(
        at: Long,
        group: CleanupGroup = CleanupGroup.OTP,
        trigger: CleanupTrigger = CleanupTrigger.AUTO,
        retention: CleanupRetention? = CleanupRetention.DAYS_2,
        count: Int = 1,
        bytes: Long = 10,
    ) = CleanupHistoryEvent(
        at = at,
        trigger = trigger,
        group = group,
        retention = retention,
        count = count,
        bytes = bytes,
    )

    @Test
    fun `keep senders default empty and round trip`() =
        runBlocking<Unit> {
            assertThat(store.keepSenders.first()).isEmpty()

            store.addKeepSender("HDFCBK")

            assertThat(store.keepSenders.first()).containsExactly("HDFCBK")
            assertThat(dataStore.data.first()[keepSendersKey]).containsExactly("HDFCBK")
        }

    @Test
    fun `keep senders dedupe, trim and ignore blank entries`() =
        runBlocking<Unit> {
            store.addKeepSender("  HDFCBK  ")
            store.addKeepSender("HDFCBK")
            store.addKeepSender("")
            store.addKeepSender("   ")
            store.addKeepSender("\t")
            store.addKeepSender("9876543210")
            store.addKeepSender("9876543210")

            assertThat(store.keepSenders.first()).containsExactly("HDFCBK", "9876543210")
        }

    @Test
    fun `append prepends newest first and round trips every field`() =
        runBlocking<Unit> {
            val first = event(at = 100, count = 2, bytes = 25)
            val second =
                event(
                    at = 200,
                    group = CleanupGroup.SPAM,
                    trigger = CleanupTrigger.MANUAL,
                    retention = null,
                    count = 3,
                    bytes = 64,
                )

            store.append(first)
            store.append(second)

            assertThat(store.history.first()).isEqualTo(listOf(second, first))
        }

    @Test
    fun `history is capped at fifty events, dropping the oldest`() =
        runBlocking<Unit> {
            for (at in 0L until 55L) {
                store.append(event(at = at))
            }

            val history = store.history.first()

            assertThat(history).hasSize(50)
            assertThat(history.first().at).isEqualTo(54L)
            assertThat(history.last().at).isEqualTo(5L)
            assertThat(history.map { it.at }).isEqualTo((54L downTo 5L).toList())
        }

    @Test
    fun `clearHistory empties the history without touching keep senders`() =
        runBlocking<Unit> {
            store.addKeepSender("HDFCBK")
            store.append(event(at = 100))

            store.clearHistory()

            assertThat(store.history.first()).isEmpty()
            assertThat(dataStore.data.first()[historyKey]).isNull()
            assertThat(store.keepSenders.first()).containsExactly("HDFCBK")
        }

    @Test
    fun `corrupt stored history decodes as empty and a later append replaces it`() =
        runBlocking<Unit> {
            dataStore.edit { it[historyKey] = "{not valid json[[[" }
            assertThat(store.history.first()).isEmpty()

            val fresh = event(at = 300, group = CleanupGroup.BUSINESS)
            store.append(fresh)

            assertThat(store.history.first()).isEqualTo(listOf(fresh))
            assertThat(dataStore.data.first()[historyKey]).isNotNull()
        }

    @Test
    fun `history json with unknown fields still decodes known events`() =
        runBlocking<Unit> {
            val stored =
                """[{"at":10,"trigger":"AUTO","group":"OTP","retention":"DAYS_2","count":1,"bytes":5,"futureField":true}]"""
            dataStore.edit { it[historyKey] = stored }

            val history = store.history.first()

            assertThat(history).hasSize(1)
            assertThat(history.single().at).isEqualTo(10L)
            assertThat(history.single().group).isEqualTo(CleanupGroup.OTP)
            assertThat(history.single().retention).isEqualTo(CleanupRetention.DAYS_2)
        }
}
