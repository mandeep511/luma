package app.luma.core.ml.wire

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.AssetSet
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.api.BulkOrigin
import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.Degradation
import app.luma.core.ml.api.DetectKind
import app.luma.core.ml.api.Detection
import app.luma.core.ml.api.GenRequest
import app.luma.core.ml.api.GenResult
import app.luma.core.ml.api.GenTarget
import app.luma.core.ml.api.GovernorMode
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.Mask
import app.luma.core.ml.api.MlError
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.ModelPresence
import app.luma.core.ml.api.ModelResidency
import app.luma.core.ml.api.Partial
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.Prompt
import app.luma.core.ml.api.Query
import app.luma.core.ml.api.RankedHits
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.api.Scope
import app.luma.core.ml.api.Script
import app.luma.core.ml.api.SegSession
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.TextBlock
import app.luma.core.ml.api.TextLayout
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.api.Vector
import app.luma.core.model.AnalysisCursor
import app.luma.core.model.FaceBox
import app.luma.core.model.FacePage
import app.luma.core.model.FaceRecord
import app.luma.core.model.IndexSpace
import app.luma.core.model.NormBox
import app.luma.core.model.NormRect
import app.luma.core.model.ObjectLabel
import app.luma.core.model.ObjectPage
import app.luma.core.model.ObjectRecord
import app.luma.core.model.OcrLine
import app.luma.core.model.OcrPage
import app.luma.core.model.OcrRecord
import app.luma.core.model.OcrWord
import app.luma.core.model.WaitReason
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Compact, versioned binary codec for the `:ml` boundary (section 12). No reflection, no JSON:
 * fixed tags and little-endian primitives. Large payloads (masks, big scopes, bulk plans) are moved
 * by the transport through SharedMemory; the codec itself is transport-agnostic.
 *
 * Compatibility rule: tags and field order are append-only; bump [VERSION] on any change and the
 * service rejects mismatched clients (both sides ship in one APK, so this only guards against a
 * stale `:ml` process surviving an update).
 */
public object Wire {
    /**
     * One version for the integrated wave: 9 added OCR word boxes (text copy), 10 adds the
     * [Hint.MatteLikely] control value (cutout), 11 adds bounded runtime-ID paging (catalog
     * reconciliation), 12 adds [MlTask.EmbedImage] so image search can encode an example photo the
     * index has not learned yet. A `:ml` process from an older branch is rejected at bind.
     */
    public const val VERSION: Int = 13

    /** At most this many OCR records per page (the ledger reads the same bound). */
    public const val MAX_OCR_RECORDS: Int = 32

    /** At most this many object records per page; one photo can carry up to 80 labels. */
    public const val MAX_OBJECT_RECORDS: Int = 32
    public const val MAX_OBJECT_LABELS: Int = 80

    /** At most this many face records per page; 32 faces per photo, 512-D identities. */
    public const val MAX_FACE_RECORDS: Int = 32
    public const val MAX_FACE_OBSERVATIONS: Int = 32

    /**
     * Defensive bounds for a page from the service: it is the only writer, but a stale or corrupted
     * `:ml` must never make the UI allocate an attacker-sized result. A page also has to fit one
     * Binder reply (<1 MB), so the encode side rejects anything near that.
     */
    private const val MAX_OCR_TEXT_BYTES = 64 * 1024
    private const val MAX_OCR_LINE_BYTES = 1024
    private const val MAX_OCR_LINES = 512
    private const val MAX_OCR_WORDS = 64
    /** Words are optional per line; past this page budget they are omitted, not the page. */
    private const val MAX_OCR_PAGE_WORDS = 20_000
    private const val MAX_OCR_VERSION_BYTES = 128
    private const val MAX_OCR_PAGE_BYTES = 900 * 1024
    private const val MAX_OBJECT_VERSION_BYTES = 128
    private const val MAX_OBJECT_LABEL_BYTES = 64
    private const val MAX_OBJECT_PAGE_BYTES = 900 * 1024
    private const val MAX_FACE_VERSION_BYTES = 128
    private const val MAX_FACE_PAGE_BYTES = 900 * 1024

    public fun encodeImageVectorPage(page: app.luma.core.ml.api.ImageVectorPage): ByteArray =
        WireWriter()
            .apply {
                require(page.records.size <= app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS)
                long(page.cursor.sequence)
                long(page.cursor.asset)
                string(page.model)
                int(page.records.size)
                for (record in page.records) {
                    require(record.vector.size == app.luma.core.ml.api.ImageVectorPage.DIMS)
                    require(record.vector.all { it.isFinite() })
                    long(record.asset.value)
                    long(record.revision)
                    floats(record.vector)
                }
            }
            .toByteArray()

    public fun decodeImageVectorPage(buf: ByteBuffer): app.luma.core.ml.api.ImageVectorPage {
        require(buf.remaining() <= 40_000)
        val rd = WireReader(buf)
        val cursor = app.luma.core.ml.api.ImageVectorCursor(rd.long(), rd.long())
        val model = rd.string(128)
        val count = rd.int()
        require(count in 0..app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS)
        val records =
            List(count) {
                val asset = AssetId(rd.long())
                val revision = rd.long()
                // Check the dimension prefix before allocating an attacker-sized float array.
                require(rd.int() == app.luma.core.ml.api.ImageVectorPage.DIMS)
                val vector = FloatArray(app.luma.core.ml.api.ImageVectorPage.DIMS) { rd.float() }
                require(vector.all { it.isFinite() })
                app.luma.core.ml.api.ImageVectorRecord(asset, revision, vector)
            }
        return app.luma.core.ml.api.ImageVectorPage(cursor, model, records)
    }

    // ------------------------------------------------------------ OCR pages

    /**
     * One bounded OCR page: cursor `(sequence, assetId)`, then per record the asset/revision,
     * producer version, combined text and every line (text, normalized box, confidence, words).
     * Field order is append-only; decode enforces every size bound before allocating.
     */
    public fun encodeOcrPage(page: OcrPage): ByteArray {
        require(page.records.size <= MAX_OCR_RECORDS) { "ocr page too large" }
        val writer = WireWriter(256)
        var wordBudget = MAX_OCR_PAGE_WORDS
        writer.long(page.cursor.sequence)
        writer.long(page.cursor.assetId)
        writer.int(page.records.size)
        for (record in page.records) {
            writer.long(record.assetId)
            writer.long(record.revision)
            writer.string(record.version)
            writer.string(record.text)
            writer.int(record.lines.size)
            for (line in record.lines) {
                writer.string(line.text)
                writer.box(line.box)
                writer.float(line.confidence)
                // Word geometry is optional per line: drop it past the page budget and keep the
                // line. A page must never fail because one photo had a dense paragraph.
                val words = if (line.words.size <= wordBudget) line.words else emptyList()
                wordBudget -= words.size
                writer.int(words.size)
                for (word in words) {
                    writer.int(word.start)
                    writer.int(word.end)
                    writer.box(word.box)
                    writer.float(word.confidence)
                }
            }
        }
        val encoded = writer.toByteArray()
        require(encoded.size <= MAX_OCR_PAGE_BYTES) { "ocr page exceeds one binder reply" }
        return encoded
    }

    public fun decodeOcrPage(buf: ByteBuffer): OcrPage {
        require(buf.remaining() <= MAX_OCR_PAGE_BYTES) { "ocr page too large" }
        val rd = WireReader(buf)
        val cursor = AnalysisCursor(rd.long(), rd.long())
        val count = rd.int()
        require(count in 0..MAX_OCR_RECORDS) { "bad ocr record count" }
        val records =
            List(count) {
                val asset = rd.long()
                val revision = rd.long()
                val version = rd.string(MAX_OCR_VERSION_BYTES)
                val text = rd.string(MAX_OCR_TEXT_BYTES)
                val lines = rd.int()
                require(lines in 0..MAX_OCR_LINES) { "bad ocr line count" }
                val decoded =
                    List(lines) {
                        val lineText = rd.string(MAX_OCR_LINE_BYTES)
                        val box = rd.box()
                        val confidence = rd.float()
                        require(
                            box.left.isFinite() &&
                                box.top.isFinite() &&
                                box.right.isFinite() &&
                                box.bottom.isFinite() &&
                                confidence.isFinite()
                        ) {
                            "non-finite ocr line"
                        }
                        val wordCount = rd.int()
                        require(wordCount in 0..MAX_OCR_WORDS) { "bad ocr word count" }
                        val words =
                            List(wordCount) {
                                val start = rd.int()
                                val end = rd.int()
                                val wordBox = rd.box()
                                val wordConfidence = rd.float()
                                require(start >= 0 && end in start..lineText.length) {
                                    "bad word range"
                                }
                                require(
                                    wordBox.left.isFinite() &&
                                        wordBox.top.isFinite() &&
                                        wordBox.right.isFinite() &&
                                        wordBox.bottom.isFinite() &&
                                        wordConfidence.isFinite()
                                ) {
                                    "non-finite ocr word"
                                }
                                OcrWord(start, end, wordBox, wordConfidence)
                            }
                        OcrLine(lineText, box, confidence, words)
                    }
                OcrRecord(asset, revision, text, decoded, version)
            }
        return OcrPage(cursor, records)
    }

    /**
     * Compact committed object page. Labels are lowercase for deterministic search; the cursor
     * sequence is 0 because the object ledger pages by asset id.
     */
    public fun encodeObjectPage(page: ObjectPage): ByteArray {
        val encoded =
            WireWriter(256)
                .apply {
                    require(page.records.size <= MAX_OBJECT_RECORDS) { "object page too large" }
                    long(page.cursor.sequence)
                    long(page.cursor.assetId)
                    int(page.records.size)
                    for (record in page.records) {
                        long(record.assetId)
                        long(record.revision)
                        string(record.version)
                        int(record.labels.size)
                        for (label in record.labels) {
                            require(label.label.isNotBlank() && label.label.length <= 64) {
                                "bad object label"
                            }
                            require(label.classId in 0 until 80) { "bad object class" }
                            require(label.count > 0 && label.bestScore.isFinite()) {
                                "bad object score"
                            }
                            string(label.label)
                            int(label.classId)
                            int(label.count)
                            float(label.bestScore)
                        }
                    }
                }
                .toByteArray()
        require(encoded.size <= MAX_OBJECT_PAGE_BYTES) { "object page exceeds one binder reply" }
        return encoded
    }

    public fun decodeObjectPage(buf: ByteBuffer): ObjectPage {
        require(buf.remaining() <= MAX_OBJECT_PAGE_BYTES) { "object page too large" }
        val rd = WireReader(buf)
        val cursor = AnalysisCursor(rd.long(), rd.long())
        val count = rd.int()
        require(count in 0..MAX_OBJECT_RECORDS) { "bad object record count" }
        val records =
            List(count) {
                val asset = rd.long()
                val revision = rd.long()
                val version = rd.string(MAX_OBJECT_VERSION_BYTES)
                val labelCount = rd.int()
                require(labelCount in 0..MAX_OBJECT_LABELS) { "bad object label count" }
                val labels =
                    List(labelCount) {
                        val label = rd.string(MAX_OBJECT_LABEL_BYTES)
                        val classId = rd.int()
                        val n = rd.int()
                        val score = rd.float()
                        require(label.isNotBlank() && classId in 0 until 80 && n > 0) {
                            "bad object label"
                        }
                        require(score.isFinite()) { "non-finite object score" }
                        ObjectLabel(label, classId, n, score)
                    }
                ObjectRecord(asset, revision, labels, version)
            }
        return ObjectPage(cursor, records)
    }

    /** Compact committed face page; identities are floats for the catalog clusterer. */
    public fun encodeFacePage(page: FacePage): ByteArray {
        val encoded =
            WireWriter(256)
                .apply {
                    require(page.records.size <= MAX_FACE_RECORDS) { "face page too large" }
                    long(page.cursor.sequence)
                    long(page.cursor.assetId)
                    int(page.records.size)
                    for (record in page.records) {
                        require(record.clusterKeys.size == record.faces.size) {
                            "cluster key count"
                        }
                        long(record.assetId)
                        long(record.revision)
                        string(record.version)
                        int(record.faces.size)
                        for ((i, face) in record.faces.withIndex()) {
                            box(face.box)
                            int(face.landmarks.size)
                            for (v in face.landmarks) float(v)
                            float(face.quality)
                            int(face.sizePx)
                            var flags = 0
                            if (face.frontal) flags = flags or 1
                            if (face.sharp) flags = flags or 2
                            if (face.occluded) flags = flags or 4
                            byte(flags)
                            val embedding = face.embedding
                            if (embedding == null) int(-1)
                            else {
                                require(embedding.size % 4 == 0) { "embedding alignment" }
                                val dims = embedding.size / 4
                                require(dims in 1..512) { "embedding dims" }
                                int(dims)
                                val bb = java.nio.ByteBuffer.wrap(embedding)
                                repeat(dims) { float(bb.float) }
                            }
                            val key = record.clusterKeys[i]
                            bool(key != null)
                            if (key != null) long(key)
                        }
                    }
                }
                .toByteArray()
        require(encoded.size <= MAX_FACE_PAGE_BYTES) { "face page exceeds one binder reply" }
        return encoded
    }

    public fun decodeFacePage(buf: ByteBuffer): FacePage {
        require(buf.remaining() <= MAX_FACE_PAGE_BYTES) { "face page too large" }
        val rd = WireReader(buf)
        val cursor = AnalysisCursor(rd.long(), rd.long())
        val count = rd.int()
        require(count in 0..MAX_FACE_RECORDS) { "bad face record count" }
        val records =
            List(count) {
                val asset = rd.long()
                val revision = rd.long()
                val version = rd.string(MAX_FACE_VERSION_BYTES)
                val faces = rd.int()
                require(faces in 0..MAX_FACE_OBSERVATIONS) { "bad face count" }
                val boxes = ArrayList<FaceBox>(faces)
                val keys = ArrayList<Long?>(faces)
                repeat(faces) {
                    val box = rd.box()
                    val landmarks = rd.int()
                    require(landmarks == 0 || landmarks == 10) { "bad landmark count" }
                    val lm = List(landmarks) { rd.float() }
                    val quality = rd.float()
                    val sizePx = rd.int()
                    val flags = rd.byte().toInt()
                    val dims = rd.int()
                    val embedding =
                        if (dims < 0) null
                        else {
                            require(dims in 1..512) { "bad embedding dims" }
                            val bytes = ByteArray(dims * 4)
                            val bb = java.nio.ByteBuffer.wrap(bytes)
                            repeat(dims) { bb.putFloat(rd.float()) }
                            bytes
                        }
                    val hasKey = rd.bool()
                    val key = if (hasKey) rd.long() else null
                    boxes +=
                        FaceBox(
                            box = box,
                            landmarks = lm,
                            quality = quality,
                            sizePx = sizePx,
                            frontal = flags and 1 != 0,
                            sharp = flags and 2 != 0,
                            occluded = flags and 4 != 0,
                            embedding = embedding,
                        )
                    keys += key
                }
                FaceRecord(asset, revision, boxes, keys, version)
            }
        return FacePage(cursor, records)
    }

    // ------------------------------------------------------------ request envelope

    public class Request(
        public val task: MlTask<*>,
        public val priority: Priority,
        public val deadlineNanos: Long,
        public val supersede: SupersessionKey?,
        public val stream: Boolean,
        /** Asset refs for every AssetId in [task], resolved in the UI process. */
        public val refs: List<AssetRef>,
    )

    public fun encodeRequest(r: Request): ByteArray =
        WireWriter()
            .apply {
                int(VERSION)
                task(r.task)
                byte(r.priority.ordinal)
                long(r.deadlineNanos)
                nullableString(r.supersede?.value)
                bool(r.stream)
                int(r.refs.size)
                r.refs.forEach { assetRef(it) }
            }
            .toByteArray()

    public fun decodeRequest(buf: ByteBuffer): Request {
        val rd = WireReader(buf)
        check(rd.int() == VERSION) { "wire version mismatch" }
        val task = rd.task()
        val priority = Priority.entries[rd.byte()]
        val deadline = rd.long()
        val sup = rd.nullableString()?.let { SupersessionKey(it) }
        val stream = rd.bool()
        val refs = List(rd.int()) { rd.assetRef() }
        return Request(task, priority, deadline, sup, stream, refs)
    }

    // ------------------------------------------------------------ results / partials

    public fun encodeResult(r: MlResult<*>): ByteArray =
        WireWriter().apply { result(r) }.toByteArray()

    public fun decodeResult(buf: ByteBuffer): MlResult<Any?> = WireReader(buf).result()

    public fun encodePartial(p: Partial<*>): ByteArray =
        WireWriter()
            .apply {
                when (p) {
                    is Partial.Value -> {
                        byte(0)
                        value(p.value)
                        int(p.stage)
                        bool(p.isFinal)
                        nullableEnum(p.degraded)
                    }
                    is Partial.Unavailable -> {
                        byte(1)
                        byte(p.reason.ordinal)
                    }
                    is Partial.Failed -> {
                        byte(2)
                        error(p.error)
                    }
                }
            }
            .toByteArray()

    public fun decodePartial(buf: ByteBuffer): Partial<Any?> {
        val rd = WireReader(buf)
        return when (rd.byte()) {
            0 -> {
                val v = rd.value()
                val stage = rd.int()
                val fin = rd.bool()
                val deg = rd.nullableEnum(Degradation.entries)
                Partial.Value(v, stage, fin, deg)
            }
            1 -> Partial.Unavailable(UnavailableReason.entries[rd.byte()])
            else -> Partial.Failed(rd.error())
        }
    }

    // ------------------------------------------------------------ control messages

    public fun encodeHint(h: Hint): ByteArray =
        WireWriter()
            .apply {
                when (h) {
                    Hint.SearchLikely -> byte(0)
                    is Hint.ViewerDwell -> {
                        byte(1)
                        long(h.asset.value)
                    }
                    is Hint.EditorLikely -> {
                        byte(2)
                        long(h.asset.value)
                    }
                    Hint.PeopleOpen -> byte(3)
                    Hint.WardrobeBuilder -> byte(4)
                    Hint.MatteLikely -> byte(5)
                }
            }
            .toByteArray()

    public fun decodeHint(buf: ByteBuffer): Hint {
        val rd = WireReader(buf)
        return when (rd.byte()) {
            0 -> Hint.SearchLikely
            1 -> Hint.ViewerDwell(AssetId(rd.long()))
            2 -> Hint.EditorLikely(AssetId(rd.long()))
            3 -> Hint.PeopleOpen
            4 -> Hint.WardrobeBuilder
            else -> Hint.MatteLikely
        }
    }

    public fun encodePlan(p: BulkPlan): ByteArray =
        WireWriter(64 + p.items.size * 96)
            .apply {
                byte(p.origin.ordinal)
                int(p.spaces.size)
                p.spaces.forEach { byte(it.ordinal) }
                int(p.items.size)
                p.items.forEach {
                    assetRef(it.asset)
                    int(it.rank)
                }
            }
            .toByteArray()

    public fun decodePlan(buf: ByteBuffer): BulkPlan {
        val rd = WireReader(buf)
        val origin = BulkOrigin.entries[rd.byte()]
        val spaces = List(rd.int()) { IndexSpace.entries[rd.byte()] }.toSet()
        val items = List(rd.int()) { BulkItem(rd.assetRef(), rd.int()) }
        return BulkPlan(items, spaces, origin)
    }

    public fun encodeSignal(s: UiSignal): ByteArray =
        WireWriter(24)
            .apply {
                when (s) {
                    is UiSignal.TouchDown -> {
                        byte(0)
                        long(s.atNanos)
                    }
                    is UiSignal.TouchUp -> {
                        byte(1)
                        long(s.atNanos)
                    }
                    is UiSignal.ScrollStarted -> {
                        byte(2)
                        long(s.atNanos)
                    }
                    is UiSignal.ScrollSettled -> {
                        byte(3)
                        long(s.atNanos)
                    }
                    is UiSignal.FrameActivity -> {
                        byte(4)
                        long(s.lastFrameNanos)
                    }
                    is UiSignal.FrameOverrun -> {
                        byte(5)
                        long(s.startNanos)
                        long(s.endNanos)
                    }
                    is UiSignal.FrameGpu -> {
                        byte(6)
                        long(s.vsyncPeriodNanos)
                        long(s.lastGpuNanos)
                    }
                    is UiSignal.AppVisible -> {
                        byte(7)
                        bool(s.visible)
                    }
                    is UiSignal.ScreenOn -> {
                        byte(8)
                        bool(s.on)
                    }
                    is UiSignal.ScreenEntered -> {
                        byte(9)
                        string(s.screen)
                    }
                }
            }
            .toByteArray()

    public fun decodeSignal(buf: ByteBuffer): UiSignal {
        val rd = WireReader(buf)
        return when (rd.byte()) {
            0 -> UiSignal.TouchDown(rd.long())
            1 -> UiSignal.TouchUp(rd.long())
            2 -> UiSignal.ScrollStarted(rd.long())
            3 -> UiSignal.ScrollSettled(rd.long())
            4 -> UiSignal.FrameActivity(rd.long())
            5 -> UiSignal.FrameOverrun(rd.long(), rd.long())
            6 -> UiSignal.FrameGpu(rd.long(), rd.long())
            7 -> UiSignal.AppVisible(rd.bool())
            8 -> UiSignal.ScreenOn(rd.bool())
            else -> UiSignal.ScreenEntered(rd.string())
        }
    }

    public fun encodePolicy(p: IndexPolicy): ByteArray =
        WireWriter(16)
            .apply {
                int(p.batteryThresholdPercent)
                bool(p.onlyWhileCharging)
                bool(p.speculationEnabled)
                bool(p.understandingEnabled)
                bool(p.facesEnabled)
                bool(p.backgroundEnabled)
            }
            .toByteArray()

    public fun decodePolicy(buf: ByteBuffer): IndexPolicy {
        val rd = WireReader(buf)
        return IndexPolicy(rd.int(), rd.bool(), rd.bool(), rd.bool(), rd.bool(), rd.bool())
    }

    public fun bulkContext(ordinal: Int): BulkContext = BulkContext.entries[ordinal]

    public fun encodeAssets(ids: List<AssetId>): LongArray = LongArray(ids.size) { ids[it].value }

    public fun decodeAssets(ids: LongArray): List<AssetId> = ids.map { AssetId(it) }

    public fun encodeState(s: RuntimeState): ByteArray =
        WireWriter(256)
            .apply {
                bool(s.connected)
                byte(s.mode.ordinal)
                int(s.quantumCapMillis)
                float(s.thermalHeadroom)
                int(s.batteryPercent)
                bool(s.charging)
                long(s.budgetUsedBytes)
                long(s.budgetBytes)
                int(s.queueDepths.size)
                s.queueDepths.forEach { int(it) }
                int(s.residency.size)
                s.residency.forEach {
                    string(it.slot)
                    byte(it.level.ordinal)
                    long(it.bytes)
                }
                byte(s.bulkPhase.ordinal)
                nullableEnum(s.waitingFor)
                int(s.bulkRemaining)
                float(s.bulkDutyCycle)
                bool(s.firstIndexDone)
                bool(s.finishingNow)
                bool(s.onlyWhileCharging)
                int(s.batteryThresholdPercent)
                bool(s.understandingEnabled)
            }
            .toByteArray()

    public fun decodeState(buf: ByteBuffer): RuntimeState {
        val rd = WireReader(buf)
        return RuntimeState(
            connected = rd.bool(),
            mode = GovernorMode.entries[rd.byte()],
            quantumCapMillis = rd.int(),
            thermalHeadroom = rd.float(),
            batteryPercent = rd.int(),
            charging = rd.bool(),
            budgetUsedBytes = rd.long(),
            budgetBytes = rd.long(),
            queueDepths = List(rd.int()) { rd.int() },
            residency =
                List(rd.int()) {
                    ModelResidency(rd.string(), ResidencyLevel.entries[rd.byte()], rd.long())
                },
            bulkPhase = BulkPhase.entries[rd.byte()],
            waitingFor = rd.nullableEnum(WaitReason.entries),
            bulkRemaining = rd.int(),
            bulkDutyCycle = rd.float(),
            firstIndexDone = rd.bool(),
            finishingNow = rd.bool(),
            onlyWhileCharging = rd.bool(),
            batteryThresholdPercent = rd.int(),
            understandingEnabled = rd.bool(),
        )
    }

    public fun encodeCoverage(c: Coverage): ByteArray =
        WireWriter(32)
            .apply {
                byte(c.space.ordinal)
                int(c.done)
                int(c.total)
                int(c.failed)
                int(c.skipped)
                int(c.pending)
                int(c.skippedForMissingModel)
                byte(c.model.ordinal)
                bool(c.supported)
            }
            .toByteArray()

    public fun decodeCoverage(buf: ByteBuffer): Coverage {
        val rd = WireReader(buf)
        return Coverage(
            IndexSpace.entries[rd.byte()],
            rd.int(),
            rd.int(),
            rd.int(),
            skipped = rd.int(),
            pending = rd.int(),
            skippedForMissingModel = rd.int(),
            model = ModelPresence.entries[rd.byte()],
            supported = rd.bool(),
        )
    }

    /** Every AssetId a task references (the client resolves refs for these). */
    public fun assetsOf(task: MlTask<*>): List<AssetId> =
        when (task) {
            is MlTask.EmbedText -> emptyList()
            is MlTask.EmbedImage -> listOf(task.asset)
            is MlTask.Search ->
                when (val q = task.query) {
                    is Query.Image -> listOf(q.asset)
                    else -> emptyList()
                }
            is MlTask.Similar -> listOf(task.asset)
            is MlTask.Detect -> listOf(task.asset)
            is MlTask.SegmentPrepare -> listOf(task.asset)
            is MlTask.SegmentPoint -> listOf(task.session.asset)
            is MlTask.Ocr -> listOf(task.asset)
            is MlTask.Generate -> emptyList()
            is MlTask.SubjectMatte -> listOf(task.asset)
        }
}

// ---------------------------------------------------------------- writer / reader

internal class WireWriter(initial: Int = 128) {
    private var buf: ByteBuffer = ByteBuffer.allocate(initial).order(ByteOrder.LITTLE_ENDIAN)

    private fun ensure(n: Int) {
        if (buf.remaining() >= n) return
        val next =
            ByteBuffer.allocate(maxOf(buf.capacity() * 2, buf.position() + n))
                .order(ByteOrder.LITTLE_ENDIAN)
        buf.flip()
        next.put(buf)
        buf = next
    }

    fun byte(v: Int) {
        ensure(1)
        buf.put(v.toByte())
    }

    fun bool(v: Boolean) = byte(if (v) 1 else 0)

    fun int(v: Int) {
        ensure(4)
        buf.putInt(v)
    }

    fun long(v: Long) {
        ensure(8)
        buf.putLong(v)
    }

    fun float(v: Float) {
        ensure(4)
        buf.putFloat(v)
    }

    fun string(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        int(b.size)
        ensure(b.size)
        buf.put(b)
    }

    fun nullableString(s: String?) {
        bool(s != null)
        if (s != null) string(s)
    }

    fun <E : Enum<E>> nullableEnum(e: E?) = byte(e?.ordinal ?: 255)

    fun bytes(src: ByteBuffer) {
        val dup = src.duplicate()
        int(dup.remaining())
        ensure(dup.remaining())
        buf.put(dup)
    }

    fun floats(a: FloatArray) {
        int(a.size)
        ensure(a.size * 4)
        for (f in a) buf.putFloat(f)
    }

    fun longs(a: LongArray) {
        int(a.size)
        ensure(a.size * 8)
        for (l in a) buf.putLong(l)
    }

    fun box(b: NormBox) {
        float(b.left)
        float(b.top)
        float(b.right)
        float(b.bottom)
    }

    fun rect(r: NormRect?) {
        bool(r != null)
        if (r != null) {
            float(r.cx)
            float(r.cy)
            float(r.w)
            float(r.h)
        }
    }

    fun assetSet(s: AssetSet?) {
        bool(s != null)
        if (s != null) longs(s.toLongArray())
    }

    fun scope(s: Scope) {
        assetSet(s.allow)
        assetSet(s.deny)
    }

    fun assetRef(r: AssetRef) {
        long(r.id.value)
        string(r.uri)
        long(r.revision)
        long(r.sizeBytes)
        long(r.modifiedMillis)
        int(r.orientationDegrees)
        nullableString(r.mimeType)
        nullableString(r.thumbnailPath)
        bool(r.isScreenshot)
        int(r.width)
        int(r.height)
        bool(r.likelyText)
    }

    fun session(s: SegSession) {
        long(s.id)
        long(s.asset.value)
        long(s.revision)
        int(s.width)
        int(s.height)
    }

    fun task(t: MlTask<*>) {
        when (t) {
            is MlTask.EmbedText -> {
                byte(0)
                string(t.text)
                int(t.dims)
            }
            is MlTask.EmbedImage -> {
                byte(9)
                long(t.asset.value)
                rect(t.region)
                int(t.dims)
            }
            is MlTask.Search -> {
                byte(1)
                when (val q = t.query) {
                    is Query.Text -> {
                        byte(0)
                        string(q.text)
                    }
                    is Query.Image -> {
                        byte(1)
                        long(q.asset.value)
                        rect(q.region)
                    }
                    is Query.Embedding -> {
                        byte(2)
                        floats(q.vector.toFloatArray())
                    }
                }
                scope(t.scope)
                int(t.k)
            }
            is MlTask.Similar -> {
                byte(2)
                long(t.asset.value)
                rect(t.region)
                scope(t.scope)
            }
            is MlTask.Detect -> {
                byte(3)
                long(t.asset.value)
                byte(t.kind.ordinal)
            }
            is MlTask.SegmentPrepare -> {
                byte(4)
                long(t.asset.value)
            }
            is MlTask.SegmentPoint -> {
                byte(5)
                session(t.session)
                int(t.prompts.size)
                for (p in t.prompts) {
                    when (p) {
                        is Prompt.Point -> {
                            byte(0)
                            float(p.x)
                            float(p.y)
                            bool(p.positive)
                        }
                        is Prompt.Box -> {
                            byte(1)
                            box(p.box)
                        }
                    }
                }
            }
            is MlTask.Ocr -> {
                byte(6)
                long(t.asset.value)
                int(t.scripts.size)
                t.scripts.forEach { byte(it.ordinal) }
            }
            is MlTask.Generate -> {
                byte(7)
                string(t.request.prompt)
                int(t.request.inputPaths.size)
                t.request.inputPaths.forEach { string(it) }
                int(t.request.width)
                int(t.request.height)
                bool(t.request.seed != null)
                long(t.request.seed ?: 0L)
                byte(t.target.ordinal)
            }
            is MlTask.SubjectMatte -> {
                byte(8)
                long(t.asset.value)
                rect(t.region)
            }
        }
    }

    fun error(e: MlError) {
        byte(e.code.ordinal)
        nullableString(e.message)
    }

    fun result(r: MlResult<*>) {
        when (r) {
            is MlResult.Ok -> {
                byte(0)
                value(r.value)
                nullableEnum(r.degraded)
            }
            is MlResult.Unavailable -> {
                byte(1)
                byte(r.reason.ordinal)
            }
            is MlResult.Failed -> {
                byte(2)
                error(r.error)
            }
        }
    }

    fun value(v: Any?) {
        when (v) {
            is Vector -> {
                byte(1)
                floats(v.toFloatArray())
            }
            is RankedHits -> {
                byte(2)
                longs(v.idsCopy())
                floats(v.scoresCopy())
            }
            is List<*> -> {
                byte(3)
                int(v.size)
                for (d in v) {
                    d as Detection
                    box(d.box)
                    string(d.label)
                    int(d.classId)
                    float(d.score)
                    floats(d.landmarks.toFloatArray())
                }
            }
            is SegSession -> {
                byte(4)
                session(v)
            }
            is Mask -> {
                byte(5)
                int(v.width)
                int(v.height)
                float(v.score)
                bool(v.lowRes)
                bytes(v.alpha)
            }
            is TextLayout -> {
                byte(6)
                bool(v.complete)
                int(v.blocks.size)
                for (b in v.blocks) {
                    string(b.text)
                    box(b.box)
                    float(b.confidence)
                }
            }
            is GenResult -> {
                byte(7)
                string(v.outputPath)
                int(v.width)
                int(v.height)
            }
            else -> byte(0)
        }
    }

    fun toByteArray(): ByteArray {
        val out = ByteArray(buf.position())
        buf.flip()
        buf.get(out)
        return out
    }
}

internal class WireReader(src: ByteBuffer) {
    private val buf: ByteBuffer = src.duplicate().order(ByteOrder.LITTLE_ENDIAN)

    fun byte(): Int = buf.get().toInt() and 0xff

    fun bool(): Boolean = byte() != 0

    fun int(): Int = buf.getInt()

    fun long(): Long = buf.getLong()

    fun float(): Float = buf.getFloat()

    fun string(maxBytes: Int = Int.MAX_VALUE): String {
        val n = int()
        require(n in 0..minOf(maxBytes, buf.remaining()))
        val b = ByteArray(n)
        buf.get(b)
        return String(b, Charsets.UTF_8)
    }

    fun nullableString(): String? = if (bool()) string() else null

    fun <E : Enum<E>> nullableEnum(entries: List<E>): E? {
        val o = byte()
        return if (o == 255) null else entries[o]
    }

    /** Copies into a direct buffer so the source (often a SharedMemory mapping) can be unmapped. */
    fun bytes(): ByteBuffer {
        val n = int()
        val out = ByteBuffer.allocateDirect(n)
        val slice = buf.duplicate()
        slice.limit(slice.position() + n)
        out.put(slice)
        out.flip()
        buf.position(buf.position() + n)
        return out
    }

    fun floats(): FloatArray = FloatArray(int()) { buf.getFloat() }

    fun longs(): LongArray = LongArray(int()) { buf.getLong() }

    fun box(): NormBox = NormBox(float(), float(), float(), float())

    fun rect(): NormRect? = if (bool()) NormRect(float(), float(), float(), float()) else null

    fun assetSet(): AssetSet? = if (bool()) AssetSet.of(longs()) else null

    fun scope(): Scope = Scope(assetSet(), assetSet() ?: AssetSet.Empty)

    fun assetRef(): AssetRef =
        AssetRef(
            id = AssetId(long()),
            uri = string(),
            revision = long(),
            sizeBytes = long(),
            modifiedMillis = long(),
            orientationDegrees = int(),
            mimeType = nullableString(),
            thumbnailPath = nullableString(),
            isScreenshot = bool(),
            width = int(),
            height = int(),
            likelyText = bool(),
        )

    fun session(): SegSession = SegSession(long(), AssetId(long()), long(), int(), int())

    fun task(): MlTask<*> =
        when (byte()) {
            0 -> MlTask.EmbedText(string(), int())
            1 -> {
                val q =
                    when (byte()) {
                        0 -> Query.Text(string())
                        1 -> Query.Image(AssetId(long()), rect())
                        else -> Query.Embedding(Vector.adopt(floats()))
                    }
                MlTask.Search(q, scope(), int())
            }
            2 -> MlTask.Similar(AssetId(long()), rect(), scope())
            9 -> MlTask.EmbedImage(AssetId(long()), rect(), int())
            3 -> MlTask.Detect(AssetId(long()), DetectKind.entries[byte()])
            4 -> MlTask.SegmentPrepare(AssetId(long()))
            5 -> {
                val s = session()
                val prompts =
                    List(int()) {
                        when (byte()) {
                            0 -> Prompt.Point(float(), float(), bool())
                            else -> Prompt.Box(box())
                        }
                    }
                MlTask.SegmentPoint(s, prompts)
            }
            6 -> MlTask.Ocr(AssetId(long()), List(int()) { Script.entries[byte()] }.toSet())
            7 -> {
                val prompt = string()
                val paths = List(int()) { string() }
                val w = int()
                val h = int()
                val hasSeed = bool()
                val seed = long()
                val target = GenTarget.entries[byte()]
                MlTask.Generate(
                    GenRequest(prompt, paths, w, h, if (hasSeed) seed else null),
                    target,
                )
            }
            else -> MlTask.SubjectMatte(AssetId(long()), rect())
        }

    fun error(): MlError = MlError(MlError.Code.entries[byte()], nullableString())

    fun result(): MlResult<Any?> =
        when (byte()) {
            0 -> {
                val v = value()
                MlResult.Ok(v, nullableEnum(Degradation.entries))
            }
            1 -> MlResult.Unavailable(UnavailableReason.entries[byte()])
            else -> MlResult.Failed(error())
        }

    fun value(): Any? =
        when (byte()) {
            1 -> Vector.adopt(floats())
            2 -> RankedHits(longs(), floats())
            3 ->
                List(int()) {
                    val box = box()
                    val label = string()
                    val cls = int()
                    val score = float()
                    Detection(box, label, cls, score, floats().toList())
                }
            4 -> session()
            5 -> {
                val w = int()
                val h = int()
                val score = float()
                val low = bool()
                Mask(w, h, bytes(), score, low)
            }
            6 -> {
                val complete = bool()
                val blocks = List(int()) { TextBlock(string(), box(), float()) }
                TextLayout(blocks, complete)
            }
            7 -> GenResult(string(), int(), int())
            else -> null
        }
}
