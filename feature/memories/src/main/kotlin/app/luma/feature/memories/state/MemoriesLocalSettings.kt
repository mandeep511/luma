package app.luma.feature.memories.state

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private val Context.memoriesSettings: DataStore<Preferences> by
    preferencesDataStore(name = "memories_settings")

/**
 * The only preference this slice owns: whether today's line appears on All. It lives here until
 * Settings › Library › Memories ships with the rest of the room; DataStore keeps every read and
 * write off the main thread.
 */
class MemoriesLocalSettings(private val context: Context) {
    val showOnAll: Flow<Boolean> =
        context.memoriesSettings.data
            .catch { error ->
                if (error is IOException)
                    emit(androidx.datastore.preferences.core.emptyPreferences())
                else throw error
            }
            .map { it[SHOW_ON_ALL] ?: true }
            .distinctUntilChanged()

    suspend fun setShowOnAll(value: Boolean) {
        context.memoriesSettings.edit { it[SHOW_ON_ALL] = value }
    }

    private companion object {
        val SHOW_ON_ALL = booleanPreferencesKey("memories.show_on_all")
    }
}
