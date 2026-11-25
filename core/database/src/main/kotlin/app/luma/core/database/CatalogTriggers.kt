package app.luma.core.database

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * The catalog's derived state, kept exactly in step with `media` by SQLite triggers inside the same
 * transaction as each row change, so nothing ever rebuilds a summary by scanning the library and a
 * reader never sees counts that disagree with the rows (both come from one snapshot):
 *
 * - `date_buckets`: three counters per day (one per sort mode) for timeline-visible rows
 *   (`accessible = 1 AND hidden = 0`). O(log buckets) per change.
 * - `folders`: item count, cover and latest sort time for rows in scope and not in Trash. A cover
 *   that leaves is replaced with one index probe on `(folder_id, accessible, sort_taken, id)`.
 * - `media_fts`: file name and folder path follow the row; place/OCR are written by the data layer.
 * - `collections.item_count` and the mirrored sort keys of `collection_members` and `faces`.
 * - Cascades: deleting a media row deletes its side rows (favorites, trash, metadata, overrides,
 *   OCR text, vectors, provenance, faces, candidate observations, edits, memberships).
 *
 * Room has no declarative triggers, so they are created on every open with `IF NOT EXISTS`
 * (idempotent, microseconds). Changing a trigger body means dropping it in a migration (see
 * [Migrations]). Room's schema validation covers tables and indices only; the catalog tests assert
 * the trigger semantics instead.
 *
 * Sort ordinals: 0 = Taken (`day_taken`), 1 = Added (`day_added`), 2 = Modified (`day_modified`).
 */
internal object CatalogTriggers {
    /** Timeline-visible. */
    private fun visible(row: String) = "($row.accessible = 1 AND $row.hidden = 0)"

    /**
     * Counted in its folder: in scope, not in Trash and not in Locked (excluded folders still
     * count). A locked photo must not leave a cover or a count behind in Folders.
     */
    private fun inFolder(row: String) = "($row.accessible = 1 AND ($row.hidden & 5) = 0)"

    private fun bucketIncrement(row: String) =
        """
        INSERT INTO date_buckets(sort, day, count)
        VALUES (0, $row.day_taken, 1), (1, $row.day_added, 1), (2, $row.day_modified, 1)
        ON CONFLICT(sort, day) DO UPDATE SET count = count + 1;
        """

    private fun bucketDecrement(row: String) =
        """
        UPDATE date_buckets SET count = count - 1
        WHERE (sort = 0 AND day = $row.day_taken)
           OR (sort = 1 AND day = $row.day_added)
           OR (sort = 2 AND day = $row.day_modified);
        DELETE FROM date_buckets
        WHERE count <= 0 AND ((sort = 0 AND day = $row.day_taken)
           OR (sort = 1 AND day = $row.day_added)
           OR (sort = 2 AND day = $row.day_modified));
        """

    private fun folderIncrement(row: String) =
        """
        UPDATE folders SET
          item_count = item_count + 1,
          cover_media_id = CASE
            WHEN latest_sort_time IS NULL OR $row.sort_taken > latest_sort_time
              OR ($row.sort_taken = latest_sort_time AND $row.id > IFNULL(cover_media_id, -1))
            THEN $row.id ELSE cover_media_id END,
          latest_sort_time = CASE
            WHEN latest_sort_time IS NULL OR $row.sort_taken > latest_sort_time
            THEN $row.sort_taken ELSE latest_sort_time END
        WHERE id = $row.folder_id;
        """

    private fun folderDecrement(row: String) =
        """
        UPDATE folders SET item_count = MAX(item_count - 1, 0) WHERE id = $row.folder_id;
        UPDATE folders SET (cover_media_id, latest_sort_time) = (
          SELECT id, sort_taken FROM media
          WHERE folder_id = $row.folder_id AND accessible = 1 AND (hidden & 5) = 0
          ORDER BY sort_taken DESC, id DESC LIMIT 1)
        WHERE id = $row.folder_id AND cover_media_id = $row.id;
        """

    private const val BUCKET_WATCHED = "accessible, hidden, day_taken, day_added, day_modified"

    /** Media eligibility class used by the flashback bucket index. */
    private const val BUCKET_ELIGIBLE = 1

    private const val BUCKET_VIDEO = 2

    private const val BUCKET_FAVORITE = 3

    private fun bucketAdd(kind: Int, row: String) =
        """
        INSERT INTO memory_buckets(kind, day, count) VALUES ($kind, $row.day_taken, 1)
        ON CONFLICT(kind, day) DO UPDATE SET count = count + 1;
        """

    private fun bucketRemove(kind: Int, row: String) =
        """
        UPDATE memory_buckets SET count = count - 1 WHERE kind = $kind AND day = $row.day_taken;
        DELETE FROM memory_buckets WHERE kind = $kind AND day = $row.day_taken AND count <= 0;
        """

    private const val MEMORY_MEDIA_MOVED =
        "(OLD.accessible IS NOT NEW.accessible OR OLD.hidden IS NOT NEW.hidden " +
            "OR OLD.day_taken IS NOT NEW.day_taken)"

    private const val MEMORY_VIDEO_MOVED =
        "(OLD.accessible IS NOT NEW.accessible OR OLD.hidden IS NOT NEW.hidden " +
            "OR OLD.day_taken IS NOT NEW.day_taken OR OLD.kind IS NOT NEW.kind)"

    /**
     * Room's @Update rewrites every column, so UPDATE OF fires even when nothing that affects the
     * buckets changed (a revision-only update). Only real moves touch the bucket table.
     */
    private const val BUCKET_MOVED =
        "(OLD.accessible IS NOT NEW.accessible OR OLD.hidden IS NOT NEW.hidden " +
            "OR OLD.day_taken IS NOT NEW.day_taken " +
            "OR OLD.day_added IS NOT NEW.day_added OR OLD.day_modified IS NOT NEW.day_modified)"

    private const val FOLDER_WATCHED = "folder_id, accessible, hidden, sort_taken"

    private val FOLDER_MOVED =
        "(OLD.folder_id IS NOT NEW.folder_id OR OLD.sort_taken IS NOT NEW.sort_taken " +
            "OR ${inFolder("OLD")} IS NOT ${inFolder("NEW")})"

    private fun refreshPeople(where: String, excluded: String = "NULL"): String {
        val visible =
            "f.person_id = persons.id AND m.accessible = 1 AND m.hidden = 0 " +
                "AND ${IndexScope.MEDIA} AND m.id IS NOT $excluded"
        val members = "$visible AND f.assignment IN (1, 2, 3)"
        val pinned =
            "cover_pinned = 1 AND EXISTS (SELECT 1 FROM faces f JOIN media m ON m.id = f.media_id WHERE $members AND f.id = persons.cover_face_id)"
        return """
            UPDATE persons SET
              photo_count = (SELECT COUNT(DISTINCT f.media_id) FROM faces f JOIN media m ON m.id = f.media_id WHERE $members),
              pending_review = (SELECT COUNT(*) FROM faces f JOIN media m ON m.id = f.media_id
                                WHERE $visible AND f.assignment = 1 AND f.ambiguous = 1),
              cover_pinned = CASE WHEN $pinned THEN 1 ELSE 0 END,
              cover_face_id = CASE WHEN $pinned THEN cover_face_id ELSE (
                SELECT f.id FROM faces f JOIN media m ON m.id = f.media_id WHERE $members
                ORDER BY IFNULL(f.quality, 0) DESC, f.sort_key DESC, f.id ASC LIMIT 1) END,
              updated_at = MAX(updated_at + 1, CAST(strftime('%s', 'now') AS INTEGER) * 1000)
            WHERE $where;
        """
    }

    private fun peopleIn(mediaId: String) =
        "id IN (SELECT person_id FROM faces WHERE media_id = $mediaId AND person_id IS NOT NULL)"

    /** Every trigger name this version creates; migrations drop older definitions by name. */
    val names: List<String> =
        listOf(
            "media_buckets_insert",
            "media_buckets_delete",
            "media_buckets_moved_old",
            "media_buckets_moved_new",
            "media_folder_insert",
            "media_folder_moved_old",
            "media_folder_moved_new",
            "media_fts_insert",
            "media_fts_update",
            "media_collections_visibility",
            "media_sort_key_sync",
            "media_cascade_delete",
            "media_analysis_revision",
            "media_people_visibility",
            "media_people_delete",
            "media_people_folder",
            "media_derived_revision",
            "media_derived_delete",
            "collection_member_insert",
            "collection_member_delete",
            "memory_bucket_eligible_insert",
            "memory_bucket_eligible_delete",
            "memory_bucket_eligible_moved_old",
            "memory_bucket_eligible_moved_new",
            "memory_bucket_video_insert",
            "memory_bucket_video_delete",
            "memory_bucket_video_moved_old",
            "memory_bucket_video_moved_new",
            "memory_bucket_favorite_insert",
            "memory_bucket_favorite_moved_old",
            "memory_bucket_favorite_moved_new",
            "memory_bucket_favorite_add",
            "memory_bucket_favorite_remove",
        )

    val statements: List<String> =
        listOf(
            """
            CREATE TRIGGER IF NOT EXISTS media_buckets_insert AFTER INSERT ON media
            WHEN ${visible("NEW")} BEGIN ${bucketIncrement("NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_buckets_delete AFTER DELETE ON media
            WHEN ${visible("OLD")} BEGIN ${bucketDecrement("OLD")} END
            """,
            // An UPDATE OF any watched column moves the row out of its old buckets and into its
            // new ones; unchanged values net to zero.
            """
            CREATE TRIGGER IF NOT EXISTS media_buckets_moved_old AFTER UPDATE OF $BUCKET_WATCHED ON media
            WHEN ${visible("OLD")} AND $BUCKET_MOVED BEGIN ${bucketDecrement("OLD")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_buckets_moved_new AFTER UPDATE OF $BUCKET_WATCHED ON media
            WHEN ${visible("NEW")} AND $BUCKET_MOVED BEGIN ${bucketIncrement("NEW")} END
            """,
            // Folders. Delete is folded into media_cascade_delete (one trigger per event keeps the
            // order of side effects explicit).
            """
            CREATE TRIGGER IF NOT EXISTS media_folder_insert AFTER INSERT ON media
            WHEN NEW.folder_id IS NOT NULL AND ${inFolder("NEW")} BEGIN ${folderIncrement("NEW")} END
            """,
            // Whichever of old/new fires first, the cover is re-derived from the table when the
            // moved row was the cover, so the end state is the same.
            """
            CREATE TRIGGER IF NOT EXISTS media_folder_moved_old AFTER UPDATE OF $FOLDER_WATCHED ON media
            WHEN OLD.folder_id IS NOT NULL AND ${inFolder("OLD")} AND $FOLDER_MOVED
            BEGIN ${folderDecrement("OLD")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_folder_moved_new AFTER UPDATE OF $FOLDER_WATCHED ON media
            WHEN NEW.folder_id IS NOT NULL AND ${inFolder("NEW")} AND $FOLDER_MOVED
            BEGIN ${folderIncrement("NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_fts_insert AFTER INSERT ON media BEGIN
              INSERT INTO media_fts(rowid, display_name, folder_path, place, ocr)
              VALUES (NEW.id, NEW.display_name, IFNULL(NEW.relative_path, ''), '', '');
            END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_fts_update AFTER UPDATE OF display_name, relative_path ON media
            WHEN OLD.display_name IS NOT NEW.display_name OR OLD.relative_path IS NOT NEW.relative_path
            BEGIN
              UPDATE media_fts SET display_name = NEW.display_name,
                folder_path = IFNULL(NEW.relative_path, '') WHERE rowid = NEW.id;
            END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_collections_visibility AFTER UPDATE OF accessible, hidden ON media
            WHEN ${visible("OLD")} IS NOT ${visible("NEW")} BEGIN
              UPDATE collections SET item_count = MAX(0, item_count +
                  (CASE WHEN ${visible("NEW")} THEN 1 ELSE -1 END))
              WHERE id IN (SELECT collection_id FROM collection_members WHERE media_id = NEW.id);
            END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_sort_key_sync AFTER UPDATE OF sort_taken ON media
            WHEN OLD.sort_taken IS NOT NEW.sort_taken BEGIN
              UPDATE collection_members SET sort_key = NEW.sort_taken WHERE media_id = NEW.id;
              UPDATE faces SET sort_key = NEW.sort_taken WHERE media_id = NEW.id;
            END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_cascade_delete AFTER DELETE ON media BEGIN
              UPDATE folders SET item_count = MAX(item_count - 1, 0)
                WHERE id = OLD.folder_id AND ${inFolder("OLD")};
              UPDATE folders SET (cover_media_id, latest_sort_time) = (
                SELECT id, sort_taken FROM media
                WHERE folder_id = OLD.folder_id AND accessible = 1 AND (hidden & 5) = 0
                ORDER BY sort_taken DESC, id DESC LIMIT 1)
                WHERE id = OLD.folder_id AND cover_media_id = OLD.id;
              UPDATE collections SET item_count = MAX(0, item_count - 1)
                WHERE ${visible("OLD")}
                  AND id IN (SELECT collection_id FROM collection_members WHERE media_id = OLD.id);
              DELETE FROM collection_members WHERE media_id = OLD.id;
              DELETE FROM media_fts WHERE rowid = OLD.id;
              UPDATE memory_buckets SET count = count - 1
                WHERE kind = $BUCKET_FAVORITE AND day = OLD.day_taken AND ${visible("OLD")}
                  AND EXISTS (SELECT 1 FROM favorites WHERE media_id = OLD.id);
              DELETE FROM memory_buckets
                WHERE kind = $BUCKET_FAVORITE AND day = OLD.day_taken AND count <= 0
                  AND ${visible("OLD")}
                  AND EXISTS (SELECT 1 FROM favorites WHERE media_id = OLD.id);
              DELETE FROM favorites WHERE media_id = OLD.id;
              DELETE FROM trash WHERE media_id = OLD.id;
              DELETE FROM media_metadata WHERE media_id = OLD.id;
              DELETE FROM media_overrides WHERE media_id = OLD.id;
              DELETE FROM media_text WHERE media_id = OLD.id;
              DELETE FROM media_objects WHERE media_id = OLD.id;
              DELETE FROM media_documents WHERE media_id = OLD.id;
              DELETE FROM media_vectors WHERE media_id = OLD.id;
              DELETE FROM cutout_hint WHERE media_id = OLD.id;
              DELETE FROM ai_provenance WHERE media_id = OLD.id;
              DELETE FROM edit_recipes WHERE media_id = OLD.id;
              DELETE FROM wardrobe_scans WHERE media_id = OLD.id;
              DELETE FROM garment_observations WHERE media_id = OLD.id AND status = 0;
              DELETE FROM memory_items WHERE media_id = OLD.id;
              DELETE FROM memory_read_items WHERE media_id = OLD.id;
              DELETE FROM memory_hidden_refs WHERE media_id = OLD.id;
              UPDATE memory_stories SET cover_media_id = NULL, cover_pinned = 0
                WHERE cover_media_id = OLD.id;
              DELETE FROM face_constraints
                WHERE face_id IN (SELECT id FROM faces WHERE media_id = OLD.id);
              DELETE FROM faces WHERE media_id = OLD.id;
            END
            """,
            // A changed file invalidates derived text and objects in the same transaction, so an
            // old revision is never searchable while its replacement is being analysed.
            """
            CREATE TRIGGER IF NOT EXISTS media_analysis_revision AFTER UPDATE OF revision ON media
            WHEN OLD.revision IS NOT NEW.revision BEGIN
              DELETE FROM media_text WHERE media_id = NEW.id;
              DELETE FROM media_objects WHERE media_id = NEW.id;
              DELETE FROM media_documents WHERE media_id = NEW.id;
              DELETE FROM cutout_hint WHERE media_id = NEW.id;
              UPDATE media_fts SET ocr = '' WHERE rowid = NEW.id;
            END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_people_visibility AFTER UPDATE OF accessible, hidden ON media
            WHEN OLD.revision IS NEW.revision AND ${visible("OLD")} IS NOT ${visible("NEW")}
            BEGIN ${refreshPeople(peopleIn("NEW.id"))} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_people_delete BEFORE DELETE ON media
            WHEN ${visible("OLD")}
            BEGIN ${refreshPeople(peopleIn("OLD.id"), excluded = "OLD.id")} END
            """,
            // A move between folders changes AI scope; the media row itself is otherwise unchanged.
            """
            CREATE TRIGGER IF NOT EXISTS media_people_folder AFTER UPDATE OF folder_id ON media
            WHEN ${IndexScope.media("OLD")} IS NOT ${IndexScope.media("NEW")}
            BEGIN ${refreshPeople(peopleIn("NEW.id"))} END
            """,
            // Negative assignments preserve older user decisions without exposing stale boxes.
            """
            CREATE TRIGGER IF NOT EXISTS media_derived_revision AFTER UPDATE OF revision ON media
            WHEN OLD.revision IS NOT NEW.revision BEGIN
              ${refreshPeople(peopleIn("NEW.id"), excluded = "NEW.id")}
              UPDATE faces SET assignment = -assignment - 1
                WHERE media_id = NEW.id AND assignment >= 0 AND
                  (assignment >= 2 OR EXISTS (SELECT 1 FROM face_constraints WHERE face_id = faces.id));
              DELETE FROM faces WHERE media_id = NEW.id AND assignment >= 0;
              DELETE FROM kv_state WHERE key = 'ml.image.identity:' || NEW.id;
            END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_derived_delete AFTER DELETE ON media
            BEGIN
              DELETE FROM kv_state WHERE key = 'ml.image.identity:' || OLD.id;
            END
            """,
            // Members only count while their media is visible. The cascade above deletes members
            // after the media row is gone, so these EXISTS checks never double-count it.
            """
            CREATE TRIGGER IF NOT EXISTS collection_member_insert AFTER INSERT ON collection_members
            WHEN EXISTS (SELECT 1 FROM media WHERE id = NEW.media_id AND accessible = 1 AND hidden = 0)
            BEGIN
              UPDATE collections SET item_count = item_count + 1 WHERE id = NEW.collection_id;
            END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS collection_member_delete AFTER DELETE ON collection_members
            WHEN EXISTS (SELECT 1 FROM media WHERE id = OLD.media_id AND accessible = 1 AND hidden = 0)
            BEGIN
              UPDATE collections SET item_count = MAX(0, item_count - 1) WHERE id = OLD.collection_id;
            END
            """,
            // Flashback candidate buckets: one (kind, local day) row per eligibility class. Kept by
            // triggers so an anniversary is always a point lookup and the index can never drift.
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_eligible_insert AFTER INSERT ON media
            WHEN ${visible("NEW")} BEGIN ${bucketAdd(BUCKET_ELIGIBLE, "NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_eligible_delete AFTER DELETE ON media
            WHEN ${visible("OLD")} BEGIN ${bucketRemove(BUCKET_ELIGIBLE, "OLD")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_eligible_moved_old
            AFTER UPDATE OF accessible, hidden, day_taken ON media
            WHEN ${visible("OLD")} AND $MEMORY_MEDIA_MOVED
            BEGIN ${bucketRemove(BUCKET_ELIGIBLE, "OLD")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_eligible_moved_new
            AFTER UPDATE OF accessible, hidden, day_taken ON media
            WHEN ${visible("NEW")} AND $MEMORY_MEDIA_MOVED
            BEGIN ${bucketAdd(BUCKET_ELIGIBLE, "NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_video_insert AFTER INSERT ON media
            WHEN ${visible("NEW")} AND NEW.kind = 1 BEGIN ${bucketAdd(BUCKET_VIDEO, "NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_video_delete AFTER DELETE ON media
            WHEN ${visible("OLD")} AND OLD.kind = 1 BEGIN ${bucketRemove(BUCKET_VIDEO, "OLD")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_video_moved_old
            AFTER UPDATE OF accessible, hidden, day_taken, kind ON media
            WHEN ${visible("OLD")} AND OLD.kind = 1 AND $MEMORY_VIDEO_MOVED
            BEGIN ${bucketRemove(BUCKET_VIDEO, "OLD")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_video_moved_new
            AFTER UPDATE OF accessible, hidden, day_taken, kind ON media
            WHEN ${visible("NEW")} AND NEW.kind = 1 AND $MEMORY_VIDEO_MOVED
            BEGIN ${bucketAdd(BUCKET_VIDEO, "NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_favorite_insert AFTER INSERT ON media
            WHEN ${visible("NEW")}
              AND EXISTS (SELECT 1 FROM favorites WHERE media_id = NEW.id)
            BEGIN ${bucketAdd(BUCKET_FAVORITE, "NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_favorite_moved_old
            AFTER UPDATE OF accessible, hidden, day_taken ON media
            WHEN ${visible("OLD")} AND $MEMORY_MEDIA_MOVED
              AND EXISTS (SELECT 1 FROM favorites WHERE media_id = OLD.id)
            BEGIN ${bucketRemove(BUCKET_FAVORITE, "OLD")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_favorite_moved_new
            AFTER UPDATE OF accessible, hidden, day_taken ON media
            WHEN ${visible("NEW")} AND $MEMORY_MEDIA_MOVED
              AND EXISTS (SELECT 1 FROM favorites WHERE media_id = NEW.id)
            BEGIN ${bucketAdd(BUCKET_FAVORITE, "NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_favorite_add AFTER INSERT ON favorites
            WHEN EXISTS (SELECT 1 FROM media WHERE id = NEW.media_id AND accessible = 1 AND hidden = 0)
            BEGIN
              INSERT INTO memory_buckets(kind, day, count)
              VALUES ($BUCKET_FAVORITE, (SELECT day_taken FROM media WHERE id = NEW.media_id), 1)
              ON CONFLICT(kind, day) DO UPDATE SET count = count + 1;
            END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS memory_bucket_favorite_remove AFTER DELETE ON favorites
            WHEN EXISTS (SELECT 1 FROM media WHERE id = OLD.media_id AND accessible = 1 AND hidden = 0)
            BEGIN
              UPDATE memory_buckets SET count = count - 1
              WHERE kind = $BUCKET_FAVORITE
                AND day = (SELECT day_taken FROM media WHERE id = OLD.media_id);
              DELETE FROM memory_buckets
              WHERE kind = $BUCKET_FAVORITE AND count <= 0
                AND day = (SELECT day_taken FROM media WHERE id = OLD.media_id);
            END
            """,
        )

    fun create(connection: SQLiteConnection) {
        statements.forEach { connection.execSQL(it.trimIndent()) }
    }

    /** Drops every trigger this or an earlier version may have created (used by migrations). */
    fun dropAll(connection: SQLiteConnection) {
        names.forEach { connection.execSQL("DROP TRIGGER IF EXISTS $it") }
    }

    val callback: RoomDatabase.Callback =
        object : RoomDatabase.Callback() {
            override suspend fun onOpen(connection: SQLiteConnection) {
                create(connection)
                val key = "'people.membership-repair.v1'"
                val pending = "NOT EXISTS (SELECT 1 FROM kv_state WHERE key = $key)"
                connection.execSQL(
                    """
                    UPDATE faces SET person_id = NULL
                    WHERE $pending AND assignment = 1 AND ambiguous = 1 AND person_id IS NOT NULL
                      AND NOT EXISTS (SELECT 1 FROM face_constraints c WHERE c.face_id = faces.id)
                """
                        .trimIndent()
                )
                connection.execSQL(refreshPeople(pending))
                connection.execSQL("INSERT OR IGNORE INTO kv_state (key, value) VALUES ($key, '1')")
            }
        }
}
