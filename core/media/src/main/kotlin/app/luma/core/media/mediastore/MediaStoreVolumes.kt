package app.luma.core.media.mediastore

import android.content.Context
import android.os.storage.StorageManager
import android.provider.MediaStore
import dev.zacsweers.metro.Inject

/** A MediaStore volume as the user would name it ("Internal storage", "SD card"). */
data class MediaVolume(val name: String, val description: String, val removable: Boolean)

/** Lists attached external volumes. Detached cards simply stop appearing; that is not deletion. */
@Inject
class MediaStoreVolumes(private val context: Context) {
    fun attached(): List<MediaVolume> {
        val storage = context.getSystemService(StorageManager::class.java)
        return MediaStore.getExternalVolumeNames(context).sorted().map { name ->
            val volume =
                try {
                    storage?.getStorageVolume(MediaStore.Files.getContentUri(name))
                } catch (_: IllegalArgumentException) {
                    null
                } catch (_: IllegalStateException) {
                    null
                }
            MediaVolume(
                name = name,
                description =
                    volume?.getDescription(context)
                        ?: if (name == MediaStore.VOLUME_EXTERNAL_PRIMARY) "Internal storage"
                        else "Storage $name",
                removable = volume?.isRemovable ?: (name != MediaStore.VOLUME_EXTERNAL_PRIMARY),
            )
        }
    }
}
