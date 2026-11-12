package app.luma.feature.settings.wardrobe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.luma.core.model.ReferenceSlot
import app.luma.core.preferences.SettingDescriptor
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaCheckbox
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLabelChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.ui.CommandRow
import app.luma.feature.settings.ui.SettingRow
import app.luma.feature.settings.ui.SettingsFootnote
import app.luma.feature.settings.ui.state
import kotlinx.coroutines.launch

fun slotName(s: ReferenceSlot): String =
    when (s) {
        ReferenceSlot.FullBody -> "Full body"
        ReferenceSlot.Face -> "Face close-up"
        ReferenceSlot.SecondAngle -> "Second angle"
    }

/** The reference page has something to configure only while at least one photo exists. */
fun hasReference(rows: List<ReferenceSlotRow>): Boolean = rows.any { it.present }

/** Spec screen 23 slots, or the empty state when no reference exists. */
@Composable
fun ReferenceSlots(c: SettingsController) {
    val rows by c.env.wardrobe.references.collectAsState()
    if (!hasReference(rows)) {
        val canPick = c.env.wardrobe.canPickReference
        LumaStatePanel(
            kind = LumaStateKind.Empty,
            title = "No reference yet",
            body =
                if (canPick)
                    "Add a photo of you to see outfits on you. It's optional: collages, cutouts " +
                        "and flat-lays work without it."
                else
                    "Adding a reference from Settings isn't available yet. Collages, cutouts and " +
                        "flat-lays work without one.",
            icon = LumaIcons.Person,
            action =
                if (canPick) {
                    {
                        LumaButton(
                            "Add a reference",
                            { c.env.wardrobe.pickReference(ReferenceSlot.FullBody) },
                        )
                    }
                } else null,
        )
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            rows.forEach { r ->
                key(r.slot) { SlotColumn(r, c, Modifier.weight(1f)) }
            }
        }
        if (rows.none { it.slot == ReferenceSlot.FullBody && it.present }) {
            SettingsFootnote(
                "Outfits can't be shown on you without a full-body photo.",
                error = true,
            )
        }
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.Top) {
            LumaIcon(LumaIcons.Lock, null, size = 18.dp, tint = LumaTheme.colors.contentSecondary)
            Spacer(Modifier.width(8.dp))
            LumaText(
                "Stored privately on this phone, encrypted, and not backed up. Your original " +
                    "photos aren't changed or linked.",
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

@Composable
private fun SlotColumn(r: ReferenceSlotRow, c: SettingsController, modifier: Modifier) {
    val line = LumaTheme.colors.outline
    val fill = LumaTheme.colors.surfacePlaceholder
    val figure = LumaTheme.colors.contentSecondary.copy(alpha = 0.5f)
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(LumaTheme.shapes.control)
                .lumaClickable { c.env.wardrobe.pickReference(r.slot) }
                .drawBehind {
                    if (r.present && r.thumbnail == null) {
                        drawRect(fill)
                        // Figure placeholder: head and shoulders.
                        val cx = size.width / 2
                        drawCircle(figure, size.width * 0.14f, Offset(cx, size.height * 0.34f))
                        drawRoundRect(
                            figure,
                            Offset(cx - size.width * 0.24f, size.height * 0.5f),
                            Size(size.width * 0.48f, size.height * 0.4f),
                            CornerRadius(size.width * 0.2f),
                        )
                    } else if (!r.present) {
                        drawRoundRect(
                            line,
                            cornerRadius = CornerRadius(12.dp.toPx()),
                            style =
                                Stroke(
                                    1.5.dp.toPx(),
                                    pathEffect =
                                        PathEffect.dashPathEffect(
                                            floatArrayOf(6.dp.toPx(), 6.dp.toPx())
                                        ),
                                ),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (r.present && r.thumbnail != null) {
                LumaImage(r.thumbnail, Modifier.fillMaxWidth().aspectRatio(3f / 4f))
            }
            if (!r.present) {
                LumaIcon(
                    LumaIcons.Plus,
                    "Add ${slotName(r.slot).lowercase()}",
                    tint = LumaTheme.colors.contentSecondary,
                )
            } else if (r.qualityLabel != null) {
                Box(Modifier.align(Alignment.BottomStart).padding(6.dp)) {
                    LumaLabelChip(r.qualityLabel)
                }
            }
        }
        LumaText(
            slotName(r.slot),
            Modifier.padding(top = 8.dp),
            style = LumaTheme.typography.controlSmall,
            maxLines = 2,
        )
        LumaText(
            if (r.present) (r.dateLabel ?: "")
            else if (r.slot == ReferenceSlot.SecondAngle) "Optional" else "Not added",
            style = LumaTheme.typography.caption,
            color = LumaTheme.colors.contentSecondary,
        )
        if (r.present) {
            if (c.env.wardrobe.canPickReference) {
                LumaLinkButton("Replace", { c.env.wardrobe.pickReference(r.slot) })
            }
            LumaLinkButton("Remove", { c.removeSlot(r.slot) }, quiet = true)
        } else if (c.env.wardrobe.canPickReference) {
            LumaLinkButton("Add", { c.env.wardrobe.pickReference(r.slot) })
        } else {
            LumaText(
                "Not available yet",
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

private fun SettingsController.removeSlot(slot: ReferenceSlot) {
    scope.launch {
        val token = env.wardrobe.removeReference(slot, alsoDeletePreviews = false) ?: return@launch
        message("${slotName(slot)} removed", "Undo") {
            scope.launch { env.wardrobe.undoRemoveReference(token) }
        }
    }
}

internal val referenceRows: Map<String, app.luma.feature.settings.ui.CustomRow> =
    mapOf<String, app.luma.feature.settings.ui.CustomRow>(
        "reference.slots" to { _, c, _ -> ReferenceSlots(c) },
        "reference.include_default" to { d, c, _ -> IncludeDefaultRow(d, c) },
        "reference.uploaded" to
            { d, c, a ->
                CommandRow(
                    d,
                    c,
                    a,
                    onClick = { c.openDisclosureSheet(referenceOnly = true) },
                    chevron = true,
                    subtitleOverride = "Your reference and the item cutouts, only when included",
                )
            },
        "reference.remove" to { d, c, a -> RemoveReferenceRow(d, c, a) },
    )

@Composable
private fun IncludeDefaultRow(d: SettingDescriptor, c: SettingsController) {
    val rows by c.env.wardrobe.references.collectAsState()
    val hasFull = rows.any { it.slot == ReferenceSlot.FullBody && it.present }
    val checked = c.state(SettingKeys.ReferenceIncludeDefault)
    SettingRow(
        d.label,
        staticSubtitle =
            if (hasFull) "You can still switch it off for any preview"
            else "Add a full-body photo first",
        enabled = hasFull,
        role = androidx.compose.ui.semantics.Role.Switch,
        onClick = { c.set(SettingKeys.ReferenceIncludeDefault, !checked.value) },
        trailing = {
            app.luma.designsystem.component.LumaSwitch(
                checked.value && hasFull,
                { c.set(SettingKeys.ReferenceIncludeDefault, it) },
                enabled = hasFull,
            )
        },
    )
}

@Composable
private fun RemoveReferenceRow(d: SettingDescriptor, c: SettingsController, arg: String?) {
    CommandRow(
        d,
        c,
        arg,
        subtitleOverride = "Previews made on you can be removed too",
        onClick = {
            val also = mutableStateOf(false)
            val n = c.env.wardrobe.previewsOnYou.value
            val extra: (@Composable ColumnScope.() -> Unit)? =
                if (n > 0) {
                    {
                        var v by also
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            LumaCheckbox(v, { v = it })
                            LumaText(
                                "Also delete $n previews made on you",
                                style = LumaTheme.typography.body,
                            )
                        }
                    }
                } else null
            c.confirm(
                title = "Remove your reference?",
                body =
                    "Gallery deletes its private copy. Providers that already received it keep " +
                        "theirs under their own policy.",
                confirmLabel = "Remove reference",
                details = extra,
            ) {
                c.removeAllReferences(also.value, n)
            }
        },
    )
}

private fun SettingsController.removeAllReferences(alsoPreviews: Boolean, previews: Int) {
    scope.launch {
        env.store.set(SettingKeys.ReferenceDeletePreviews, alsoPreviews)
        val present = env.wardrobe.references.value.filter { it.present }
        val tokens = present.mapNotNull { env.wardrobe.removeReference(it.slot, alsoPreviews) }
        message(
            if (alsoPreviews && previews > 0) "Reference and $previews previews removed"
            else "Reference removed",
            "Undo",
        ) {
            scope.launch { tokens.forEach { env.wardrobe.undoRemoveReference(it) } }
        }
    }
}

/** "What gets uploaded" (D10 / DG10): the exact classes of data that leave the phone. */
fun SettingsController.openDisclosureSheet(referenceOnly: Boolean = false) {
    showSheet("What gets uploaded") {
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!referenceOnly)
                DisclosureLine("Item cutouts", "Only the clothes you chose, with metadata removed.")
            DisclosureLine(
                "Your reference photo",
                "Only when you include it for a preview. The chip on each request shows the state.",
            )
            DisclosureLine("Never", "Your original library photos are never uploaded.")
            LumaText(
                "Generated images carry no visible mark and no embedded metadata from Gallery.",
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
            )
        }
    }
}

@Composable
private fun DisclosureLine(title: String, body: String) {
    Column {
        LumaText(title, style = LumaTheme.typography.controlRegular)
        LumaText(body, style = LumaTheme.typography.body, color = LumaTheme.colors.contentSecondary)
    }
}
