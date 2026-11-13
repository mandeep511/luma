package app.luma.core.data.memories

import androidx.room3.Room
import app.luma.core.common.Outcome
import app.luma.core.data.api.PeopleConsentSource
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.ZoneSource
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.database.model.PersonEntity
import app.luma.core.database.model.SourceEntity
import app.luma.core.model.MemoriesFeed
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

    val repo =
        CatalogMemoriesRepository(
            db = db,
            clock = clock,
            zoneSource = ZoneSource { zone },
            peopleConsent = PeopleConsentSource { consent },
            undo = undo,
            io = Dispatchers.IO,
        )

    private var source: Long? = null
    private var key = 0L

    suspend fun photo(
        date: LocalDate,
        kind: Int = 0,
        accessible: Int = 1,
        hidden: Int = 0,
        width: Int = 4000,
        height: Int = 3000,
    ): Long {
        val sourceId = source ?: insertSource()
        val millis = date.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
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
                        access = 0,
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
