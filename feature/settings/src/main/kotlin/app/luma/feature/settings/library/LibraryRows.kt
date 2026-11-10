package app.luma.feature.settings.library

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
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = { c.env.library.openPhotoAccess() },
                    link = "Manage access",
                )
            },
        "library.trash_open" to
            { d, c, a ->
                CommandRow(d, c, a, onClick = { c.env.library.openTrash() }, chevron = true)
            },
        "library.add_folder" to
            { d, c, a ->
                CommandRow(d, c, a, onClick = { c.env.library.addFolder() })
            },
        "library.recovery" to
            { d, c, a ->
                CommandRow(d, c, a, onClick = { c.env.library.openRecovery() }, chevron = true)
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
