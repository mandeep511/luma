package app.luma.core.media

/**
 * Relative-path helpers shared by sync, folders and moves. MediaStore reports `RELATIVE_PATH` with
 * a trailing slash (`DCIM/Camera/`); the catalog stores folder paths without it (`DCIM/Camera`).
 * Pure functions, allocation only for the returned string.
 */
object MediaPaths {
    /** `DCIM/Camera/` -> `DCIM/Camera`; blank or `/` -> null (source root has no folder row). */
    fun normalize(relativePath: String?): String? {
        if (relativePath == null) return null
        var end = relativePath.length
        while (end > 0 && relativePath[end - 1] == '/') end--
        var start = 0
        while (start < end && relativePath[start] == '/') start++
        return if (start >= end) null else relativePath.substring(start, end)
    }

    /** MediaStore form, with exactly one trailing slash. */
    fun toMediaStore(folderPath: String): String = normalize(folderPath)?.let { "$it/" } ?: ""

    /** Last segment: `DCIM/Camera` -> `Camera`. */
    fun displayName(folderPath: String): String {
        val i = folderPath.lastIndexOf('/')
        return if (i < 0) folderPath else folderPath.substring(i + 1)
    }

    /** Parent caption: `DCIM/Camera` -> `DCIM`; null at the root. */
    fun parent(folderPath: String): String? {
        val i = folderPath.lastIndexOf('/')
        return if (i <= 0) null else folderPath.substring(0, i)
    }

    /** MediaStore volume from a content URI (`content://media/<volume>/images/media/42`). */
    fun volumeOf(uri: String): String? {
        val prefix = "content://media/"
        if (!uri.startsWith(prefix)) return null
        val end = uri.indexOf('/', prefix.length)
        return if (end < 0) null else uri.substring(prefix.length, end)
    }

    /**
     * A free name in a folder: `IMG_1.jpg` -> `IMG_1 (2).jpg` while [taken] contains the candidate.
     * [taken] holds names compared case-insensitively (lowercased by the caller).
     */
    fun resolveConflict(displayName: String, taken: Set<String>): String {
        if (displayName.lowercase() !in taken) return displayName
        val dot = displayName.lastIndexOf('.')
        val base = if (dot > 0) displayName.substring(0, dot) else displayName
        val ext = if (dot > 0) displayName.substring(dot) else ""
        var n = 2
        while (true) {
            val candidate = "$base ($n)$ext"
            if (candidate.lowercase() !in taken) return candidate
            n++
        }
    }
}
