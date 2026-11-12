package app.luma.feature.settings

import androidx.compose.runtime.Immutable

/**
 * The four Library commands, supplied by the host that owns the back stack and the activity.
 * Settings owns the rows and copy; `:app` binds each one, so no enabled row is a dead tap. The
 * defaults in [SettingsController] delegate to [SettingsEnvironment.library] for previews and
 * tests.
 */
@Immutable
data class SettingsLibraryActions(
    val managePhotoAccess: () -> Unit,
    val openTrash: () -> Unit,
    val connectFolder: () -> Unit,
    val openRecovery: () -> Unit,
    /** Re-reads the media grant after Android settings; the facts flow updates the row. */
    val refreshPhotoAccess: () -> Unit = {},
)
