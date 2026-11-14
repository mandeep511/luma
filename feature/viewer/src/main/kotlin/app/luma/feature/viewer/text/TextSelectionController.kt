package app.luma.feature.viewer.text

import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.feature.viewer.details.TextLine
import app.luma.feature.viewer.details.ViewerDetailsSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class TextFailure {
    /** OCR ran and found nothing. */
    NoText,

    /** OCR has not run for this photo (or its result is stale). */
    NotRead,

    /** OCR text exists but predates stored line boxes. */
    NoBoxes,
    Video,

    /** Not a photo or screenshot surface this overlay serves. */
    Document,

    /** The photo disappeared or cannot be read. */
    OutOfScope,
    Failed,
}

sealed interface TextUi {
    data object Idle : TextUi

    data object Loading : TextUi

    data class Lines(
        val itemId: MediaId,
        val revision: Long,
        val lines: List<TextLine>,
        val first: Int,
        val last: Int,
    ) : TextUi {
        val selected: List<TextLine>
            get() =
                if (lines.isEmpty()) emptyList()
                else
                    lines.subList(
                        first.coerceIn(0, lines.size - 1),
                        last.coerceIn(0, lines.size - 1) + 1,
                    )

        val selectedText: String
            get() = selected.joinToString("\n") { it.text }
    }

    data class Unavailable(val reason: TextFailure) : TextUi
}

/**
 * Line-level selection over the committed OCR boxes. The controller reads the same details source
 * the sheet uses, only while the overlay is open, and keeps one immutable selection range. It never
 * calls OCR: if the committed read has no boxes the overlay says so.
 */
class TextSelectionController(private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow<TextUi>(TextUi.Idle)
    val state: StateFlow<TextUi> = mutable.asStateFlow()

    private var job: Job? = null

    fun open(item: MediaItem, source: ViewerDetailsSource) {
        if (item.kind == MediaKind.Video) {
            mutable.value = TextUi.Unavailable(TextFailure.Video)
            return
        }
        job?.cancel()
        mutable.value = TextUi.Loading
        job = scope.launch {
            val details =
                try {
                    withTimeoutOrNull(OPEN_TIMEOUT_MS) {
                        source.observe(item).first { true }
                    }
                } catch (_: Exception) {
                    null
                }
            if (mutable.value !is TextUi.Loading) return@launch
            if (details == null) {
                mutable.value = TextUi.Unavailable(TextFailure.OutOfScope)
                return@launch
            }
            val lines = details.textLines
            when {
                lines.isEmpty() && details.text != null ->
                    mutable.value = TextUi.Unavailable(TextFailure.NoBoxes)
                lines.isEmpty() && details.text == null ->
                    mutable.value = TextUi.Unavailable(TextFailure.NotRead)
                else ->
                    mutable.value =
                        TextUi.Lines(
                            itemId = item.id,
                            revision = item.revision,
                            lines = lines,
                            // A deliberate, useful default: everything found is selected, and
                            // the handles narrow it. The photo never lifts or dims.
                            first = 0,
                            last = lines.size - 1,
                        )
            }
        }
    }

    fun close() {
        job?.cancel()
        job = null
        mutable.value = TextUi.Idle
    }

    /** A tap on a line narrows to that line; a tap inside the current range keeps it. */
    fun tapLine(index: Int) {
        val ui = mutable.value as? TextUi.Lines ?: return
        if (index !in ui.lines.indices) return
        mutable.value = ui.copy(first = index, last = index)
    }

    fun dragStart(index: Int) {
        val ui = mutable.value as? TextUi.Lines ?: return
        val i = index.coerceIn(0, ui.lines.size - 1)
        mutable.value = ui.copy(first = minOf(i, ui.last), last = maxOf(i, ui.last))
    }

    fun dragEnd(index: Int) {
        val ui = mutable.value as? TextUi.Lines ?: return
        val i = index.coerceIn(0, ui.lines.size - 1)
        mutable.value = ui.copy(first = minOf(i, ui.first), last = maxOf(i, ui.first))
    }

    fun selectAll() {
        val ui = mutable.value as? TextUi.Lines ?: return
        mutable.value = ui.copy(first = 0, last = ui.lines.size - 1)
    }

    /** The query for "Search inside Luma": selected lines, capped so the route key stays small. */
    fun query(): String {
        val ui = mutable.value as? TextUi.Lines ?: return ""
        val text = ui.selectedText.ifBlank { ui.lines.joinToString("\n") { it.text } }
        return text.take(MAX_QUERY_CHARS).trim()
    }

    /** Copy is the full selected text; only the search route is capped. */
    fun copyText(): String {
        val ui = mutable.value as? TextUi.Lines ?: return ""
        return ui.selectedText.ifBlank { ui.lines.joinToString("\n") { it.text } }
    }

    private companion object {
        const val OPEN_TIMEOUT_MS = 5_000L
        const val MAX_QUERY_CHARS = 400
    }
}
