package app.luma.feature.wardrobe.reference

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.ReferenceSuggestion
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLabelChip
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeScaffold
import kotlinx.coroutines.launch

/**
 * Reference picker (screen 22). Returns to the caller (setup, the sheet, Settings) on Done or Back.
 */
@Composable
fun ReferencePickerContent(
    c: ReferencePickerController,
    nav: WardrobeNavigator,
    modifier: Modifier = Modifier,
    openCameraFirst: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val camera =
        rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
            c.onCaptured(ok)
        }
    LaunchedEffect(openCameraFirst) { if (openCameraFirst) c.openFraming() }
    val margin = LumaTheme.spacing.screenMargin
    WardrobeScaffold(
        title = "Your reference",
        onBack = nav.back,
        messages = c.messages,
        onOpenSettings = nav.openSettings,
        modifier = modifier,
        bottomBar = {
            LumaButton(
                "Done",
                onClick = nav.back,
                enabled = c.canFinish,
                modifier = Modifier.fillMaxWidth().padding(horizontal = margin),
            )
        },
        overlays = {
            FramingSheet(
                visible = c.framingOpen,
                onDismiss = { c.framingOpen = false },
                onOpenCamera = {
                    scope.launch {
                        val uri = c.prepareCapture()
                        if (uri != null) {
                            camera.launch(Uri.parse(uri))
                        } else {
                            c.framingOpen = false
                        }
                    }
                },
            )
        },
    ) {
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(scroll)
                .lumaScrollIndicator(scroll)
                .padding(bottom = 16.dp)
        ) {
            LumaText(
                "Used only when you choose to see an outfit on you.",
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(horizontal = margin),
            )
            Section("Your photos")
            for (slot in ReferenceSlot.entries) SlotRow(c, slot)
            if (c.suggestionsAvailable) {
                Section("Suggested for you")
                if (c.fullBody.isNotEmpty()) SuggestionGroup("Full body", c.fullBody, c)
                if (c.faces.isNotEmpty()) SuggestionGroup("Face close-up", c.faces, c)
            } else {
                LumaText(
                    "Suggestions come from your face group, which is off. Choose from your gallery instead; the same quality checks run.",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(horizontal = margin, vertical = 12.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            LumaListRow(
                title = "Choose from gallery",
                supporting = "For ${slotLabel(c.target).lowercase()}",
                leading = { LumaIconWell(LumaIcons.Image, size = 40.dp) },
                onClick = c::chooseFromGallery,
            )
            LumaListRow(
                title = "Take a photo",
                supporting = "Saved privately here, never in your gallery",
                leading = { LumaIconWell(LumaIcons.Camera, size = 40.dp) },
                onClick = { c.openFraming() },
            )
            LumaListRow(
                title = "Manage in Settings",
                supporting = "Wardrobe › Reference photo",
                leading = { LumaIconWell(LumaIcons.Lock, size = 40.dp) },
                showChevron = true,
                onClick = { nav.openSettings(REFERENCE_SETTINGS_KEY) },
            )
        }
    }
}

@Composable
private fun Section(text: String) {
    LumaText(
        text,
        style = LumaTheme.typography.section,
        modifier =
            Modifier.padding(
                    start = LumaTheme.spacing.screenMargin,
                    end = LumaTheme.spacing.screenMargin,
                    top = 20.dp,
                    bottom = 6.dp,
                )
                .semantics { heading() },
    )
}

@Composable
private fun SlotRow(c: ReferencePickerController, slot: ReferenceSlot) {
    val images = LocalWardrobeImages.current
    val photo = c.photo(slot)
    val margin = LumaTheme.spacing.screenMargin
    val required = slot == ReferenceSlot.FullBody
    Column {
        LumaListRow(
            title = slotLabel(slot) + if (required) " (required)" else " (optional)",
            supporting = statusLine(photo, photo != null && photo.id in c.accepted),
            leading = {
                if (c.importing == slot) LumaProgressRing(progress = null, size = 40.dp)
                else
                    LumaImage(images.reference(photo), Modifier.size(width = 42.dp, height = 56.dp))
            },
            trailing = {
                if (photo == null) {
                    LumaButton(
                        "Add",
                        onClick = {
                            c.chooseSlot(slot)
                            c.chooseFromGallery()
                        },
                        style = LumaButtonStyle.Secondary,
                        size = LumaButtonSize.Compact,
                    )
                }
            },
            onClick = { c.chooseSlot(slot) },
        )
        if (photo != null) {
            val fixes =
                if (photo.id in c.accepted) emptyList() else photo.checks.filter { !it.passed }
            FlowRow(
                Modifier.padding(start = margin + 58.dp, end = margin),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (f in fixes) {
                    when (f.fix) {
                        "Crop to you" ->
                            LumaLinkButton("Crop to you", onClick = { c.cropToYou(slot) })
                        else -> LumaLinkButton("Retake", onClick = { c.openFraming(slot) })
                    }
                }
                if (fixes.isNotEmpty() && !photo.blocked)
                    LumaLinkButton("Use anyway", onClick = { c.useAnyway(photo) }, quiet = true)
                LumaLinkButton(
                    "Replace",
                    onClick = {
                        c.chooseSlot(slot)
                        c.chooseFromGallery()
                    },
                    quiet = true,
                )
                LumaLinkButton("Remove", onClick = { c.remove(photo) }, quiet = true)
            }
        }
    }
}

private fun statusLine(photo: ReferencePhoto?, accepted: Boolean): String {
    photo ?: return "Not set"
    if (photo.blocked) return "No one is clearly in this photo. Choose another."
    val failed = photo.checks.firstOrNull { !it.passed }
    return when {
        photo.checks.isEmpty() -> "Checking…"
        failed != null && !accepted -> failed.fix ?: "May not work well"
        photo.stale -> "Update?"
        else -> "Looks good"
    }
}

@Composable
private fun SuggestionGroup(
    title: String,
    list: List<ReferenceSuggestion>,
    c: ReferencePickerController,
) {
    val images = LocalWardrobeImages.current
    val margin = LumaTheme.spacing.screenMargin
    LumaText(
        title,
        style = LumaTheme.typography.controlSmall,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = margin, vertical = 6.dp),
    )
    LazyRow(
        contentPadding = PaddingValues(horizontal = margin),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(list, key = { it.mediaId.value }, contentType = { "suggestion" }) { s ->
            Column(
                Modifier.width(132.dp)
                    .lumaClickable(
                        shape = LumaTheme.shapes.image,
                        onClickLabel = "Use for ${slotLabel(s.slot).lowercase()}",
                        onClick = { c.useSuggestion(s) },
                    )
            ) {
                LumaImage(images.suggestion(s), Modifier.fillMaxWidth().aspectRatio(0.75f))
                Spacer(Modifier.height(6.dp))
                LumaLabelChip("Good match", icon = LumaIcons.Check)
                Spacer(Modifier.height(4.dp))
                LumaText(
                    s.reason,
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                    maxLines = 3,
                )
            }
        }
    }
}

/** The framing card before the system camera (spec "Take a new one"). */
@Composable
private fun FramingSheet(visible: Boolean, onDismiss: () -> Unit, onOpenCamera: () -> Unit) {
    val margin = LumaTheme.spacing.screenMargin
    LumaBottomSheet(visible = visible, onDismissRequest = onDismiss, title = "Before you take it") {
        LumaText(
            "Before you take it",
            style = LumaTheme.typography.headline,
            modifier = Modifier.padding(horizontal = margin, vertical = 8.dp),
        )
        for ((icon, line) in
            listOf(
                LumaIcons.Person to "Stand about two metres back, head to toe in frame",
                LumaIcons.Adjust to "Even light, facing the camera",
                LumaIcons.People to "Just you, in a relaxed pose",
                LumaIcons.Lock to "Saved privately in Gallery, never in your photos",
            )) {
            Row(
                Modifier.padding(horizontal = margin, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaIconWell(icon, size = 36.dp)
                Spacer(Modifier.width(12.dp))
                LumaText(line, style = LumaTheme.typography.body)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = margin, vertical = 12.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            LumaButton("Cancel", onClick = onDismiss, style = LumaButtonStyle.Text)
            Spacer(Modifier.width(8.dp))
            LumaButton("Open camera", onClick = onOpenCamera, leadingIcon = LumaIcons.Camera)
        }
    }
}
