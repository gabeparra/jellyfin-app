package dev.gabeparra.shieldfin.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class SavedServer(
    val id: String,
    val name: String,
    val address: String,
    val version: String? = null,
)

@Serializable
data class SavedUser(
    val serverId: String,
    val id: String,
    val name: String,
    val token: String,
    val imageTag: String? = null,
)

@Serializable
data class StoredSessions(
    val servers: List<SavedServer> = emptyList(),
    val users: List<SavedUser> = emptyList(),
    val activeServerId: String? = null,
    val activeUserId: String? = null,
)

private val Context.sessionDataStore by preferencesDataStore("sessions")

/** Known servers, signed-in users and which one is active, as one JSON document. */
class SessionStore(private val context: Context) {
    private val key = stringPreferencesKey("state")
    private val json = Json { ignoreUnknownKeys = true }

    val state: Flow<StoredSessions> = context.sessionDataStore.data.map { decode(it[key]) }

    suspend fun update(transform: (StoredSessions) -> StoredSessions) {
        context.sessionDataStore.edit { it[key] = json.encodeToString(transform(decode(it[key]))) }
    }

    private fun decode(raw: String?): StoredSessions =
        raw?.let { runCatching { json.decodeFromString<StoredSessions>(it) }.getOrNull() } ?: StoredSessions()
}
