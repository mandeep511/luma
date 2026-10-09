package app.luma.designsystem.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.BrushPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaActionBar
import app.luma.designsystem.component.LumaAddTile
import app.luma.designsystem.component.LumaAdjustmentSlider
import app.luma.designsystem.component.LumaAiSparkle
import app.luma.designsystem.component.LumaAiSuggestion
import app.luma.designsystem.component.LumaBanner
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaCheckbox
import app.luma.designsystem.component.LumaContextAction
import app.luma.designsystem.component.LumaContextDivider
import app.luma.designsystem.component.LumaContextPill
import app.luma.designsystem.component.LumaCreateAvatar
import app.luma.designsystem.component.LumaDateBubble
import app.luma.designsystem.component.LumaDateHeader
import app.luma.designsystem.component.LumaDateScrubber
import app.luma.designsystem.component.LumaDialog
import app.luma.designsystem.component.LumaDialogDetailRow
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaEditorTopBar
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaFolderCard
import app.luma.designsystem.component.LumaGeneratedLabel
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.component.LumaIconButtonStyle
import app.luma.designsystem.component.LumaIndexingCard
import app.luma.designsystem.component.LumaIndexingProgress
import app.luma.designsystem.component.LumaIndexingState
import app.luma.designsystem.component.LumaIndexingStatus
import app.luma.designsystem.component.LumaLabelChip
import app.luma.designsystem.component.LumaLinearProgress
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaListRow
import app.luma.designsystem.component.LumaMediaBadges
import app.luma.designsystem.component.LumaMediaTile
import app.luma.designsystem.component.LumaNumberField
import app.luma.designsystem.component.LumaPartialNotice
import app.luma.designsystem.component.LumaPersonAvatar
import app.luma.designsystem.component.LumaPersonCover
import app.luma.designsystem.component.LumaProgressRing
import app.luma.designsystem.component.LumaRadio
import app.luma.designsystem.component.LumaRadioCard
import app.luma.designsystem.component.LumaRailTicks
import app.luma.designsystem.component.LumaRatioTile
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.component.LumaRootHeader
import app.luma.designsystem.component.LumaRowGroup
import app.luma.designsystem.component.LumaScopeChip
import app.luma.designsystem.component.LumaSearchField
import app.luma.designsystem.component.LumaSegment
import app.luma.designsystem.component.LumaSegmentedControl
import app.luma.designsystem.component.LumaSelectionTopBar
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaSnackbar
import app.luma.designsystem.component.LumaSnackbarTone
import app.luma.designsystem.component.LumaSpaceCard
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaStatusRow
import app.luma.designsystem.component.LumaStatusTone
import app.luma.designsystem.component.LumaStraightenRuler
import app.luma.designsystem.component.LumaSwitch
import app.luma.designsystem.component.LumaSwitchRow
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.component.LumaTileSelection
import app.luma.designsystem.component.LumaToolbarAction
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.LumaWardrobeItemCard
import app.luma.designsystem.component.lumaHeaderLight
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaColors
import app.luma.designsystem.theme.LumaContrast
import app.luma.designsystem.theme.LumaFontFamilies
import app.luma.designsystem.theme.LumaFonts
import app.luma.designsystem.theme.LumaTheme

/**
 * Internal visual-QA gallery: every Luma component in every state, switchable between Light, Dark
 * and 1.3x font scale, plus a live contrast readout for each colour role. Compare it side by side
 * with design/system and design/mocks.
 *
 * Pressed / focused / hovered states are shown by emitting real interactions into each component's
 * interaction source, so what you see is the shipping indication, not a mock-up.
 */
@Composable
fun DesignSystemCatalog(
    modifier: Modifier = Modifier,
    fonts: LumaFontFamilies = LumaFonts.Bundled,
) {
    var mode by remember { mutableIntStateOf(0) } // 0 light, 1 dark
    var largeText by remember { mutableStateOf(false) }
    var reduced by remember { mutableStateOf(false) }
    val base = LocalDensity.current
    LumaTheme(darkTheme = mode == 1, fonts = fonts, reducedMotion = reduced) {
        CompositionLocalProvider(
            LocalDensity provides
                if (largeText) Density(base.density, base.fontScale * 1.3f) else base
        ) {
            Box(modifier.fillMaxSize().background(LumaTheme.colors.canvas)) {
                LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "header", contentType = "header") {
                        Column(Modifier.lumaHeaderLight()) {
                            LumaRootHeader(
                                title = "Luma system",
                                subtitle = "Components, states and tokens",
                            )
                            Column(
                                Modifier.padding(horizontal = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                LumaSegmentedControl(listOf("Light", "Dark"), mode, { mode = it })
                                LumaRowGroup {
                                    LumaSwitchRow(
                                        "Larger text (1.3x)",
                                        largeText,
                                        { largeText = it },
                                    )
                                    LumaDivider(inset = 16.dp)
                                    LumaSwitchRow(
                                        "Reduced motion",
                                        reduced,
                                        { reduced = it },
                                        supporting = "Fades only, no travel",
                                    )
                                }
                            }
                        }
                    }
                    item(key = "Colour roles and contrast", contentType = "section") {
                        CatalogSection("Colour roles and contrast") { ColorRoles() }
                    }
                    item(key = "Type", contentType = "section") {
                        CatalogSection("Type") { TypeScale() }
                    }
                    item(key = "Root navigation", contentType = "section") {
                        CatalogSection("Root navigation") { DockSamples() }
                    }
                    item(key = "App bars", contentType = "section") {
                        CatalogSection("App bars") { AppBarSamples() }
                    }
                    item(key = "Buttons and states", contentType = "section") {
                        CatalogSection("Buttons and states") { ButtonSamples() }
                    }
                    item(key = "Chips and local switches", contentType = "section") {
                        CatalogSection("Chips and local switches") { ChipSamples() }
                    }
                    item(key = "Selection controls", contentType = "section") {
                        CatalogSection("Selection controls") { SelectionControlSamples() }
                    }
                    item(key = "Sliders", contentType = "section") {
                        CatalogSection("Sliders") { SliderSamples() }
                    }
                    item(key = "Fields", contentType = "section") {
                        CatalogSection("Fields") { FieldSamples() }
                    }
                    item(key = "Rows and status", contentType = "section") {
                        CatalogSection("Rows and status") { RowSamples() }
                    }
                    item(key = "Cards", contentType = "section") {
                        CatalogSection("Cards") { CardSamples() }
                    }
                    item(key = "Media tiles", contentType = "section") {
                        CatalogSection("Media tiles") { MediaTileSamples() }
                    }
                    item(key = "Dates and scrubber", contentType = "section") {
                        CatalogSection("Dates and scrubber") { DateSamples() }
                    }
                    item(key = "Progress", contentType = "section") {
                        CatalogSection("Progress") { ProgressSamples() }
                    }
                    item(key = "AI", contentType = "section") {
                        CatalogSection("AI") { AiSamples() }
                    }
                    item(key = "Empty, partial, error, loading", contentType = "section") {
                        CatalogSection("Empty, partial, error, loading") { StateSamples() }
                    }
                    item(key = "Overlays and feedback", contentType = "section") {
                        CatalogSection("Overlays and feedback") { OverlaySamples() }
                    }
                    item(key = "end", contentType = "spacer") { Spacer(Modifier.height(96.dp)) }
                }
            }
        }
    }
}

@Composable
internal fun CatalogSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 28.dp)) {
        LumaText(
            title,
            style = LumaTheme.typography.section,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun Caption(text: String) {
    LumaText(
        text,
        style = LumaTheme.typography.caption,
        color = LumaTheme.colors.contentSecondary,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/** Fake warm "photos" so tiles and cards render without an image loader. */
internal object CatalogPhotos {
    private fun g(vararg c: Long) =
        BrushPainter(Brush.linearGradient(c.map { Color(it) }, Offset.Zero, Offset(400f, 400f)))

    val sunset: Painter = g(0xFFF2B37A, 0xFFE58A5E, 0xFF6B4A55)
    val sea: Painter = g(0xFFF6D3A8, 0xFF9DB7C2, 0xFF3F5E6E)
    val palms: Painter = g(0xFFF4C58E, 0xFF5B6B3E, 0xFF2D2A22)
    val dusk: Painter = g(0xFFE9B9A0, 0xFFB57E86, 0xFF473851)
    val sand: Painter = g(0xFFEFDCC2, 0xFFD3B08A, 0xFF8C6A4E)
    val linen: Painter = g(0xFFFBF8F2, 0xFFEDE7DD)
    val all = listOf(sunset, sea, palms, dusk, sand, sunset, palms, sea, dusk)
}

/** Emits a static interaction so the catalog can show pressed / focused / hovered. */
internal enum class DemoState {
    Rest,
    Pressed,
    Focused,
    Hovered,
}

@Composable
internal fun rememberDemoInteraction(state: DemoState): MutableInteractionSource {
    val source = remember { MutableInteractionSource() }
    LaunchedEffect(state) {
        when (state) {
            DemoState.Pressed -> source.emit(PressInteraction.Press(Offset.Zero))
            DemoState.Focused -> source.emit(FocusInteraction.Focus())
            DemoState.Hovered -> source.emit(HoverInteraction.Enter())
            DemoState.Rest -> Unit
        }
    }
    return source
}

// Sections

@Composable
internal fun ColorRoles() {
    val c = LumaTheme.colors
    val pairs = remember(c) { contrastPairs(c) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        pairs.forEach { pair ->
            val (name, fg, bg, min) = pair
            val ratio = pair.ratio
            Row(
                Modifier.fillMaxWidth()
                    .background(bg, LumaTheme.shapes.control)
                    .border(1.dp, c.divider, LumaTheme.shapes.control)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LumaText(
                    name,
                    color = fg,
                    modifier = Modifier.weight(1f),
                    style = LumaTheme.typography.body,
                )
                LumaText(
                    "${(ratio * 100).toInt() / 100f}:1 ${if (ratio >= min) "pass" else "FAIL"}",
                    color = fg,
                    style = LumaTheme.typography.caption,
                )
            }
        }
    }
}

internal data class ContrastPair(val name: String, val fg: Color, val bg: Color, val min: Float) {
    /** Computed once with the remembered pair list, not per composition. */
    val ratio: Float = LumaContrast.ratio(fg, bg)
}

internal fun contrastPairs(c: LumaColors): List<ContrastPair> =
    listOf(
        ContrastPair("Content on canvas", c.content, c.canvas, 4.5f),
        ContrastPair("Secondary on canvas", c.contentSecondary, c.canvas, 4.5f),
        ContrastPair("Secondary on surface", c.contentSecondary, c.surface, 4.5f),
        ContrastPair(
            "On-tint secondary on sand",
            c.contentSecondaryOnTint,
            c.accentContainer,
            4.5f,
        ),
        ContrastPair("Ink on sand (primary button)", c.onAccentContainer, c.accentContainer, 4.5f),
        ContrastPair("Accent link on canvas", c.accent, c.canvas, 4.5f),
        ContrastPair("Error on canvas", c.error, c.canvas, 4.5f),
        ContrastPair("On destructive", c.onDestructive, c.destructive, 4.5f),
        ContrastPair("Outline boundary on canvas", c.outline, c.canvas, 3f),
    )

@Composable
internal fun TypeScale() {
    val t = LumaTheme.typography
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LumaText("All", style = t.display)
        LumaText("Review matches", style = t.headline)
        LumaText("Seen in 3 photos", style = t.section)
        LumaText("24 Aug 2026 · Goa", style = t.date)
        LumaText("Linen shirt", style = t.title)
        LumaText("Create outfit", style = t.control)
        LumaText("86 photos · Internal", style = t.body)
        LumaText("Generated preview", style = t.caption)
    }
}

@Composable
internal fun DockSamples() {
    var selected by remember { mutableIntStateOf(0) }
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LumaRootDock(selectedIndex = selected, onSelect = { selected = it }, onSearch = {})
        LumaRootDock(selectedIndex = 1, onSelect = {}, onSearch = {})
        LumaRootDock(selectedIndex = 2, onSelect = {}, onSearch = {})
        Caption("52dp high, at least 204dp wide, 8dp gap, 52dp AI Search. Tap to switch (180ms).")
    }
}

@Composable
internal fun AppBarSamples() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LumaRootHeader("All", subtitle = "12,584 photos", windowInsets = WindowInsets(0)) {
            LumaIconButton(
                LumaIcons.Grid,
                "View options",
                onClick = {},
                style = LumaIconButtonStyle.Tonal,
            )
        }
        LumaTopAppBar("People", onBack = {}, windowInsets = WindowInsets(0)) {
            LumaIconButton(LumaIcons.Search, "Search people", onClick = {})
            LumaIconButton(LumaIcons.MoreVert, "More", onClick = {})
        }
        LumaTopAppBar(
            "Review items",
            onBack = {},
            subtitle = "1 of 8",
            windowInsets = WindowInsets(0),
        )
        LumaTopAppBar("Review copies", onBack = {}, large = true, windowInsets = WindowInsets(0))
        LumaEditorTopBar("Frame", onCancel = {}, onDone = {}, windowInsets = WindowInsets(0))
        LumaSelectionTopBar("3 selected", onClose = {}, windowInsets = WindowInsets(0))
    }
}

@Composable
internal fun ButtonSamples() {
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DemoState.entries.forEach { state ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaText(
                    state.name,
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                    modifier = Modifier.width(72.dp),
                )
                LumaButton(
                    "Create outfit",
                    onClick = {},
                    leadingIcon = LumaIcons.Hanger,
                    interactionSource = rememberDemoInteraction(state),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LumaText(
                "Disabled",
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.width(72.dp),
            )
            LumaButton(
                "Create outfit",
                onClick = {},
                leadingIcon = LumaIcons.Hanger,
                enabled = false,
                modifier = Modifier.weight(1f),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LumaText(
                "Loading",
                style = LumaTheme.typography.caption,
                color = LumaTheme.colors.contentSecondary,
                modifier = Modifier.width(72.dp),
            )
            LumaButton(
                "Generate preview",
                onClick = {},
                loading = true,
                modifier = Modifier.weight(1f),
            )
        }
        LumaButton(
            "Find similar",
            onClick = {},
            style = LumaButtonStyle.Secondary,
            leadingIcon = LumaIcons.Search,
            modifier = Modifier.fillMaxWidth(),
        )
        LumaButton(
            "Cancel",
            onClick = {},
            style = LumaButtonStyle.Secondary,
            enabled = false,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaButton("Done", onClick = {}, size = LumaButtonSize.Compact)
            LumaButton("Change", onClick = {}, size = LumaButtonSize.Compact)
            LumaButton("Skip", onClick = {}, style = LumaButtonStyle.Text)
            LumaLinkButton("View photos", onClick = {})
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LumaButton(
                "Cancel",
                onClick = {},
                style = LumaButtonStyle.Secondary,
                modifier = Modifier.weight(1f),
            )
            LumaButton(
                "Move copy",
                onClick = {},
                style = LumaButtonStyle.Destructive,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaIconButton(LumaIcons.MoreVert, "More", onClick = {})
            LumaIconButton(
                LumaIcons.Grid,
                "View options",
                onClick = {},
                style = LumaIconButtonStyle.Tonal,
            )
            LumaIconButton(LumaIcons.Pin, "Pin", onClick = {}, style = LumaIconButtonStyle.OnMedia)
            LumaIconButton(LumaIcons.Trash, "Trash", onClick = {}, enabled = false)
            LumaIconButton(
                LumaIcons.Share,
                "Share (focused)",
                onClick = {},
                interactionSource = rememberDemoInteraction(DemoState.Focused),
            )
        }
    }
}

@Composable
internal fun ChipSamples() {
    var filter by remember { mutableStateOf(false) }
    var seg1 by remember { mutableIntStateOf(0) }
    var seg2 by remember { mutableIntStateOf(1) }
    var seg3 by remember { mutableIntStateOf(0) }
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LumaScopeChip(
                "Asha",
                onRemove = {},
                leading = {
                    app.luma.designsystem.component.LumaImage(
                        CatalogPhotos.sunset,
                        Modifier.size(32.dp),
                        shape = LumaTheme.shapes.circle,
                    )
                },
            )
            LumaScopeChip("Aug 2026", onRemove = {}, leadingIcon = LumaIcons.Calendar)
            LumaFilterChip(
                "Filter",
                selected = filter,
                onSelectedChange = { filter = it },
                icon = LumaIcons.Filter,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LumaLabelChip("Optional")
            LumaLabelChip("Exact cutouts")
        }
        LumaSegmentedControl(listOf("Items", "Outfits"), seg1, { seg1 = it })
        LumaSegmentedControl(
            listOf(
                LumaSegment("Source"),
                LumaSegment("Cutout"),
                LumaSegment("Studio", supporting = "Optional"),
            ),
            seg2,
            { seg2 = it },
        )
        LumaSegmentedControl(
            listOf(
                LumaSegment("Frame", LumaIcons.Crop),
                LumaSegment("Adjust", LumaIcons.Adjust),
                LumaSegment("Markup", LumaIcons.Markup),
            ),
            seg3,
            { seg3 = it },
        )
        LumaSegmentedControl(listOf("Folders", "Collections"), 0, {})
        LumaSegmentedControl(listOf("Exact copies", "Similar shots"), 0, {})
    }
}

@Composable
internal fun SelectionControlSamples() {
    var a by remember { mutableStateOf(true) }
    var b by remember { mutableStateOf(false) }
    var check by remember { mutableStateOf(true) }
    var radio by remember { mutableIntStateOf(1) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LumaRowGroup(Modifier.padding(horizontal = 16.dp)) {
            LumaSwitchRow(
                "Hide selected faces",
                a,
                { a = it },
                supporting = "Faces you selected will be blurred in the shared copy.",
                icon = LumaIcons.Person,
            )
            LumaDivider(inset = 16.dp)
            LumaSwitchRow(
                "Remove location",
                b,
                { b = it },
                supporting = "Location info will be removed from the shared copy.",
            )
            LumaDivider(inset = 16.dp)
            LumaSwitchRow("Disabled", false, {}, enabled = false)
        }
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LumaCheckbox(check, { check = it })
            LumaCheckbox(false, {})
            LumaCheckbox(true, null, enabled = false)
            LumaRadio(radio == 0, { radio = 0 })
            LumaRadio(radio == 1, { radio = 1 })
            LumaRadio(false, null, enabled = false)
            LumaSwitch(true, {})
            LumaSwitch(false, {})
        }
        Column(
            Modifier.padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LumaRadioCard(
                "On this phone",
                selected = false,
                onClick = {},
                supporting = "Unavailable on this device",
                enabled = false,
            )
            LumaRadioCard("Use online generation", selected = radio == 1, onClick = { radio = 1 })
        }
    }
}

@Composable
internal fun SliderSamples() {
    var warmth by remember { mutableFloatStateOf(18f) }
    var angle by remember { mutableFloatStateOf(0f) }
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LumaAdjustmentSlider(value = { warmth }, onValueChange = { warmth = it }, label = "Warmth")
        LumaStraightenRuler(
            degrees = { angle },
            onDegreesChange = { angle = it },
            onReset = { angle = 0f },
            onRequestNumericEntry = {},
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaRatioTile("Free", LumaIcons.Frame, false, {})
            LumaRatioTile("Original", LumaIcons.Image, false, {})
            LumaRatioTile("1:1", LumaIcons.RatioSquare, false, {})
            LumaRatioTile("4:3", LumaIcons.Ratio43, true, {})
            LumaRatioTile("More", LumaIcons.MoreHoriz, false, {})
            LumaRatioTile(null, LumaIcons.Swap, false, {}, contentDescription = "Swap orientation")
        }
    }
}

@Composable
internal fun FieldSamples() {
    var q by remember { mutableStateOf("Asha in a white shirt at the beach") }
    var w by remember { mutableStateOf("4") }
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LumaSearchField(
            q,
            { q = it },
            onBack = {},
            trailing = {
                LumaIconButton(LumaIcons.ImageQuery, "Search with an image", onClick = {})
            },
        )
        LumaSearchField("", {}, placeholder = "Describe a memory")
        LumaNumberField(w, { w = it }, "Width", onIncrement = {}, onDecrement = {})
        LumaNumberField(
            "0",
            {},
            "Width",
            onIncrement = {},
            onDecrement = {},
            error = "Enter a value above 0",
        )
        LumaNumberField("4", {}, "Width", onIncrement = {}, onDecrement = {}, enabled = false)
        LumaTextField("Linen shirt", {}, "Item name", helper = "Shown under the cutout")
    }
}

@Composable
internal fun RowSamples() {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LumaBanner(
            "Review 4 matches",
            LumaIcons.People,
            onClick = {},
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        LumaRowGroup(Modifier.padding(horizontal = 16.dp)) {
            LumaListRow(
                "Add to collection",
                supporting = "Keep photos where they are",
                leading = { app.luma.designsystem.foundation.LumaIcon(LumaIcons.Collection, null) },
                showChevron = true,
                onClick = {},
            )
            LumaDivider(inset = 16.dp)
            LumaListRow(
                "Move to folder",
                supporting = "Change their storage location",
                leading = { app.luma.designsystem.foundation.LumaIcon(LumaIcons.Folder, null) },
                showChevron = true,
                onClick = {},
            )
        }
        LumaStatusRow(
            "Internal storage",
            "142 GB available of 256 GB",
            LumaIcons.Phone,
            onClick = {},
        )
        LumaStatusRow(
            "SD card",
            "Unavailable",
            LumaIcons.SdCard,
            help = "Photos stay listed until reconnected",
            onClick = {},
        )
        LumaStatusRow(
            "Photo access",
            "Selected photos",
            LumaIcons.Image,
            action = { LumaButton("Manage access", onClick = {}, size = LumaButtonSize.Compact) },
        )
        LumaStatusRow(
            "Export",
            "Failed: no space left",
            LumaIcons.Alert,
            tone = LumaStatusTone.Error,
            action = {
                LumaButton(
                    "Retry",
                    onClick = {},
                    size = LumaButtonSize.Compact,
                    style = LumaButtonStyle.Secondary,
                )
            },
        )
        LumaStatusRow(
            "Selected photos",
            "Limited permission",
            LumaIcons.Check,
            tone = LumaStatusTone.Success,
            onClick = {},
        )
    }
}

@Composable
internal fun CardSamples() {
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LumaFolderCard(
                "Camera",
                "8,240 · Internal",
                CatalogPhotos.sunset,
                {},
                {},
                Modifier.weight(1f),
                pinned = true,
            )
            LumaFolderCard(
                "Camera",
                "1,630 · SD card",
                CatalogPhotos.sea,
                {},
                {},
                Modifier.weight(1f),
                unavailableText = "SD card unavailable",
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LumaPersonCover("Asha", "482 photos", CatalogPhotos.sunset, {}, Modifier.weight(1f))
            LumaPersonCover(
                "Meera",
                "189 photos",
                CatalogPhotos.dusk,
                {},
                Modifier.weight(1f),
                selected = true,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            LumaPersonAvatar("Meera", CatalogPhotos.dusk, selected = true, onClick = {})
            LumaCreateAvatar("Create person", onClick = {})
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LumaWardrobeItemCard(
                "Linen shirt",
                CatalogPhotos.linen,
                {},
                Modifier.weight(1f),
                source = CatalogPhotos.sunset,
            )
            LumaWardrobeItemCard(
                "Blue jeans",
                CatalogPhotos.sea,
                {},
                Modifier.weight(1f),
                selected = true,
                pinned = true,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LumaWardrobeItemCard(null, CatalogPhotos.linen, {}, Modifier.weight(1f), pinned = true)
            LumaWardrobeItemCard(null, CatalogPhotos.sea, {}, Modifier.weight(1f), selected = true)
            LumaWardrobeItemCard(null, CatalogPhotos.sand, {}, Modifier.weight(1f), pinned = true)
            LumaAddTile("Add item", {}, Modifier.weight(1f))
        }
        LumaSpaceCard("People", onClick = {}) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LumaPersonAvatar("Asha", CatalogPhotos.sunset, caption = "482 photos", size = 88.dp)
                LumaPersonAvatar("Rohan", CatalogPhotos.palms, caption = "216 photos", size = 88.dp)
                LumaPersonAvatar("Meera", CatalogPhotos.dusk, caption = "189 photos", size = 88.dp)
            }
        }
    }
}

@Composable
internal fun MediaTileSamples() {
    var selected by remember { mutableStateOf(setOf(0, 1, 4)) }
    var selecting by remember { mutableStateOf(true) }
    val grid = LumaTheme.layout.photoGrid
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LumaSwitchRow("Selection mode", selecting, { selecting = it })
        Column(
            Modifier.padding(horizontal = grid.outerInset),
            verticalArrangement = Arrangement.spacedBy(grid.gutter),
        ) {
            (0 until 3).forEach { r ->
                Row(horizontalArrangement = Arrangement.spacedBy(grid.gutter)) {
                    (0 until 3).forEach { col ->
                        val i = r * 3 + col
                        val sel =
                            when {
                                !selecting -> LumaTileSelection.None
                                i in selected -> LumaTileSelection.Selected
                                else -> LumaTileSelection.Unselected
                            }
                        val badges =
                            when (i) {
                                2 -> LumaMediaBadges.of(video = true, durationSeconds = 42)
                                3 -> LumaMediaBadges.of(favorite = true)
                                5 -> LumaMediaBadges.of(burst = true)
                                7 ->
                                    LumaMediaBadges.of(
                                        video = true,
                                        durationSeconds = 3725,
                                        favorite = true,
                                    )
                                8 -> LumaMediaBadges.of(unavailable = true)
                                else -> LumaMediaBadges.None
                            }
                        LumaMediaTile(
                            painter = if (i == 6) null else CatalogPhotos.all[i],
                            onClick = {
                                if (selecting)
                                    selected = if (i in selected) selected - i else selected + i
                            },
                            onLongClick = { selecting = true },
                            selection = sel,
                            badges = badges,
                            contentDescription = "Photo ${i + 1}",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        Caption("Tile 7 has no painter (loading placeholder). Tile 9 is on an unavailable source.")
        LumaActionBar {
            LumaToolbarAction(LumaIcons.Share, "Share", {})
            LumaToolbarAction(LumaIcons.Folder, "Organize", {}, selected = true)
            LumaToolbarAction(LumaIcons.Trash, "Trash", {})
            LumaToolbarAction(LumaIcons.MoreVert, "More", {})
        }
        LumaActionBar(floating = false) {
            LumaToolbarAction(LumaIcons.Share, "Share", {})
            LumaToolbarAction(LumaIcons.Adjust, "Edit", {})
            LumaToolbarAction(LumaIcons.Heart, "Favorite", {})
            LumaToolbarAction(LumaIcons.MoreVert, "More", {})
        }
    }
}

@Composable
internal fun DateSamples() {
    var f by remember { mutableFloatStateOf(0.18f) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LumaDateHeader("24 Aug 2026", place = "Goa")
        LumaDateHeader("23 Aug 2026")
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            LumaDateBubble("24 Aug 2026", onClick = {})
        }
        Box(Modifier.fillMaxWidth().height(220.dp).padding(horizontal = 8.dp)) {
            LumaSkeletonGrid(rows = 2)
            LumaDateScrubber(
                thumbFraction = { f },
                visibility = { 1f },
                active = { true },
                bubbleText = "24 Aug 2026",
                onBubbleClick = {},
                monthLabel = "Aug",
                ticks = remember { LumaRailTicks(FloatArray(13) { it / 12f }) },
                modifier = Modifier.align(Alignment.CenterEnd).fillMaxWidth(),
            )
        }
        LumaAdjustmentSlider(
            value = { f * 100f },
            onValueChange = { f = (it / 100f).coerceIn(0f, 1f) },
            label = "Thumb position (demo)",
            valueRange = 0f..100f,
            neutral = 50f,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

@Composable
internal fun ProgressSamples() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LumaIndexingStatus(
            LumaIndexingProgress(4200, 8240, LumaIndexingState.Running),
            "Indexed photos",
            onCoverage = {},
        )
        LumaIndexingStatus(
            LumaIndexingProgress(4200, 8240, LumaIndexingState.Paused),
            "Indexing paused",
            onCoverage = {},
        )
        LumaIndexingStatus(
            LumaIndexingProgress(8240, 8240, LumaIndexingState.Complete),
            "All photos indexed",
            onCoverage = {},
        )
        LumaIndexingCard(
            title = "Photo understanding",
            status = "Paused to keep your phone cool",
            countLabel = "4,200 of 8,240 accessible photos",
            progress = { 0.51f },
            paused = true,
            action = {
                LumaButton("Resume when ready", onClick = {}, modifier = Modifier.fillMaxWidth())
            },
        )
        Row(
            Modifier.padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaProgressRing(progress = null)
            LumaProgressRing(progress = 0.3f, size = 28.dp, strokeWidth = 3.dp)
            Box(Modifier.weight(1f)) { LumaLinearProgress(progress = { 0.62f }) }
        }
    }
}

@Composable
internal fun AiSamples() {
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LumaAiSparkle()
            LumaGeneratedLabel()
        }
        LumaButton(
            "Suggest frame",
            onClick = {},
            style = LumaButtonStyle.Secondary,
            leadingIcon = LumaIcons.Sparkle,
            modifier = Modifier.fillMaxWidth(),
        )
        LumaAiSuggestion("Preview with AI", onClick = {})
        LumaAiSuggestion(
            "Suggest frame",
            onClick = {},
            supporting = "Review before applying",
            dashed = true,
        )
        Box(Modifier.fillMaxWidth().height(180.dp)) {
            app.luma.designsystem.component.LumaImage(
                CatalogPhotos.sand,
                Modifier.fillMaxSize(),
                shape = LumaTheme.shapes.card,
            )
            LumaGeneratedLabel(Modifier.align(Alignment.BottomStart).padding(12.dp))
        }
        LumaText(
            "Details may change. Fit is not guaranteed.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
            app.luma.designsystem.component.LumaImage(
                CatalogPhotos.sunset,
                Modifier.fillMaxSize(),
                shape = LumaTheme.shapes.image,
            )
            LumaContextPill {
                LumaContextAction(LumaIcons.Search, "Find similar", {})
                LumaContextDivider()
                LumaContextAction(LumaIcons.Hanger, "Add to wardrobe", {})
            }
        }
    }
}

@Composable
internal fun StateSamples() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LumaStatePanel(
            LumaStateKind.Empty,
            "No matches yet",
            body = "Try fewer words, or remove the date chip.",
            action = {
                LumaButton("Change filters", onClick = {}, style = LumaButtonStyle.Secondary)
            },
        )
        LumaPartialNotice("Results may grow: 4,200 of 8,240 photos indexed so far.", 0.51f)
        LumaStatePanel(
            LumaStateKind.Partial,
            "Still learning your photos",
            body = "Search covers 4,200 of 8,240 photos. Exact text and dates already work.",
        )
        LumaStatePanel(
            LumaStateKind.Unavailable,
            "SD card unavailable",
            body = "Its 1,630 photos stay listed. Reconnect the card to open them.",
        )
        LumaStatePanel(
            LumaStateKind.Error,
            "Couldn't move 2 of 5 photos",
            body = "Copied; originals remain in Downloads.",
            action = { LumaButton("Retry 2 photos", onClick = {}) },
        )
        LumaSkeletonGrid(rows = 1, withLabels = true)
    }
}

@Composable
internal fun OverlaySamples() {
    var sheet by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(false) }
    Column(
        Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LumaSnackbar(
            "3 photos moved to Goa",
            actionLabel = "Undo",
            leading = {
                Box(Modifier.size(width = 64.dp, height = 44.dp)) {
                    listOf(CatalogPhotos.sea, CatalogPhotos.palms, CatalogPhotos.sunset)
                        .forEachIndexed { i, p ->
                            app.luma.designsystem.component.LumaImage(
                                p,
                                Modifier.offset(x = (i * 12).dp)
                                    .size(40.dp)
                                    .border(
                                        1.5.dp,
                                        LumaTheme.colors.surface,
                                        LumaTheme.shapes.image,
                                    ),
                            )
                        }
                }
            },
        )
        LumaSnackbar("Couldn't move 2 photos", actionLabel = "Retry", tone = LumaSnackbarTone.Error)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LumaButton(
                "Open sheet",
                onClick = { sheet = true },
                style = LumaButtonStyle.Secondary,
                modifier = Modifier.weight(1f),
            )
            LumaButton(
                "Open dialog",
                onClick = { dialog = true },
                style = LumaButtonStyle.Secondary,
                modifier = Modifier.weight(1f),
            )
        }
    }
    if (dialog) {
        LumaDialog(
            title = "Move 1 copy to trash?",
            body = "Downloads copy moves to trash. Camera copy stays.",
            icon = LumaIcons.Trash,
            destructive = true,
            confirmLabel = "Move copy",
            onConfirm = { dialog = false },
            onDismissRequest = { dialog = false },
            details = {
                LumaDialogDetailRow("Keep · Camera · Internal", LumaIcons.Folder)
                LumaDialogDetailRow(
                    "Trash · Downloads · Internal",
                    LumaIcons.Trash,
                    destructive = true,
                )
            },
        )
    }
    // The catalog is a LazyColumn item, so the sheet appears within this section's box.
    Box(Modifier.fillMaxWidth().height(if (sheet) 360.dp else 0.dp)) {
        LumaBottomSheet(
            visible = sheet,
            onDismissRequest = { sheet = false },
            title = "Organize 3 photos",
        ) {
            LumaListRow(
                "Add to collection",
                supporting = "Keep photos where they are",
                showChevron = true,
                onClick = { sheet = false },
            )
            LumaListRow(
                "Move to folder",
                supporting = "Change their storage location",
                showChevron = true,
                onClick = { sheet = false },
            )
        }
    }
}
