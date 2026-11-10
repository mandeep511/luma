package app.luma.core.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Preferences DataStore holding every setting as a string token (see [SettingKey]). */
class DataStoreSettingsSource(private val store: DataStore<Preferences>) : SettingsSource {
    override val data: Flow<Map<String, String>> =
        store.data.map { prefs ->
            val raw = prefs.asMap()
            buildMap(raw.size) { raw.forEach { (k, v) -> if (v is String) put(k.name, v) } }
        }

    override suspend fun edit(block: (MutableMap<String, String?>) -> Unit) {
        store.updateData { prefs ->
            val pending = HashMap<String, String?>()
            prefs.asMap().forEach { (k, v) -> if (v is String) pending[k.name] = v }
            val before = HashMap(pending)
            block(pending)
            val out = prefs.toMutablePreferences()
            pending.forEach { (id, v) ->
                if (before[id] != v) {
                    val k = stringPreferencesKey(id)
                    if (v == null) out.remove(k) else out[k] = v
                }
            }
            before.keys.filter { it !in pending }.forEach { out.remove(stringPreferencesKey(it)) }
            out.toPreferences()
        }
    }

    companion object {
        const val FILE = "luma_settings"

        fun create(context: Context, ioScope: CoroutineScope): DataStoreSettingsSource =
            DataStoreSettingsSource(
                PreferenceDataStoreFactory.create(
                    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                    scope = ioScope,
                    produceFile = { context.preferencesDataStoreFile(FILE) },
                )
            )
    }
}

/** App-wide store: DataStore I/O on the IO dispatcher, flows shared in the application scope. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<SettingsStore>())
@Inject
class DataStoreSettingsStore(
    context: Context,
    @ApplicationScope scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) io: CoroutineDispatcher,
) :
    SourceSettingsStore(
        DataStoreSettingsSource.create(context, CoroutineScope(SupervisorJob() + io)),
        scope,
    )
