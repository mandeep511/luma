package app.luma.feature.viewer.text

import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.NormPoint
import app.luma.feature.viewer.details.TextLine
import app.luma.feature.viewer.details.ocrTextFacts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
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

/**
 * What is stored for the settled photo, loaded once per revision. The gesture and the accessibility
 * layer are only offered when this is [Ready]: a photo without boxes has no hidden interactive
 * layer, and no affordance pretends a read exists.
 */
sealed interface TextPresence {
    data object Unknown : TextPresence

    data class Unavailable(val reason: TextFailure) : TextPresence

    data class Ready(
        val itemId: MediaId,
        val revision: Long,
        val lines: List<TextLine>,
        val words: List<LineWords>,
    ) : TextPresence
}

sealed interface TextUi {
    data object Idle : TextUi

    data object Loading : TextUi

    data class Lines(
        val itemId: MediaId,
        val revision: Long,
        val lines: List<TextLine>,
        val words: List<LineWords>,
        val blocks: TextBlocks,
        val selection: TextSelection,
    ) : TextUi {
        val selectedLines: IntRange
            get() = selection.lineRange(blocks)

        /** The exact committed characters the Copy action writes, and TalkBack reads. */
        val selectedText: String
            get() = selection.selectedText(lines, words, blocks)

        val spans: List<TextSpan>
            get() = selection.spans(lines, words, blocks)
    }

    data class Unavailable(val reason: TextFailure) : TextUi
}

/**
 * Word → line → block selection over the committed OCR boxes.
 *
 * The controller never runs OCR. It reads the stored row only (one indexed query per revision),
 * measures word spans once off the main thread, and keeps one immutable selection range. It owns no
 * pixel geometry: boxes are mapped through the live fit/zoom transform by the overlay, so rotation,
 * pinch and pan cannot drift them.
 */
class TextSelectionController(private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow<TextUi>(TextUi.Idle)
    val state: StateFlow<TextUi> = mutable.asStateFlow()

    private val presenceFlow = MutableStateFlow<TextPresence>(TextPresence.Unknown)
    val presence: StateFlow<TextPresence> = presenceFlow.asStateFlow()

    /** Fired once when a selection is made or widened; the viewer maps it to the cutout's tick. */
    var onSelect: (() -> Unit)? = null

    private class Loaded(
        val itemId: MediaId,
        val revision: Long,
        val lines: List<TextLine>,
        val words: List<LineWords>,
        val blocks: TextBlocks,
    )

    /** Distinguishes an emitted null (no read) from a timeout, which are both null otherwise. */
    private class Holder<T>(val value: T)

    private sealed interface Read {
        data class Ready(val loaded: Loaded) : Read

        data class Unavailable(val reason: TextFailure) : Read
    }

    private var loaded: Loaded? = null
    private var loadJob: Job? = null
    private var gestureJob: Job? = null
    private var loadKey: Pair<Long, Long>? = null

    /** Follows the settled photo: presence only, no overlay. */
    fun follow(item: MediaItem, source: ViewerTextSource?) {
        if (source == null) {
            release()
            return
        }
        if (item.kind == MediaKind.Video) {
            loadJob?.cancel()
            loadJob = null
            loadKey = null
            loaded = null
            presenceFlow.value = TextPresence.Unavailable(TextFailure.Video)
            return
        }
        loadedFor(item)?.let {
            publish(it)
            return
        }
        val key = item.id.value to item.revision
        if (loadKey == key && loadJob?.isActive == true) return
        gestureJob?.cancel()
        loadJob?.cancel()
        loadKey = key
        loaded = null
        presenceFlow.value = TextPresence.Unknown
        loadJob = scope.launch {
            source
                .observe(item)
                .catch { emit(null) }
                .collect { facts ->
                    if (loadKey != key) return@collect
                    when (
                        val result =
                            facts?.let { decode(item, it) } ?: Read.Unavailable(TextFailure.NotRead)
                    ) {
                        is Read.Ready -> {
                            loaded = result.loaded
                            publish(result.loaded)
                        }
                        is Read.Unavailable -> {
                            loaded = null
                            presenceFlow.value = TextPresence.Unavailable(result.reason)
                        }
                    }
                }
        }
    }

    /** Details › Text › Select text or More › Select text: everything found, at line level. */
    fun open(item: MediaItem, source: ViewerTextSource?) {
        if (item.kind == MediaKind.Video) {
            mutable.value = TextUi.Unavailable(TextFailure.Video)
            return
        }
        if (source == null) {
            mutable.value = TextUi.Unavailable(TextFailure.NotRead)
            return
        }
        start(item, source, open = true)
    }

    /**
     * A long-press at [point]: true when it landed on text and selected it. A line with word
     * geometry selects the word under the finger; a row read before word geometry existed selects
     * the whole line, honestly, instead of guessing words. False falls through to the cutout.
     */
    fun beginAt(item: MediaItem, point: NormPoint): Boolean {
        val ready = loadedFor(item) ?: return false
        val hit =
            TextGeometry.hit(ready.lines, ready.words, point.x, point.y, strict = true)
                ?: return false
        val selection =
            when (hit) {
                is TextHit.Word -> TextSelection.word(hit.ref)
                is TextHit.Line ->
                    TextSelection(TextUnit.Line, WordRef(hit.line, 0), WordRef(hit.line, 0))
            }
        mutable.value =
            TextUi.Lines(
                itemId = ready.itemId,
                revision = ready.revision,
                lines = ready.lines,
                words = ready.words,
                blocks = ready.blocks,
                selection = selection,
            )
        onSelect?.invoke()
        return true
    }

    /** Resolve an unread photo on demand, then hand a non-text press to cutout. */
    fun resolveLongPress(
        item: MediaItem,
        point: NormPoint,
        source: ViewerTextSource?,
        onSubject: () -> Unit,
    ) {
        gestureJob?.cancel()
        if (beginAt(item, point)) return
        if (isActive()) {
            close()
            return
        }
        if (
            source == null ||
                item.kind == MediaKind.Video ||
                loadedFor(item) != null ||
                presenceFlow.value == TextPresence.Unavailable(TextFailure.NoText)
        ) {
            onSubject()
            return
        }
        val key = item.id.value to item.revision
        gestureJob = scope.launch {
            val facts =
                try {
                    withTimeoutOrNull(3_000) { source.readNow(item) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            if (loadKey != key) return@launch
            val result = facts?.let { decode(item, it) }
            if (result is Read.Ready && loadedFor(item) == null) {
                loaded = result.loaded
                publish(result.loaded)
            } else if (result == Read.Unavailable(TextFailure.NoText) && loadedFor(item) == null) {
                presenceFlow.value = TextPresence.Unavailable(TextFailure.NoText)
            }
            if (!beginAt(item, point)) onSubject()
        }
    }

    /**
     * Extends the moving end by word while the finger is still down. Cheap when it does not move.
     */
    fun extendTo(point: NormPoint) {
        val ui = mutable.value as? TextUi.Lines ?: return
        val ready = loaded ?: return
        if (ready.itemId != ui.itemId || ready.revision != ui.revision) return
        val ref = TextGeometry.refAt(ready.lines, ready.words, point.x, point.y) ?: return
        if (ref == ui.selection.focus) return
        mutable.value = ui.copy(selection = ui.selection.copy(focus = ref))
    }

    /**
     * A tap while the overlay is up: inside the selection holds it (so the photo can be inspected
     * without losing the words); anywhere else dismisses. Always consumed so a dismiss never
     * toggles chrome. A double-tap is what widens, in [widen].
     */
    fun tap(point: NormPoint): Boolean {
        val ui = mutable.value as? TextUi.Lines ?: return false
        val ready = loaded ?: return false
        if (ready.itemId != ui.itemId || ready.revision != ui.revision) {
            close()
            return true
        }
        val ref = TextGeometry.hit(ready.lines, ready.words, point.x, point.y, strict = true)
        if (ref != null) {
            val inside =
                when (ref) {
                    is TextHit.Word -> ui.selection.contains(ref.ref, ready.blocks)
                    is TextHit.Line -> ref.line in ui.selection.lineRange(ready.blocks)
                }
            if (inside) return true
        }
        close()
        return true
    }

    /** Handle drag: moves one end of the range to the word under the finger. */
    fun dragHandle(start: Boolean, point: NormPoint) {
        val ui = mutable.value as? TextUi.Lines ?: return
        val ready = loaded ?: return
        if (ready.itemId != ui.itemId || ready.revision != ui.revision) return
        val ref = TextGeometry.refAt(ready.lines, ready.words, point.x, point.y) ?: return
        val selection =
            if (start) ui.selection.copy(anchor = ref) else ui.selection.copy(focus = ref)
        if (selection == ui.selection) return
        mutable.value = ui.copy(selection = selection)
    }

    /** One step up: word → line → paragraph. Returns false at the top. */
    fun widen(): Boolean {
        val ui = mutable.value as? TextUi.Lines ?: return false
        val next =
            when (ui.selection.unit) {
                TextUnit.Word -> TextUnit.Line
                TextUnit.Line -> TextUnit.Block
                TextUnit.Block -> return false
            }
        mutable.value = ui.copy(selection = ui.selection.copy(unit = next))
        onSelect?.invoke()
        return true
    }

    fun selectAll() {
        val ui = mutable.value as? TextUi.Lines ?: return
        mutable.value = ui.copy(selection = TextSelection.all(ui.lines))
    }

    /**
     * Screen-reader line stepping: moves a one-line selection up or down and drops word granularity
     * (a whole line is what TalkBack can read and hand to Copy).
     */
    fun stepLine(delta: Int): Boolean {
        val ui = mutable.value as? TextUi.Lines ?: return false
        val ready = loaded ?: return false
        if (ready.itemId != ui.itemId || ready.revision != ui.revision) return false
        if (ui.lines.isEmpty()) return false
        val from = ui.selection.end.line
        val to = (from + delta).coerceIn(0, ui.lines.lastIndex)
        if (to == from) return false
        mutable.value =
            ui.copy(selection = TextSelection(TextUnit.Line, WordRef(to, 0), WordRef(to, 0)))
        return true
    }

    /** The query for "Search inside Luma": selected text, capped so the route key stays small. */
    fun query(): String = copyText().take(MAX_QUERY_CHARS).trim()

    /** Copy is the full selected text; only the search route is capped. */
    fun copyText(): String = (mutable.value as? TextUi.Lines)?.selectedText.orEmpty()

    fun lineCount(): Int = (mutable.value as? TextUi.Lines)?.selectedLines?.count() ?: 0

    /**
     * True when the copied text holds something that looks like a card number, email or phone. The
     * clip is marked sensitive so a clipboard preview can mask it; this is a hint, not a promise
     * that the rest is safe.
     */
    fun isSensitive(): Boolean = ocrTextFacts(copyText())?.sensitive != null

    fun isActive(): Boolean = mutable.value is TextUi.Lines

    /** True when [point] lands on a word (or legacy line) that is part of the live selection. */
    fun isInside(point: NormPoint): Boolean {
        val ui = mutable.value as? TextUi.Lines ?: return false
        val ready = loaded ?: return false
        if (ready.itemId != ui.itemId || ready.revision != ui.revision) return false
        val hit =
            TextGeometry.hit(ready.lines, ready.words, point.x, point.y, strict = true)
                ?: return false
        return when (hit) {
            is TextHit.Word -> ui.selection.contains(hit.ref, ready.blocks)
            is TextHit.Line -> hit.line in ui.selection.lineRange(ready.blocks)
        }
    }

    fun close() {
        gestureJob?.cancel()
        mutable.value = TextUi.Idle
    }

    /** The viewer entry is gone: drop the read and its geometry. */
    fun release() {
        gestureJob?.cancel()
        loadJob?.cancel()
        loadJob = null
        loadKey = null
        loaded = null
        mutable.value = TextUi.Idle
        presenceFlow.value = TextPresence.Unknown
    }

    private fun start(item: MediaItem, source: ViewerTextSource, open: Boolean) {
        if (item.kind == MediaKind.Video) {
            if (open) mutable.value = TextUi.Unavailable(TextFailure.Video)
            presenceFlow.value = TextPresence.Unavailable(TextFailure.Video)
            return
        }
        loadedFor(item)?.let {
            publish(it)
            if (open) mutable.value = linesUi(it, TextSelection.all(it.lines))
            return
        }
        loadJob?.cancel()
        val key = item.id.value to item.revision
        loadKey = key
        if (open) mutable.value = TextUi.Loading
        presenceFlow.value = TextPresence.Unknown
        loadJob = scope.launch {
            when (val result = read(item, source)) {
                is Read.Ready -> {
                    if (loadKey != key) return@launch
                    loaded = result.loaded
                    publish(result.loaded)
                    if (open)
                        mutable.value =
                            linesUi(result.loaded, TextSelection.all(result.loaded.lines))
                }
                is Read.Unavailable -> {
                    if (loadKey != key) return@launch
                    loaded = null
                    presenceFlow.value = TextPresence.Unavailable(result.reason)
                    if (open) mutable.value = TextUi.Unavailable(result.reason)
                }
            }
        }
    }

    private suspend fun read(item: MediaItem, source: ViewerTextSource): Read {
        val outcome =
            try {
                // The holder distinguishes "the flow emitted no row" (NotRead) from "the read did
                // not finish in time" (Failed); both are null on the wire otherwise.
                withTimeoutOrNull(OPEN_TIMEOUT_MS) { Holder(source.observe(item).first()) }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                return Read.Unavailable(TextFailure.Failed)
            }
        val facts =
            outcome?.value
                ?: return Read.Unavailable(
                    if (outcome == null) TextFailure.Failed else TextFailure.NotRead
                )
        return decode(item, facts)
    }

    private fun decode(item: MediaItem, facts: app.luma.core.model.CommittedText): Read {
        val text = facts.text
        val lines =
            facts.lines
                .filter { it.text.isNotBlank() }
                .map {
                    TextLine(
                        text = it.text,
                        left = it.box.left,
                        top = it.box.top,
                        right = it.box.right,
                        bottom = it.box.bottom,
                        confidence = it.confidence,
                        words =
                            it.words.map { word ->
                                app.luma.feature.viewer.details.TextWordBox(
                                    start = word.start,
                                    end = word.end,
                                    left = word.box.left,
                                    top = word.box.top,
                                    right = word.box.right,
                                    bottom = word.box.bottom,
                                    confidence = word.confidence,
                                )
                            },
                    )
                }
        if (lines.isEmpty()) {
            return Read.Unavailable(
                if (text.isNullOrBlank()) TextFailure.NoText else TextFailure.NoBoxes
            )
        }
        val words = lines.mapIndexed { i, line -> TextGeometry.layout(line, i) }
        return Read.Ready(
            Loaded(
                itemId = item.id,
                revision = item.revision,
                lines = lines,
                words = words,
                blocks = TextBlocks.of(lines),
            )
        )
    }

    private fun loadedFor(item: MediaItem): Loaded? = loaded?.takeIf {
        it.itemId == item.id && it.revision == item.revision
    }

    private fun publish(ready: Loaded) {
        presenceFlow.value =
            TextPresence.Ready(
                itemId = ready.itemId,
                revision = ready.revision,
                lines = ready.lines,
                words = ready.words,
            )
    }

    private fun linesUi(ready: Loaded, selection: TextSelection): TextUi.Lines =
        TextUi.Lines(
            itemId = ready.itemId,
            revision = ready.revision,
            lines = ready.lines,
            words = ready.words,
            blocks = ready.blocks,
            selection = selection,
        )

    private companion object {
        const val OPEN_TIMEOUT_MS = 5_000L
        const val MAX_QUERY_CHARS = 400
    }
}
