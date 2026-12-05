package app.luma.feature.wardrobe.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.Person
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaReferenceChip
import app.luma.designsystem.component.LumaReferenceStatus
import app.luma.designsystem.component.LumaReferenceVariant
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.WardrobeNavigator
import app.luma.feature.wardrobe.WardrobeReviewRoute
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import app.luma.feature.wardrobe.ui.WardrobeScaffold

/** Wardrobe setup (screen 12). Leaving it keeps ordinary browsing fully usable. */
@Composable
fun SetupContent(c: SetupController, nav: WardrobeNavigator, modifier: Modifier = Modifier) {
    val margin = LumaTheme.spacing.screenMargin
    WardrobeScaffold(
        title = "Your wardrobe",
        onBack = nav.back,
        messages = c.messages,
        onOpenSettings = nav.openSettings,
        modifier = modifier,
        bottomBar = {
            LumaButton(
                c.findLabel,
                onClick = { c.start { nav.navigate(WardrobeReviewRoute) } },
                enabled = c.canStart,
                loading = c.starting,
                style = LumaButtonStyle.Secondary,
                trailingIcon = LumaIcons.ChevronRight,
                modifier = Modifier.fillMaxWidth().padding(horizontal = margin),
            )
        },
    ) {
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(scroll)
                .lumaScrollIndicator(scroll)
        ) {
            LumaText(
                "Whose clothes?",
                style = LumaTheme.typography.display,
                modifier =
                    Modifier.padding(horizontal = margin, vertical = 8.dp).semantics { heading() },
            )
            WhoRow(c)
            if (c.consent != FaceGroupingConsent.Granted) {
                LumaText(
                    "Face groups are off, so choose the photos yourself. Nothing is recognised.",
                    style = LumaTheme.typography.body,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.padding(horizontal = margin, vertical = 4.dp),
                )
            }
            Section("Photos to use")
            ScopeRow(c)
            LumaText(
                "Review items before adding them.",
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.padding(horizontal = margin, vertical = 6.dp),
            )
            if (c.examples.isNotEmpty()) {
                Section("Examples from your photos")
                Examples(c)
            }
            if (c.showReferenceRow) ReferenceRow(c, nav)
            Spacer(Modifier.height(16.dp))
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
                    bottom = 8.dp,
                )
                .semantics { heading() },
    )
}

@Composable
private fun WhoRow(c: SetupController) {
    val margin = LumaTheme.spacing.screenMargin
    Row(
        Modifier.fillMaxWidth().padding(horizontal = margin),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (p in c.people) {
            PersonChoice(
                p,
                selected = p.id == c.person,
                onClick = { c.choosePerson(p.id) },
                modifier = Modifier.weight(1f),
            )
        }
        ManualChoice(
            selected = c.manual,
            onClick = {
                c.choosePerson(null)
                c.choosePhotos()
            },
            modifier = Modifier.weight(1f),
        )
        repeat((2 - c.people.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun ChoiceCard(
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.card
    Box(
        modifier
            .background(if (selected) colors.accentContainer else colors.surface, shape)
            .border(1.dp, if (selected) colors.selectionStroke else colors.divider, shape)
            .lumaClickable(shape = shape, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(6.dp)
    ) {
        content()
        if (selected) {
            Box(
                Modifier.align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(26.dp)
                    .background(colors.surface, LumaTheme.shapes.circle),
                contentAlignment = Alignment.Center,
            ) {
                LumaIcon(LumaIcons.Check, "Selected", tint = colors.content, size = 16.dp)
            }
        }
    }
}

@Composable
private fun PersonChoice(p: Person, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val images = LocalWardrobeImages.current
    ChoiceCard(selected, onClick, modifier) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LumaImage(images.source(p.coverMediaId), Modifier.fillMaxWidth().aspectRatio(0.95f))
            Spacer(Modifier.height(8.dp))
            LumaText(p.name.orEmpty(), style = LumaTheme.typography.control, maxLines = 1)
            Spacer(Modifier.height(6.dp))
        }
    }
}

@Composable
private fun ManualChoice(selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    ChoiceCard(selected, onClick, modifier) {
        Column(
            Modifier.fillMaxWidth().aspectRatio(0.72f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            LumaIcon(LumaIcons.PersonAdd, null, size = 30.dp)
            Spacer(Modifier.height(10.dp))
            LumaText(
                "Choose manually",
                style = LumaTheme.typography.controlRegular,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ScopeRow(c: SetupController) {
    val images = LocalWardrobeImages.current
    LumaListRow(
        title = c.scopeTitle,
        supporting = if (c.photos == null && c.person != null) "Any photo they appear in" else null,
        leading = {
            LumaImage(
                images.source(c.examples.firstOrNull()),
                Modifier.size(width = 72.dp, height = 56.dp),
            )
        },
        trailing = {
            LumaButton(
                "Change",
                onClick = c::choosePhotos,
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
            )
        },
    )
}

@Composable
private fun Examples(c: SetupController) {
    val images = LocalWardrobeImages.current
    val margin = LumaTheme.spacing.screenMargin
    val gutter = LumaTheme.layout.evidenceStrip.gutter
    Column(
        Modifier.padding(horizontal = margin),
        verticalArrangement = Arrangement.spacedBy(gutter),
    ) {
        c.examples.chunked(4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gutter)) {
                row.forEach { id ->
                    LumaImage(
                        images.source(id),
                        Modifier.weight(1f).aspectRatio(0.78f),
                        shape = LumaTheme.shapes.gridTile,
                    )
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** "Show outfits on you (optional)": Add or Skip, below the examples; it never blocks Find. */
@Composable
private fun ReferenceRow(c: SetupController, nav: WardrobeNavigator) {
    val ref = c.reference
    val margin = LumaTheme.spacing.screenMargin
    if (ref.status != LumaReferenceStatus.None && ref.status != LumaReferenceStatus.Unavailable) {
        LumaListRow(
            title = "Show outfits on you",
            supporting = "Reference added · used only when you choose",
            leading = { LumaIcon(LumaIcons.Check, null, tint = LumaTheme.colors.accent) },
            onClick = { nav.picker() },
            showChevron = true,
            modifier = Modifier.padding(top = 12.dp),
        )
        return
    }
    Column(Modifier.padding(top = 12.dp)) {
        LumaReferenceChip(
            status = ref.status,
            included = false,
            onIncludedChange = {},
            onClick = { nav.picker() },
            variant = LumaReferenceVariant.Row,
            title = "Show outfits on you (optional)",
            supporting = "A photo of you, kept private on this phone",
        )
        LumaButton(
            "Skip",
            onClick = c::skipReference,
            style = LumaButtonStyle.Text,
            size = LumaButtonSize.Compact,
            modifier = Modifier.padding(start = margin - 8.dp),
        )
    }
}
