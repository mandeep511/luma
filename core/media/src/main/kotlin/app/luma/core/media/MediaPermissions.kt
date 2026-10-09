package app.luma.core.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.luma.core.model.MediaAccessLevel
import dev.zacsweers.metro.Inject

/**
 * Which visual media the app may read right now. Grants change outside the app (Settings, the
 * Android 14 "selected photos" sheet), so callers re-check on every resume rather than caching.
 */
@Inject
class MediaPermissions(private val context: Context) {
    fun level(): MediaAccessLevel {
        fun granted(permission: String) =
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                val images = granted(Manifest.permission.READ_MEDIA_IMAGES)
                val video = granted(Manifest.permission.READ_MEDIA_VIDEO)
                val selected =
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                        granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                when {
                    images && video -> MediaAccessLevel.Full
                    images || video || selected -> MediaAccessLevel.Partial
                    else -> MediaAccessLevel.None
                }
            }
            granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> MediaAccessLevel.Full
            else -> MediaAccessLevel.None
        }
    }

    companion object {
        /**
         * Permissions to request together. On Android 14+ including `USER_SELECTED` lets the user
         * pick "Select photos" in the system sheet instead of being forced to all-or-nothing.
         */
        val requested: Array<String>
            get() =
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ->
                        arrayOf(
                            Manifest.permission.READ_MEDIA_IMAGES,
                            Manifest.permission.READ_MEDIA_VIDEO,
                            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                        )
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                        arrayOf(
                            Manifest.permission.READ_MEDIA_IMAGES,
                            Manifest.permission.READ_MEDIA_VIDEO,
                        )
                    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                }
    }
}
