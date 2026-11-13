package app.luma.feature.memories.state

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.reminderStore: DataStore<Preferences> by
    preferencesDataStore(name = "memories_reminders")

/**
 * The quiet reminder's own state: opt-in, the last posting, and the last story shown. Off by
 * default. Nothing is scheduled, no channel exists and no permission is requested until the user
 * turns it on.
 */
class MemoriesReminderSettings(private val context: Context) {
    val enabled: Flow<Boolean> = data().map { it[ENABLED] ?: false }.distinctUntilChanged()

    suspend fun isEnabled(): Boolean = enabled.first()

    suspend fun setEnabled(value: Boolean) {
        context.reminderStore.edit { it[ENABLED] = value }
    }

    suspend fun lastPostedAt(): Long = data().first()[LAST_POSTED] ?: 0L

    suspend fun lastStoryId(): String? = data().first()[LAST_STORY]

    suspend fun markPosted(storyId: String, atMillis: Long) {
        context.reminderStore.edit {
            it[LAST_POSTED] = atMillis
            it[LAST_STORY] = storyId
        }
    }

    /** Tests only: returns the reminder store to its first-run state. */
    suspend fun reset() {
        context.reminderStore.edit { it.clear() }
    }

    private fun data(): Flow<Preferences> =
        context.reminderStore.data.catch { error ->
            if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
            else throw error
        }

    private companion object {
        val ENABLED = booleanPreferencesKey("memories.reminders.enabled")
        val LAST_POSTED = longPreferencesKey("memories.reminders.last_posted")
        val LAST_STORY = stringPreferencesKey("memories.reminders.last_story")
    }
}
