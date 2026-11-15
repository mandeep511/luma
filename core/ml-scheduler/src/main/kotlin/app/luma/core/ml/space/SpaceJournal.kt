package app.luma.core.ml.space

import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Line format for [SpaceRecord]. Deliberately hand-written rather than JSON/serialization: it is
 * five short strings and six numbers, and a corrupt record must fail loudly, not decode to defaults.
 */
public object SpaceRecordCodec {
    private const val VERSION = "v=1"

    public fun encode(record: SpaceRecord): String =
        buildString(160) {
            appendLine(VERSION)
            appendLine("active=${record.active.marker()}")
            appendLine("state=${record.state.name}")
            appendLine("target=${record.target?.marker() ?: NONE}")
            appendLine("migration=${record.migrationId ?: NONE}")
            appendLine("completed=${record.completedBatches}")
            appendLine("total=${record.totalBatches}")
        }

    /**
     * @throws IllegalArgumentException for a malformed record. Callers must fail closed: an
     *   unreadable identity is not permission to adopt a new one.
     */
    public fun decode(text: String): SpaceRecord? {
        if (text.isBlank()) return null
        val fields = HashMap<String, String>()
        for (line in text.lineSequence()) {
            if (line.isBlank()) continue
            val eq = line.indexOf('=')
            require(eq > 0) { "malformed space record line" }
            fields[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
        }
        require(fields["v"] == "1") { "unsupported space record version" }
        val active = requireNotNull(fields["active"]) { "space record missing active" }
        val state =
            SpaceState.entries.firstOrNull { it.name == fields["state"] }
                ?: throw IllegalArgumentException("space record missing state")
        val target = fields["target"]?.takeIf { it != NONE }?.let(VectorSpace::parse)
        val migration = fields["migration"]?.takeIf { it != NONE }
        return SpaceRecord(
            active = VectorSpace.parse(active),
            target = target,
            state = state,
            migrationId = migration,
            completedBatches = requireNotNull(fields["completed"]) { "missing completed" }.toLong(),
            totalBatches = requireNotNull(fields["total"]) { "missing total" }.toLong(),
        )
    }

    private const val NONE = "-"
}

/**
 * File-backed journal: `space.txt` inside [dir], replaced atomically.
 *
 * Both the `:ml` process (writer) and the catalog data layer (reader of the publication record) use
 * this path under `noBackupFilesDir`, so the record is the single publication boundary instead of a
 * second IPC surface. Writers must run off the main thread; a read is one small file.
 */
public class FileSpaceJournal(private val dir: File) : SpaceJournal {
    private val file = File(dir, NAME)
    private val tmp = File(dir, "$NAME.tmp")
    private val lock = Any()

    override fun read(): SpaceRecord? {
        synchronized(lock) {
            if (!file.exists()) return null
            val text = file.readText(StandardCharsets.UTF_8)
            val record =
                try {
                    SpaceRecordCodec.decode(text)
                } catch (e: IllegalArgumentException) {
                    throw IllegalStateException(
                        "corrupt space record at ${file.absolutePath}",
                        e,
                    )
                }
            // An existing but empty file is damage (a torn write, a full disk), not a fresh
            // install: only a *missing* file means "no identity yet".
            return record
                ?: throw IllegalStateException("empty space record at ${file.absolutePath}")
        }
    }

    /** Temp file, fsync, atomic move, fsync of the directory entry. Never a partial record. */
    override fun write(record: SpaceRecord) {
        synchronized(lock) {
            dir.mkdirs()
            val bytes = SpaceRecordCodec.encode(record).toByteArray(StandardCharsets.UTF_8)
            RandomAccessFile(tmp, "rw").use { raf ->
                raf.setLength(0)
                raf.write(bytes)
                raf.fd.sync()
            }
            // `File.renameTo` refuses to replace an existing target on Windows; `Files.move` with
            // REPLACE_EXISTING + ATOMIC_MOVE is the same atomic rename on Android/Linux and keeps
            // the record replaceable on every host the tests run on.
            try {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            // The rename is durable once the directory entry is flushed; a crash in the window
            // before that leaves either the old or the new file, never a mix.
            runCatching {
                RandomAccessFile(dir, "r").use { it.fd.sync() }
            }
        }
    }

    public companion object {
        public const val NAME: String = "space.txt"

        /** Subdirectory under `noBackupFilesDir` that holds the record (and its temp sibling). */
        public const val DIRECTORY: String = "space"

        /** The journal for an app's private files root; also readable from the UI process. */
        public fun under(root: File): FileSpaceJournal =
            FileSpaceJournal(File(root, DIRECTORY))
    }
}

/** In-memory journal for tests and single-process hosts without durable storage. */
public class MemorySpaceJournal(private var record: SpaceRecord? = null) : SpaceJournal {
    override fun read(): SpaceRecord? = record

    override fun write(record: SpaceRecord) {
        this.record = record
    }
}
