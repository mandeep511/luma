package app.luma.core.database

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * Keeps `date_buckets` exactly in step with `media`: every insert, delete, scope change or re-dated
 * row adjusts three counters (one per sort mode) in O(log buckets), inside the same transaction as
 * the row change. Nothing ever rebuilds the buckets by scanning the library, and a reader can never
 * see counts that disagree with the rows (both come from one snapshot).
 *
 * Room has no declarative triggers, so they are created on every open with `IF NOT EXISTS`
 * (idempotent, microseconds). Room's schema validation covers tables and indices only; the
 * `CatalogTriggersTest` asserts the trigger semantics instead.
 *
 * Sort ordinals: 0 = Taken (`day_taken`), 1 = Added (`day_added`), 2 = Modified (`day_modified`).
 */
internal object CatalogTriggers {
    private fun increment(row: String) =
        """
        INSERT INTO date_buckets(sort, day, count)
        VALUES (0, $row.day_taken, 1), (1, $row.day_added, 1), (2, $row.day_modified, 1)
        ON CONFLICT(sort, day) DO UPDATE SET count = count + 1;
        """

    private fun decrement(row: String) =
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

    private const val WATCHED = "accessible, day_taken, day_added, day_modified"

    /**
     * Room's @Update rewrites every column, so UPDATE OF fires even when nothing that affects the
     * buckets changed (a revision-only update). Only real moves touch the bucket table.
     */
    private const val MOVED =
        "(OLD.accessible IS NOT NEW.accessible OR OLD.day_taken IS NOT NEW.day_taken " +
            "OR OLD.day_added IS NOT NEW.day_added OR OLD.day_modified IS NOT NEW.day_modified)"

    val statements: List<String> =
        listOf(
            """
            CREATE TRIGGER IF NOT EXISTS media_buckets_insert AFTER INSERT ON media
            WHEN NEW.accessible = 1 BEGIN ${increment("NEW")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_buckets_delete AFTER DELETE ON media
            WHEN OLD.accessible = 1 BEGIN ${decrement("OLD")} END
            """,
            // An UPDATE OF any watched column moves the row out of its old buckets and into its
            // new ones; unchanged values net to zero.
            """
            CREATE TRIGGER IF NOT EXISTS media_buckets_moved_old AFTER UPDATE OF $WATCHED ON media
            WHEN OLD.accessible = 1 AND $MOVED BEGIN ${decrement("OLD")} END
            """,
            """
            CREATE TRIGGER IF NOT EXISTS media_buckets_moved_new AFTER UPDATE OF $WATCHED ON media
            WHEN NEW.accessible = 1 AND $MOVED BEGIN ${increment("NEW")} END
            """,
        )

    fun create(connection: SQLiteConnection) {
        statements.forEach { connection.execSQL(it.trimIndent()) }
    }

    val callback: RoomDatabase.Callback =
        object : RoomDatabase.Callback() {
            override suspend fun onOpen(connection: SQLiteConnection) {
                create(connection)
            }
        }
}
