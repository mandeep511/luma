package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import app.luma.core.database.model.MemoryBucketEntity
import app.luma.core.database.model.MemoryHiddenRangeEntity
import app.luma.core.database.model.MemoryItemEntity
import app.luma.core.database.model.MemoryPersonBlockEntity
import app.luma.core.database.model.MemoryPlaceBlockEntity
import app.luma.core.database.model.MemoryReadItemEntity
import app.luma.core.database.model.MemorySelectionCacheEntity
import app.luma.core.database.model.MemoryStoryEntity
import app.luma.core.database.model.MemoryStoryStateEntity
import app.luma.core.database.model.MemorySubjectEntity
import app.luma.core.database.model.MemorySurfaceLogEntity
import app.luma.core.database.model.MemoryTypePrefEntity
import kotlinx.coroutines.flow.Flow

/** A media row that can become a memory member, with its eligibility flags already resolved. */
data class MemoryMediaRow(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "day_taken") val dayTaken: Int,
    @ColumnInfo(name = "width_px") val widthPx: Int,
    @ColumnInfo(name = "height_px") val heightPx: Int,
    val favorite: Boolean,
)

/** Membership plus the media fields the reader needs; suppression is re-checked here. */
data class MemoryMemberRow(
    @ColumnInfo(name = "story_id") val storyId: String,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val position: Long,
    val role: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long,
    val uri: String,
    val kind: Int,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "day_taken") val dayTaken: Int,
    @ColumnInfo(name = "width_px") val widthPx: Int,
    @ColumnInfo(name = "height_px") val heightPx: Int,
    val favorite: Boolean,
    val accessible: Int,
    val hidden: Int,
    @ColumnInfo(name = "hidden_by_ref") val hiddenByRef: Boolean,
    @ColumnInfo(name = "hidden_by_range") val hiddenByRange: Boolean,
)

/** Recent progress for selection cooldowns and caps. */
data class MemoryStoryStateRow(
    @ColumnInfo(name = "story_id") val storyId: String,
    @ColumnInfo(name = "last_impression_at_ms") val lastImpressionAtMillis: Long?,
    @ColumnInfo(name = "dismissed_at_ms") val dismissedAtMillis: Long?,
    @ColumnInfo(name = "furthest_rank") val furthestRank: Long,
)

data class MemoryCountRow(
    @ColumnInfo(name = "entity_key") val entityKey: Long,
    val count: Int,
)

/** A named person's face/photo candidate for a "person over years" story. */
data class PersonMediaRow(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "day_taken") val dayTaken: Int,
    val quality: Float?,
)

data class MemoryBucketCountRow(val day: Int, val count: Int)

/**
 * A located photo/video: the membership fields plus EXIF coordinates and any catalog place name.
 */
data class MemoryLocatedRow(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "day_taken") val dayTaken: Int,
    @ColumnInfo(name = "width_px") val widthPx: Int,
    @ColumnInfo(name = "height_px") val heightPx: Int,
    val favorite: Boolean,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float?,
    @ColumnInfo(name = "place_name") val placeName: String?,
)

data class YearStatsRow(
    val photos: Int,
    val videos: Int,
    val days: Int,
    val inaccessible: Int,
)

data class PlaceCountRow(
    @ColumnInfo(name = "place_name") val placeName: String,
    val count: Int,
)

data class YearPersonRow(@ColumnInfo(name = "person_id") val personId: Long)

/** One object label on a current image, with the media cell fields a theme needs. */
data class ThemeObjectRow(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val label: String,
    @ColumnInfo(name = "best_score") val bestScore: Float,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "day_taken") val dayTaken: Int,
    @ColumnInfo(name = "width_px") val widthPx: Int,
    @ColumnInfo(name = "height_px") val heightPx: Int,
    val favorite: Boolean,
)

/**
 * Memories: stories, ordered membership, read state, suppression policy, the flashback bucket index
 * and the persisted selection list. Every user-facing query is bounded (a day, a range, an id list
 * or a `LIMIT`) and every policy-aware query excludes hidden dates inline, so a suppressed photo
 * never reaches the engine and a reader never has to trust a stale counter.
 */
@Dao
interface MemoriesDao {
    // ---- stories ----

    @Upsert suspend fun upsertStories(rows: List<MemoryStoryEntity>)

    @Query("SELECT * FROM memory_stories WHERE id = :id")
    suspend fun story(id: String): MemoryStoryEntity?

    @Query("SELECT * FROM memory_stories WHERE id IN (:ids)")
    suspend fun stories(ids: List<String>): List<MemoryStoryEntity>

    @Query(
        "SELECT * FROM memory_stories WHERE is_deleted = 0 ORDER BY ranking_value DESC, window_start_day DESC, id ASC LIMIT :limit"
    )
    suspend fun activeStories(limit: Int): List<MemoryStoryEntity>

    @Query("SELECT * FROM memory_stories ORDER BY updated_at DESC, id ASC LIMIT :limit")
    suspend fun recentStories(limit: Int): List<MemoryStoryEntity>

    @Query("UPDATE memory_stories SET is_deleted = :deleted, updated_at = :now WHERE id = :id")
    suspend fun setStoryDeleted(id: String, deleted: Boolean, now: Long)

    @Query(
        "UPDATE memory_stories SET is_deleted = 1, updated_at = :now " +
            "WHERE window_end_day < :before AND user_edited_fields = 0 AND is_deleted = 0 " +
            "AND type IN (1, 2, 3)"
    )
    suspend fun pruneStories(before: Int, now: Long): Int

    @Query("SELECT COUNT(*) FROM memory_stories WHERE is_deleted = 0") suspend fun storyCount(): Int

    // ---- membership ----

    @Query(
        """
        SELECT i.story_id, i.media_id, i.position, i.role, i.duration_ms, m.uri, m.kind, m.revision,
               m.orientation_degrees, m.sort_taken, m.day_taken, m.width_px, m.height_px,
               EXISTS (SELECT 1 FROM favorites f WHERE f.media_id = m.id) AS favorite,
               m.accessible, m.hidden,
               EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id) AS hidden_by_ref,
               EXISTS (SELECT 1 FROM memory_hidden_ranges h
                       WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken) AS hidden_by_range
        FROM memory_items i JOIN media m ON m.id = i.media_id
        WHERE i.story_id IN (:storyIds)
        ORDER BY i.story_id, i.position ASC
        """
    )
    suspend fun members(storyIds: List<String>): List<MemoryMemberRow>

    @Query("SELECT position FROM memory_items WHERE story_id = :storyId AND media_id = :mediaId")
    suspend fun itemRank(storyId: String, mediaId: Long): Long?

    @Query("SELECT * FROM memory_items WHERE story_id = :storyId ORDER BY position ASC")
    suspend fun itemEntities(storyId: String): List<MemoryItemEntity>

    @Query("SELECT MAX(position) FROM memory_items WHERE story_id = :storyId")
    suspend fun maxRank(storyId: String): Long?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItems(rows: List<MemoryItemEntity>)

    @Query("DELETE FROM memory_items WHERE story_id = :storyId AND media_id = :mediaId")
    suspend fun deleteItem(storyId: String, mediaId: Long)

    @Query("DELETE FROM memory_items WHERE story_id = :storyId")
    suspend fun deleteItems(storyId: String)

    @Query("UPDATE memory_items SET role = :role WHERE story_id = :storyId AND media_id = :mediaId")
    suspend fun setItemRole(storyId: String, mediaId: Long, role: Int)

    @Query(
        "UPDATE memory_items SET position = :position WHERE story_id = :storyId AND media_id = :mediaId"
    )
    suspend fun setItemRank(storyId: String, mediaId: Long, position: Long)

    @Query(
        "SELECT i.media_id FROM memory_items i JOIN memory_story_state s ON s.story_id = i.story_id " +
            "WHERE s.last_impression_at_ms >= :since"
    )
    suspend fun mediaInShownStories(since: Long): List<Long>

    @Query(
        "SELECT i.media_id AS entity_key, COUNT(*) AS count FROM memory_items i " +
            "JOIN memory_story_state s ON s.story_id = i.story_id " +
            "WHERE s.last_impression_at_ms >= :since AND s.last_impression_at_ms < :before " +
            "GROUP BY i.media_id"
    )
    suspend fun mediaCardCounts(since: Long, before: Long): List<MemoryCountRow>

    @Query(
        "SELECT sub.person_id AS entity_key, COUNT(*) AS count FROM memory_subjects sub " +
            "JOIN memory_story_state s ON s.story_id = sub.story_id " +
            "WHERE s.last_impression_at_ms >= :since AND s.last_impression_at_ms < :before " +
            "GROUP BY sub.person_id"
    )
    suspend fun personStoryCounts(since: Long, before: Long): List<MemoryCountRow>

    // ---- read state ----

    @Upsert suspend fun upsertReadItems(rows: List<MemoryReadItemEntity>)

    @Query("SELECT * FROM memory_read_items WHERE story_id = :storyId")
    suspend fun readItems(storyId: String): List<MemoryReadItemEntity>

    @Query("SELECT * FROM memory_read_items WHERE story_id IN (:storyIds)")
    suspend fun readItemsFor(storyIds: List<String>): List<MemoryReadItemEntity>

    /** "Clear what you've seen": read convenience only; photos and rules are untouched. */
    @Query("DELETE FROM memory_read_items") suspend fun clearReadItems()

    /** Reset rank-based resume along with read rows. */
    @Query(
        "UPDATE memory_story_state SET furthest_rank = -1, last_rank = -1, last_viewed_at_ms = NULL"
    )
    suspend fun clearStoryProgress()

    @Query("SELECT * FROM memory_story_state WHERE story_id = :storyId")
    suspend fun storyState(storyId: String): MemoryStoryStateEntity?

    @Query("SELECT * FROM memory_story_state WHERE story_id IN (:storyIds)")
    suspend fun storyStates(storyIds: List<String>): List<MemoryStoryStateEntity>

    @Query(
        "SELECT story_id, last_impression_at_ms, dismissed_at_ms, furthest_rank FROM memory_story_state " +
            "WHERE last_impression_at_ms >= :since OR dismissed_at_ms >= :since LIMIT 1000"
    )
    suspend fun recentStates(since: Long): List<MemoryStoryStateRow>

    @Query(
        """
        INSERT INTO memory_story_state(story_id, furthest_rank, last_rank, last_viewed_at_ms, impression_count)
        VALUES (:storyId, :rank, :rank, :now, 0)
        ON CONFLICT(story_id) DO UPDATE SET
          furthest_rank = MAX(furthest_rank, excluded.furthest_rank),
          last_rank = excluded.last_rank,
          last_viewed_at_ms = excluded.last_viewed_at_ms
        """
    )
    suspend fun markFurthestRank(storyId: String, rank: Long, now: Long)

    @Query(
        """
        INSERT INTO memory_story_state(story_id, impression_count, last_impression_at_ms, furthest_rank, last_rank)
        VALUES (:storyId, 1, :now, -1, -1)
        ON CONFLICT(story_id) DO UPDATE SET
          impression_count = impression_count + 1,
          last_impression_at_ms = :now
        """
    )
    suspend fun recordImpression(storyId: String, now: Long)

    @Query(
        """
        INSERT INTO memory_story_state(story_id, dismissed_at_ms, furthest_rank, last_rank, impression_count)
        VALUES (:storyId, :now, -1, -1, 0)
        ON CONFLICT(story_id) DO UPDATE SET dismissed_at_ms = :now
        """
    )
    suspend fun dismissStory(storyId: String, now: Long)

    @Query("UPDATE memory_story_state SET dismissed_at_ms = NULL WHERE story_id = :storyId")
    suspend fun restoreStory(storyId: String)

    // ---- suppression policy ----

    @Query("SELECT * FROM memory_hidden_ranges ORDER BY start_day DESC, id DESC")
    fun observeHiddenRanges(): Flow<List<MemoryHiddenRangeEntity>>

    @Query("SELECT * FROM memory_hidden_ranges ORDER BY start_day DESC, id DESC")
    suspend fun hiddenRanges(): List<MemoryHiddenRangeEntity>

    @Insert suspend fun insertHiddenRange(row: MemoryHiddenRangeEntity): Long

    @Query("DELETE FROM memory_hidden_ranges WHERE id = :id")
    suspend fun deleteHiddenRange(id: Long)

    /** Bounded by the range's day index: only rows whose capture day falls inside it. */
    @Query(
        "INSERT OR IGNORE INTO memory_hidden_refs(media_id, range_id) " +
            "SELECT id, :rangeId FROM media WHERE day_taken BETWEEN :startDay AND :endDay"
    )
    suspend fun bindHiddenRange(rangeId: Long, startDay: Int, endDay: Int)

    @Query("DELETE FROM memory_hidden_refs WHERE range_id = :rangeId")
    suspend fun unbindHiddenRange(rangeId: Long)

    @Query("SELECT COUNT(*) FROM memory_hidden_refs WHERE media_id = :mediaId")
    suspend fun hiddenRefCount(mediaId: Long): Int

    @Query("SELECT * FROM memory_type_prefs")
    fun observeTypePrefs(): Flow<List<MemoryTypePrefEntity>>

    @Query("SELECT * FROM memory_type_prefs") suspend fun typePrefs(): List<MemoryTypePrefEntity>

    @Upsert suspend fun putTypePref(row: MemoryTypePrefEntity)

    @Query("SELECT * FROM memory_person_blocks")
    fun observePersonBlocks(): Flow<List<MemoryPersonBlockEntity>>

    @Query("SELECT * FROM memory_person_blocks")
    suspend fun personBlocks(): List<MemoryPersonBlockEntity>

    @Upsert suspend fun putPersonBlock(row: MemoryPersonBlockEntity)

    @Query("DELETE FROM memory_person_blocks WHERE person_id = :personId")
    suspend fun deletePersonBlock(personId: Long)

    @Query("SELECT * FROM memory_place_blocks ORDER BY place_key")
    fun observePlaceBlocks(): Flow<List<MemoryPlaceBlockEntity>>

    @Query("SELECT * FROM memory_place_blocks ORDER BY place_key")
    suspend fun placeBlocks(): List<MemoryPlaceBlockEntity>

    @Upsert suspend fun putPlaceBlock(row: MemoryPlaceBlockEntity)

    @Query("DELETE FROM memory_place_blocks WHERE place_key = :placeKey")
    suspend fun deletePlaceBlock(placeKey: String)

    @Query("SELECT * FROM memory_subjects WHERE story_id IN (:storyIds)")
    suspend fun subjectsFor(storyIds: List<String>): List<MemorySubjectEntity>

    @Query("DELETE FROM memory_subjects WHERE story_id = :storyId")
    suspend fun deleteSubjects(storyId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSubjects(rows: List<MemorySubjectEntity>)

    // ---- surfaces and selection ----

    @Insert suspend fun insertSurfaceLog(row: MemorySurfaceLogEntity)

    @Query(
        "SELECT COUNT(*) FROM memory_surface_log WHERE story_id = :storyId AND shown_at_ms >= :since"
    )
    suspend fun shownCount(storyId: String, since: Long): Int

    @Query("DELETE FROM memory_surface_log WHERE shown_at_ms < :before")
    suspend fun pruneSurfaceLog(before: Long)

    @Upsert suspend fun putSelection(row: MemorySelectionCacheEntity)

    @Query(
        "SELECT * FROM memory_selection_cache WHERE surface = :surface ORDER BY generated_at_ms DESC LIMIT 1"
    )
    suspend fun selection(surface: Int): MemorySelectionCacheEntity?

    @Query(
        "DELETE FROM memory_selection_cache WHERE surface = :surface AND snapshot_revision != :revision"
    )
    suspend fun pruneSelection(surface: Int, revision: Long)

    // ---- flashback buckets ----

    @Query("SELECT day, count FROM memory_buckets WHERE kind = :kind AND day IN (:days)")
    suspend fun bucketCounts(kind: Int, days: List<Int>): List<MemoryBucketCountRow>

    @Query(
        "SELECT day, count FROM memory_buckets WHERE kind = :kind AND day BETWEEN :startDay AND :endDay " +
            "ORDER BY day"
    )
    suspend fun bucketRange(kind: Int, startDay: Int, endDay: Int): List<MemoryBucketCountRow>

    @Query("SELECT IFNULL(SUM(count), 0) FROM memory_buckets WHERE kind = :kind")
    suspend fun bucketTotal(kind: Int): Int

    @Query("SELECT * FROM memory_buckets ORDER BY kind, day DESC LIMIT :limit")
    suspend fun buckets(limit: Int): List<MemoryBucketEntity>

    // ---- candidate rows (policy already applied) ----

    @Query(
        """
        SELECT m.id AS media_id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees,
               m.sort_taken, m.day_taken, m.width_px, m.height_px,
               EXISTS (SELECT 1 FROM favorites f WHERE f.media_id = m.id) AS favorite
        FROM media m
        WHERE m.day_taken = :day AND m.accessible = 1 AND m.hidden = 0
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        ORDER BY m.sort_taken DESC, m.id DESC
        LIMIT :limit
        """
    )
    suspend fun mediaOnDay(day: Int, limit: Int): List<MemoryMediaRow>

    @Query(
        """
        SELECT m.id AS media_id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees,
               m.sort_taken, m.day_taken, m.width_px, m.height_px,
               EXISTS (SELECT 1 FROM favorites f WHERE f.media_id = m.id) AS favorite
        FROM media m
        WHERE m.day_taken BETWEEN :startDay AND :endDay AND m.accessible = 1 AND m.hidden = 0
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        ORDER BY m.sort_taken ASC, m.id ASC
        LIMIT :limit
        """
    )
    suspend fun mediaInRange(startDay: Int, endDay: Int, limit: Int): List<MemoryMediaRow>

    /** Newest-first variant for windows larger than [limit]; callers re-sort chronologically. */
    @Query(
        """
        SELECT m.id AS media_id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees,
               m.sort_taken, m.day_taken, m.width_px, m.height_px,
               EXISTS (SELECT 1 FROM favorites f WHERE f.media_id = m.id) AS favorite
        FROM media m
        WHERE m.day_taken BETWEEN :startDay AND :endDay AND m.accessible = 1 AND m.hidden = 0
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        ORDER BY m.sort_taken DESC, m.id DESC
        LIMIT :limit
        """
    )
    suspend fun mediaInRangeRecent(startDay: Int, endDay: Int, limit: Int): List<MemoryMediaRow>

    /** Located images/videos for trip and place clustering; coordinates must both exist. */
    @Query(
        """
        SELECT m.id AS media_id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees,
               m.sort_taken, m.day_taken, m.width_px, m.height_px,
               EXISTS (SELECT 1 FROM favorites f WHERE f.media_id = m.id) AS favorite,
               mm.latitude, mm.longitude, mm.accuracy, mm.place_name
        FROM media m JOIN media_metadata mm ON mm.media_id = m.id
        WHERE m.day_taken BETWEEN :startDay AND :endDay
          AND m.accessible = 1 AND m.hidden = 0
          AND mm.latitude IS NOT NULL AND mm.longitude IS NOT NULL
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        ORDER BY m.sort_taken ASC, m.id ASC
        LIMIT :limit
        """
    )
    suspend fun locatedMedia(startDay: Int, endDay: Int, limit: Int): List<MemoryLocatedRow>

    /** Images in a range for tight-burst detection; temporal proximity is the first gate. */
    @Query(
        """
        SELECT m.id AS media_id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees,
               m.sort_taken, m.day_taken, m.width_px, m.height_px,
               EXISTS (SELECT 1 FROM favorites f WHERE f.media_id = m.id) AS favorite
        FROM media m
        WHERE m.day_taken BETWEEN :startDay AND :endDay AND m.kind = 0
          AND m.accessible = 1 AND m.hidden = 0
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        ORDER BY m.sort_taken ASC, m.id ASC
        LIMIT :limit
        """
    )
    suspend fun burstMedia(startDay: Int, endDay: Int, limit: Int): List<MemoryMediaRow>

    /** Deterministic year counts, after the same date/visibility gate as membership. */
    @Query(
        """
        SELECT IFNULL(SUM(CASE WHEN m.kind = 0 THEN 1 ELSE 0 END), 0) AS photos,
               IFNULL(SUM(CASE WHEN m.kind = 1 THEN 1 ELSE 0 END), 0) AS videos,
               COUNT(DISTINCT m.day_taken) AS days,
               (SELECT COUNT(*) FROM media x
                 WHERE x.day_taken BETWEEN :startDay AND :endDay
                   AND x.hidden = 0 AND x.accessible = 0) AS inaccessible
        FROM media m
        WHERE m.day_taken BETWEEN :startDay AND :endDay
          AND m.accessible = 1 AND m.hidden = 0
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        """
    )
    suspend fun yearStats(startDay: Int, endDay: Int): YearStatsRow

    /** Existing resolved place names in a year; an empty list means "not derivable", not zero. */
    @Query(
        """
        SELECT mm.place_name AS place_name, COUNT(*) AS count
        FROM media m JOIN media_metadata mm ON mm.media_id = m.id
        WHERE m.day_taken BETWEEN :startDay AND :endDay
          AND m.accessible = 1 AND m.hidden = 0
          AND mm.place_name IS NOT NULL AND TRIM(mm.place_name) != ''
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        GROUP BY mm.place_name
        ORDER BY count DESC, mm.place_name ASC
        LIMIT :limit
        """
    )
    suspend fun yearPlaceNames(startDay: Int, endDay: Int, limit: Int): List<PlaceCountRow>

    /** Distinct user-named, visible people with a current face in the year. */
    @Query(
        """
        SELECT DISTINCT f.person_id AS person_id
        FROM faces f JOIN media m ON m.id = f.media_id
        JOIN persons p ON p.id = f.person_id
        WHERE f.assignment IN (0, 1, 2, 3)
          AND p.name IS NOT NULL AND TRIM(p.name) != '' AND p.hidden = 0
          AND m.day_taken BETWEEN :startDay AND :endDay
          AND m.accessible = 1 AND m.hidden = 0
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        LIMIT :limit
        """
    )
    suspend fun yearPeople(startDay: Int, endDay: Int, limit: Int): List<YearPersonRow>

    /**
     * Current object labels for the closed theme vocabulary. Documents are excluded with the
     * existing semantic document verdict; this is the memories-only safety proxy.
     */
    @Query(
        """
        SELECT o.media_id, o.label, o.best_score, m.uri, m.kind, m.duration_ms, m.revision,
               m.orientation_degrees, m.sort_taken, m.day_taken, m.width_px, m.height_px,
               EXISTS (SELECT 1 FROM favorites f WHERE f.media_id = m.id) AS favorite
        FROM media_objects o JOIN media m ON m.id = o.media_id AND m.revision = o.revision
        WHERE o.label IN (:labels) AND o.best_score >= :floor
          AND m.kind = 0 AND m.accessible = 1 AND m.hidden = 0
          AND m.day_taken BETWEEN :startDay AND :endDay
          AND NOT EXISTS (SELECT 1 FROM media_documents d WHERE d.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        ORDER BY m.sort_taken DESC, m.id DESC
        LIMIT :limit
        """
    )
    suspend fun themeObjects(
        labels: List<String>,
        floor: Float,
        startDay: Int,
        endDay: Int,
        limit: Int,
    ): List<ThemeObjectRow>

    /**
     * Cheap stamps for tables that feed the non-date providers. Read once per materialization,
     * never per frame: objects/vectors/documents/metadata changes must invalidate the checkpoint.
     */
    @Query(
        "SELECT (SELECT IFNULL(MAX(rowid), 0) FROM media_objects) + " +
            "(SELECT IFNULL(MAX(seq), 0) FROM media_vectors) + " +
            "(SELECT IFNULL(MAX(read_at), 0) FROM media_metadata) + " +
            "(SELECT IFNULL(MAX(updated_at), 0) FROM media_documents) AS stamp"
    )
    suspend fun featureStamp(): Long

    /** True when the catalog has at least one visible, non-hidden capture item. */
    @Query("SELECT EXISTS(SELECT 1 FROM media WHERE accessible = 1 AND hidden = 0)")
    suspend fun hasVisibleMedia(): Boolean

    /**
     * Cheap change stamp: ingest high-water mark plus the visible day-bucket totals. Date edits,
     * visibility flips and new imports all change it; it reads only small tables/indexes.
     */
    @Query(
        "SELECT (SELECT IFNULL(MAX(id), 0) FROM media) * 1000003 + " +
            "(SELECT IFNULL(SUM(count), 0) FROM date_buckets) AS stamp"
    )
    suspend fun catalogStamp(): Long

    /**
     * Small people stamp for person stories: a rename, merge, hide or correction updates
     * `persons.updated_at` (see PeopleDao.refreshPersons), and the person count catches new groups.
     * Never scans `faces`.
     */
    @Query(
        "SELECT (SELECT COUNT(*) FROM persons) * 1000003 + " +
            "(SELECT IFNULL(MAX(updated_at), 0) FROM persons) + " +
            "(SELECT IFNULL(SUM(photo_count), 0) FROM persons) AS stamp"
    )
    suspend fun peopleStamp(): Long

    // ---- people over years ----

    @Query(
        "SELECT id, name, photo_count FROM persons WHERE hidden = 0 AND photo_count > 0 " +
            "AND name IS NOT NULL ORDER BY photo_count DESC, id ASC LIMIT :limit"
    )
    suspend fun namedPeople(limit: Int): List<MemoryPersonRow>

    @Query(
        """
        SELECT f.media_id, m.day_taken, f.quality
        FROM faces f JOIN media m ON m.id = f.media_id
        WHERE f.person_id = :personId AND f.assignment IN (0, 1, 2, 3)
          AND m.accessible = 1 AND m.hidden = 0
          AND m.day_taken != -2147483648
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_refs r WHERE r.media_id = m.id)
          AND NOT EXISTS (SELECT 1 FROM memory_hidden_ranges h
                          WHERE h.start_day <= m.day_taken AND h.end_day >= m.day_taken)
        ORDER BY IFNULL(f.quality, 0) DESC, m.sort_taken DESC
        LIMIT :limit
        """
    )
    suspend fun personMedia(personId: Long, limit: Int): List<PersonMediaRow>
}

/** Minimal person projection for chronological memories. */
data class MemoryPersonRow(
    val id: Long,
    val name: String?,
    @ColumnInfo(name = "photo_count") val photoCount: Int,
)
