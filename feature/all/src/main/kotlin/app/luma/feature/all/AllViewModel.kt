package app.luma.feature.all

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.data.MediaRepository
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class AllViewModel(mediaRepository: MediaRepository) : ViewModel() {
    val itemCount: StateFlow<Int> =
        mediaRepository
            .observeCount()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initialValue = 0)
}
