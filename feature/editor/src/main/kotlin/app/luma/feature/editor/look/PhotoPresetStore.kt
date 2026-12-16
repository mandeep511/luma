package app.luma.feature.editor.look

import app.luma.feature.editor.EditorSession
import app.luma.feature.editor.recipe.Adjustments
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val MaxPhotoPresets = 24

@Serializable
internal data class PhotoPreset(val name: String, val values: Adjustments) {
    init {
        require(name == name.trim() && name.isNotEmpty() && name.length <= 32)
        require(name.none { it.isISOControl() } && !values.isNeutral)
    }

    fun applyTo(session: EditorSession) {
        session.comparing = false
        session.applyAdjustments(values)
    }
}

/** Serialize read-modify-write across editor windows. Never replace an unreadable collection. */
internal class PhotoPresetStore(private val directory: () -> File) {
    suspend fun read() = update { it }

    suspend fun save(preset: PhotoPreset) = update { listOf(preset) + it }

    suspend fun delete(preset: PhotoPreset) = update { it - preset }

    private suspend fun update(change: (List<PhotoPreset>) -> List<PhotoPreset>) =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val file = File(directory(), "photo-presets-v1.json")
                val current = load(file)
                val next = change(current)
                if (next != current) {
                    validate(next)
                    val temp = File(file.parentFile, "${file.name}.tmp")
                    temp.outputStream().use {
                        it.write(Json.encodeToString(next).toByteArray())
                        it.fd.sync()
                    }
                    Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
                }
                next
            }
        }

    private fun load(file: File): List<PhotoPreset> {
        val path = file.toPath()
        val bytes =
            try {
                if (Files.size(path) > 256 * 1024) throw IOException("Preset file too large")
                Files.readAllBytes(path)
            } catch (_: NoSuchFileException) {
                return emptyList()
            }
        return Json.decodeFromString<List<PhotoPreset>>(bytes.decodeToString()).also(::validate)
    }

    private fun validate(presets: List<PhotoPreset>) {
        require(presets.size <= MaxPhotoPresets)
        presets.forEachIndexed { index, preset ->
            require(presets.indexOfFirst { it.name.equals(preset.name, true) } == index)
        }
    }

    private companion object {
        val lock = Any()
    }
}
