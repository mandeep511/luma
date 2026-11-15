package app.luma.core.imageloading

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream

/**
 * Size-bounded on-disk cache of encoded thumbnails, one file per (key, size bucket). Files are
 * written to a temp name and renamed, so a killed process never leaves a torn entry. The LRU index
 * lives in memory and is rebuilt from file modification times by [warmUp] (no journal to replay or
 * corrupt). All methods block: call them from IO threads only.
 *
 * Revocation and edits never need a purge: the key includes the item revision, so stale entries
 * just stop being requested and age out.
 */
class ThumbnailDiskCache(private val directory: File, private val maxBytes: Long) {
    private val index = LinkedHashMap<String, Long>(1024, 0.75f, true)
    private var size = 0L
    @Volatile private var loaded = false

    /**
     * Builds the LRU index from the directory. Call once on a background thread at startup (the
     * pipeline does, on its writer). The directory walk and file stats happen outside the lock;
     * until it finishes, [lookup] answers from the file system instead of waiting.
     */
    fun warmUp() {
        if (loaded) return
        directory.mkdirs()
        val files = directory.listFiles().orEmpty()
        // One stat per file (sorting by File::lastModified would stat on every comparison).
        val entries = ArrayList<Triple<String, Long, Long>>(files.size)
        val stale = ArrayList<File>()
        for (f in files) {
            if (f.name.endsWith(".tmp")) stale += f
            else entries += Triple(f.name, f.lastModified(), f.length())
        }
        entries.sortBy { it.second }
        stale.forEach(File::delete)
        val evicted =
            synchronized(this) {
                if (loaded) return
                for ((name, _, length) in entries) {
                    // Entries written since startup are already indexed (and newer).
                    if (index.containsKey(name)) continue
                    index[name] = length
                    size += length
                }
                loaded = true
                trimLocked()
            }
        evicted.forEach(File::delete)
    }

    /** The cached file for [name], or null. Decode it directly (no intermediate byte copy). */
    fun lookup(name: String): File? {
        if (!loaded) return File(directory, name).takeIf { it.isFile }
        return synchronized(this) { if (index[name] == null) null else File(directory, name) }
    }

    /** Drops an entry whose file turned out unreadable or corrupt. */
    fun invalidate(name: String) {
        synchronized(this) { forget(name) }
        File(directory, name).delete()
    }

    /**
     * Writes an entry by streaming [encode] into a temp file, renames it into place, then trims to
     * the budget. Blocking; call from the writer thread.
     */
    fun write(name: String, encode: (OutputStream) -> Unit) {
        directory.mkdirs()
        val tmp = File(directory, "$name.tmp")
        val target = File(directory, name)
        val length =
            try {
                BufferedOutputStream(FileOutputStream(tmp), 32 * 1024).use(encode)
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    return
                }
                target.length()
            } catch (_: IOException) {
                tmp.delete()
                return
            }
        val evicted =
            synchronized(this) {
                index.put(name, length)?.let { size -= it }
                size += length
                if (loaded) trimLocked() else emptyList()
            }
        evicted.forEach(File::delete)
    }

    fun write(name: String, bytes: ByteArray) = write(name) { it.write(bytes) }

    fun clear() {
        synchronized(this) {
            index.clear()
            size = 0
        }
        directory.listFiles()?.forEach { it.delete() }
    }

    /** Indexed bytes (builds the index if needed). */
    val sizeBytes: Long
        get() {
            warmUp()
            return synchronized(this) { size }
        }

    /** Removes eldest entries over budget from the index; returns their files to delete. */
    private fun trimLocked(): List<File> {
        if (size <= maxBytes) return emptyList()
        val out = ArrayList<File>()
        val it = index.entries.iterator()
        while (size > maxBytes && it.hasNext()) {
            val eldest = it.next()
            out += File(directory, eldest.key)
            size -= eldest.value
            it.remove()
        }
        return out
    }

    private fun forget(name: String) {
        index.remove(name)?.let { size -= it }
    }

    companion object {
        /**
         * Bumped when the stored bitmap's shape or pixel meaning changes. v2 keeps the whole frame
         * (aspect ratio preserved; v1 entries were centre-cropped squares). v3 retires
         * provider-mirrored photo thumbnails and writes ImageDecoder output instead. A new tag
         * simply stops looking old entries up, so they age out of the LRU rather than being served.
         */
        private const val FORMAT = 3

        /** Stable file name for a key at a size bucket (64-bit mix, hex). */
        fun nameFor(key: ThumbnailKey, sizePx: Int): String {
            var h = 0x9E3779B97F4A7C15uL.toLong()
            fun mix(v: Long) {
                h = (h xor v) * -0x40a7b892e31b1a47L
                h = h xor (h ushr 29)
            }
            mix(key.mediaId.value)
            mix(key.revision)
            mix(key.rotationDegrees.toLong())
            mix(key.recipeHash)
            if (key.secure) mix(0x5EC0L)
            mix(sizePx.toLong())
            mix(FORMAT.toLong())
            return java.lang.Long.toHexString(h) + "_" + sizePx + "_f" + FORMAT
        }
    }
}
