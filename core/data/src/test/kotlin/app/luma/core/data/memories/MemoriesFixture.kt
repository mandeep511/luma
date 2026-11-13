package app.luma.core.data.memories

import androidx.room3.Room
import app.luma.core.common.Outcome
import app.luma.core.data.api.PeopleConsentSource
import app.luma.core.data.api.PerceptualHash
import app.luma.core.data.api.PerceptualHasher
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.ZoneSource
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.MediaDocumentEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.database.model.MediaMetadataEntity
import app.luma.core.database.model.MediaObjectEntity
import app.luma.core.database.model.MediaVectorEntity
import app.luma.core.database.model.PersonEntity
import app.luma.core.database.model.SourceEntity
import app.luma.core.database.model.VectorSpaceEntity
import app.luma.core.model.MemoriesFeed
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import org.robolectric.RuntimeEnvironment

/**
 * A small, deterministic memories fixture: an in-memory catalog on the bundled driver (with the
 * app's triggers), a fake clock and a mutable photo library. Media rows are inserted directly so
 * capture days and revisions are exact; no MediaStore or model inference is involved.
 */
internal class MemoriesFixture(
    var zone: ZoneId = ZoneOffset.UTC,
    var now: Long = defaultNow,
) : AutoCloseable {
    val db: LumaDatabase =
        LumaDatabase.configure(
                Room.inMemoryDatabaseBuilder<LumaDatabase>(RuntimeEnvironment.getApplication())
            )
            .setQueryCoroutineContext(Dispatchers.IO)
            .build()

    val clock = Clock { now }
    val undo = UndoRegistry()
    var consent = false
    var hashes: Map<String, PerceptualHash> = emptyMap()

    val repo =
        CatalogMemoriesRepository(
            db = db,
            clock = clock,
            zoneSource = ZoneSource { zone },
            peopleConsent = PeopleConsentSource { consent },
            perceptualHasher = PerceptualHasher { uri, _ -> hashes[uri] },
            undo = undo,
            io = Dispatchers.IO,
        )

    private var source: Long? = null
    private var key = 0L
    private var vectorSeq = 0L
    var sourceAccess: Int = 0

    suspend fun photo(
        date: LocalDate,
        kind: Int = 0,
        accessible: Int = 1,
        hidden: Int = 0,
        width: Int = 4000,
        height: Int = 3000,
        timeSeconds: Int = 12 * 60 * 60,
    ): Long {
        val sourceId = source ?: insertSource()
        val millis =
            date
                .atStartOfDay()
                .plusSeconds(timeSeconds.toLong())
                .toInstant(ZoneOffset.UTC)
                .toEpochMilli()
        val day = date.toEpochDay().toInt()
        key += 1
        db.mediaDao()
            .insert(
                listOf(
                    MediaEntity(
                        sourceId = sourceId,
                        sourceItemKey = "item-$key",
                        uri = "content://test/$key",
                        displayName = "photo-$key.jpg",
                        relativePath = "DCIM/Camera/",
                        mimeType = if (kind == 1) "video/mp4" else "image/jpeg",
                        kind = kind,
                        sizeBytes = 1_000,
                        widthPx = width,
                        heightPx = height,
                        orientationDegrees = 0,
                        dateTakenMillis = millis,
                        dateAddedMillis = millis,
                        dateModifiedMillis = millis,
                        sortTakenMillis = millis,
                        dateSource = 0,
                        dayTaken = day,
                        dayAdded = day,
                        dayModified = day,
                        folderId = null,
                        durationMillis = if (kind == 1) 4_000 else null,
                        revision = 1,
                        accessible = accessible,
                        exifPending = 0,
                        hidden = hidden,
                    )
                )
            )
        return db.mediaDao().maxId()
    }

    suspend fun person(name: String, mediaIds: List<Long>): Long {
        val id =
            db.peopleDao()
                .insertPerson(
                    PersonEntity(
                        name = name,
                        coverFaceId = null,
                        coverPinned = false,
                        photoCount = mediaIds.size,
                        isMe = false,
                        hidden = false,
                        pendingReview = 0,
                        createdAtMillis = now,
                        updatedAtMillis = now,
                    )
                )
        for ((index, mediaId) in mediaIds.withIndex()) {
            val media = db.mediaDao().byId(mediaId) ?: continue
            db.peopleDao()
                .insertFace(
                    FaceEntity(
                        mediaId = mediaId,
                        boxLeft = 0.3f,
                        boxTop = 0.2f,
                        boxRight = 0.7f,
                        boxBottom = 0.8f,
                        quality = 0.9f - index * 0.01f,
                        sizePx = 180,
                        frontal = true,
                        sharp = true,
                        occluded = false,
                        personId = id,
                        clusterId = null,
                        assignment = 1,
                        ambiguous = false,
                        sortKey = media.sortTakenMillis,
                        embedding = null,
                        createdAtMillis = now,
                    )
                )
        }
        return id
    }

    suspend fun addMetadata(
        mediaId: Long,
        latitude: Double,
        longitude: Double,
        placeName: String? = null,
        accuracy: Float? = null,
    ) {
        db.detailsDao()
            .upsertMetadata(
                MediaMetadataEntity(
                    mediaId = mediaId,
                    revision = 1,
                    readAtMillis = now,
                    ok = true,
                    make = null,
                    model = null,
                    lens = null,
                    focalLengthMm = null,
                    focalLength35mm = null,
                    fNumber = null,
                    exposureSeconds = null,
                    iso = null,
                    bias = null,
                    flash = null,
                    whiteBalance = null,
                    software = null,
                    takenMillis = null,
                    takenHasOffset = false,
                    utcOffsetSeconds = null,
                    fileMetadataMillis = null,
                    latitude = latitude,
                    longitude = longitude,
                    altitude = null,
                    accuracy = accuracy,
                    colorSpace = null,
                    ultraHdr = false,
                    motionPhoto = false,
                    hasExif = true,
                    truncatedReadableBytes = null,
                    placeName = placeName,
                )
            )
    }

    suspend fun addObject(mediaId: Long, label: String, score: Float, count: Int = 1) {
        db.objectDao()
            .upsert(
                listOf(
                    MediaObjectEntity(
                        mediaId = mediaId,
                        revision = 1,
                        label = label,
                        classId = 0,
                        count = count,
                        bestScore = score,
                        version = "test",
                        updatedAtMillis = now,
                    )
                )
            )
    }

    suspend fun addDocument(mediaId: Long, score: Float = 0.8f) {
        db.searchDao()
            .upsertDocument(
                MediaDocumentEntity(
                    mediaId = mediaId,
                    revision = 1,
                    score = score,
                    margin = 0.5f,
                    model = "test-doc",
                    updatedAtMillis = now,
                )
            )
    }

    /**
     * A deterministic 256-bit stand-in vector; equal seeds are identical, differences are Hamming.
     */
    suspend fun addVector(mediaId: Long, seed: Long = 0L, bit: Int = 0) {
        vectorSeq += 1
        db.searchDao()
            .upsertSpace(
                VectorSpaceEntity(
                    space = "image",
                    model = "test-vector",
                    dims = 256,
                    scales = ByteArray(256 * 4),
                    active = true,
                )
            )
        db.searchDao()
            .putKv(
                app.luma.core.database.model.KvEntity(
                    "ml.image.identity:$mediaId",
                    "test-vector:1",
                )
            )
        val bytes = ByteArray(32)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).putLong(0, seed)
        if (bit in 0 until 256) {
            val index = bit / 8
            bytes[index] = (bytes[index].toInt() or (1 shl (bit % 8))).toByte()
        }
        db.searchDao()
            .upsertVectors(
                listOf(
                    MediaVectorEntity(
                        mediaId = mediaId,
                        space = "image",
                        model = "test-vector",
                        seq = vectorSeq,
                        bits = bytes,
                        quant = ByteArray(256),
                        updatedAtMillis = now,
                    )
                )
            )
    }

    suspend fun setSourceAccess(access: Int) {
        sourceAccess = access
        for (row in db.sourceDao().all()) db.sourceDao().update(row.copy(access = access))
    }

    suspend fun grantPeopleConsent() {
        consent = true
    }

    suspend fun materialize(): MemoriesFeed {
        val result = repo.materialize()
        check(result is Outcome.Success) { "materialize failed: $result" }
        return result.value
    }

    suspend fun touchCatalog() {
        // A no-op change that moves the catalog stamp without altering membership.
        now += 1_000
    }

    override fun close() = db.close()

    private suspend fun insertSource(): Long {
        val id =
            db.sourceDao()
                .insert(
                    SourceEntity(
                        kind = 3,
                        locator = "memories-fixture",
                        displayName = "Fixture",
                        access = sourceAccess,
                        removable = false,
                        syncVersion = null,
                        syncGeneration = -1,
                        zoneId = zone.id,
                        lastSyncMillis = 0,
                    )
                )
        source = id
        return id
    }

    companion object {
        /** 2026-11-14T12:00:00Z. */
        val defaultNow: Long =
            LocalDate.of(2026, 11, 14).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

        val onThisDay: LocalDate = LocalDate.of(2026, 11, 14)
    }
}
