package app.luma.feature.settings.library

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.model.MediaAccessLevel
import app.luma.core.preferences.SettingKeys
import app.luma.feature.settings.PageBody
import app.luma.feature.settings.ui.CommandRow
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.EntryListRow

/** Custom rows for the Library and Editing & sharing pages, by registry id. */
internal val libraryRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "library.photo_access" to
            { d, c, a ->
                // "Manage access" is honest when there is nothing to manage: full access means
                // Android already lets Gallery read every photo, so the row says so and disables.
                val facts by c.env.facts.library.collectAsStateWithLifecycle()
                val full = facts.access == MediaAccessLevel.Full
                val subtitle =
                    when (facts.access) {
                        MediaAccessLevel.Full -> "Full photo access"
                        MediaAccessLevel.Partial ->
                            facts.photosVisible?.let {
                                "Selected photos · ${java.text.NumberFormat.getIntegerInstance().format(it)} visible"
                            } ?: "Selected photos"
                        MediaAccessLevel.None -> "No photo access"
                        null -> null
                    }
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = { c.library.managePhotoAccess() },
                    link = if (full) null else "Manage access",
                    enabled = !full,
                    subtitleOverride = subtitle,
                )
            },
        "library.trash_open" to
            { d, c, a ->
                CommandRow(d, c, a, onClick = { c.library.openTrash() }, chevron = true)
            },
        "library.add_folder" to
            { d, c, a ->
                CommandRow(d, c, a, onClick = { c.library.connectFolder() })
            },
        "library.recovery" to
            { d, c, a ->
                CommandRow(d, c, a, onClick = { c.library.openRecovery() }, chevron = true)
            },
        "library.connected_folders" to
            { d, c, _ ->
                EntryListRow(d, c, SettingKeys.LibraryConnectedFolders, "No connected folders yet")
            },
        "library.excluded_list" to
            { d, c, _ ->
                EntryListRow(
                    d,
                    c,
                    SettingKeys.LibraryExcludedList,
                    "No folders are hidden",
                    removeVerb = "Include again",
                )
            },
        "edit.pinned_ratios" to
            { d, c, _ ->
                EntryListRow(
                    d,
                    c,
                    SettingKeys.EditPinnedRatios,
                    "None. Pin a ratio from Crop > More.",
                    removeVerb = "Unpin",
                )
            },
    )

/** Custom page bodies, by page id. */
internal val libraryPageBodies: Map<String, PageBody> = emptyMap()
