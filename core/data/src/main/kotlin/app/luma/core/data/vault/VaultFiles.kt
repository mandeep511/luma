package app.luma.core.data.vault

/**
 * How the rest of the app recognises a Locked-folder file without another database lookup. The
 * directory is app-private and its name is owned here; no content provider exports it.
 */
object VaultFiles {
    const val DIRECTORY = "locked"

    fun isPrivateUri(uri: String): Boolean = uri.contains("/$DIRECTORY/")
}
