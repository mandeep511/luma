package app.luma.core.database

/**
 * The one definition of "this photo is in the AI indexing scope".
 *
 * A folder is in scope unless its `folder_prefs.ai_indexed = 0` row says otherwise. An absent row is
 * **in** scope, so a new folder, a folder that predates the column, and every ordinary install all
 * start included. The predicate is deliberately a folder lookup rather than a copied per-media bit:
 * turning a folder off is one small preference write, every vector and face observation stays on
 * disk, and turning it back on needs no re-embedding.
 *
 * Callers must alias `media` as `m` when they use [MEDIA]; [media] builds the same predicate for a
 * different alias. `media.hidden = 0` (Trash, Locked, excluded) is a separate gate and still
 * applies first.
 */
public object IndexScope {
    public const val MEDIA: String =
        "(m.folder_id IS NULL OR NOT EXISTS (" +
            "SELECT 1 FROM folder_prefs fp WHERE fp.folder_id = m.folder_id AND fp.ai_indexed = 0))"

    public fun media(alias: String): String =
        "($alias.folder_id IS NULL OR NOT EXISTS (" +
            "SELECT 1 FROM folder_prefs fp WHERE fp.folder_id = $alias.folder_id " +
            "AND fp.ai_indexed = 0))"
}
