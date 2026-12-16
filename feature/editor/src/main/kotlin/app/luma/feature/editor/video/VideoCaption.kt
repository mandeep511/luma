package app.luma.feature.editor.video

import java.io.InputStream
import kotlinx.serialization.Serializable

/** Source time, inclusive start and exclusive end. Trimming never destroys a cue. */
@Serializable
data class VideoCaption(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val position: TitlePosition = TitlePosition.Lower,
    val fade: Boolean = false,
) {
    init {
        require(text.isNotBlank() && text.length <= MaxLength)
        require(startMs >= 0 && endMs > startMs)
    }

    internal fun opacity(ms: Long): Float {
        if (ms < startMs || ms >= endMs) return 0f
        if (!fade) return 1f
        val ramp = minOf(180L, (endMs - startMs) / 2).coerceAtLeast(1)
        val t = minOf(ms - startMs, endMs - ms).coerceAtMost(ramp).toFloat() / ramp
        return t * t * (3 - 2 * t)
    }

    companion object {
        const val MaxLength = 240
        const val MaxCount = 4096
    }
}

internal fun validCaptionTrack(captions: List<VideoCaption>): Boolean {
    if (captions.size > VideoCaption.MaxCount) return false
    var previousEnd = 0L
    for (caption in captions) {
        if (caption.startMs < previousEnd) return false
        previousEnd = caption.endMs
    }
    return true
}

internal fun List<VideoCaption>.captionAt(ms: Long): VideoCaption? {
    val index = binarySearchBy(ms) { it.startMs }
    val cue = getOrNull(if (index >= 0) index else -index - 2)
    return cue?.takeIf { ms < it.endMs }
}

internal fun captionSourceMs(timeUs: Long, startMs: Long, speed: Float): Long =
    startMs + (timeUs * speed.toDouble() / 1000).toLong()

internal class SubtitleError(message: String) : IllegalArgumentException(message)

private val timing = Regex("""(\d{1,4}):([0-5]\d):([0-5]\d)[,.](\d{3})""")
private val formatting = Regex("""</?(?:b|i|u|font(?:\s+[^>]*)?)>""", RegexOption.IGNORE_CASE)

private fun subtitleTime(value: String): Long {
    val groups = requireNotNull(timing.matchEntire(value.trim())).groupValues
    return groups[1].toLong() * 3600000 +
        groups[2].toLong() * 60000 +
        groups[3].toLong() * 1000 +
        groups[4].toLong()
}

/** Parse a bounded UTF-8 document atomically, preserving line breaks and source times. */
internal fun readSubtitles(stream: InputStream, durationMs: Long): List<VideoCaption> {
    val buffer = ByteArray(1024 * 1024 + 1)
    var size = 0
    while (size < buffer.size) {
        val count = stream.read(buffer, size, buffer.size - size)
        if (count < 0) break
        require(count > 0)
        size += count
    }
    if (size == buffer.size) throw SubtitleError("Choose an SRT file under 1 MB.")
    val lines =
        buffer
            .decodeToString(0, size, throwOnInvalidSequence = true)
            .removePrefix("\uFEFF")
            .lineSequence()
            .iterator()
    val result = mutableListOf<VideoCaption>()
    while (lines.hasNext()) {
        var line = lines.next().trim()
        if (line.isEmpty()) continue
        if (line.all(Char::isDigit)) {
            require(lines.hasNext())
            line = lines.next()
        }
        val times = line.split("-->", limit = 2)
        require(times.size == 2)
        val start = subtitleTime(times.first())
        val end = subtitleTime(times.last())
        require(end > start)
        val text = buildString {
            while (lines.hasNext()) {
                val content = lines.next().trim()
                if (content.isEmpty()) break
                require("-->" !in content)
                if (isNotEmpty()) append('\n')
                append(content)
            }
        }
            .replace(formatting, "")
            .trim()
        if (start >= durationMs) continue
        if (result.size >= VideoCaption.MaxCount) throw SubtitleError("Use up to 4,096 captions.")
        if (text.length > VideoCaption.MaxLength)
            throw SubtitleError("Shorten captions to 240 characters.")
        result.add(VideoCaption(text, start, minOf(end, durationMs)))
    }
    if (result.isEmpty()) throw SubtitleError("No captions fall within this video.")
    result.sortBy { it.startMs }
    if (!validCaptionTrack(result))
        throw SubtitleError("Separate overlapping captions before importing.")
    return result
}
