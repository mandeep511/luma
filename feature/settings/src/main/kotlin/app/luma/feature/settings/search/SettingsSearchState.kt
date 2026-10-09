package app.luma.feature.settings.search

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/**
 * Query -> ranked results. The index is built once on Default; each query is ranked on Default
 * (`conflate` + `mapLatest`), and results keep stable keys so the list diffs instead of rebuilding.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Stable
class SettingsSearchState(scope: CoroutineScope, labsEnabled: StateFlow<Boolean>) {
    var query by mutableStateOf("")

    private val index = scope.async(Dispatchers.Default) { SettingsSearchIndex.build() }

    val results: StateFlow<ImmutableList<SearchResult>> =
        combine(snapshotFlow { query }, labsEnabled) { q, labs -> q to labs }
            .conflate()
            .mapLatest { (q, labs) ->
                if (q.isBlank()) persistentListOf() else index.await().rank(q, includeHidden = labs)
            }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, SharingStarted.Eagerly, persistentListOf())
}
