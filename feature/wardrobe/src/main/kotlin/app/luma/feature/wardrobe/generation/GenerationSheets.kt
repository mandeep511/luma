package app.luma.feature.wardrobe.generation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.luma.core.model.WardrobeItem
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaRadioCard
import app.luma.designsystem.component.LumaReferenceChip
import app.luma.designsystem.component.LumaReferenceVariant
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.WardrobeFormat
import app.luma.feature.wardrobe.ui.LocalWardrobeImages

/**
 * The generation sheet: Choice (screen 19), the one-time Disclosure, the Cost ask and Retry (screen
 * 20), as steps of one [LumaBottomSheet]. Place it last in a full-screen Box.
 *
 * [onReference] opens the reference sheet (or the picker for None/Unavailable); [onOpenSettings]
 * deep-links a setting by key ("gen.ask_above", "gen.providers").
 */
@Composable
fun GenerationSheet(
    controller: GenerationController,
    onReference: () -> Unit,
    onOpenSettings: (String) -> Unit,
) {
    val step = controller.sheet
    val title =
        when (step) {
            SheetStep.Disclosure -> "Before it's sent"
            SheetStep.Cost -> "Check the cost"
            SheetStep.Retry -> "Try again"
            else -> "Create preview"
        }
    LumaBottomSheet(
        visible = step != SheetStep.Hidden,
        onDismissRequest = controller::dismissSheet,
        title = title,
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState())
        ) {
            SheetHeading(title)
            when (step) {
                SheetStep.Choice,
                SheetStep.Hidden -> ChoiceStep(controller, onReference, onOpenSettings)
                SheetStep.Disclosure -> DisclosureStep(controller)
                SheetStep.Cost -> CostStep(controller, onOpenSettings)
                SheetStep.Retry -> RetryStep(controller, onReference)
            }
        }
    }
}

@Composable
private fun SheetHeading(text: String) {
    LumaText(
        text,
        style = LumaTheme.typography.headline,
        modifier = Modifier.padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp),
    )
}

@Composable
private fun ChoiceStep(
    c: GenerationController,
    onReference: () -> Unit,
    onOpenSettings: (String) -> Unit,
) {
    val margin = LumaTheme.spacing.screenMargin
    val subject = c.subject
    CutoutStrip(subject.items)
    Spacer(Modifier.height(4.dp))
    ReferenceRow(c, onReference)
    ResultLine(c.resultLabel)
    val selected = c.selectedOption
    if (c.include && c.reference.usable && selected?.referenceUnsupported == true) {
        UnsupportedReference(c, onOpenSettings)
    }
    LumaDivider(Modifier.padding(vertical = 8.dp), inset = margin)
    Column(
        Modifier.padding(horizontal = margin),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (o in c.options) {
            LumaRadioCard(
                title = o.title,
                supporting = o.supporting,
                selected = o.candidate.provider == c.selected,
                enabled = o.enabled || o.offline,
                onClick = { c.select(o.candidate.provider) },
            )
        }
    }
    UploadSummary(c.uploadSummary)
    if (c.queues) {
        LumaText(
            "You're offline. It will be made when you're back online.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            modifier = Modifier.padding(horizontal = margin, vertical = 4.dp),
        )
    }
    Actions(
        primary = if (c.queues) "Queue for when I'm online" else "Generate preview",
        primaryEnabled = c.canProceed,
        loading = c.planning,
        onPrimary = c::proceed,
        secondary = "Cancel",
        onSecondary = c::dismissSheet,
    )
}

@Composable
private fun CutoutStrip(items: List<WardrobeItem>) {
    val images = LocalWardrobeImages.current
    val margin = LumaTheme.spacing.screenMargin
    LumaText(
        WardrobeFormat.count(items.size, "item cutout"),
        style = LumaTheme.typography.body,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = margin),
    )
    Spacer(Modifier.height(8.dp))
    LazyRow(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = margin),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items, key = { it.id.value }, contentType = { "cutout" }) { item ->
            Column(Modifier.width(76.dp)) {
                LumaImage(
                    images.cutout(item.cover, item.colorArgb),
                    Modifier.size(76.dp),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    placeholder = LumaTheme.colors.surfaceTint,
                )
                Spacer(Modifier.height(4.dp))
                LumaText(item.name, style = LumaTheme.typography.caption, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun ReferenceRow(c: GenerationController, onReference: () -> Unit) {
    val ref = c.reference
    val images = LocalWardrobeImages.current
    LumaReferenceChip(
        status = ref.status,
        included = c.include,
        onIncludedChange = c::updateInclude,
        onClick = onReference,
        variant = LumaReferenceVariant.Row,
        photo = images.reference(ref.photo),
        sendingProgress = c.progress,
    )
}

@Composable
private fun ResultLine(label: String) {
    Row(
        Modifier.padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIcon(LumaIcons.Sparkle, null, tint = LumaTheme.colors.accent, size = 14.dp)
        Spacer(Modifier.width(6.dp))
        LumaText(
            label,
            style = LumaTheme.typography.controlSmallRegular,
            color = LumaTheme.colors.contentSecondary,
        )
    }
}

@Composable
private fun UnsupportedReference(c: GenerationController, onOpenSettings: (String) -> Unit) {
    val margin = LumaTheme.spacing.screenMargin
    Column(Modifier.padding(horizontal = margin, vertical = 8.dp)) {
        LumaText(
            if (c.noReferenceModel) "None of your models can use a reference."
            else "This model can't use a reference. Nothing is dropped without asking.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (c.noReferenceModel) {
                LumaButton(
                    "Add a model",
                    onClick = { onOpenSettings("gen.providers") },
                    style = LumaButtonStyle.Secondary,
                    size = LumaButtonSize.Compact,
                )
            } else {
                LumaButton(
                    "Choose another model",
                    onClick = c::chooseAnotherModel,
                    style = LumaButtonStyle.Secondary,
                    size = LumaButtonSize.Compact,
                )
            }
            LumaButton(
                if (c.subject is GenSubject.Item) "Make a ghost mannequin instead"
                else "Make a flat-lay instead",
                onClick = c::makeWithoutReference,
                style = LumaButtonStyle.Text,
                size = LumaButtonSize.Compact,
            )
        }
    }
}

@Composable
private fun UploadSummary(text: String) {
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        LumaIcon(LumaIcons.Lock, null, tint = LumaTheme.colors.contentSecondary, size = 18.dp)
        Spacer(Modifier.width(10.dp))
        LumaText(text, style = LumaTheme.typography.body, color = LumaTheme.colors.contentSecondary)
    }
}

@Composable
private fun Actions(
    primary: String,
    primaryEnabled: Boolean,
    onPrimary: () -> Unit,
    secondary: String,
    onSecondary: () -> Unit,
    loading: Boolean = false,
) {
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        LumaButton(
            primary,
            onClick = onPrimary,
            enabled = primaryEnabled,
            loading = loading,
            modifier = Modifier.fillMaxWidth(),
        )
        LumaButton(
            secondary,
            onClick = onSecondary,
            style = LumaButtonStyle.Text,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun DisclosureStep(c: GenerationController) {
    val o = c.selectedOption ?: return
    val d = o.candidate.disclosure
    val e = o.candidate.estimate
    val margin = LumaTheme.spacing.screenMargin
    val what = buildString {
        append(WardrobeFormat.count(d.cutoutCount, "item cutout"))
        if (d.includesReference) append(" and your reference photo")
        if (e.bytesUploaded > 0) append(" · about ${(e.bytesUploaded + 512) / 1024} KB")
    }
    CutoutStrip(c.subject.items)
    LumaListRow(
        title = "What",
        supporting = what + ". Resized, no location, no file names, no other photos.",
        leading = { LumaIconWell(LumaIcons.Image, size = 40.dp) },
    )
    LumaListRow(
        title = "To whom",
        supporting =
            "${d.providerName} · ${d.host} · ${o.candidate.model.value}. The provider may keep data according to its policy.",
        leading = { LumaIconWell(LumaIcons.Link, size = 40.dp) },
    )
    LumaListRow(
        title = "Why",
        supporting =
            if (d.includesReference)
                "Your reference lets the preview show the outfit on you. Without it, only the garments are used."
            else "The garments are needed to make the preview. Your reference is not sent.",
        leading = { LumaIconWell(LumaIcons.Info, size = 40.dp) },
    )
    WardrobeFormat.estimate(e.costMin, e.costMax)?.let { cost ->
        LumaListRow(
            title = "Cost",
            supporting = "${cost.replaceFirstChar { it.uppercase() }} per preview",
            leading = { LumaIconWell(LumaIcons.Info, size = 40.dp) },
        )
    }
    LumaText(
        "You'll see this once for ${d.providerName}. After that, a small line shows what's being sent.",
        style = LumaTheme.typography.controlSmallRegular,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = margin, vertical = 8.dp),
    )
    Actions(
        primary = "Continue",
        primaryEnabled = true,
        onPrimary = c::proceed,
        secondary = "Cancel",
        onSecondary = c::dismissSheet,
    )
}

@Composable
private fun CostStep(c: GenerationController, onOpenSettings: (String) -> Unit) {
    val o = c.selectedOption ?: return
    val e = o.candidate.estimate
    val cost = WardrobeFormat.estimate(e.costMin, e.costMax) ?: "a charge"
    LumaText(
        "This preview costs $cost. That's above the amount you asked to confirm.",
        style = LumaTheme.typography.body,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp),
    )
    Actions(
        primary = "Generate anyway",
        primaryEnabled = true,
        onPrimary = c::proceed,
        secondary = "Cancel",
        onSecondary = c::dismissSheet,
    )
    LumaButton(
        "Change limit",
        onClick = { onOpenSettings("gen.ask_above") },
        style = LumaButtonStyle.Text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = LumaTheme.spacing.screenMargin),
    )
}

@Composable
private fun RetryStep(c: GenerationController, onReference: () -> Unit) {
    ReferenceRow(c, onReference)
    ResultLine(c.resultLabel)
    LumaDivider(Modifier.padding(vertical = 8.dp), inset = LumaTheme.spacing.screenMargin)
    val cost =
        c.selectedOption?.candidate?.estimate?.let {
            WardrobeFormat.estimate(it.costMin, it.costMax)
        }
    LumaListRow(
        title = "Same settings, new variation",
        supporting =
            listOfNotNull(cost, "a new attempt").joinToString(" · ").replaceFirstChar {
                it.uppercase()
            },
        leading = { LumaIconWell(LumaIcons.Retry, size = 40.dp) },
        onClick = c::retrySame,
    )
    LumaListRow(
        title = "Different provider or model",
        supporting = "Choose how it's made",
        leading = { LumaIconWell(LumaIcons.Swap, size = 40.dp) },
        showChevron = true,
        onClick = c::openChoice,
    )
    Spacer(Modifier.height(8.dp))
}
