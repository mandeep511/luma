package app.luma.core.database

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * Schema migrations. Each one is additive and keeps the catalog (no forced rescan): new columns get
 * defaults, new tables start empty, derived tables are rebuilt from `media` in SQL.
 *
 * The CREATE statements mirror what Room generates for the entities (column affinity, nullability,
 * primary keys, defaults and index names are what Room's open-time validation compares). The
 * exported `schemas/.../3.json` is committed; the Room compiler re-exports it (and its identity
 * hash) on the next build.
 */
object Migrations {
    /**
     * v1 -> v2: library, details, search, people and wardrobe tables; `media.hidden` (Trash and
     * excluded folders hide rows without touching scope); visibility leads the timeline indices;
     * `folders.has_nomedia`; `media_fts` gains place/OCR columns and is filled from `media`. Folder
     * ids are backfilled by the first sync pass after the upgrade (triggers then maintain counts
     * and covers).
     */
    val MIGRATION_1_2: Migration =
        object : Migration(1, 2) {
            override suspend fun migrate(connection: SQLiteConnection) {
                // Old trigger bodies reference v1 semantics; onOpen recreates the v2 set.
                CatalogTriggers.dropAll(connection)
                V2.forEach { connection.execSQL(it) }
            }
        }

    /**
     * v2 -> v3: object labels (`media_objects`, current-revision reads) and OCR revision tracking
     * (`media_text.revision`, backfilled from `media`). The trigger set is recreated because the
     * media cascade now also deletes object rows; existing OCR text keeps its content, and rows are
     * only hidden from search once their file revision changes (never because of the upgrade).
     */
    val MIGRATION_2_3: Migration =
        object : Migration(2, 3) {
            override suspend fun migrate(connection: SQLiteConnection) {
                CatalogTriggers.dropAll(connection)
                V3.forEach { connection.execSQL(it) }
            }
        }

    /** v3 -> v4: revision-safe semantic document labels, separate from OCR evidence. */
    val MIGRATION_3_4: Migration =
        object : Migration(3, 4) {
            override suspend fun migrate(connection: SQLiteConnection) {
                CatalogTriggers.dropAll(connection)
                V4.forEach { connection.execSQL(it) }
            }
        }

    /**
     * v4 -> v5: memories. Story records, ordered membership, read state, suppression policy,
     * surface logs, the persisted selection list and the flashback bucket index. Existing photos
     * are bucketed by their already-resolved capture day; nothing in `media` changes.
     */
    val MIGRATION_4_5: Migration =
        object : Migration(4, 5) {
            override suspend fun migrate(connection: SQLiteConnection) {
                CatalogTriggers.dropAll(connection)
                V5.forEach { connection.execSQL(it) }
            }
        }

    /**
     * v5 -> v6: structured provider detail on stories (geo, year stats, theme) plus blocked places.
     * No derived rows are rebuilt; existing stories keep null detail until the next
     * materialization.
     */
    val MIGRATION_5_6: Migration =
        object : Migration(5, 6) {
            override suspend fun migrate(connection: SQLiteConnection) {
                V6.forEach { connection.execSQL(it) }
            }
        }

    /**
     * v6 -> v7: OCR line geometry for the viewer's on-photo text selection. Existing rows keep
     * their combined text and get an empty geometry string, so they stay searchable and the overlay
     * says "boxes aren't available" instead of inventing them. New reads write the box list
     * ([app.luma.core.model.OcrLineCodec]).
     */
    val MIGRATION_6_7: Migration =
        object : Migration(6, 7) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL(
                    "ALTER TABLE `media_text` ADD COLUMN `lines` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

    /**
     * v7 -> v8: one vector row per (item, model) instead of one per item.
     *
     * The semantic space migration needs the old space's vectors to survive beside the new ones so
     * they can be excluded by `model` (tagged) rather than overwritten asset by asset. Room cannot
     * change a primary key in place, so the table is rebuilt; every existing row is copied, which
     * means the current corpus keeps working unchanged and is simply the `model` that stays active.
     *
     * The catalog triggers name `media_vectors` (cascade delete), and SQLite refuses to drop a
     * table a trigger still references ("error in trigger media_cascade_delete: no such table").
     * Drop the set first, as every earlier table-rebuilding migration does, and recreate it
     * afterwards. Device v7 -> v8 without this threw and rolled back; the fixture in
     * `CatalogVectorMigrationTest` now installs that trigger so the regression is covered.
     */
    val MIGRATION_7_8: Migration =
        object : Migration(7, 8) {
            override suspend fun migrate(connection: SQLiteConnection) {
                CatalogTriggers.dropAll(connection)
                connection.execSQL(
                    table(
                        "media_vectors_new",
                        "`media_id` INTEGER NOT NULL, `space` TEXT NOT NULL, " +
                            "`model` TEXT NOT NULL, `seq` INTEGER NOT NULL, " +
                            "`bits` BLOB NOT NULL, `quant` BLOB NOT NULL, " +
                            "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`media_id`, `model`)",
                    )
                )
                connection.execSQL(
                    "INSERT OR REPLACE INTO `media_vectors_new` " +
                        "(`media_id`, `space`, `model`, `seq`, `bits`, `quant`, `updated_at`) " +
                        "SELECT `media_id`, `space`, `model`, `seq`, `bits`, `quant`, " +
                        "`updated_at` FROM `media_vectors`"
                )
                connection.execSQL("DROP TABLE `media_vectors`")
                connection.execSQL("ALTER TABLE `media_vectors_new` RENAME TO `media_vectors`")
                connection.execSQL(index("media_vectors", "seq", unique = true))
                CatalogTriggers.create(connection)
            }
        }

    /**
     * v8 -> v9: the Locked folder's private-file contract. The table starts empty; no media row or
     * derived row changes, and the existing `hidden` watch already removes a locked row from the
     * date and memory buckets. There is no vector-space change.
     */
    val MIGRATION_8_9: Migration =
        object : Migration(8, 9) {
            override suspend fun migrate(connection: SQLiteConnection) {
                // Folder counts and covers now ignore the Locked bit; old bodies would leave a
                // locked photo counted in its physical folder.
                CatalogTriggers.dropAll(connection)
                connection.execSQL(
                    table(
                        "vault_entries",
                        "`media_id` INTEGER NOT NULL, `file_name` TEXT NOT NULL, " +
                            "`state` INTEGER NOT NULL, `pending_delete` INTEGER NOT NULL, " +
                            "`source_uri` TEXT NOT NULL, `relative_path` TEXT, " +
                            "`display_name` TEXT NOT NULL, " +
                            "`mime_type` TEXT NOT NULL, `kind` INTEGER NOT NULL, " +
                            "`size_bytes` INTEGER NOT NULL, `width_px` INTEGER NOT NULL, " +
                            "`height_px` INTEGER NOT NULL, `orientation_degrees` INTEGER NOT NULL, " +
                            "`date_taken` INTEGER, `date_added` INTEGER NOT NULL, " +
                            "`date_modified` INTEGER NOT NULL, `sort_taken` INTEGER NOT NULL, " +
                            "`day_taken` INTEGER NOT NULL, `revision` INTEGER NOT NULL, " +
                            "`source_id` INTEGER NOT NULL, `folder_id` INTEGER, " +
                            "`locked_at` INTEGER NOT NULL, PRIMARY KEY(`media_id`)",
                    )
                )
                connection.execSQL(index("vault_entries", "state"))
                CatalogTriggers.create(connection)
            }
        }

    /**
     * v9 -> v10: the cutout hint's memory. One small row per viewed photo (verdict + statistics, no
     * alpha), so "once per photo, ever" survives a restart and the 200-photo calibration can be
     * exported without a second store. The alpha lives in `cacheDir/cutout-masks`.
     *
     * The step follows [MIGRATION_8_9] in this tree; both branches are integrated, so the chain is
     * 8 -> 9 (vault) -> 10 (cutout) and a real v8 database upgrades in two steps.
     *
     * The hint is a UI affordance, not a vector: `cutout_hint` has no `space` column and is
     * deliberately independent of the semantic space identity. A space migration or `SPACE_UNDO`
     * must not touch it.
     *
     * The cascade and revision triggers gain a `cutout_hint` delete, so deleting a photo or
     * revising its file cannot leave a stale promise behind. Trigger bodies changed, hence the
     * drop/recreate, as every earlier body change did.
     */
    val MIGRATION_9_10: Migration =
        object : Migration(9, 10) {
            override suspend fun migrate(connection: SQLiteConnection) {
                CatalogTriggers.dropAll(connection)
                connection.execSQL(
                    table(
                        "cutout_hint",
                        "`media_id` INTEGER NOT NULL, `revision` INTEGER NOT NULL, " +
                            "`model` TEXT NOT NULL, `verdict` TEXT NOT NULL, " +
                            "`features` TEXT NOT NULL, `glowed_at` INTEGER, " +
                            "`created_at` INTEGER NOT NULL, " +
                            "PRIMARY KEY(`media_id`, `revision`, `model`)",
                    )
                )
                connection.execSQL(index("cutout_hint", "created_at"))
                CatalogTriggers.create(connection)
            }
        }

    val MIGRATION_10_11: Migration =
        object : Migration(10, 11) {
            override suspend fun migrate(connection: SQLiteConnection) {
                connection.execSQL("ALTER TABLE faces ADD COLUMN embedding_producer TEXT")
                connection.execSQL("ALTER TABLE faces ADD COLUMN embedding_revision INTEGER")
            }
        }

    /**
     * v11 -> v12: the AI index scope. `folder_prefs.ai_indexed` defaults to 1, so every existing
     * folder keeps contributing exactly as before. The person summary triggers gain the scope
     * predicate (and a folder-move trigger), so they are recreated under the new bodies.
     */
    val MIGRATION_11_12: Migration =
        object : Migration(11, 12) {
            override suspend fun migrate(connection: SQLiteConnection) {
                CatalogTriggers.dropAll(connection)
                connection.execSQL(
                    "ALTER TABLE folder_prefs ADD COLUMN ai_indexed INTEGER NOT NULL DEFAULT 1"
                )
                CatalogTriggers.create(connection)
            }
        }

    val ALL: Array<Migration> =
        arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11,
            MIGRATION_11_12,
        )

    private fun table(name: String, body: String) = "CREATE TABLE IF NOT EXISTS `$name` ($body)"

    private fun index(table: String, vararg columns: String, unique: Boolean = false): String {
        val name = "index_${table}_${columns.joinToString("_")}"
        val cols = columns.joinToString(", ") { "`$it`" }
        return "CREATE ${if (unique) "UNIQUE " else ""}INDEX IF NOT EXISTS `$name` ON `$table` ($cols)"
    }

    private const val AI = "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL"

    private val V2: List<String> =
        listOf(
            // media: Gallery-side visibility, and visibility-leading indices.
            "ALTER TABLE `media` ADD COLUMN `hidden` INTEGER NOT NULL DEFAULT 0",
            "DROP INDEX IF EXISTS `index_media_accessible_day_taken_sort_taken_id`",
            "DROP INDEX IF EXISTS `index_media_accessible_day_added_date_added_id`",
            "DROP INDEX IF EXISTS `index_media_accessible_day_modified_date_modified_id`",
            "DROP INDEX IF EXISTS `index_media_folder_id_sort_taken_id`",
            index("media", "accessible", "hidden", "day_taken", "sort_taken", "id"),
            index("media", "accessible", "hidden", "day_added", "date_added", "id"),
            index("media", "accessible", "hidden", "day_modified", "date_modified", "id"),
            index("media", "folder_id", "accessible", "sort_taken", "id"),
            // folders
            "ALTER TABLE `folders` ADD COLUMN `has_nomedia` INTEGER NOT NULL DEFAULT 0",
            table(
                "folder_prefs",
                "`folder_id` INTEGER NOT NULL, `pinned` INTEGER NOT NULL, `pin_order` INTEGER NOT NULL, " +
                    "`excluded` INTEGER NOT NULL, `custom_label` TEXT, PRIMARY KEY(`folder_id`)",
            ),
            // FTS: rebuilt with place/OCR columns, filled from the catalog.
            "DROP TABLE IF EXISTS `media_fts`",
            "CREATE VIRTUAL TABLE IF NOT EXISTS `media_fts` USING FTS5(`display_name`, `folder_path`, " +
                "`place`, `ocr`, tokenize=`unicode61`)",
            "INSERT INTO media_fts(rowid, display_name, folder_path, place, ocr) " +
                "SELECT id, display_name, IFNULL(relative_path, ''), '', '' FROM media",
            // collections and favorites
            table(
                "collections",
                "$AI, `kind` INTEGER NOT NULL, `name` TEXT NOT NULL, `item_count` INTEGER NOT NULL, " +
                    "`cover_media_id` INTEGER, `cover_pinned` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, `query_json` TEXT, `pinned` INTEGER NOT NULL",
            ),
            index("collections", "pinned", "updated_at"),
            table(
                "collection_members",
                "`collection_id` INTEGER NOT NULL, `media_id` INTEGER NOT NULL, `added_at` INTEGER NOT NULL, " +
                    "`sort_key` INTEGER NOT NULL, PRIMARY KEY(`collection_id`, `media_id`)",
            ),
            index("collection_members", "media_id"),
            index("collection_members", "collection_id", "sort_key", "media_id"),
            table(
                "favorites",
                "`media_id` INTEGER NOT NULL, `favorited_at` INTEGER NOT NULL, PRIMARY KEY(`media_id`)",
            ),
            index("favorites", "favorited_at", "media_id"),
            // trash and the move journal
            table(
                "trash",
                "`media_id` INTEGER NOT NULL, `source_id` INTEGER NOT NULL, `original_relative_path` TEXT, " +
                    "`trashed_at` INTEGER NOT NULL, `expires_at` INTEGER NOT NULL, `system` INTEGER NOT NULL, " +
                    "`confirmed` INTEGER NOT NULL, PRIMARY KEY(`media_id`)",
            ),
            index("trash", "trashed_at", "media_id"),
            index("trash", "expires_at"),
            table(
                "move_ops",
                "$AI, `created_at` INTEGER NOT NULL, `dest_source_id` INTEGER NOT NULL, " +
                    "`dest_path` TEXT NOT NULL, `copy` INTEGER NOT NULL, `state` INTEGER NOT NULL, " +
                    "`finished_at` INTEGER",
            ),
            index("move_ops", "state"),
            table(
                "move_items",
                "`op_id` INTEGER NOT NULL, `media_id` INTEGER NOT NULL, `state` INTEGER NOT NULL, " +
                    "`source_uri` TEXT NOT NULL, `source_path` TEXT, `source_name` TEXT NOT NULL, " +
                    "`mime_type` TEXT NOT NULL, `video` INTEGER NOT NULL, `size_bytes` INTEGER NOT NULL, " +
                    "`dest_uri` TEXT, `dest_name` TEXT, `error` TEXT, PRIMARY KEY(`op_id`, `media_id`)",
            ),
            index("move_items", "state"),
            // details, overrides, edits
            table(
                "media_metadata",
                "`media_id` INTEGER NOT NULL, `revision` INTEGER NOT NULL, `read_at` INTEGER NOT NULL, " +
                    "`ok` INTEGER NOT NULL, `make` TEXT, `model` TEXT, `lens` TEXT, `focal_mm` REAL, " +
                    "`focal_35` INTEGER, `f_number` REAL, `exposure_s` REAL, `iso` INTEGER, `bias` REAL, " +
                    "`flash` INTEGER, `white_balance` TEXT, `software` TEXT, `taken_millis` INTEGER, " +
                    "`taken_has_offset` INTEGER NOT NULL, `utc_offset` INTEGER, `file_meta_millis` INTEGER, " +
                    "`latitude` REAL, `longitude` REAL, `altitude` REAL, `accuracy` REAL, " +
                    "`color_space` TEXT, `ultra_hdr` INTEGER NOT NULL, `motion_photo` INTEGER NOT NULL, " +
                    "`has_exif` INTEGER NOT NULL, `truncated_bytes` INTEGER, `place_name` TEXT, " +
                    "PRIMARY KEY(`media_id`)",
            ),
            table(
                "media_overrides",
                "`media_id` INTEGER NOT NULL, `date_millis` INTEGER, `date_offset` INTEGER, " +
                    "`date_set_at` INTEGER, `latitude` REAL, `longitude` REAL, `location_set_at` INTEGER, " +
                    "`strip_location` INTEGER, PRIMARY KEY(`media_id`)",
            ),
            table(
                "edit_recipes",
                "$AI, `media_id` INTEGER NOT NULL, `recipe_json` TEXT NOT NULL, " +
                    "`source_fingerprint` TEXT NOT NULL, `step_count` INTEGER NOT NULL, " +
                    "`saved_at` INTEGER NOT NULL, `active` INTEGER NOT NULL",
            ),
            index("edit_recipes", "media_id", "saved_at"),
            index("edit_recipes", "media_id", "active"),
            // provenance
            table(
                "ai_provenance",
                "`media_id` INTEGER NOT NULL, `revision` INTEGER NOT NULL, `state` INTEGER NOT NULL, " +
                    "`evidence_mask` INTEGER NOT NULL, `source_type` TEXT, `generator` TEXT, " +
                    "`signals_json` TEXT NOT NULL, `checked_at` INTEGER NOT NULL, " +
                    "`parser_version` TEXT NOT NULL, `user_check_found` INTEGER, " +
                    "`user_check_service` INTEGER, `user_check_at` INTEGER, PRIMARY KEY(`media_id`)",
            ),
            index("ai_provenance", "state"),
            table(
                "generated_renders",
                "`render_key` TEXT NOT NULL, `media_id` INTEGER, `provider` TEXT NOT NULL, " +
                    "`model` TEXT NOT NULL, `feature` TEXT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`source_items` TEXT NOT NULL, `reference_revision` INTEGER, `cost_micros` INTEGER, " +
                    "`provider_signals` INTEGER, PRIMARY KEY(`render_key`)",
            ),
            index("generated_renders", "media_id"),
            // search
            table(
                "media_text",
                "`media_id` INTEGER NOT NULL, `ocr_text` TEXT NOT NULL, `version` TEXT NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`media_id`)",
            ),
            table(
                "media_vectors",
                "`media_id` INTEGER NOT NULL, `space` TEXT NOT NULL, `model` TEXT NOT NULL, " +
                    "`seq` INTEGER NOT NULL, `bits` BLOB NOT NULL, `quant` BLOB NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`media_id`)",
            ),
            index("media_vectors", "seq", unique = true),
            table(
                "vector_spaces",
                "`space` TEXT NOT NULL, `model` TEXT NOT NULL, `dims` INTEGER NOT NULL, " +
                    "`scales` BLOB NOT NULL, `active` INTEGER NOT NULL, PRIMARY KEY(`space`, `model`)",
            ),
            table(
                "search_recent",
                "$AI, `query_key` TEXT NOT NULL, `query_json` TEXT NOT NULL, `used_at` INTEGER NOT NULL",
            ),
            index("search_recent", "query_key", unique = true),
            index("search_recent", "used_at"),
            table(
                "explore_spaces",
                "`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `pinned` INTEGER NOT NULL, `ord` INTEGER NOT NULL, " +
                    "`collection_id` INTEGER, `added_at` INTEGER NOT NULL, PRIMARY KEY(`id`)",
            ),
            table("kv_state", "`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`)"),
            // people
            table(
                "persons",
                "$AI, `name` TEXT, `cover_face_id` INTEGER, `cover_pinned` INTEGER NOT NULL, " +
                    "`photo_count` INTEGER NOT NULL, `is_me` INTEGER NOT NULL, `hidden` INTEGER NOT NULL, " +
                    "`pending_review` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL",
            ),
            index("persons", "is_me"),
            table(
                "faces",
                "$AI, `media_id` INTEGER NOT NULL, `box_l` REAL NOT NULL, `box_t` REAL NOT NULL, " +
                    "`box_r` REAL NOT NULL, `box_b` REAL NOT NULL, `quality` REAL, `size_px` INTEGER NOT NULL, " +
                    "`frontal` INTEGER NOT NULL, `sharp` INTEGER NOT NULL, `occluded` INTEGER NOT NULL, " +
                    "`person_id` INTEGER, `cluster_id` INTEGER, `assignment` INTEGER NOT NULL, " +
                    "`ambiguous` INTEGER NOT NULL, `sort_key` INTEGER NOT NULL, `embedding` BLOB, " +
                    "`created_at` INTEGER NOT NULL",
            ),
            index("faces", "media_id"),
            index("faces", "person_id", "sort_key", "media_id"),
            index("faces", "cluster_id"),
            table(
                "face_clusters",
                "$AI, `person_id` INTEGER, `face_count` INTEGER NOT NULL, `representatives` TEXT NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL",
            ),
            index("face_clusters", "person_id"),
            table(
                "face_constraints",
                "$AI, `face_id` INTEGER NOT NULL, `person_id` INTEGER NOT NULL, `kind` INTEGER NOT NULL, " +
                    "`created_at` INTEGER NOT NULL",
            ),
            index("face_constraints", "face_id"),
            index("face_constraints", "person_id"),
            // wardrobe
            table(
                "cutouts",
                "`key` TEXT NOT NULL, `revision` INTEGER NOT NULL, `width` INTEGER NOT NULL, " +
                    "`height` INTEGER NOT NULL, `media_id` INTEGER NOT NULL, `box_l` REAL NOT NULL, " +
                    "`box_t` REAL NOT NULL, `box_r` REAL NOT NULL, `box_b` REAL NOT NULL, " +
                    "`created_at` INTEGER NOT NULL, PRIMARY KEY(`key`)",
            ),
            index("cutouts", "media_id"),
            table(
                "wardrobe_items",
                "$AI, `name` TEXT NOT NULL, `category` TEXT NOT NULL, `custom_label` TEXT, " +
                    "`ownership` TEXT NOT NULL, `cover_key` TEXT, `color_argb` INTEGER, `notes` TEXT, " +
                    "`seen_in` INTEGER NOT NULL, `vector` BLOB, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL",
            ),
            index("wardrobe_items", "category"),
            index("wardrobe_items", "updated_at"),
            table(
                "wardrobe_views",
                "$AI, `item_id` INTEGER NOT NULL, `kind` INTEGER NOT NULL, `cutout_key` TEXT NOT NULL, " +
                    "`observation_id` INTEGER",
            ),
            index("wardrobe_views", "item_id"),
            table(
                "garment_observations",
                "$AI, `media_id` INTEGER NOT NULL, `box_l` REAL NOT NULL, `box_t` REAL NOT NULL, " +
                    "`box_r` REAL NOT NULL, `box_b` REAL NOT NULL, `category` TEXT, `person_id` INTEGER, " +
                    "`status` INTEGER NOT NULL, `item_id` INTEGER, `suggested_item_id` INTEGER, " +
                    "`cutout_key` TEXT, `score` REAL NOT NULL, `vector` BLOB, `created_at` INTEGER NOT NULL",
            ),
            index("garment_observations", "status", "score"),
            index("garment_observations", "item_id"),
            index("garment_observations", "media_id"),
            table(
                "wardrobe_scans",
                "`media_id` INTEGER NOT NULL, `scanned_at` INTEGER NOT NULL, PRIMARY KEY(`media_id`)",
            ),
            table(
                "outfits",
                "$AI, `name` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL",
            ),
            index("outfits", "updated_at"),
            table(
                "outfit_pieces",
                "`outfit_id` INTEGER NOT NULL, `item_id` INTEGER NOT NULL, `cx` REAL NOT NULL, " +
                    "`cy` REAL NOT NULL, `w` REAL NOT NULL, `h` REAL NOT NULL, `z` INTEGER NOT NULL, " +
                    "`pinned` INTEGER NOT NULL, PRIMARY KEY(`outfit_id`, `item_id`)",
            ),
            index("outfit_pieces", "item_id"),
            table(
                "outfit_previews",
                "`outfit_id` INTEGER NOT NULL, `render_key` TEXT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`outfit_id`, `render_key`)",
            ),
            table(
                "reference_photos",
                "$AI, `slot` INTEGER NOT NULL, `revision` INTEGER NOT NULL, `width` INTEGER NOT NULL, " +
                    "`height` INTEGER NOT NULL, `file_name` TEXT NOT NULL, `checks_json` TEXT, " +
                    "`blocked` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "`removed_at` INTEGER",
            ),
            index("reference_photos", "slot"),
        )

    private val V3: List<String> =
        listOf(
            // OCR rows remember which source revision they describe.
            "ALTER TABLE `media_text` ADD COLUMN `revision` INTEGER NOT NULL DEFAULT 0",
            "UPDATE `media_text` SET `revision` = IFNULL(" +
                "(SELECT `revision` FROM `media` WHERE `media`.`id` = `media_text`.`media_id`), 0)",
            // Object labels: COCO class per photo, replaced as a set per revision.
            table(
                "media_objects",
                "`media_id` INTEGER NOT NULL, `revision` INTEGER NOT NULL, `label` TEXT NOT NULL, " +
                    "`class_id` INTEGER NOT NULL, `count` INTEGER NOT NULL, " +
                    "`best_score` REAL NOT NULL, `version` TEXT NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`media_id`, `label`)",
            ),
            index("media_objects", "media_id"),
            index("media_objects", "label"),
        )

    private val V4: List<String> =
        listOf(
            table(
                "media_documents",
                "`media_id` INTEGER NOT NULL, `revision` INTEGER NOT NULL, " +
                    "`score` REAL NOT NULL, `margin` REAL NOT NULL, `model` TEXT NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, PRIMARY KEY(`media_id`)",
            ),
            index("media_documents", "media_id"),
            index("media_documents", "score"),
        )

    private val V5: List<String> =
        listOf(
            table(
                "memory_stories",
                "`id` TEXT NOT NULL, `type` INTEGER NOT NULL, `subtype` INTEGER NOT NULL, " +
                    "`window_start_day` INTEGER NOT NULL, `window_end_day` INTEGER NOT NULL, " +
                    "`window_kind` INTEGER NOT NULL, `anchor_year` INTEGER, `title` TEXT NOT NULL, " +
                    "`title_source` INTEGER NOT NULL, `subtitle` TEXT, " +
                    "`ranking_value` INTEGER NOT NULL, `cover_media_id` INTEGER, " +
                    "`cover_mode` INTEGER NOT NULL, `cover_pinned` INTEGER NOT NULL, " +
                    "`read_state_key` TEXT NOT NULL, `generation_revision` INTEGER NOT NULL, " +
                    "`catalog_revision` INTEGER NOT NULL, `policy_revision` INTEGER NOT NULL, " +
                    "`model_revision` INTEGER NOT NULL, `regeneration_state` INTEGER NOT NULL, " +
                    "`user_edited_fields` INTEGER NOT NULL, `is_deleted` INTEGER NOT NULL, " +
                    "`created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`id`)",
            ),
            index("memory_stories", "type", "window_start_day"),
            index("memory_stories", "window_start_day"),
            index("memory_stories", "is_deleted", "window_start_day"),
            table(
                "memory_items",
                "`story_id` TEXT NOT NULL, `media_id` INTEGER NOT NULL, " +
                    "`position` INTEGER NOT NULL, `role` INTEGER NOT NULL, " +
                    "`duration_ms` INTEGER NOT NULL, `added_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`story_id`, `media_id`)",
            ),
            index("memory_items", "media_id"),
            index("memory_items", "story_id", "position"),
            table(
                "memory_read_items",
                "`story_id` TEXT NOT NULL, `media_id` INTEGER NOT NULL, " +
                    "`seen_at_ms` INTEGER NOT NULL, `item_revision` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`story_id`, `media_id`)",
            ),
            table(
                "memory_story_state",
                "`story_id` TEXT NOT NULL, `furthest_rank` INTEGER NOT NULL, " +
                    "`last_rank` INTEGER NOT NULL, `last_viewed_at_ms` INTEGER, " +
                    "`impression_count` INTEGER NOT NULL, `last_impression_at_ms` INTEGER, " +
                    "`dismissed_at_ms` INTEGER, `completed_at_ms` INTEGER, " +
                    "PRIMARY KEY(`story_id`)",
            ),
            table(
                "memory_hidden_ranges",
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `start_day` INTEGER NOT NULL, " +
                    "`end_day` INTEGER NOT NULL, `source` INTEGER NOT NULL, " +
                    "`created_at` INTEGER NOT NULL",
            ),
            index("memory_hidden_ranges", "start_day", "end_day"),
            table(
                "memory_hidden_refs",
                "`media_id` INTEGER NOT NULL, `range_id` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`media_id`, `range_id`)",
            ),
            index("memory_hidden_refs", "range_id"),
            table(
                "memory_type_prefs",
                "`type` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, PRIMARY KEY(`type`)",
            ),
            table(
                "memory_person_blocks",
                "`person_id` INTEGER NOT NULL, `mode` INTEGER NOT NULL, PRIMARY KEY(`person_id`)",
            ),
            table(
                "memory_subjects",
                "`story_id` TEXT NOT NULL, `person_id` INTEGER NOT NULL, " +
                    "`role` INTEGER NOT NULL, PRIMARY KEY(`story_id`, `person_id`)",
            ),
            index("memory_subjects", "person_id"),
            table(
                "memory_surface_log",
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `story_id` TEXT NOT NULL, " +
                    "`surface` INTEGER NOT NULL, `shown_at_ms` INTEGER NOT NULL, " +
                    "`reason_code` INTEGER NOT NULL",
            ),
            index("memory_surface_log", "shown_at_ms"),
            index("memory_surface_log", "story_id", "shown_at_ms"),
            table(
                "memory_selection_cache",
                "`surface` INTEGER NOT NULL, `snapshot_revision` INTEGER NOT NULL, " +
                    "`story_ids` TEXT NOT NULL, `generated_at_ms` INTEGER NOT NULL, " +
                    "`state` INTEGER NOT NULL, PRIMARY KEY(`surface`, `snapshot_revision`)",
            ),
            table(
                "memory_buckets",
                "`kind` INTEGER NOT NULL, `day` INTEGER NOT NULL, `count` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`kind`, `day`)",
            ),
            // Seed the bucket index from the existing catalog. Only index ranges over `media`,
            // grouped by the day column the timeline already maintains.
            "INSERT OR IGNORE INTO `memory_buckets`(`kind`, `day`, `count`) " +
                "SELECT 1, `day_taken`, COUNT(*) FROM `media` " +
                "WHERE `accessible` = 1 AND `hidden` = 0 GROUP BY `day_taken`",
            "INSERT OR IGNORE INTO `memory_buckets`(`kind`, `day`, `count`) " +
                "SELECT 2, `day_taken`, COUNT(*) FROM `media` " +
                "WHERE `accessible` = 1 AND `hidden` = 0 AND `kind` = 1 GROUP BY `day_taken`",
            "INSERT OR IGNORE INTO `memory_buckets`(`kind`, `day`, `count`) " +
                "SELECT 3, m.`day_taken`, COUNT(*) FROM `media` m " +
                "JOIN `favorites` f ON f.`media_id` = m.`id` " +
                "WHERE m.`accessible` = 1 AND m.`hidden` = 0 GROUP BY m.`day_taken`",
        )

    private val V6: List<String> =
        listOf(
            "ALTER TABLE `memory_stories` ADD COLUMN `detail_json` TEXT",
            table(
                "memory_place_blocks",
                "`place_key` TEXT NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`place_key`)",
            ),
        )
}
