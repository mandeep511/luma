package app.luma.app.settings

import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.models.PackFile
import app.luma.feature.settings.ai.PackDisk
import java.io.File
import java.security.MessageDigest

/**
 * Disk effects for model packs. Reads only the `.ok` marker for the cheap state (`probe`), hashes
 * only when the user asks to check files, and never touches the network. Paths match
 * [ModelPackManager] on purpose: `<root>/<pack id>/<file name>`, `*.part`, `*.ok`.
 *
 * Updates download into [shadowRoot] (see `ModelDownloadWorker`), so [probe] deliberately reports
 * only the live pack. The old working model stays in place until the shadow copy verifies.
 */
interface ModelPackFiles {
    fun probe(pack: ModelPack): PackDisk

    fun deletePartials(pack: ModelPack)

    /** True only when every live and shadow file for [pack] is gone afterwards. */
    fun delete(pack: ModelPack): Boolean

    /** Re-hashes every pinned live file; true only when all verify. Repairs missing markers. */
    fun verify(pack: ModelPack): Boolean
}

class DiskModelPackFiles(
    private val liveRoot: File,
    private val shadowRoot: File = File(liveRoot.parentFile, liveRoot.name + "-next"),
) : ModelPackFiles {
    // `ModelPackManager.delete` is the one deletion contract shared with the runtime/download path.
    private val manager = ModelPackManager(liveRoot)

    override fun probe(pack: ModelPack): PackDisk {
        val pinned = pack.files.filter { it.pinned }
        var downloaded = 0L
        var ready = pinned.isNotEmpty()
        var update = false
        val unverified = mutableListOf<String>()
        val verifiedFiles = mutableListOf<String>()
        for (artifact in pinned) {
            val file = fileIn(liveRoot, pack, artifact)
            val marker = markerIn(liveRoot, pack, artifact)
            val part = partIn(liveRoot, pack, artifact)
            val verified =
                file.isFile &&
                    marker.isFile &&
                    file.length() == artifact.bytes &&
                    runCatching { marker.readText().trim() }.getOrNull() == artifact.sha256
            if (verified) {
                downloaded += artifact.bytes
                verifiedFiles += artifact.name
                continue
            }
            ready = false
            if (part.isFile) downloaded += part.length().coerceIn(0L, artifact.bytes)
            if (file.isFile) {
                val markerText =
                    if (marker.isFile) {
                        runCatching { marker.readText().trim() }.getOrNull()
                    } else null
                if (!markerText.isNullOrEmpty() && markerText != artifact.sha256) {
                    // A different pinned revision is on this phone. Keep it usable until the
                    // shadow download verifies.
                    update = true
                } else {
                    unverified += artifact.name
                }
            }
        }
        val total = pack.totalBytes
        val expectedNames = pinned.map { it.name }.toSet()
        val staleRevisionMarkers =
            File(liveRoot, pack.id)
                .listFiles()
                ?.any { it.name.endsWith(".ok") && it.name.removeSuffix(".ok") !in expectedNames }
                ?: false
        return PackDisk(
            verified = ready,
            downloadedBytes = downloaded.coerceIn(0L, total),
            totalBytes = total,
            updatePending = (update || staleRevisionMarkers) && !ready,
            unverifiedFiles = unverified.toList(),
            verifiedFiles = verifiedFiles.toList(),
        )
    }

    override fun deletePartials(pack: ModelPack) {
        for (root in roots()) {
            for (artifact in pack.files) partIn(root, pack, artifact).delete()
        }
    }

    override fun delete(pack: ModelPack): Boolean {
        manager.delete(pack)
        File(shadowRoot, pack.id).deleteRecursively()
        return roots().none { File(it, pack.id).exists() }
    }

    override fun verify(pack: ModelPack): Boolean {
        val pinned = pack.files.filter { it.pinned }
        if (pinned.isEmpty()) return false
        var allValid = true
        for (artifact in pinned) {
            val file = fileIn(liveRoot, pack, artifact)
            val marker = markerIn(liveRoot, pack, artifact)
            val valid =
                file.isFile &&
                    file.length() == artifact.bytes &&
                    sha256(file) == artifact.sha256
            if (valid) {
                // Repair: a correct file with a missing/stale marker becomes verified again.
                marker.parentFile?.mkdirs()
                marker.writeText(artifact.sha256)
            } else {
                marker.delete()
                allValid = false
            }
        }
        return allValid
    }

    private fun roots(): List<File> = listOf(liveRoot, shadowRoot)

    private fun fileIn(root: File, pack: ModelPack, f: PackFile) = File(File(root, pack.id), f.name)

    private fun markerIn(root: File, pack: ModelPack, f: PackFile) =
        File(File(root, pack.id), f.name + ".ok")

    private fun partIn(root: File, pack: ModelPack, f: PackFile) =
        File(File(root, pack.id), f.name + ".part")

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                md.update(buffer, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
