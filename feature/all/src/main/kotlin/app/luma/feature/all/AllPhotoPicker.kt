package app.luma.feature.all

import androidx.compose.runtime.Stable
import app.luma.core.model.MediaId

/** Reuses the catalog grid as a photo-selection task, with no root or batch-action chrome. */
@Stable
class AllPhotoPicker(
    val multiple: Boolean,
    val onSelected: (List<MediaId>) -> Unit,
    val onCancel: () -> Unit,
)
