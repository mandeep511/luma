package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.Update
import androidx.room3.Upsert
import app.luma.core.database.IndexScope
import app.luma.core.database.model.FaceClusterEntity
import app.luma.core.database.model.FaceConstraintEntity
import app.luma.core.database.model.FaceEntity
import app.luma.core.database.model.PersonEntity
import kotlinx.coroutines.flow.Flow

/** One face row's photo→person pair, for search presence. */
data class MediaPersonRow(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "person_id") val personId: Long,
)

/** A person with the cover face's photo resolved (one query for the People grid). */
data class PersonRow(
    val id: Long,
    val name: String?,
    @ColumnInfo(name = "cover_face_id") val coverFaceId: Long?,
    @ColumnInfo(name = "cover_media_id") val coverMediaId: Long?,
    @ColumnInfo(name = "cover_pinned") val coverPinned: Boolean,
    @ColumnInfo(name = "photo_count") val photoCount: Int,
    @ColumnInfo(name = "is_me") val isMe: Boolean,
    val hidden: Boolean,
    @ColumnInfo(name = "pending_review") val pendingReview: Int,
)

/**
 * A narrow row for the nearby-photo pass: only the identity and its timeline key cross the database
 * boundary. The image vectors are fetched in bounded pages by [PeopleDao.nearbyQuants].
 */
data class NearbyMediaRow(
    val id: Long,
    @ColumnInfo(name = "sort_key") val sortKey: Long,
)

/** A quantized whole-image vector for one current, visible media item. */
data class NearbyVectorRow(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    val quant: ByteArray,
)

/** Two-stage face pipeline counts: faces the detector found, and how many can be grouped. */
data class FaceLearningRow(
    /** Real observations excluding "Not a face" (assignment 5). */
    val detected: Int,
    /** Observations with an identity vector, plus manual tags (assignment 3), which need none. */
    val learned: Int,
)

/**
 * One face for the debug-only threshold calibration. [name] is the person's user-provided name
 * (null for an unnamed group); [embedding] is the int8 identity vector, never pixels.
 */
data class CalibrationFaceRow(
    val id: Long,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "person_id") val personId: Long?,
    val assignment: Int,
    val embedding: ByteArray?,
    val name: String?,
)

/** A review candidate: the face plus the cell fields of its photo. */
data class ReviewRow(
    val id: Long,
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "box_l") val boxLeft: Float,
    @ColumnInfo(name = "box_t") val boxTop: Float,
    @ColumnInfo(name = "box_r") val boxRight: Float,
    @ColumnInfo(name = "box_b") val boxBottom: Float,
    val quality: Float?,
    @ColumnInfo(name = "size_px") val sizePx: Int,
    val frontal: Boolean,
    val sharp: Boolean,
    val occluded: Boolean,
    @ColumnInfo(name = "person_id") val personId: Long?,
    @ColumnInfo(name = "cluster_id") val clusterId: Long?,
    val assignment: Int,
    val uri: String,
    val revision: Long,
)

private const val PERSON_SELECT =
    """
    SELECT p.id, p.name, p.cover_face_id,
           (SELECT f.media_id FROM faces f WHERE f.id = p.cover_face_id) AS cover_media_id,
           p.cover_pinned, p.photo_count, p.is_me, p.hidden, p.pending_review
    FROM persons p
    """

@Dao
interface PeopleDao {
    /**
     * "You" first, then named people by name, then unnamed groups by photo count. A person marked
     * "You" is kept even when no in-scope photo is left, so identity never disappears just because
     * a folder was turned out of the AI scope; the row says 0 photos honestly.
     */
    @Query(
        "$PERSON_SELECT WHERE (:includeHidden = 1 OR p.hidden = 0) " +
            "AND (p.photo_count > 0 OR p.is_me = 1) " +
            "ORDER BY p.is_me DESC, (p.name IS NULL) ASC, p.name COLLATE NOCASE ASC, " +
            "p.photo_count DESC, p.id ASC"
    )
    fun observePeople(includeHidden: Boolean): Flow<List<PersonRow>>

    /**
     * The person page keeps existing while it still has evidence. A person with no in-scope photos
     * but stored out-of-scope faces keeps its honest empty page; a person whose face rows are gone
     * (or a shell that never had one) reads as gone, exactly as before. "You" is kept even with no
     * evidence, because identity is the user's decision.
     */
    @Query(
        "$PERSON_SELECT WHERE p.id = :id AND (p.photo_count > 0 OR p.is_me = 1 OR " +
            "EXISTS (SELECT 1 FROM faces f WHERE f.person_id = p.id AND f.assignment >= 0))"
    )
    fun observePerson(id: Long): Flow<PersonRow?>

    /**
     * Faces found vs faces with an identity vector, for the People screen's two-stage status. One
     * aggregate over the same table the person pages page; no estimation. "Not a face" is
     * assignment 5 and manual tags are assignment 3 (see `FaceAssignment` ordinals).
     */
    @Query(
        """SELECT COUNT(*) AS detected,
                  IFNULL(SUM(CASE WHEN f.embedding IS NOT NULL OR f.assignment = 3 THEN 1 ELSE 0 END), 0)
                      AS learned
           FROM faces f JOIN media m ON m.id = f.media_id
           WHERE f.assignment BETWEEN 0 AND 4 AND m.accessible = 1 AND m.hidden = 0
             AND ${IndexScope.MEDIA}"""
    )
    fun observeFaceLearning(): Flow<FaceLearningRow>

    @Query("$PERSON_SELECT WHERE p.is_me = 1 LIMIT 1") fun observeMe(): Flow<PersonRow?>

    @Query("SELECT * FROM persons WHERE is_me = 1 LIMIT 1") suspend fun me(): PersonEntity?

    @Query("SELECT * FROM persons WHERE id = :id") suspend fun person(id: Long): PersonEntity?

    @Query("SELECT * FROM persons WHERE id IN (:ids)")
    suspend fun persons(ids: List<Long>): List<PersonEntity>

    @Query("SELECT * FROM persons WHERE hidden = 0 AND photo_count > 0 ORDER BY id")
    suspend fun peopleWithPhotos(): List<PersonEntity>

    @Insert suspend fun insertPerson(row: PersonEntity): Long

    @Update suspend fun updatePerson(row: PersonEntity)

    @Upsert suspend fun upsertPersons(rows: List<PersonEntity>)

    @Query("DELETE FROM persons WHERE id IN (:ids)") suspend fun deletePersons(ids: List<Long>)

    /**
     * Removes unnamed automatic person shells left by earlier generations: no face rows, no
     * cluster reference, and not the owner's "me" or hidden state. Constraints that point only at
     * such an empty shell are stale (a cannot-link to a person with no faces has no effect) and are
     * removed with it. Named rows and any row with evidence are retained.
     */
    @Query(
        """
        DELETE FROM face_constraints
        WHERE person_id IN (
            SELECT id FROM persons p
            WHERE p.name IS NULL AND p.is_me = 0 AND p.hidden = 0
              AND NOT EXISTS (SELECT 1 FROM faces f WHERE f.person_id = p.id)
              AND NOT EXISTS (SELECT 1 FROM face_clusters fc WHERE fc.person_id = p.id)
        )
        """
    )
    suspend fun deleteConstraintsOfEmptyUnnamedPersons()

    @Query(
        """
        DELETE FROM persons
        WHERE name IS NULL AND is_me = 0 AND hidden = 0
          AND NOT EXISTS (SELECT 1 FROM faces f WHERE f.person_id = persons.id)
          AND NOT EXISTS (SELECT 1 FROM face_clusters fc WHERE fc.person_id = persons.id)
        """
    )
    suspend fun deleteEmptyUnnamedPersons()

    @androidx.room3.Transaction
    suspend fun pruneEmptyUnnamedPersons() {
        deleteConstraintsOfEmptyUnnamedPersons()
        deleteEmptyUnnamedPersons()
    }

    @Query("UPDATE persons SET is_me = 0 WHERE is_me = 1") suspend fun clearMe()

    /** Persons with at least one face in [folderId], for a scope-change refresh. */
    @Query(
        "SELECT DISTINCT f.person_id FROM faces f JOIN media m ON m.id = f.media_id " +
            "WHERE m.folder_id = :folderId AND f.person_id IS NOT NULL"
    )
    suspend fun personIdsInFolder(folderId: Long): List<Long>

    /**
     * Recomputes photo count, review count and (unless pinned) the cover for [ids]. Counts visible
     * photos only; runs per affected person at correction time (index `(person_id, sort_key,
     * media_id)`), never over the whole library.
     */
    @Query(
        """
        UPDATE persons SET
          photo_count = (SELECT COUNT(DISTINCT f.media_id) FROM faces f
                         JOIN media m ON m.id = f.media_id
                         WHERE f.person_id = persons.id AND f.assignment IN (1, 2, 3)
                           AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}),
          pending_review = (SELECT COUNT(*) FROM faces f
                            JOIN media m ON m.id = f.media_id
                            WHERE f.person_id = persons.id AND f.assignment = 1 AND f.ambiguous = 1
                              AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}),
          cover_face_id = CASE WHEN cover_pinned = 1 AND cover_face_id IS NOT NULL
                                AND EXISTS (SELECT 1 FROM faces c JOIN media m ON m.id = c.media_id
                                            WHERE c.id = persons.cover_face_id
                                              AND c.person_id = persons.id
                                              AND m.accessible = 1 AND m.hidden = 0
                                              AND ${IndexScope.MEDIA})
                               THEN cover_face_id
                               ELSE (SELECT f.id FROM faces f JOIN media m ON m.id = f.media_id
                                     WHERE f.person_id = persons.id AND f.assignment IN (1, 2, 3)
                                       AND m.accessible = 1 AND m.hidden = 0
                                       AND ${IndexScope.MEDIA}
                                     ORDER BY IFNULL(f.quality, 0) DESC, f.sort_key DESC LIMIT 1)
                          END,
          updated_at = :now
        WHERE id IN (:ids)
        """
    )
    suspend fun refreshPersons(ids: List<Long>, now: Long)

    // ---- faces ----

    @Query(
        "SELECT * FROM faces WHERE media_id = :mediaId AND assignment BETWEEN 0 AND 4 ORDER BY box_t, box_l"
    )
    fun observeFacesIn(mediaId: Long): Flow<List<FaceEntity>>

    @Query("SELECT * FROM faces WHERE media_id = :mediaId")
    suspend fun facesIn(mediaId: Long): List<FaceEntity>

    @Query(
        "SELECT DISTINCT f.media_id, f.person_id FROM faces f JOIN media m ON m.id = f.media_id " +
            "WHERE f.media_id IN (:mediaIds) AND f.person_id IS NOT NULL " +
            "AND f.assignment IN (1, 2, 3) AND m.accessible = 1 AND m.hidden = 0 " +
            "AND ${IndexScope.MEDIA}"
    )
    suspend fun peopleByMedia(mediaIds: List<Long>): List<MediaPersonRow>

    @Query("SELECT * FROM faces WHERE id = :id") suspend fun face(id: Long): FaceEntity?

    @Query("SELECT * FROM faces WHERE id IN (:ids)")
    suspend fun faces(ids: List<Long>): List<FaceEntity>

    @Query("SELECT * FROM faces WHERE person_id IN (:personIds)")
    suspend fun facesOf(personIds: List<Long>): List<FaceEntity>

    @Query(
        "SELECT f.* FROM faces f JOIN media m ON m.id = f.media_id " +
            "WHERE f.person_id IN (:personIds) AND m.accessible = 1 AND m.hidden = 0 " +
            "AND ${IndexScope.MEDIA}"
    )
    suspend fun visibleFacesOf(personIds: List<Long>): List<FaceEntity>

    @Insert suspend fun insertFace(row: FaceEntity): Long

    @Insert suspend fun insertFaces(rows: List<FaceEntity>): List<Long>

    @Upsert suspend fun upsertFaces(rows: List<FaceEntity>)

    @Query("DELETE FROM faces WHERE id IN (:ids)") suspend fun deleteFaces(ids: List<Long>)

    /**
     * Review candidates. Besides unresolved ambiguous observations, this includes faces in an
     * unowned automatic cluster that has at least two visible non-ambiguous photos: those clusters
     * are real multi-photo suggestions but have no person row, so the People grid cannot show them.
     * One-photo clusters are ungrouped at publication and deliberately excluded so the bounded
     * queue is not flooded with single observations.
     */
    @Query(
        """
        WITH cluster_photos AS (
          SELECT f.cluster_id AS cluster_id, COUNT(DISTINCT f.media_id) AS photos
          FROM faces f JOIN media m ON m.id = f.media_id
          WHERE f.cluster_id IS NOT NULL AND f.assignment IN (0, 1, 2, 3)
            AND f.ambiguous = 0 AND m.accessible = 1 AND m.hidden = 0
          GROUP BY f.cluster_id
        )
        SELECT f.id, f.media_id, f.box_l, f.box_t, f.box_r, f.box_b, f.quality, f.size_px,
               f.frontal, f.sharp, f.occluded, COALESCE(f.person_id, c.person_id) AS person_id,
               f.cluster_id, f.assignment, m.uri, m.revision
        FROM faces f JOIN media m ON m.id = f.media_id
        LEFT JOIN face_clusters c ON c.id = f.cluster_id
        LEFT JOIN cluster_photos cp ON cp.cluster_id = f.cluster_id
        WHERE (
            (f.assignment IN (0, 1) AND f.ambiguous = 1)
            OR (
              f.cluster_id IS NOT NULL AND f.person_id IS NULL AND c.person_id IS NULL
              AND f.ambiguous = 0 AND COALESCE(cp.photos, 0) >= 2
            )
          )
          AND (:personId IS NULL OR COALESCE(f.person_id, c.person_id) = :personId)
          AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        ORDER BY IFNULL(f.quality, 0) DESC, f.id ASC LIMIT :limit
        """
    )
    fun observeReview(personId: Long?, limit: Int): Flow<List<ReviewRow>>

    /** Person photo page; built by the data layer with row-value keyset SQL. */
    @RawQuery suspend fun page(query: RoomRawQuery): List<TimelineRow>

    // ---- clusters ----

    @Query(
        "SELECT * FROM face_clusters WHERE person_id = :personId ORDER BY face_count DESC, id ASC"
    )
    fun observeClusters(personId: Long): Flow<List<FaceClusterEntity>>

    /**
     * Prototype seeds for online clustering. Ambiguous rows are excluded: their assignment is
     * deliberately quarantined until the user resolves it, so they must not attract or move another
     * cluster. Confirming a face clears `ambiguous`, which makes it eligible again.
     */
    @Query(
        """
        WITH candidates AS (
          SELECT f.id, ROW_NUMBER() OVER (
            PARTITION BY (f.person_id IS NOT NULL), COALESCE(f.person_id, f.cluster_id)
            ORDER BY (f.assignment = 2) DESC, IFNULL(f.quality, 0) DESC, f.id ASC
          ) AS sample_rank
          FROM faces f JOIN media m ON m.id = f.media_id
          WHERE f.cluster_id IS NOT NULL AND f.embedding IS NOT NULL AND f.ambiguous = 0
              AND f.embedding_producer IS :producer
              AND (f.embedding_producer IS NULL OR f.embedding_revision = m.revision)
            AND (f.person_id IS NULL OR EXISTS (SELECT 1 FROM face_clusters c
                WHERE c.id = f.cluster_id AND c.person_id = f.person_id))
            AND f.assignment IN (0, 1, 2, 3) AND m.accessible = 1 AND m.hidden = 0
            AND ${IndexScope.MEDIA}
        )
        SELECT f.* FROM candidates c JOIN faces f ON f.id = c.id WHERE c.sample_rank <= :perIdentity
        """
    )
    suspend fun clusterSeeds(perIdentity: Int, producer: String? = null): List<FaceEntity>

    @Query("SELECT * FROM faces WHERE media_id IN (:mediaIds)")
    suspend fun facesInMedia(mediaIds: List<Long>): List<FaceEntity>

    @Query("SELECT * FROM face_clusters WHERE person_id IN (:personIds)")
    suspend fun clustersOf(personIds: List<Long>): List<FaceClusterEntity>

    @Query("SELECT * FROM face_clusters WHERE id IN (:ids)")
    suspend fun clustersOfIds(ids: List<Long>): List<FaceClusterEntity>

    @Query("SELECT * FROM faces WHERE cluster_id = :clusterId")
    suspend fun facesInCluster(clusterId: Long): List<FaceEntity>

    /** Counts eligible visible observations without loading the cluster's vectors. */
    @Query(
        """
        SELECT COUNT(*) FROM faces f JOIN media m ON m.id = f.media_id
        WHERE f.cluster_id = :clusterId AND f.assignment IN (0, 1, 2, 3) AND f.ambiguous = 0
          AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        """
    )
    suspend fun clusterFaceCount(clusterId: Long): Int

    /** Only the eight cover candidates cross the database boundary. */
    @Query(
        """
        SELECT f.id FROM faces f JOIN media m ON m.id = f.media_id
        WHERE f.cluster_id = :clusterId AND f.assignment IN (0, 1, 2, 3) AND f.ambiguous = 0
          AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        ORDER BY IFNULL(f.quality, 0) DESC, f.id ASC LIMIT 8
        """
    )
    suspend fun clusterRepresentativeIds(clusterId: Long): List<Long>

    /** A proposal only assigns undecided faces. Both positive and negative corrections win. */
    @Query(
        """
        UPDATE faces SET person_id = :personId, assignment = 1
        WHERE cluster_id = :clusterId AND assignment IN (0, 1) AND ambiguous = 0
          AND NOT EXISTS (SELECT 1 FROM face_constraints c WHERE c.face_id = faces.id)
          AND EXISTS (SELECT 1 FROM media m WHERE m.id = faces.media_id
                      AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA})
        """
    )
    suspend fun assignUnconstrainedClusterFaces(clusterId: Long, personId: Long)

    @Upsert suspend fun upsertClusters(rows: List<FaceClusterEntity>)

    @Insert suspend fun insertCluster(row: FaceClusterEntity): Long

    @Query(
        "DELETE FROM face_clusters WHERE id IN (:ids) AND NOT EXISTS " +
            "(SELECT 1 FROM faces WHERE cluster_id = face_clusters.id)"
    )
    suspend fun deleteEmptyClusters(ids: List<Long>)

    // ---- constraints ----

    @Query("SELECT * FROM face_constraints WHERE face_id IN (:faceIds)")
    suspend fun constraintsFor(faceIds: List<Long>): List<FaceConstraintEntity>

    /**
     * Debug-only threshold calibration: every visible observed face with its int8 identity and the
     * user's label. No pixels, boxes or paths leave the query. A "not a face" row is excluded
     * because it must never be a same-photo negative.
     */
    @Query(
        """
        SELECT f.id, f.media_id, f.person_id, f.assignment, f.embedding, p.name AS name
        FROM faces f
        JOIN media m ON m.id = f.media_id
        LEFT JOIN persons p ON p.id = f.person_id
        WHERE f.embedding IS NOT NULL AND f.assignment BETWEEN 0 AND 4
          AND f.embedding_producer = :producer AND f.embedding_revision = m.revision
          AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        ORDER BY f.id
        LIMIT :limit
        """
    )
    suspend fun calibrationFaces(limit: Int, producer: String): List<CalibrationFaceRow>

    /** Faces with an explicit "belongs to this person" constraint (user decision). */
    @Query("SELECT face_id FROM face_constraints WHERE kind = 0")
    suspend fun mustLinkFaceIds(): List<Long>

    @Query("SELECT * FROM face_constraints WHERE person_id IN (:personIds)")
    suspend fun constraintsOf(personIds: List<Long>): List<FaceConstraintEntity>

    @Insert suspend fun insertConstraints(rows: List<FaceConstraintEntity>): List<Long>

    @Upsert suspend fun upsertConstraints(rows: List<FaceConstraintEntity>)

    @Query("DELETE FROM face_constraints WHERE id IN (:ids)")
    suspend fun deleteConstraints(ids: List<Long>)

    @Query(
        "UPDATE faces SET person_id = NULL, cluster_id = NULL, assignment = 0, ambiguous = 0 WHERE assignment IN (0, 1) AND NOT EXISTS (SELECT 1 FROM face_constraints c WHERE c.face_id = faces.id) AND NOT EXISTS (SELECT 1 FROM media m WHERE m.id = faces.media_id AND m.accessible = 1 AND m.hidden = 0)"
    )
    suspend fun detachInvisibleAutomaticFaces()

    /** Explicit decisions are not automatic cluster members; publication normally detaches them. */
    @Query("SELECT * FROM faces WHERE assignment >= 2 AND cluster_id IS NOT NULL")
    suspend fun anchoredClusteredFaces(): List<FaceEntity>

    /**
     * Rebuild input: in-scope visible observations, excluding assignments already rejected. The
     * stored vectors of a folder turned out of scope stay in `faces`; they simply do not take part
     * in a new proposal and can rejoin instantly when the folder is turned back on.
     */
    @Query(
        "SELECT f.* FROM faces f JOIN media m ON m.id = f.media_id " +
            "WHERE m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA} " +
            "AND f.assignment >= 0 ORDER BY f.id"
    )
    suspend fun regroupFaces(): List<FaceEntity>

    @Query(
        "SELECT COUNT(*) FROM faces f JOIN media m ON m.id = f.media_id " +
            "WHERE m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}"
    )
    fun observeRegroupFaceCount(): Flow<Long>

    @Query(
        "SELECT COUNT(*) FROM faces f JOIN media m ON m.id = f.media_id " +
            "WHERE m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}"
    )
    suspend fun regroupFaceCount(): Long

    @Query(
        "DELETE FROM face_clusters WHERE NOT EXISTS (SELECT 1 FROM faces f WHERE f.cluster_id = face_clusters.id)"
    )
    suspend fun pruneUnreferencedClusters()

    /** Guarded cleanup for an invisible empty shell; only unnamed persons with no faces qualify. */
    @Query("SELECT COUNT(*) FROM faces WHERE person_id = :personId")
    suspend fun facesOfPersonCount(personId: Long): Long

    @Query("DELETE FROM face_constraints WHERE person_id = :personId")
    suspend fun deleteConstraintsForPerson(personId: Long)

    @Query("DELETE FROM face_constraints WHERE face_id = :faceId")
    suspend fun deleteConstraintsForFace(faceId: Long)

    @Query("DELETE FROM persons WHERE id = :personId")
    suspend fun deletePersonRow(personId: Long)

    @Query(
        "SELECT COUNT(*) FROM faces f JOIN media m ON m.id = f.media_id WHERE m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA} AND f.assignment IN (0,1,2,3) AND f.size_px >= 40 AND f.embedding IS NOT NULL AND f.embedding_producer IS NOT NULL"
    )
    suspend fun regroupComparableCount(): Long

    /** Newest face id: the incremental light refresh scans only ids above the last marker. */
    @Query("SELECT COALESCE(MAX(id), 0) FROM faces")
    suspend fun maxFaceId(): Long

    // ---- nearby photos (People "Nearby photos", opt-in) ----

    /**
     * Strong anchors for one person: an explicit/manual assignment, or an automatic face that is
     * large and confident enough to describe an event. One row per photo; duplicates from group
     * shots are collapsed by DISTINCT. Person photos without a whole-image vector are dropped by the
     * repository when it fetches [nearbyQuants].
     */
    @Query(
        """
        SELECT DISTINCT f.media_id AS id, m.sort_taken AS sort_key
        FROM faces f JOIN media m ON m.id = f.media_id
        WHERE f.person_id = :personId AND f.assignment IN (1, 2, 3) AND f.ambiguous = 0
          AND m.accessible = 1 AND m.hidden = 0 AND m.kind = 0
          AND m.sort_taken != :undated
          AND (f.assignment IN (2, 3) OR (f.size_px >= :minFacePx AND f.quality >= :minQuality))
          AND ${IndexScope.MEDIA}
        ORDER BY sort_key ASC, id ASC
        """
    )
    suspend fun nearbyAnchors(
        personId: Long,
        minFacePx: Int,
        minQuality: Float,
        undated: Long,
    ): List<NearbyMediaRow>

    /**
     * Visible images with a current whole-image vector in the anchor span. Identity keys are the
     * same fence search uses, so an edited or reindexed photo never inherits its old vector. Photos
     * already assigned to [personId] are excluded at the source.
     */
    @Query(
        """
        SELECT m.id, m.sort_taken AS sort_key
        FROM media m
        JOIN media_vectors v ON v.media_id = m.id AND v.space = 'image' AND v.model = :model
        JOIN kv_state k ON k.`key` = 'ml.image.identity:' || m.id
          AND k.value = :model || ':' || m.revision
        WHERE m.accessible = 1 AND m.hidden = 0 AND m.kind = 0
          AND m.sort_taken BETWEEN :minTime AND :maxTime AND m.sort_taken != :undated
          AND ${IndexScope.MEDIA}
          AND NOT EXISTS (
            SELECT 1 FROM faces f
            WHERE f.media_id = m.id AND f.person_id = :personId AND f.assignment IN (1, 2, 3)
          )
        ORDER BY m.sort_taken DESC, m.id DESC
        """
    )
    suspend fun nearbyCandidates(
        model: String,
        minTime: Long,
        maxTime: Long,
        undated: Long,
        personId: Long,
    ): List<NearbyMediaRow>

    /** Quantized vectors for a bounded page of current visible images. */
    @Query(
        """
        SELECT v.media_id, v.quant
        FROM media m
        JOIN media_vectors v ON v.media_id = m.id AND v.space = 'image' AND v.model = :model
        JOIN kv_state k ON k.`key` = 'ml.image.identity:' || m.id
          AND k.value = :model || ':' || m.revision
        WHERE m.id IN (:ids) AND m.accessible = 1 AND m.hidden = 0 AND m.kind = 0
          AND ${IndexScope.MEDIA}
        """
    )
    suspend fun nearbyQuants(model: String, ids: List<Long>): List<NearbyVectorRow>

    @Query("SELECT * FROM face_constraints ORDER BY id")
    suspend fun regroupConstraints(): List<FaceConstraintEntity>

    @Query("SELECT * FROM persons ORDER BY id") suspend fun regroupPersons(): List<PersonEntity>

    @Query("DELETE FROM kv_state WHERE key LIKE 'people.regroup.%'")
    suspend fun resetRegroupGeneration()

    // ---- purge (consent withdrawn with purge) ----

    @Query("DELETE FROM face_constraints") suspend fun purgeConstraints()

    @Query("DELETE FROM face_clusters") suspend fun purgeClusters()

    @Query("DELETE FROM faces") suspend fun purgeFaces()

    @Query("DELETE FROM persons") suspend fun purgePersons()

    @Query("UPDATE faces SET embedding = NULL") suspend fun purgeEmbeddings()

    // ---- purge reconcile: the whole-purge signature the runtime is reconciled against ----

    @Query("SELECT COUNT(*) FROM faces") suspend fun faceCount(): Long

    @Query("SELECT COUNT(*) FROM persons") suspend fun personCount(): Long

    @Query("SELECT COUNT(*) FROM face_clusters") suspend fun clusterCount(): Long

    @Query("SELECT COUNT(*) FROM face_constraints") suspend fun constraintCount(): Long
}
