package app.luma.feature.settings.privacy

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.luma.core.preferences.SettingDescriptor
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaSkeletonLine
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaSkeleton
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.PageBody
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.SettingsCopy
import app.luma.feature.settings.ui.CustomRow
import app.luma.feature.settings.ui.SettingChevron
import app.luma.feature.settings.ui.SettingRow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
private fun categoryColors(): List<Color> {
    val c = LumaTheme.colors
    return listOf(
        c.accent,
        c.accent.copy(alpha = 0.7f),
        c.accent.copy(alpha = 0.45f),
        c.content.copy(alpha = 0.6f),
        c.content.copy(alpha = 0.35f),
        c.content.copy(alpha = 0.2f),
    )
}

private class Row_(
    val category: StorageCategory,
    val title: String,
    val help: String,
    val action: String?,
    /** One line shown when the action is disabled because the category is 0 B. */
    val zeroReason: String = "Nothing to clear",
)

/**
 * Categories whose bytes are measurable but whose action has no owner yet. The row still shows the
 * measured size; only the action is unavailable, and the subtitle says which one.
 */
private val UnavailableActionReasons =
    mapOf(StorageCategory.Index to "Rebuilding isn't available yet")

private val Rows =
    mapOf(
        "storage.clear_thumbs" to
            Row_(
                StorageCategory.Thumbnails,
                "Thumbnails",
                "Rebuilt as you scroll",
                "Clear",
                "Nothing cached to clear",
            ),
        "storage.remove_models" to
            Row_(
                StorageCategory.Models,
                "Models",
                "Downloaded again when needed",
                "Remove",
                "Nothing downloaded to remove",
            ),
        "storage.clear_previews" to
            Row_(
                StorageCategory.UnsavedPreviews,
                "Unsaved previews",
                "Previews you haven't saved",
                "Clear",
                "Nothing unsaved to clear",
            ),
        "storage.rebuild_index" to
            Row_(
                StorageCategory.Index,
                "Photo catalog and index",
                "Rebuilt from your photos",
                "Rebuild",
                "Nothing indexed yet",
            ),
    )

/** Custom rows of Storage & cache, by registry id. */
internal val storageRows: Map<String, CustomRow> =
    mapOf<String, CustomRow>(
        "storage.clear_thumbs" to { d, c, _ -> StorageRow(d, c, Rows.getValue(d.id)) },
        "storage.remove_models" to { d, c, _ -> StorageRow(d, c, Rows.getValue(d.id)) },
        "storage.clear_previews" to { d, c, _ -> StorageRow(d, c, Rows.getValue(d.id)) },
        "storage.rebuild_index" to
            { d, c, _ ->
                Column {
                    StorageRow(d, c, Rows.getValue(d.id))
                    // No registry entries for these two: shown as plain rows after the last action.
                    StorageRow(
                        null,
                        c,
                        Row_(
                            StorageCategory.SavedPreviews,
                            "Saved previews",
                            "Kept until you delete them in Wardrobe",
                            null,
                        ),
                    )
                    StorageRow(
                        null,
                        c,
                        Row_(
                            StorageCategory.Diagnostics,
                            "Diagnostics",
                            "Never more than 8 MB",
                            null,
                        ),
                    )
                }
            },
        "storage.empty_trash" to { _, c, _ -> TrashRow(c) },
    )

internal val storagePageBodies: Map<String, PageBody> =
    mapOf("storage" to { _, c, _ -> StorageHeader(c) })

@Composable
private fun sizeState(c: SettingsController, category: StorageCategory): State<Long?> {
    val sizes = c.env.privacy.storage.collectAsStateWithLifecycle()
    return remember(sizes, category) {
        derivedStateOf(structuralEqualityPolicy()) {
            sizes.value?.takeIf { category !in it.unavailable }?.get(category)
        }
    }
}

@Composable
private fun categoryUnavailable(c: SettingsController, category: StorageCategory): State<Boolean> {
    val sizes = c.env.privacy.storage.collectAsStateWithLifecycle()
    return remember(sizes, category) {
        derivedStateOf(structuralEqualityPolicy()) {
            sizes.value?.unavailable?.contains(category) == true
        }
    }
}

/**
 * The "Gallery uses …" headline and the stacked bar. The page header already carries the "photos
 * aren't counted here" lead, so it is not repeated here.
 *
 * The bar draws the same measured bytes over the phone's measured capacity as the headline. When
 * the capacity is unknown the bar is not drawn at all, so it can never imply 100 % used.
 */
@Composable
private fun StorageHeader(c: SettingsController) {
    val sizes by c.env.privacy.storage.collectAsState()
    val capacityFlow =
        remember(c) {
            c.env.facts.library.map { it.internalTotalBytes }.distinctUntilChanged()
        }
    val capacity by capacityFlow.collectAsState(null)
    LaunchedEffect(Unit) { c.env.privacy.measure() }
    val colors = categoryColors()
    val track = LumaTheme.colors.accentContainer
    val bar = remember(sizes, capacity) { storageBar(sizes, capacity) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        LumaText(
            sizes?.let { storageUsage(it) } ?: "Measuring…",
            style = LumaTheme.typography.headline.copy(fontFeatureSettings = "tnum"),
        )
        // The denominator is text too: the bar below draws this same ratio, or nothing at all.
        val capacityLabel = sizes?.let { storageCapacity(capacity) }
        if (capacityLabel != null) {
            LumaText(
                "$capacityLabel on this phone",
                Modifier.padding(top = 2.dp),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
        }
        Spacer(Modifier.height(12.dp))
        val skeleton = sizes == null
        if (skeleton || bar != null) {
            Box(
                Modifier.fillMaxWidth()
                    .height(14.dp)
                    .clip(LumaTheme.shapes.pill)
                    .then(if (skeleton) Modifier.lumaSkeleton(LumaTheme.shapes.pill) else Modifier)
                    .drawBehind {
                        val drawn = bar ?: return@drawBehind
                        drawRect(track)
                        val gap = 2.dp.toPx()
                        var x = 0f
                        drawn.segments.forEachIndexed { i, fraction ->
                            val w = size.width * fraction
                            if (w > gap) {
                                drawRoundRect(
                                    colors[i],
                                    Offset(x, 0f),
                                    Size(w - gap, size.height),
                                    CornerRadius(2.dp.toPx()),
                                )
                            }
                            x += w
                        }
                    }
            )
        }
    }
}

/** One size slot: a skeleton while measuring, cross-fading to the value in the same fixed width. */
@Composable
private fun SizeSlot(state: State<Long?>) {
    val value = state.value
    SizeSlot(value = value, measuring = value == null)
}

@Composable
private fun SizeSlot(value: Long?, measuring: Boolean) {
    val ready = animateFloatAsState(if (measuring) 0f else 1f, tween(240), label = "size")
    Box(Modifier.width(72.dp), contentAlignment = Alignment.CenterEnd) {
        Box(Modifier.graphicsLayer { alpha = 1f - ready.value }) { LumaSkeletonLine(width = 44.dp) }
        Box(Modifier.graphicsLayer { alpha = ready.value }) {
            if (value != null) {
                LumaText(
                    SettingsCopy.bytes(value),
                    style = LumaTheme.typography.bodyNumeric,
                    color = LumaTheme.colors.contentSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun StorageRow(d: SettingDescriptor?, c: SettingsController, row: Row_) {
    val size = sizeState(c, row.category)
    val unavailable = categoryUnavailable(c, row.category)
    val actionUnavailable = d?.unavailable ?: UnavailableActionReasons[row.category]
    val swatch = categoryColors()[row.category.ordinal]
    var busy by remember { mutableStateOf(false) }
    val hasAction = row.action != null && d != null && actionUnavailable == null
    val action = storageActionState(size.value, unavailable.value, busy, row.zeroReason)
    // Rows without an action keep their help text; the reason explains a disabled button only.
    val blockedReason = if (hasAction) action.reason else null
    SettingRow(
        row.title,
        staticSubtitle = actionUnavailable ?: blockedReason ?: row.help,
        role = null,
        leadingSwatch = swatch,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (unavailable.value) {
                    LumaText(
                        "Not available yet",
                        style = LumaTheme.typography.caption,
                        color = LumaTheme.colors.contentSecondary,
                        maxLines = 1,
                    )
                } else {
                    SizeSlot(size)
                }
                if (hasAction) {
                    Spacer(Modifier.width(8.dp))
                    LumaButton(
                        // hasAction guarantees a label here.
                        if (busy) "Clearing…" else row.action.orEmpty(),
                        {
                            val go = {
                                busy = true
                                c.scope.launch {
                                    val freed = c.runStorageAction(row.category)
                                    busy = false
                                    if (row.category == StorageCategory.Index)
                                        c.message("Rebuilding the search index")
                                    else c.message("Cleared ${SettingsCopy.bytes(freed)}")
                                }
                                Unit
                            }
                            when (row.category) {
                                StorageCategory.Models ->
                                    c.confirm(
                                        title = "Remove downloaded models?",
                                        body =
                                            "Search and faces stop working until the models download again.",
                                        confirmLabel = "Remove models",
                                    ) {
                                        go()
                                    }
                                StorageCategory.Index ->
                                    c.confirm(
                                        title = "Rebuild the search index?",
                                        body =
                                            "Gallery reads your photos again. This takes a while and waits for a charger.",
                                        confirmLabel = "Rebuild",
                                        destructive = false,
                                    ) {
                                        go()
                                    }
                                else -> go()
                            }
                        },
                        modifier =
                            if (blockedReason != null) {
                                Modifier.semantics { stateDescription = blockedReason }
                            } else Modifier,
                        style =
                            if (row.category == StorageCategory.Models) LumaButtonStyle.Destructive
                            else LumaButtonStyle.Text,
                        size = LumaButtonSize.Compact,
                        enabled = action.enabled,
                    )
                }
            }
        },
    )
}

private suspend fun SettingsController.runStorageAction(category: StorageCategory): Long =
    if (category == StorageCategory.Index) {
        env.privacy.rebuildIndex()
        0L
    } else env.privacy.clear(category)

@Composable
private fun TrashRow(c: SettingsController) {
    val sizes by c.env.privacy.storage.collectAsState()
    val items = sizes?.trashItems
    SettingRow(
        "Trash" + (items?.let { " · " + SettingsCopy.plural(it, "item") } ?: ""),
        staticSubtitle = "Deleted items still on this phone",
        role = null,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SizeSlot(value = sizes?.trashBytes, measuring = sizes == null)
                if (items != null && items > 0) {
                    Spacer(Modifier.width(8.dp))
                    LumaButton(
                        "Empty",
                        {
                            c.confirm(
                                title = "Delete ${SettingsCopy.plural(items, "item")} permanently?",
                                body =
                                    "This can't be undone." +
                                        (sizes?.trashBytes?.let {
                                            " ${SettingsCopy.bytes(it)} is freed."
                                        } ?: " The size isn't available yet."),
                                confirmLabel = "Delete permanently",
                            ) {
                                c.scope.launch {
                                    c.message(
                                        if (c.env.privacy.emptyTrash()) "Trash emptied"
                                        else
                                            "Couldn't empty Trash. Android may need your " +
                                                "confirmation first."
                                    )
                                }
                            }
                        },
                        style = LumaButtonStyle.Destructive,
                        size = LumaButtonSize.Compact,
                    )
                }
            }
        },
    )
}

/**
 * Privacy & data summary row: "Gallery uses 1.9 GB of 256 GB · Trash holds 1.2 GB" plus a thin bar.
 */
@Composable
internal fun StorageSummaryRow(c: SettingsController) {
    val sizes by c.env.privacy.storage.collectAsState()
    val capacityFlow =
        remember(c) {
            c.env.facts.library.map { it.internalTotalBytes }.distinctUntilChanged()
        }
    val capacity by capacityFlow.collectAsState(null)
    val colors = categoryColors()
    val track = LumaTheme.colors.accentContainer
    val bar = remember(sizes, capacity) { storageBar(sizes, capacity) }
    SettingRow(
        "Storage & cache",
        staticSubtitle =
            sizes?.let {
                storageUsage(it) +
                    (storageCapacity(capacity)?.let { c2 -> " $c2" } ?: "") +
                    " · " +
                    (it.trashBytes?.let { b -> "Trash holds ${SettingsCopy.bytes(b)}" }
                        ?: "Trash size isn't available yet")
            } ?: "Open to see what Gallery keeps",
        onClick = { c.open("storage") },
        trailing = { SettingChevron() },
        below = {
            // Same numerator and denominator as the sentence above; no bar without a capacity.
            if (bar != null) {
                Box(
                    Modifier.fillMaxWidth().height(8.dp).clip(LumaTheme.shapes.pill).drawBehind {
                        val drawn = bar ?: return@drawBehind
                        drawRect(track)
                        val gap = 1.dp.toPx()
                        var x = 0f
                        drawn.segments.forEachIndexed { i, fraction ->
                            val w = size.width * fraction
                            drawRect(
                                colors[i],
                                Offset(x, 0f),
                                Size((w - gap).coerceAtLeast(0f), size.height),
                            )
                            x += w
                        }
                    }
                )
            }
        },
    )
}
