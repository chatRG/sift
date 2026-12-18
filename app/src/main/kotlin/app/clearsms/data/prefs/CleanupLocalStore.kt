package app.clearsms.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.clearsms.domain.model.CleanupHistoryEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Device-local state of the Message cleanup feature: the "Always keep this
 * sender" list and the cleanup history.
 *
 * Deliberately not part of the settings backup: history describes message
 * ids on THIS install and a keep-list is a per-device safety choice (the
 * same reasoning as blocked/muted senders being re-opted per device).
 */
@Singleton
class CleanupLocalStore
    @Inject
    constructor(
        private val dataStore: DataStore<Preferences>,
    ) {
        private val json = Json { ignoreUnknownKeys = true }

        /** Normalized senders the user marked "Always keep this sender". */
        val keepSenders: Flow<Set<String>> =
            dataStore.data.map { it[KEY_KEEP_SENDERS] ?: emptySet() }

        suspend fun addKeepSender(normalizedSender: String) {
            val value = normalizedSender.trim()
            if (value.isEmpty()) return
            dataStore.edit { prefs -> prefs[KEY_KEEP_SENDERS] = (prefs[KEY_KEEP_SENDERS] ?: emptySet()) + value }
        }

        /** Cleanup history, newest first, at most [MAX_HISTORY] events. */
        val history: Flow<List<CleanupHistoryEvent>> =
            dataStore.data.map { decodeHistory(it[KEY_HISTORY]) }

        suspend fun append(event: CleanupHistoryEvent) {
            dataStore.edit { prefs ->
                val current = decodeHistory(prefs[KEY_HISTORY])
                prefs[KEY_HISTORY] = json.encodeToString(serializer, (listOf(event) + current).take(MAX_HISTORY))
            }
        }

        suspend fun clearHistory() {
            dataStore.edit { it.remove(KEY_HISTORY) }
        }

        private fun decodeHistory(stored: String?): List<CleanupHistoryEvent> {
            if (stored.isNullOrBlank()) return emptyList()
            return runCatching { json.decodeFromString(serializer, stored) }.getOrDefault(emptyList())
        }

        private companion object {
            val KEY_KEEP_SENDERS = stringSetPreferencesKey("cleanup_keep_senders")
            val KEY_HISTORY = stringPreferencesKey("cleanup_history")
            val serializer = ListSerializer(CleanupHistoryEvent.serializer())
            const val MAX_HISTORY = 50
        }
    }
