package app.luma.core.telemetry.store

/**
 * Privacy scrubbing for crash, ANR and tombstone text (telemetry.md section 7). Exception messages
 * are never written (they routinely contain file paths); stack text keeps class names, method
 * names, file names and line numbers only. Anything path- or URI-like that slips in from a system
 * trace is redacted by regex.
 */
object Scrubber {
    const val MAX_FRAMES = 32
    const val MAX_ARTIFACT_BYTES = 64 * 1024
    const val REDACTED = "<redacted>"

    private val patterns =
        listOf(
            Regex("""content://\S+"""),
            Regex("""file://\S+"""),
            Regex("""/storage/\S*"""),
            Regex("""/sdcard\S*"""),
            Regex("""/mnt/\S*"""),
            Regex("""/data/(?:user|media)/\S*"""),
        )

    /** Redacts storage paths and content URIs. Idempotent. */
    fun redact(text: String): String {
        var out = text
        for (p in patterns) out = p.replace(out, REDACTED)
        return out
    }

    /** Keeps the first [maxFrames] lines after the header lines; drops everything else. */
    fun clip(
        text: String,
        maxFrames: Int = MAX_FRAMES,
        maxBytes: Int = MAX_ARTIFACT_BYTES,
    ): String {
        val lines = text.lineSequence().toList()
        val out = StringBuilder()
        var frames = 0
        for (l in lines) {
            val isFrame = l.trimStart().startsWith("at ") || l.trimStart().startsWith("#")
            if (isFrame && ++frames > maxFrames) continue
            out.append(l).append('\n')
            if (out.length >= maxBytes) break
        }
        return out.toString().take(maxBytes)
    }

    /** Class-name chain plus frames, no messages. */
    fun describe(t: Throwable, maxFrames: Int = MAX_FRAMES): String {
        val sb = StringBuilder()
        var c: Throwable? = t
        var depth = 0
        while (c != null && depth < 8) {
            sb.append(if (depth == 0) "chain=" else " < ").append(c.javaClass.name)
            c = c.cause
            depth++
        }
        sb.append('\n')
        val st = t.stackTrace
        for (i in 0 until minOf(maxFrames, st.size)) {
            val e = st[i]
            sb.append("at ")
                .append(e.className)
                .append('.')
                .append(e.methodName)
                .append('(')
                .append(e.fileName ?: "Unknown")
                .append(':')
                .append(e.lineNumber)
                .append(")\n")
        }
        return sb.toString()
    }
}

/**
 * One scrubbed artifact under `crash/` (last 8, at most 64 KB each, 30 days). The first lines are
 * `key=value` headers (`kind`, `process`, `thread`, `ts`), then the body.
 */
class CrashArtifact(
    val name: String,
    val kind: String,
    val process: String,
    val tsMs: Long,
    val title: String,
    val body: String,
) {
    companion object {
        const val KEEP = 8

        /** `kind` = crash | anr | native_crash. */
        fun format(
            kind: String,
            process: String,
            thread: String,
            tsMs: Long,
            body: String,
        ): String = buildString {
            append("kind=").append(kind).append('\n')
            append("process=").append(process).append('\n')
            append("thread=").append(thread).append('\n')
            append("ts=").append(tsMs).append('\n')
            append(Scrubber.clip(Scrubber.redact(body)))
        }

        fun parse(name: String, text: String): CrashArtifact {
            val headers = HashMap<String, String>()
            val lines = text.lines()
            var i = 0
            while (i < lines.size) {
                val l = lines[i]
                val eq = l.indexOf('=')
                if (eq <= 0 || l.startsWith("at ") || l.startsWith("chain=") || l.startsWith("#"))
                    break
                headers[l.substring(0, eq)] = l.substring(eq + 1)
                i++
            }
            val body = lines.drop(i).joinToString("\n")
            val first =
                body.lines().firstOrNull { it.isNotBlank() }?.removePrefix("chain=").orEmpty()
            return CrashArtifact(
                name = name,
                kind = headers["kind"] ?: "crash",
                process = headers["process"] ?: "ui",
                tsMs = headers["ts"]?.toLongOrNull() ?: 0L,
                title = first.substringBefore(" <").substringAfterLast('.').ifEmpty { first },
                body = body,
            )
        }

        /** Newest first. */
        fun readAll(source: TelemetrySource): List<CrashArtifact> =
            source
                .list(Layout.CRASH_DIR)
                .mapNotNull { n ->
                    source.read("${Layout.CRASH_DIR}/$n")?.let {
                        parse(n, it.toString(Charsets.UTF_8))
                    }
                }
                .sortedByDescending { it.tsMs }
    }
}
