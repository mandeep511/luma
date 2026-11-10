package app.luma.core.data.generation

import android.content.Context
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.model.GenFeature
import app.luma.core.model.GenerationRecord
import app.luma.core.model.GenerationResult
import app.luma.core.model.RenderKey
import app.luma.core.model.WardrobeItemId
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Generated renders as app-private files keyed by [RenderKeys] (section 2.4 "Cache"): `<key>.<ext>`
 * holds the provider bytes exactly as returned (Gallery adds no mark and no metadata, DG7) and
 * `<key>.json` holds the record. A hit returns instantly ("From earlier, no charge"). LRU-trimmed
 * to [capBytes]; renders the user saved are never evicted. Deleting a render never touches sources.
 *
 * TODO(generation): mirror the index into Room `generated_render` / `generated_render_source` once
 *   :core:database ships those tables (provenance `AI_LUMA` lookups by MediaId).
 */
@SingleIn(AppScope::class)
@Inject
class RenderCache(
    context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val dir: File = File(context.filesDir, DIR)
    private val lock = Mutex()

    /** Default 500 MB (setting `storage.preview_cap` may lower or raise it). */
    @Volatile var capBytes: Long = 500L * 1024 * 1024

    suspend fun get(key: RenderKey): GenerationResult? =
        withContext(io) {
            val meta = readMeta(key) ?: return@withContext null
            val image = File(dir, meta.file)
            if (!image.isFile) return@withContext null
            image.setLastModified(System.currentTimeMillis())
            meta.toResult(key)
        }

    suspend fun bytes(key: RenderKey): ByteArray? =
        withContext(io) {
            val meta = readMeta(key) ?: return@withContext null
            File(dir, meta.file).takeIf { it.isFile }?.readBytes()
        }

    suspend fun mimeType(key: RenderKey): String? = withContext(io) { readMeta(key)?.mime }

    suspend fun put(
        key: RenderKey,
        image: RemoteImage,
        record: GenerationRecord,
    ): GenerationResult =
        withContext(io) {
            lock.withLock {
                if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create $DIR")
                val ext = extensionOf(image.mimeType)
                val name = key.value + "." + ext
                writeAtomically(File(dir, name), image.bytes)
                val meta =
                    MetaDto(
                        file = name,
                        mime = image.mimeType,
                        w = image.widthPx,
                        h = image.heightPx,
                        saved = false,
                        provider = record.providerName,
                        model = record.model,
                        feature = record.feature.name,
                        createdAt = record.createdAtMillis,
                        sources = record.sourceItems.map { it.value },
                        referenceRevision = record.referenceRevision,
                        costMicros = record.costMicrosUsd,
                        providerSignals = record.providerSignalsFound,
                    )
                writeAtomically(
                    File(dir, key.value + ".json"),
                    json.encodeToString(MetaDto.serializer(), meta).encodeToByteArray(),
                )
                trimLocked()
                meta.toResult(key)
            }
        }

    suspend fun markSaved(key: RenderKey): Boolean =
        withContext(io) {
            lock.withLock {
                val meta = readMeta(key) ?: return@withLock false
                writeAtomically(
                    File(dir, key.value + ".json"),
                    json
                        .encodeToString(MetaDto.serializer(), meta.copy(saved = true))
                        .encodeToByteArray(),
                )
                true
            }
        }

    suspend fun delete(key: RenderKey): Boolean =
        withContext(io) {
            lock.withLock {
                val meta = readMeta(key) ?: return@withLock false
                File(dir, meta.file).delete()
                File(dir, key.value + ".json").delete()
                true
            }
        }

    private fun readMeta(key: RenderKey): MetaDto? {
        if (!SAFE_KEY.matches(key.value)) return null
        val f = File(dir, key.value + ".json")
        if (!f.isFile) return null
        return runCatching { json.decodeFromString(MetaDto.serializer(), f.readText()) }.getOrNull()
    }

    private fun trimLocked() {
        val metas =
            dir.listFiles { f -> f.name.endsWith(".json") }
                ?.mapNotNull { f ->
                    runCatching { json.decodeFromString(MetaDto.serializer(), f.readText()) }
                        .getOrNull()
                        ?.let { it to f }
                } ?: return
        var total = metas.sumOf { (m, _) -> File(dir, m.file).length() }
        if (total <= capBytes) return
        val evictable =
            metas
                .filter { (m, _) -> !m.saved }
                .sortedBy { (m, _) -> File(dir, m.file).lastModified() }
        for ((m, metaFile) in evictable) {
            if (total <= capBytes) break
            val image = File(dir, m.file)
            total -= image.length()
            image.delete()
            metaFile.delete()
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("Cannot write ${target.name}")
        }
    }

    @Serializable
    internal data class MetaDto(
        val file: String,
        val mime: String,
        val w: Int,
        val h: Int,
        val saved: Boolean,
        val provider: String,
        val model: String,
        val feature: String,
        val createdAt: Long,
        val sources: List<Long>,
        val referenceRevision: Long? = null,
        val costMicros: Long? = null,
        val providerSignals: Boolean? = null,
    ) {
        fun toResult(key: RenderKey): GenerationResult =
            GenerationResult(
                renderKey = key,
                imageKey = "$DIR/$file",
                widthPx = w,
                heightPx = h,
                record =
                    GenerationRecord(
                        renderKey = key,
                        providerName = provider,
                        model = model,
                        feature =
                            GenFeature.entries.firstOrNull { it.name == feature }
                                ?: GenFeature.OutfitPreview,
                        createdAtMillis = createdAt,
                        sourceItems = sources.map(::WardrobeItemId),
                        referenceRevision = referenceRevision,
                        costMicrosUsd = costMicros,
                        providerSignalsFound = providerSignals,
                    ),
            )
    }

    companion object {
        const val DIR = "generated"
        private val SAFE_KEY = Regex("[0-9a-f]{64}")
        private val json = Json { ignoreUnknownKeys = true }

        fun extensionOf(mime: String): String =
            when (mime) {
                "image/jpeg" -> "jpg"
                "image/webp" -> "webp"
                else -> "png"
            }
    }
}
