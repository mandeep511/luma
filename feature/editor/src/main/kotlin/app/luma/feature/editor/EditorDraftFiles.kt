package app.luma.feature.editor

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Private draft replacement must preserve the previous draft if publishing the new one fails. */
internal object EditorDraftFiles {
    fun write(file: File, text: String) {
        Files.createDirectories(file.parentFile!!.toPath())
        val pending = File(file.parentFile, file.name + ".tmp").toPath()
        try {
            Files.write(pending, text.toByteArray(Charsets.UTF_8))
            try {
                Files.move(pending, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(pending, file.toPath(), REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(pending)
        }
    }

    fun remove(file: File) {
        Files.deleteIfExists(file.toPath())
    }
}
