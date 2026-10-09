package app.luma.feature.settings.library

/**
 * Commands the Library and Editing pages hand to the app. Navigation and system intents (Android
 * photo access, the folder picker, the Trash screen) belong to `:app`, which owns the back stack
 * and the activity; Settings only asks.
 */
interface LibraryEnvironment {
    /** "Manage access": opens Android's permission screen for Gallery. */
    fun openPhotoAccess()

    /** Leaves Settings for the Trash screen (Folders > Trash). */
    fun openTrash()

    /** Launches the folder picker (SAF); the result is stored in `library.connected_folders`. */
    fun addFolder()

    /** "Sources and recovery": the access and recovery help screen. */
    fun openRecovery()
}

/** Records calls; the default for previews and tests. */
class FakeLibraryEnvironment : LibraryEnvironment {
    val calls = mutableListOf<String>()

    override fun openPhotoAccess() {
        calls += "photoAccess"
    }

    override fun openTrash() {
        calls += "trash"
    }

    override fun addFolder() {
        calls += "addFolder"
    }

    override fun openRecovery() {
        calls += "recovery"
    }
}
