package app.luma.core.ml

import app.luma.core.ml.models.EmbeddingQualificationStore
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.models.PackFile
import app.luma.core.ml.models.ResolvedBackend
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Temp directories and tiny verified packs for JVM tests.
 *
 * Why not `Files.createTempDirectory(...)` directly: the default JVM temp root is the machine-wide
 * `%TEMP%`, so a test run left `models*`, `acceleration*`, `vec*` and friends behind forever. The
 * Gradle convention plugins now point `java.io.tmpdir` at `build/test-tmp` and clear it around each
 * test task. This helper additionally asks for its root to be deleted on JVM exit; that is best
 * effort (Windows cannot remove a directory while a test still holds a file open), so the build
 * directory remains the real backstop.
 *
 * Never size a fixture from `ModelCatalog`: `RandomAccessFile.setLength` allocates real clusters, so
 * one pinned 388 MB artifact costs the disk 388 MB per test. [artifact] returns a few kilobytes of
 * deterministic bytes with a matching SHA-256 instead.
 */
object TestFs {
    private val root: File by lazy {
        Files.createTempDirectory("luma-test").toFile().also { dir ->
            Runtime.getRuntime().addShutdownHook(Thread { dir.deleteRecursively() })
        }
    }

    fun dir(prefix: String): File = Files.createTempDirectory(root.toPath(), prefix).toFile()

    fun file(prefix: String, suffix: String): File =
        Files.createTempFile(root.toPath(), prefix, suffix).toFile()

    /** Deterministic small artifact whose pinned SHA-256 matches its bytes. */
    fun artifact(name: String = "tiny.bin", size: Int = 4096): PackedArtifact {
        require(size > 0) { "an artifact has bytes" }
        val bytes = ByteArray(size) { (it % 251).toByte() }
        val sha =
            MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
        return PackedArtifact(
            PackFile(name, "https://example.invalid/$name", sha, size.toLong()),
            bytes,
        )
    }

    /** Writes [artifact]'s bytes and the `.ok` marker, i.e. a verified on-disk file. */
    fun verify(packs: ModelPackManager, artifact: PackedArtifact) {
        val file = packs.fileFor(artifact.file)
        file.parentFile?.mkdirs()
        file.writeBytes(artifact.bytes)
        File(file.parentFile, artifact.file.name + ".ok").writeText(artifact.file.sha256)
    }
}

class PackedArtifact(val file: PackFile, val bytes: ByteArray)

/** Test-only qualification: every artifact is treated as already qualified. */
object AllQualified : EmbeddingQualificationStore {
    override fun isQualified(model: File, backend: ResolvedBackend, vision: Boolean) = true

    override fun recordPass(
        model: File,
        backend: ResolvedBackend,
        vision: Boolean,
        fullCosine: Double,
        storedCosine: Double,
    ) = Unit

    override fun recordFailure(model: File, backend: ResolvedBackend, vision: Boolean) = Unit

    override fun hasCurrentPass() = true
}
