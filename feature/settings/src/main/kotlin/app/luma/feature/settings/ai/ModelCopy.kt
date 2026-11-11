package app.luma.feature.settings.ai

import app.luma.feature.settings.SettingsCopy

/** Bytes line: verified/partial bytes of the pinned total, plus the catalog license. */
internal fun modelBytesLine(m: ModelRow): String {
    val size =
        when {
            m.totalBytes <= 0 -> "No published size"
            m.downloadedBytes >= m.totalBytes -> "${SettingsCopy.bytes(m.totalBytes)} on this phone"
            else ->
                "${SettingsCopy.bytes(m.downloadedBytes)} of " +
                    "${SettingsCopy.bytes(m.totalBytes)}"
        }
    return "$size · ${m.license}"
}

internal fun actionLabel(action: ModelAction): String =
    when (action) {
        ModelAction.Download -> "Download"
        ModelAction.Retry -> "Try again"
        ModelAction.Update -> "Update"
        ModelAction.Verify -> "Check files"
        ModelAction.Reinstall -> "Reinstall"
        ModelAction.Cancel -> "Cancel"
        ModelAction.Remove -> "Remove"
    }

/** Snackbar copy for one real outcome; a dispatch message never poses as a finished download. */
internal fun actionMessage(
    m: ModelRow,
    action: ModelAction,
    result: ModelActionResult,
): String =
    when (result) {
        ModelActionResult.Started ->
            if (action == ModelAction.Update)
                "Update started. ${m.name} keeps working until the new files verify."
            else "Download started. It continues in the background."
        ModelActionResult.Cancelled -> "Download cancelled. You can resume any time."
        ModelActionResult.Removed -> "Removed ${m.name} from this phone."
        ModelActionResult.AlreadyComplete -> "Every file in ${m.name} is already verified."
        ModelActionResult.ConsentOff ->
            "Turn on Understand my photos first. Search downloads follow it."
        ModelActionResult.Unavailable -> "${m.name} has no published file yet."
        is ModelActionResult.Verified ->
            if (result.valid) "Files check out. ${m.name} is verified on this phone."
            else "Some files didn't check out. Reinstall to download them again."
        is ModelActionResult.Failed ->
            "Couldn't ${actionLabel(action).lowercase()} ${m.name}." +
                (result.reason?.let { " $it" } ?: "")
    }
