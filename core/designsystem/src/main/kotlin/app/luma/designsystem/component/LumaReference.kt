package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/**
 * State of the user's reference photo for one generation request (spec "Your reference", reference
 * chip table). Whether it is part of this request is a separate `included` flag.
 */
enum class LumaReferenceStatus {
    /** No reference yet. Dashed avatar, no switch; tapping the body opens the picker. */
    None,
    /** A usable reference. The switch includes or leaves it out of this request. */
    Ready,
    /** Old or low quality: a small bronze mark, still usable. The sheet opens on the reason. */
    NeedsUpdate,
    /** Being prepared or sent: progress ring on the avatar; switch and sheet are read-only. */
    Sending,
    /** The chosen model can't take a reference: dimmed, switch off and disabled. */
    Unsupported,
    /** File or key lost: treated as None with its own line. */
    Unavailable,
}

/**
 * Where the chip sits: [Avatar] in the builder's AI row, [Chip] inline, [Row] in Generation choice
 * and the retry sheet.
 */
enum class LumaReferenceVariant {
    Avatar,
    Chip,
    Row,
}

/** Whether the include switch is shown for [status] (absent for None and Unavailable). */
fun LumaReferenceStatus.hasIncludeSwitch(): Boolean =
    this != LumaReferenceStatus.None && this != LumaReferenceStatus.Unavailable

/** Whether the include switch can be changed in [status] (not while sending or unsupported). */
fun LumaReferenceStatus.canToggle(): Boolean =
    hasIncludeSwitch() &&
        this != LumaReferenceStatus.Sending &&
        this != LumaReferenceStatus.Unsupported

/** Default chip label for a state; each state changes the words, never colour alone. */
fun lumaReferenceLabel(status: LumaReferenceStatus, included: Boolean): String =
    when (status) {
        LumaReferenceStatus.None -> "No reference"
        LumaReferenceStatus.Ready -> if (included) "You · reference" else "Not included"
        LumaReferenceStatus.NeedsUpdate -> "Update reference?"
        LumaReferenceStatus.Sending -> "Sending reference…"
        LumaReferenceStatus.Unsupported -> "This model can't use a reference"
        LumaReferenceStatus.Unavailable -> "Reference unavailable. Add it again."
    }

/** Default supporting line of the [LumaReferenceVariant.Row] variant (spec screen 19). */
fun lumaReferenceRowSupporting(status: LumaReferenceStatus, included: Boolean): String =
    when (status) {
        LumaReferenceStatus.None -> "Add a reference to see it on you"
        LumaReferenceStatus.Ready,
        LumaReferenceStatus.NeedsUpdate ->
            if (included) "Using your reference photo" else "Not included"
        else -> lumaReferenceLabel(status, included)
    }

private const val DimmedAlpha = 0.48f

/**
 * Reference chip (spec "Reference chip", screens 16, 19, 20): shows whether the user's reference
 * photo is part of this generation, toggles it for this request, and opens the reference sheet.
 *
 * The body and the switch are separate 48dp targets. Tapping the body calls [onClick] (the caller
 * opens [LumaReferenceSheet], or the picker for None/Unavailable); long-press calls [onLongClick]
 * ("what would be uploaded"). The switch is a `Role.Switch` toggle that calls [onIncludedChange];
 * it is absent for None/Unavailable and disabled while sending or when the model can't use a
 * reference. The [LumaReferenceVariant.Avatar] variant has no visible switch: it exposes the toggle
 * as an accessibility custom action and a state description instead.
 *
 * [sendingProgress] is read in draw only (null = indeterminate ring). The avatar slot reserves the
 * ring's space in every state, so switching states never shifts layout.
 */
@Composable
fun LumaReferenceChip(
    status: LumaReferenceStatus,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: LumaReferenceVariant = LumaReferenceVariant.Chip,
    photo: Painter? = null,
    label: String = lumaReferenceLabel(status, included),
    title: String = "Show it on you",
    supporting: String = lumaReferenceRowSupporting(status, included),
    onLongClick: (() -> Unit)? = null,
    sendingProgress: (() -> Float)? = null,
    addLabel: String = "Add",
) {
    when (variant) {
        LumaReferenceVariant.Avatar ->
            ReferenceAvatarChip(
                status,
                included,
                onIncludedChange,
                onClick,
                modifier,
                photo,
                label,
                onLongClick,
                sendingProgress,
            )
        LumaReferenceVariant.Chip ->
            ReferencePillChip(
                status,
                included,
                onIncludedChange,
                onClick,
                modifier,
                photo,
                label,
                onLongClick,
                sendingProgress,
            )
        LumaReferenceVariant.Row ->
            ReferenceRowChip(
                status,
                included,
                onIncludedChange,
                onClick,
                modifier,
                photo,
                title,
                supporting,
                onLongClick,
                sendingProgress,
                addLabel,
            )
    }
}

@Composable
private fun ReferenceAvatarChip(
    status: LumaReferenceStatus,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    photo: Painter?,
    label: String,
    onLongClick: (() -> Unit)?,
    sendingProgress: (() -> Float)?,
) {
    val toggles = status.canToggle()
    val actions =
        remember(included, toggles, onIncludedChange) {
            if (!toggles) emptyList()
            else
                listOf(
                    CustomAccessibilityAction(
                        if (included) "Leave reference out" else "Include reference"
                    ) {
                        onIncludedChange(!included)
                        true
                    }
                )
        }
    Box(
        modifier
            .size(LumaTheme.layout.minTouchTarget)
            .lumaClickable(
                shape = LumaTheme.shapes.circle,
                onClickLabel = "Reference options",
                onLongClickLabel = if (onLongClick != null) "What gets uploaded" else null,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = "Your reference"
                stateDescription = label
                customActions = actions
            },
        contentAlignment = Alignment.Center,
    ) {
        ReferenceAvatar(status, included, photo, 36.dp, sendingProgress)
    }
}

@Composable
private fun ReferencePillChip(
    status: LumaReferenceStatus,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    photo: Painter?,
    label: String,
    onLongClick: (() -> Unit)?,
    sendingProgress: (() -> Float)?,
) {
    val t = LumaTheme.components.chip
    val shape = LumaTheme.shapes.pill
    val dimmed = isDimmed(status, included)
    Row(
        modifier
            .heightIn(min = LumaTheme.layout.minTouchTarget)
            .background(t.container, shape)
            .border(LumaTheme.layout.hairline, t.border, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.heightIn(min = LumaTheme.layout.minTouchTarget)
                .lumaClickable(
                    shape = shape,
                    onClickLabel = "Reference options",
                    onLongClickLabel = if (onLongClick != null) "What gets uploaded" else null,
                    onLongClick = onLongClick,
                    onClick = onClick,
                )
                .padding(start = 4.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ReferenceAvatar(status, included, photo, 30.dp, sendingProgress)
            Spacer(Modifier.width(8.dp))
            LumaText(
                label,
                style = LumaTheme.typography.controlRegular,
                color = if (dimmed) t.secondaryContent else t.content,
                maxLines = 1,
            )
        }
        if (status.hasIncludeSwitch()) {
            IncludeSwitch(status, included, onIncludedChange, Modifier.padding(end = 4.dp))
        }
    }
}

@Composable
private fun ReferenceRowChip(
    status: LumaReferenceStatus,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier,
    photo: Painter?,
    title: String,
    supporting: String,
    onLongClick: (() -> Unit)?,
    sendingProgress: (() -> Float)?,
    addLabel: String,
) {
    LumaListRow(
        title = title,
        supporting = supporting,
        modifier =
            modifier.lumaClickable(
                onClickLabel = "Reference options",
                onLongClickLabel = if (onLongClick != null) "What gets uploaded" else null,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
        leading = { ReferenceAvatar(status, included, photo, 42.dp, sendingProgress) },
        trailing = {
            if (status.hasIncludeSwitch()) {
                IncludeSwitch(status, included, onIncludedChange)
            } else {
                LumaButton(
                    text = addLabel,
                    onClick = onClick,
                    style = LumaButtonStyle.Secondary,
                    size = LumaButtonSize.Compact,
                )
            }
        },
    )
}

@Composable
private fun IncludeSwitch(
    status: LumaReferenceStatus,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    LumaSwitch(
        checked = included && status != LumaReferenceStatus.Unsupported,
        onCheckedChange = onIncludedChange,
        modifier = modifier.semantics { contentDescription = "Include reference" },
        enabled = status.canToggle(),
    )
}

private fun isDimmed(status: LumaReferenceStatus, included: Boolean): Boolean =
    status == LumaReferenceStatus.Unsupported ||
        (!included && status.hasIncludeSwitch() && status != LumaReferenceStatus.Sending)

/**
 * Avatar for every variant. The slot is [size] plus room for the sending ring in every state.
 * None/Unavailable: dashed outline with a person glyph. Excluded or unsupported: dimmed.
 * NeedsUpdate: small bronze mark. Sending: progress ring.
 */
@Composable
private fun ReferenceAvatar(
    status: LumaReferenceStatus,
    included: Boolean,
    photo: Painter?,
    size: Dp,
    sendingProgress: (() -> Float)?,
) {
    val colors = LumaTheme.colors
    val ring = 3.dp
    Box(Modifier.size(size + ring * 2), contentAlignment = Alignment.Center) {
        if (!status.hasIncludeSwitch()) {
            val outline = colors.outline
            Box(
                Modifier.size(size).drawWithCache {
                    val w = 1.dp.toPx()
                    val dash = 3.dp.toPx()
                    val stroke =
                        Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash)))
                    val r = this.size.minDimension / 2f - w / 2f
                    onDrawBehind { drawCircle(outline, r, style = stroke) }
                },
                contentAlignment = Alignment.Center,
            ) {
                LumaIcon(
                    LumaIcons.Person,
                    contentDescription = null,
                    tint = colors.contentSecondary,
                    size = size * 0.5f,
                )
            }
        } else {
            LumaImage(
                photo,
                Modifier.size(size)
                    .then(
                        if (isDimmed(status, included)) Modifier.alpha(DimmedAlpha) else Modifier
                    ),
                shape = LumaTheme.shapes.circle,
            )
        }
        when (status) {
            LumaReferenceStatus.NeedsUpdate ->
                Spacer(
                    Modifier.align(Alignment.TopEnd)
                        .size(10.dp)
                        .background(colors.surface, LumaTheme.shapes.circle)
                        .padding(1.5.dp)
                        .background(colors.accent, LumaTheme.shapes.circle)
                )
            LumaReferenceStatus.Sending ->
                if (sendingProgress != null) {
                    LumaProgressRing(sendingProgress, size = size + ring * 2)
                } else {
                    LumaProgressRing(progress = null, size = size + ring * 2)
                }
            else -> Unit
        }
    }
}

/**
 * Reference sheet (spec "Your reference", screens 19/20): built on [LumaBottomSheet]. Shows the
 * photo and its state, "Include in this preview", then Change photo, Retake, Add another, Manage in
 * Settings, What gets uploaded and Remove reference. Read-only while sending. None/Unavailable show
 * only Add, Manage in Settings and What gets uploaded.
 *
 * Remove is labelled; the caller removes with a short Undo (spec Removal). Every action is hoisted;
 * the sheet never dismisses itself, so the caller decides whether an action closes it.
 *
 * [detail] is the line under the label ("Full body · 12 Mar 2026"); [reason] is the NeedsUpdate
 * reason and fix ("Over 12 months old. Retake or change it."). [onChooseAnotherModel] adds that row
 * when the model can't use a reference.
 */
@Composable
fun LumaReferenceSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    status: LumaReferenceStatus,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    onChange: () -> Unit,
    onRetake: () -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onManageInSettings: () -> Unit,
    onWhatIsUploaded: () -> Unit,
    modifier: Modifier = Modifier,
    photo: Painter? = null,
    label: String = lumaReferenceLabel(status, included),
    detail: String? = null,
    reason: String? = null,
    canAddAnother: Boolean = true,
    onChooseAnotherModel: (() -> Unit)? = null,
    title: String = "Your reference",
) {
    LumaBottomSheet(
        visible = visible,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        title = title,
    ) {
        ReferenceSheetContent(
            status,
            included,
            onIncludedChange,
            onChange,
            onRetake,
            onAdd,
            onRemove,
            onManageInSettings,
            onWhatIsUploaded,
            photo,
            label,
            detail,
            reason,
            canAddAnother,
            onChooseAnotherModel,
        )
    }
}

@Composable
private fun ColumnScope.ReferenceSheetContent(
    status: LumaReferenceStatus,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    onChange: () -> Unit,
    onRetake: () -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onManageInSettings: () -> Unit,
    onWhatIsUploaded: () -> Unit,
    photo: Painter?,
    label: String,
    detail: String?,
    reason: String?,
    canAddAnother: Boolean,
    onChooseAnotherModel: (() -> Unit)?,
) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val set = status.hasIncludeSwitch()
    val editable = status != LumaReferenceStatus.Sending

    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (set) {
            LumaImage(
                photo,
                Modifier.size(width = 54.dp, height = 72.dp),
                shape = LumaTheme.shapes.image,
            )
        } else {
            ReferenceAvatar(status, included, photo = null, size = 54.dp, sendingProgress = null)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            LumaText(label, style = type.title, color = colors.content, maxLines = 2)
            if (detail != null) {
                LumaText(detail, style = type.body, color = colors.contentSecondary, maxLines = 2)
            }
        }
    }
    if (reason != null) {
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIcon(LumaIcons.Info, contentDescription = null, tint = colors.accent, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            LumaText(reason, style = type.controlSmallRegular, color = colors.contentSecondary)
        }
    }

    if (set) {
        LumaSwitchRow(
            title = "Include in this preview",
            checked = included && status != LumaReferenceStatus.Unsupported,
            onCheckedChange = onIncludedChange,
            supporting = if (included) "Shows the outfit on you" else "Flat-lay without you",
            enabled = status.canToggle(),
        )
        if (status == LumaReferenceStatus.Unsupported && onChooseAnotherModel != null) {
            SheetAction("Choose another model", LumaIcons.Swap, onChooseAnotherModel)
        }
        LumaDivider(inset = LumaTheme.spacing.screenMargin)
        SheetAction("Change photo", LumaIcons.Image, onChange, enabled = editable)
        SheetAction("Retake", LumaIcons.Camera, onRetake, enabled = editable)
        if (canAddAnother) {
            SheetAction(
                "Add another",
                LumaIcons.PersonAdd,
                onAdd,
                supporting = "A face close-up or a second angle",
                enabled = editable,
            )
        }
    } else {
        SheetAction(
            "Add a reference",
            LumaIcons.PersonAdd,
            onAdd,
            supporting = "Choose a photo of you or take one",
        )
    }
    SheetAction(
        "Manage in Settings",
        LumaIcons.Hanger,
        onManageInSettings,
        supporting = "Wardrobe › Reference photo",
        chevron = true,
        enabled = editable,
    )
    SheetAction(
        "What gets uploaded",
        LumaIcons.Lock,
        onWhatIsUploaded,
        supporting = "Only this photo, when you include it. No location or file name.",
    )
    if (set) {
        LumaListRow(
            title = "Remove reference",
            leading = {
                LumaIconWell(
                    LumaIcons.Trash,
                    size = 40.dp,
                    container = colors.errorContainer,
                    tint = colors.destructive,
                )
            },
            enabled = editable,
            onClick = onRemove,
        )
    }
}

@Composable
private fun SheetAction(
    title: String,
    icon: ImageVector,
    onClick: () -> Unit,
    supporting: String? = null,
    chevron: Boolean = false,
    enabled: Boolean = true,
) {
    LumaListRow(
        title = title,
        supporting = supporting,
        leading = { LumaIconWell(icon, size = 40.dp) },
        showChevron = chevron,
        enabled = enabled,
        onClick = onClick,
    )
}
