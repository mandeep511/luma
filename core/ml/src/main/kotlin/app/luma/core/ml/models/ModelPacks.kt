package app.luma.core.ml.models

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * One file of a pack, pinned by content: [sha256] is the LFS object id from the publisher repo at
 * [revision] (checked 2026-10-09 via the Hugging Face API). Weights are never in git. [sha256] ==
 * [UNPINNED] means the artifact is not hosted yet; such a file never verifies, so the slot stays
 * Absent (I5: the gallery works with zero models).
 */
data class PackFile(val name: String, val url: String?, val sha256: String, val bytes: Long) {
    val pinned: Boolean
        get() = sha256 != UNPINNED && url != null

    companion object {
        const val UNPINNED = "unpinned"

        fun hf(
            repo: String,
            revision: String,
            path: String,
            sha256: String,
            bytes: Long,
        ): PackFile =
            PackFile(
                path.substringAfterLast('/'),
                "https://huggingface.co/$repo/resolve/$revision/$path",
                sha256,
                bytes,
            )
    }
}

/** A user-facing download unit ("search pack", "people pack", "editing pack"). */
data class ModelPack(
    val id: String,
    /** Catalog name used in notifications ("search pack"). */
    val displayName: String,
    val files: List<PackFile>,
    val license: String,
) {
    /** Bytes that can actually be downloaded; unpublished optional slots are excluded. */
    val totalBytes: Long
        get() = files.filter { it.pinned }.sumOf { it.bytes }
}

/** Disk evidence only: verification does not promise a model has loaded or run successfully. */
data class ModelPackSnapshot(
    val ready: Boolean,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val unavailableFiles: List<String>,
)

/**
 * The shipped catalog (reference: ml/models/manifest.json and the docs/research directory). Slots
 * name the files they need; packs group them for download. Swapping a model = editing this table.
 */
object ModelCatalog {
    val Semantic =
        PackFile.hf(
            repo = "litert-community/embeddinggemma-2-text-vision-440m-litert-lm",
            revision = "e301f74d5551b0c2641bd5cb4652a76239d5c5f8",
            path = "embeddinggemma-2-text-vision-440m.litertlm",
            sha256 = "92dcbea108899e5d6e30d919b0744f90d9967e80c67a4ab5503ac16d54f62eb0",
            bytes = 387_710_976,
        )

    /** Optional official TPU bundle for this exact SoC; portable weights remain for recovery. */
    val SemanticAccelerator: PackFile? = SemanticAccelerators.current()

    val FaceDetector =
        PackFile.hf(
            repo = "opencv/face_detection_yunet",
            revision = "3cc26e7f1014a5ee5d74a42acee58bafc9d0a310",
            path = "face_detection_yunet_2023mar.onnx",
            sha256 = "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
            bytes = 232_589,
        )

    /**
     * InsightFace buffalo_l recognition: ArcFace R50 @ WebFace600K, 512-D, 112x112 RGB.
     *
     * Same mirror and export layout as the previous buffalo_s pack (`immich-app/buffalo_s`,
     * `recognition/model.onnx`), so this is a drop-in model swap: identical preprocessing, output
     * width and ONNX Runtime path. Revision and hash were read from the mirror's LFS tree and the
     * downloaded bytes were hashed locally on 13 November 2026. Weights are **non-commercial
     * research only** (InsightFace model-zoo terms); see `docs/features/model-packs.md`.
     *
     * The 174 MB download is the visible cost of the upgrade. The previous pin (`buffalo_s`,
     * 13,616,099 bytes, sha256 `9cc6e4a7…`) is recorded in the model-pack doc for a one-line
     * rollback; it is not shipped alongside because two 512-D embedding spaces must never be mixed
     * in one distance computation.
     */
    val FaceEmbedder =
        PackFile(
            name = "w600k_r50.onnx",
            url =
                "https://huggingface.co/immich-app/buffalo_l/resolve/d09715916a0778919a770c343533641e250b8699/recognition/model.onnx",
            sha256 = "4c06341c33c2ca1f86781dab0e829f88ad5b64be9fba56e56bc9ebdefc619e43",
            bytes = 174_383_860,
        )

    private const val EDGETAM_REPO = "onnx-community/EdgeTAM-ONNX"
    private const val EDGETAM_REV = "9c77c7bff7fd0f3079585fa17af7f730ddc531ed"

    // fp32 graphs: CPU ONNX Runtime runs fp32 fastest; the external-data files keep their
    // upstream names because the graphs reference them by relative path.
    val EdgeTamEncoder =
        PackFile.hf(
            EDGETAM_REPO,
            EDGETAM_REV,
            "onnx/vision_encoder.onnx",
            "ed068218eba96760fe02d04ce899c449660ac813a088d80ed7f42c8bb01e7cec",
            192_225,
        )
    val EdgeTamEncoderData =
        PackFile.hf(
            EDGETAM_REPO,
            EDGETAM_REV,
            "onnx/vision_encoder.onnx_data",
            "21e75dba7077dfcb53e8c9a6e99977156f2240ff3f1f9cddc43d66aa1ecb528e",
            19_532_576,
        )
    val EdgeTamDecoder =
        PackFile.hf(
            EDGETAM_REPO,
            EDGETAM_REV,
            "onnx/prompt_encoder_mask_decoder.onnx",
            "d3668299ec3edf70fbb139ec642b54bf3d4be453fd1b688a6b5938e0856fe546",
            213_114,
        )
    val EdgeTamDecoderData =
        PackFile.hf(
            EDGETAM_REPO,
            EDGETAM_REV,
            "onnx/prompt_encoder_mask_decoder.onnx_data",
            "dfa2125e30d08d388732f20c18fb63ab0f0f590cd270eb307f0c2b65919d1be8",
            20_958_208,
        )

    private const val ORMBG_REPO = "litert-community/ormbg-LiteRT"
    private const val ORMBG_REV = "8dfdacc4ebceafd4d55195fdbd3baf8470610518"

    /**
     * ormbg (ISNet) fp32 LiteRT: fixed 1024² NCHW, 246/246 nodes on the GPU delegate, Apache-2.0.
     * Replaces BiRefNet_lite for the automatic matte: the ONNX fp16 graph had no GPU path in our
     * build and a 1,500 ms slot prior. It has no quality head either; the mask gate over the alpha
     * is the only signal (see docs/research/models/segmentation-2026-11-16.md).
     */
    val Ormbg =
        PackFile.hf(
            repo = ORMBG_REPO,
            revision = ORMBG_REV,
            path = "ormbg.tflite",
            sha256 = "f6e359cf35c55e7bf216eb3141f6d76828667a5e8e67a929f53e9f7f38fae030",
            bytes = 176_240_148,
        )

    /**
     * MediaPipe Interactive Segmenter (low-end slot). Pinned 2026-11-11 to the immutable versioned
     * path (`int8/1/`), not `/latest/`; the decision doc records the same bytes and SHA-256.
     */
    val MagicTouch =
        PackFile(
            name = "interactive_segmentation.task",
            url =
                "https://storage.googleapis.com/mediapipe-models/interactive_segmenter_v2/magic_touch/int8/1/interactive_segmentation.task",
            sha256 = "38431bc66b883404e8397f74c3579404315b9b52b04a46c6346fe906a7309b03",
            bytes = 30_525_312,
        )

    private const val PP_OCRV6_REPO = "litert-community/PP-OCRv6-Small-LiteRT"
    private const val PP_OCRV6_REV = "3e5c5c6367eca9ec18e5c49e4d6119f96f4b5ed6"

    // PP-OCRv6 Small converted for LiteRT (Apache-2.0), pinned 2026-11-11. The model card publishes
    // these exact sizes and hashes; `characters.json` is the 18,710-token CTC vocabulary with blank
    // at index 0 and a space last. Note: the 11 Nov model-decision doc prints that hash with two
    // characters missing; the value below is the SHA-256 of the pinned bytes.
    val OcrDetector =
        PackFile.hf(
            PP_OCRV6_REPO,
            PP_OCRV6_REV,
            "ppocrv6_small_det_640_fp32.tflite",
            "ec9430b6e592ffb28e83b6bab539262a30d267d2475c136b193926ad83835768",
            12_380_664,
        )
    val OcrRecognizer =
        PackFile.hf(
            PP_OCRV6_REPO,
            PP_OCRV6_REV,
            "ppocrv6_small_rec_320_fp32.tflite",
            "569bae77214a57476106ae66996f4ba4ef3ac66f81d150966c44e31a8fb0ae36",
            21_477_068,
        )
    val OcrVocabulary =
        PackFile.hf(
            PP_OCRV6_REPO,
            PP_OCRV6_REV,
            "characters.json",
            "9c89db8aa95ad30c83ee305d53d366c6bba3f85ff2eab0375ef345fd50b0674a",
            168_510,
        )

    /** Text in photos: detection graph, recognition graph and the CTC vocabulary together. */
    val TextPack =
        ModelPack(
            "text",
            "text pack",
            listOf(OcrDetector, OcrRecognizer, OcrVocabulary),
            "Apache-2.0 (PP-OCRv6 Small)",
        )

    /**
     * Required portable pack. The optional exact-SoC AOT bundle is a separate pack so a 513-559 MB
     * accelerator download can never make `isVerified(SearchPack)` false and block understanding,
     * search or indexing on the device it is only meant to accelerate.
     */
    val SearchPack =
        ModelPack(
            "search",
            "search pack",
            listOf(Semantic),
            "Apache-2.0 (Gemma 2 embedding)",
        )

    /** Optional official TPU bundle; downloaded after the portable pack, never a readiness gate. */
    val SemanticAcceleratorPack: ModelPack? = SemanticAccelerator?.let {
        ModelPack(
            "search-accel",
            "accelerated search pack",
            listOf(it),
            "Apache-2.0 (Gemma 2 embedding, official SoC build)",
        )
    }
    val PeoplePack =
        ModelPack(
            "people",
            "people pack",
            listOf(FaceDetector, FaceEmbedder),
            "MIT (YuNet); InsightFace buffalo_l non-commercial (research only)",
        )
    val EditingPack =
        ModelPack(
            "editing",
            "editing pack",
            listOf(
                EdgeTamEncoder,
                EdgeTamEncoderData,
                EdgeTamDecoder,
                EdgeTamDecoderData,
                Ormbg,
                MagicTouch,
            ),
            "Apache-2.0 (EdgeTAM, ormbg); MediaPipe model card terms",
        )

    val packs: List<ModelPack> =
        listOfNotNull(
            SearchPack,
            SemanticAcceleratorPack,
            RfDetrPins.pack,
            PeoplePack,
            EditingPack,
            TextPack,
        )

    fun packOf(file: PackFile): ModelPack = packs.first { file in it.files }
}

sealed interface DownloadResult {
    data object Done : DownloadResult

    data class NoSpace(val neededBytes: Long, val availableBytes: Long) : DownloadResult

    data class Network(val downloadedBytes: Long, val message: String?) : DownloadResult

    /** Hash mismatch: the bad copy was deleted. */
    data class Corrupt(val file: String) : DownloadResult

    data object Unpinned : DownloadResult
}

/**
 * On-demand model pack download and verification (ml-runtime.md section 9): HTTP range resume into
 * `*.part`, streaming SHA-256, atomic rename, then a `.ok` marker holding the hash so a restart
 * never re-hashes hundreds of MB. Runs on the Net lane / a download worker, never main.
 */
class ModelPackManager
internal constructor(
    private val root: File,
    private val catalog: List<ModelPack>,
    private val openConnection: (URL) -> HttpURLConnection,
    /** Volume free-space probe, injected so the pre-flight is testable. */
    private val usableSpace: (File) -> Long = { it.usableSpace },
) {
    constructor(
        root: File
    ) : this(root, ModelCatalog.packs, { it.openConnection() as HttpURLConnection })

    /** The pre-fix internal shape: no injected space probe. */
    internal constructor(
        root: File,
        catalog: List<ModelPack>,
        openConnection: (URL) -> HttpURLConnection,
    ) : this(root, catalog, openConnection, { it.usableSpace })

    fun fileFor(f: PackFile): File = File(File(root, catalog.first { f in it.files }.id), f.name)

    private fun marker(f: PackFile): File = File(fileFor(f).parentFile, f.name + ".ok")

    /** Cheap: marker present and matching the pinned hash (no re-hash). */
    fun isVerified(f: PackFile): Boolean {
        if (!f.pinned) return false
        val file = fileFor(f)
        val m = marker(f)
        return file.isFile &&
            m.isFile &&
            file.length() == f.bytes &&
            runCatching { m.readText().trim() }.getOrNull() == f.sha256
    }

    fun isVerified(p: ModelPack): Boolean =
        p.files.all { !it.pinned || isVerified(it) } && p.files.any { it.pinned }

    /** Coarse UI snapshot. Call on an I/O dispatcher; never hashes or loads a model. */
    fun snapshot(pack: ModelPack): ModelPackSnapshot {
        val available = pack.files.filter { it.pinned }
        var downloaded = 0L
        var ready = available.isNotEmpty()
        for (artifact in available) {
            val verified = isVerified(artifact)
            if (!verified) ready = false
            downloaded +=
                if (verified) artifact.bytes
                else partFile(artifact).length().coerceIn(0L, artifact.bytes)
        }
        return ModelPackSnapshot(
            ready = ready,
            downloadedBytes = downloaded,
            totalBytes = pack.totalBytes,
            unavailableFiles = pack.files.filter { !it.pinned }.map { it.name },
        )
    }

    fun remainingBytes(p: ModelPack): Long =
        p.files
            .filter { it.pinned && !isVerified(it) }
            .sumOf { it.bytes - partFile(it).length().coerceAtMost(it.bytes) }

    /**
     * What must be free on this volume before a download of [p] may start: the bytes still missing
     * plus [SPACE_HEADROOM_BYTES]. One owner of this number — the download gate here — and the UI
     * rows and the health pass read it, so the row never invents a different requirement.
     */
    fun spaceNeeded(p: ModelPack): Long = remainingBytes(p) + SPACE_HEADROOM_BYTES

    private fun partFile(f: PackFile) = File(fileFor(f).parentFile, f.name + ".part")

    /**
     * Downloads every pinned, unverified file of [pack]. [onProgress] gets (downloaded, total)
     * bytes at most every 1% of the pack.
     *
     * Pre-flight first, disk second: the space gate runs *before* the pack directory is created, so
     * a download that cannot fit leaves no half directory and no `.part` behind. A `NoSpace` result
     * is a condition, not a failure — the caller re-arms it when the condition clears (see
     * `ModelDownloadWorker`).
     */
    suspend fun download(
        pack: ModelPack,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): DownloadResult {
        val todo = pack.files.filter { it.pinned && !isVerified(it) }
        if (todo.isEmpty())
            return if (pack.files.any { it.pinned }) DownloadResult.Done
            else DownloadResult.Unpinned
        val needed = remainingBytes(pack)
        val free = usableSpace(root)
        if (free < needed + SPACE_HEADROOM_BYTES) return DownloadResult.NoSpace(needed, free)
        File(root, pack.id).mkdirs()
        val total = pack.totalBytes
        var done = pack.files.filter { isVerified(it) }.sumOf { it.bytes }
        var lastReported = -1L
        for (f in todo) {
            val r =
                downloadOne(f) { bytes ->
                    val now = done + bytes
                    if (now - lastReported >= total / 100) {
                        lastReported = now
                        onProgress(now, total)
                    }
                }
            if (r != DownloadResult.Done) return r
            done += f.bytes
        }
        onProgress(total, total)
        return DownloadResult.Done
    }

    private suspend fun downloadOne(f: PackFile, onBytes: (Long) -> Unit): DownloadResult {
        val part = partFile(f)
        val md = MessageDigest.getInstance("SHA-256")
        var have = if (part.isFile) part.length() else 0L
        var conn: HttpURLConnection? = null
        try {
            val context = currentCoroutineContext()
            context.ensureActive()
            // A process can stop after the last write but before publication. Never send a
            // range beyond EOF: verify complete bytes locally, or discard invalid bytes.
            if (have > f.bytes) return discardPartial(f, part, have)
            if (have > 0) {
                part.inputStream().use { inp -> hashInto(md, inp, have) { context.ensureActive() } }
            }
            if (have == f.bytes) return verifyAndPublish(f, part, md, have)
            conn =
                openConnection(URL(f.url)).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    if (have > 0) setRequestProperty("Range", "bytes=$have-")
                }
            val code = conn.responseCode
            if (code == 416 && have > 0) {
                // A rejected shorter range must not keep the same offset across retries.
                return discardPartial(f, part, have)
            }
            if (code == HttpURLConnection.HTTP_OK && have > 0) {
                // Server ignored the range: start over.
                have = 0
                md.reset()
            } else if (
                code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL
            ) {
                return DownloadResult.Network(have, "HTTP $code")
            }
            RandomAccessFile(part, "rw").use { raf ->
                raf.setLength(have)
                raf.seek(have)
                conn.inputStream.use { inp ->
                    val buf = ByteArray(BUFFER)
                    while (true) {
                        context.ensureActive()
                        val n = inp.read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        md.update(buf, 0, n)
                        have += n
                        onBytes(have)
                    }
                }
            }
            return verifyAndPublish(f, part, md, have)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            return DownloadResult.Network(have, e.message)
        } finally {
            conn?.disconnect()
        }
    }

    private fun discardPartial(f: PackFile, part: File, have: Long): DownloadResult =
        if (part.delete()) DownloadResult.Corrupt(f.name)
        else DownloadResult.Network(have, "partial cleanup failed")

    private suspend fun verifyAndPublish(
        f: PackFile,
        part: File,
        md: MessageDigest,
        have: Long,
    ): DownloadResult {
        val hex = md.digest().joinToString("") { "%02x".format(it) }
        if (hex != f.sha256 || have != f.bytes || part.length() != f.bytes) {
            return discardPartial(f, part, have)
        }
        val context = currentCoroutineContext()
        context.ensureActive()
        // Recovery and fresh downloads share the same durable-before-rename boundary.
        RandomAccessFile(part, "rw").use { it.fd.sync() }
        context.ensureActive()
        val target = fileFor(f)
        if (!part.renameTo(target)) return DownloadResult.Network(have, "rename failed")
        marker(f).writeText(f.sha256)
        return DownloadResult.Done
    }

    fun delete(pack: ModelPack) {
        File(root, pack.id).deleteRecursively()
    }

    private fun hashInto(
        md: MessageDigest,
        inp: java.io.InputStream,
        limit: Long,
        checkActive: () -> Unit = {},
    ) {
        val buf = ByteArray(BUFFER)
        var left = limit
        while (left > 0) {
            checkActive()
            val n = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) break
            md.update(buf, 0, n)
            left -= n
        }
    }

    /** Full re-verification (diagnostics / after an OS update), on a background lane. */
    fun rehash(f: PackFile): Boolean {
        val file = fileFor(f)
        if (!f.pinned || !file.isFile || file.length() != f.bytes) {
            marker(f).delete()
            return false
        }
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { hashInto(md, it, Long.MAX_VALUE) }
        val valid = md.digest().joinToString("") { "%02x".format(it) } == f.sha256
        if (!valid) marker(f).delete()
        return valid
    }

    companion object {
        private const val BUFFER = 256 * 1024

        /**
         * Headroom a download insists on beyond its own bytes: the `.ok` marker, the atomic rename
         * and the OS's own churn on a nearly full volume. The pre-flight, the Settings row and the
         * health pass all read this one number.
         */
        const val SPACE_HEADROOM_BYTES: Long = 64L * 1024 * 1024
    }
}
