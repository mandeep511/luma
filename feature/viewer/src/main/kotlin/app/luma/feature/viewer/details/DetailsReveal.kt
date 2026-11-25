package app.luma.feature.viewer.details

/**
 * Whether Details > When may offer "Show in All".
 *
 * The library timeline is the only surface that can honour it: a Locked photo never appears in All,
 * and a photo in a folder the user excluded from All has no timeline row to land on. Details may
 * still be loading (null), in which case there is no When block to attach the action to.
 *
 * Pure, so the three refusal reasons are pinned without composing a sheet.
 */
internal fun canShowInAll(details: MediaDetails?, inLibrary: Boolean): Boolean =
    inLibrary && details != null && !details.storage.hiddenFromAll
