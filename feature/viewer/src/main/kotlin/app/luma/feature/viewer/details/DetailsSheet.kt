package app.luma.feature.viewer.details

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.luma.core.model.MediaItem
import app.luma.designsystem.component.LumaSkeletonLine
import app.luma.designsystem.component.LumaSwitch
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import java.time.LocalDate
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.launch

/** One LazyColumn item: stable key per section and a content type per section kind (§9). */
@Immutable internal data class Section(val key: String, val type: String)

internal object Keys {
    const val LIFT = "lift"
    const val GRABBER = "grabber"
    const val BANNER = "banner"
    const val STORY = "story"
    const val WHEN = "when"
    const val SPEC = "spec"
    const val PLACE = "place"
    const val PEOPLE = "people"
    const val THINGS = "things"
    const val MISSING = "missing"
    const val LOADING = "loading"
    const val SIMILAR = "row-similar"
    const val LIVES = "row-lives"
    const val EDITS = "row-edits"
    const val AI = "row-ai"
    const val FILE = "row-file"
    const val FOOTER = "footer"
}

internal fun sectionsFor(d: MediaDetails?, copy: DetailsCopy): ImmutableList<Section> {
    val s = ArrayList<Section>(18)
    s += Section(Keys.LIFT, "lift")
    s += Section(Keys.GRABBER, "grabber")
    if (d?.banner != null) s += Section(Keys.BANNER, "banner")
    s += Section(Keys.STORY, "story")
    if (d == null) {
        s += Section(Keys.LOADING, "loading")
    } else {
        if (d.date != null) s += Section(Keys.WHEN, "when")
        s += Section(Keys.SPEC, "spec")
        if (d.place != null) s += Section(Keys.PLACE, "place")
        val people = d.people
        if (
            (people is PeopleFacts.Found && people.people.isNotEmpty()) ||
                copy.peoplePanel(people) != null
        )
            s += Section(Keys.PEOPLE, "people")
        if (d.things.isNotEmpty() || d.text != null) s += Section(Keys.THINGS, "things")
        if (copy.missingLine(d) != null) s += Section(Keys.MISSING, "missing")
        if (d.similar != null && copy.similarSummary(d.similar) != null)
            s += Section(Keys.SIMILAR, "row")
        s += Section(Keys.LIVES, "row")
        s += Section(Keys.EDITS, "row")
        s += Section(Keys.AI, "row")
        s += Section(Keys.FILE, "row")
    }
    s += Section(Keys.FOOTER, "footer")
    return s.toImmutableList()
}

@Composable
internal fun DetailsSheet(
    item: MediaItem,
    details: MediaDetails?,
    headline: String,
    copy: DetailsCopy,
    state: DetailsSheetState,
    progress: ViewerDetailsProgress,
    pump: DragPumpHandle,
    flingPx: Float,
    sheetTopPx: Float,
    bottomInsetPx: Int,
    photo: @Composable (Modifier) -> Unit,
    onClose: () -> Unit,
) {
    val colors = LumaTheme.colors
    val density = LocalDensity.current
    val dp = density.density
    val listState = state.listState
    val scope = rememberCoroutineScope()
    val sections = remember(details, copy) { sectionsFor(details, copy) }
    val closeLabel = stringResource(R.string.details_close)
    val actions =
        remember(closeLabel) {
            listOf(
                CustomAccessibilityAction(closeLabel) {
                    onClose()
                    true
                }
            )
        }
    val dragPump = pump
    val hasSimilar = sections.any { it.key == Keys.SIMILAR }
    val connection =
        remember(progress, listState) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (
                        source == NestedScrollSource.UserInput &&
                            progress.value < 1f &&
                            available.y != 0f
                    ) {
                        dragPump.drag(available.y)
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(
                    consumed: Offset,
                    available: Offset,
                    source: NestedScrollSource,
                ): Offset {
                    if (source == NestedScrollSource.UserInput && available.y > 0f) {
                        dragPump.drag(available.y)
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    if (progress.value < 1f) {
                        progress.settle(available.y, flingPx)
                        return available
                    }
                    return Velocity.Zero
                }
            }
        }
    val paper = colors.surfaceRaised
    val edge = colors.edgeHighlight
    val dark = colors.isDark
    val shadow = colors.shadow
    val travel = PrintSpec.SHEET_TRAVEL_DP * dp
    val sheetTopDp = with(density) { sheetTopPx.toDp() }
    val bottomPad = with(density) { bottomInsetPx.toDp() } + 48.dp
    val today = remember { LocalDate.now() }

    LazyColumn(
        state = listState,
        modifier =
            Modifier.fillMaxSize()
                .offset { IntOffset(0, ((1f - progress.value) * travel).roundToInt()) }
                .graphicsLayer {
                    alpha = min(1f, 2f * progress.value)
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                .nestedScroll(connection)
                .drawWithCache {
                    val r = 24.dp.toPx()
                    val shadowH = 28.dp.toPx()
                    val brush =
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to shadow.copy(alpha = 0.10f),
                            startY = 0f,
                            endY = shadowH,
                        )
                    val edgeStroke = Stroke(1.dp.toPx())
                    onDrawBehind {
                        val top =
                            if (listState.firstVisibleItemIndex == 0)
                                sheetTopPx - listState.firstVisibleItemScrollOffset
                            else -r
                        if (!dark)
                            translate(top = top - shadowH + r * 0.5f) {
                                drawRect(brush, size = Size(size.width, shadowH))
                            }
                        drawRoundRect(
                            paper,
                            topLeft = Offset(0f, top),
                            size = Size(size.width, size.height - top + r),
                            cornerRadius = CornerRadius(r, r),
                        )
                        if (dark)
                            drawRoundRect(
                                edge,
                                topLeft = Offset(0f, top),
                                size = Size(size.width, size.height - top + r),
                                cornerRadius = CornerRadius(r, r),
                                style = edgeStroke,
                            )
                    }
                }
                .semantics { customActions = actions }
                .testTag("details-list"),
        contentPadding = PaddingValues(bottom = bottomPad),
    ) {
        items(sections, key = { it.key }, contentType = { it.type }) { section ->
            when (section.key) {
                Keys.LIFT -> Spacer(Modifier.fillMaxWidth().height(sheetTopDp))
                Keys.GRABBER -> DetailsGrabber()
                Keys.BANNER -> BannerBlock(copy.banner(details!!.banner!!), details.banner)
                Keys.STORY ->
                    StoryBlock(details, headline, copy, state) {
                        scope.launch {
                            state.expanded[Keys.AI] = true
                            val i = sections.indexOfFirst { it.key == Keys.AI }
                            if (i >= 0) listState.animateScrollToItem(i, -(120 * dp).roundToInt())
                        }
                    }
                Keys.LOADING -> LoadingBlock()
                Keys.WHEN -> WhenBlock(details!!.date!!, details.origin, copy, state, today)
                Keys.SPEC -> SpecBlock(copy.spec(details!!.camera))
                Keys.PLACE -> PlaceBlock(details!!.place!!, copy, state)
                Keys.PEOPLE ->
                    PeopleBlock(details!!.people, item, copy, state, photo) {
                        if (
                            listState.firstVisibleItemIndex > 0 ||
                                listState.firstVisibleItemScrollOffset > 40 * dp
                        )
                            scope.launch { listState.animateScrollToItem(0) }
                    }
                Keys.THINGS -> ThingsBlock(details!!, copy, state)
                Keys.MISSING -> QuietLine(copy.missingLine(details!!)!!)
                Keys.SIMILAR -> SimilarRow(details!!.similar!!, copy, state, item, photo)
                Keys.LIVES -> LivesRow(details!!.storage, copy, state, first = !hasSimilar)
                Keys.EDITS -> EditsRow(details!!, copy, state)
                Keys.AI -> AiRow(details!!.ai, copy, state)
                Keys.FILE -> FileRow(details!!, state)
                Keys.FOOTER ->
                    LumaText(
                        if (details != null) copy.footer(details)
                        else "Everything here was read or worked out on this phone.",
                        Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp),
                        style = LocalDetailsStyles.current.caption,
                        color = colors.contentSecondary,
                    )
            }
        }
    }
}

/** Implemented by the layer's drag pump; lets the sheet feed nested-scroll deltas into progress. */
internal fun interface DragPumpHandle {
    fun drag(dy: Float)
}

private val Margin = DetailsDimens.Margin

// ---------------- banner ----------------

@Composable
private fun BannerBlock(b: BannerCopy, kind: DetailsBanner) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val shape = LumaTheme.shapes.card
    val icon =
        when (kind) {
            is DetailsBanner.Corrupt -> LumaIcons.Alert
            is DetailsBanner.SourceNotConnected -> LumaIcons.SdCard
            is DetailsBanner.RemoteOnly -> LumaIcons.CloudOff
        }
    Row(
        Modifier.padding(horizontal = Margin)
            .padding(bottom = 18.dp)
            .fillMaxWidth()
            .background(colors.surface, shape)
            .border(1.dp, colors.divider, shape)
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp)
            .semantics { role = Role.Image }
    ) {
        LumaIcon(icon, null, tint = colors.contentSecondary, size = 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                LumaText(b.title, style = styles.rowTitle, color = colors.content)
                Spacer(Modifier.height(2.dp))
                LumaText(b.body, style = styles.body, color = colors.contentSecondary)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                b.actions.forEach { DetailsChipButton(it, onClick = {}, outline = true) }
            }
        }
    }
}

// ---------------- story ----------------

@Composable
private fun StoryBlock(
    d: MediaDetails?,
    headline: String,
    copy: DetailsCopy,
    state: DetailsSheetState,
    onAiLine: () -> Unit,
) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val accent = colors.accent
    val second = remember(d) { d?.let(copy::secondLine) }
    val secondText =
        remember(second, accent) {
            second?.let { line ->
                buildAnnotatedString {
                    append(line.text)
                    val linkStyle =
                        TextLinkStyles(SpanStyle(color = accent, fontWeight = FontWeight.Medium))
                    line.links.forEach { l ->
                        addLink(
                            LinkAnnotation.Clickable(l.target, linkStyle) {
                                if (l.target != LinkedText.SOURCE_ITEMS)
                                    state.selectedPerson = l.target
                            },
                            l.start,
                            l.end,
                        )
                    }
                }
            }
        }
    Column(Modifier.fillMaxWidth().padding(horizontal = Margin)) {
        LumaText(
            headline,
            Modifier.semantics {
                heading()
                contentDescription = headline
            },
            style = styles.headline,
            color = colors.content,
            maxLines = 3,
        )
        if (secondText != null) {
            Spacer(Modifier.height(6.dp))
            LumaText(secondText, style = styles.body, color = colors.contentSecondary)
        }
        val ai = remember(d) { d?.ai?.let(copy::aiLine) }
        if (ai != null) {
            Spacer(Modifier.height(14.dp))
            Row(
                Modifier.fillMaxWidth()
                    .background(colors.accentContainer, AiLineShape)
                    .lumaClickable(shape = AiLineShape, onClick = onAiLine)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                LumaIcon(LumaIcons.Sparkle, null, tint = colors.accent, size = 20.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    LumaText(ai.title, style = styles.small, color = colors.onAccentContainer)
                    LumaText(
                        ai.subtitle,
                        style = styles.caption,
                        color = colors.contentSecondaryOnTint,
                    )
                }
            }
        }
    }
}

private val AiLineShape = RoundedCornerShape(14.dp)

@Composable
private fun LoadingBlock() {
    Column(Modifier.fillMaxWidth().padding(horizontal = Margin, vertical = 18.dp)) {
        LumaSkeletonLine(width = 220.dp, height = 18.dp)
        Spacer(Modifier.height(10.dp))
        LumaSkeletonLine(width = 160.dp, height = 12.dp)
        Spacer(Modifier.height(22.dp))
        repeat(3) {
            LumaSkeletonLine(width = if (it == 0) 140.dp else 240.dp, height = 14.dp)
            Spacer(Modifier.height(8.dp))
        }
    }
}

// ---------------- when ----------------

@Composable
private fun WhenBlock(
    date: DetailsDate,
    origin: StoryOrigin,
    copy: DetailsCopy,
    state: DetailsSheetState,
    today: LocalDate,
) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val expanded = state.isExpanded(Keys.WHEN)
    val tag = copy.tag(date)
    val tagLabel = copy.tagLabel(date)
    val value = copy.dateLine(date)
    val caption = copy.dateCaption(date)
    val note = copy.dateNote(date, origin, today)
    val expandLabel = stringResource(R.string.details_expand_date)
    Column(
        Modifier.fillMaxWidth()
            .padding(top = 18.dp)
            .then(
                if (LumaTheme.motion.reduced) Modifier else Modifier.animateContentSize(tween(240))
            )
    ) {
        Row(
            Modifier.fillMaxWidth()
                .lumaClickable(onClickLabel = if (expanded) "Collapse" else expandLabel) {
                    state.toggle(Keys.WHEN)
                }
                .semantics(mergeDescendants = true) {
                    contentDescription = "${copy.tagDescription(date)}. $value. $caption"
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                }
                .padding(horizontal = Margin, vertical = 4.dp)
        ) {
            LumaSourceTag(tagLabel, tag.trusted, Modifier.alignByBaseline())
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).alignByBaseline()) {
                LumaText(value, style = styles.whenValue, color = colors.content, maxLines = 2)
                Spacer(Modifier.height(2.dp))
                LumaText(caption, style = styles.caption, color = colors.contentSecondary)
            }
            Spacer(Modifier.width(8.dp))
            LumaIcon(
                LumaIcons.ChevronDown,
                null,
                Modifier.padding(top = 2.dp).graphicsLayer {
                    rotationZ = if (expanded) 180f else 0f
                },
                tint = colors.contentSecondary,
                size = 20.dp,
            )
        }
        if (note != null)
            DetailsFlagNote(note, Modifier.padding(start = Margin, end = Margin, top = 10.dp))
        if (expanded) {
            Column(Modifier.padding(start = Margin, end = Margin, top = 12.dp)) {
                date.rows.forEach { DetailsKeyValue(it.key, it.value) }
                Spacer(Modifier.height(8.dp))
                DetailsChipButton(copy.dateAction(date), onClick = {}, outline = true)
                LumaText(
                    stringResource(R.string.details_date_helper),
                    style = styles.caption,
                    color = colors.contentSecondary,
                )
            }
        }
    }
}

// ---------------- camera spec ----------------

@Composable
private fun SpecBlock(spec: SpecLines) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val content = colors.content
    val first =
        remember(spec, content) {
            buildAnnotatedString {
                val lead = spec.device
                if (lead != null && spec.first.startsWith(lead)) {
                    withStyle(SpanStyle(color = content, fontWeight = FontWeight.Medium)) {
                        append(lead)
                    }
                    append(spec.first.substring(lead.length))
                } else append(spec.first)
            }
        }
    Column(
        Modifier.fillMaxWidth().padding(start = Margin, end = Margin, top = 14.dp).semantics(
            mergeDescendants = true
        ) {}
    ) {
        LumaText(first, style = styles.bodyNumeric, color = colors.contentSecondary)
        spec.second?.let {
            LumaText(it, style = styles.bodyNumeric, color = colors.contentSecondary)
        }
        spec.third?.let {
            LumaText(it, style = styles.bodyNumeric, color = colors.contentSecondary)
        }
    }
}

// ---------------- place ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceBlock(place: PlaceFacts, copy: DetailsCopy, state: DetailsSheetState) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val on = state.removeLocation ?: place.removeFromSharedCopies
    Column(Modifier.fillMaxWidth().padding(top = 28.dp)) {
        DetailsSectionHeader(LumaIcons.Pin, stringResource(R.string.details_place))
        LumaPlaceMap(
            place.name,
            place.region,
            onClick = {},
            modifier = Modifier.padding(start = Margin, end = Margin, top = 10.dp),
        )
        LumaText(
            copy.coordinates(place),
            Modifier.padding(start = Margin, end = Margin, top = 8.dp),
            style = styles.caption,
            color = colors.contentSecondary,
        )
        val title = stringResource(R.string.details_remove_location)
        val caption = copy.shareSwitchCaption(on)
        Row(
            Modifier.fillMaxWidth()
                .padding(top = 6.dp)
                .lumaClickable(role = Role.Switch) { state.removeLocation = !on }
                .semantics(mergeDescendants = true) { stateDescription = if (on) "On" else "Off" }
                .padding(horizontal = Margin, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                LumaText(title, style = styles.small, color = colors.content)
                LumaText(caption, style = styles.caption, color = colors.contentSecondary)
            }
            Spacer(Modifier.width(16.dp))
            LumaSwitch(checked = on, onCheckedChange = null)
        }
        FlowRow(
            Modifier.padding(start = Margin, end = Margin, top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DetailsChipButton(stringResource(R.string.details_open_in_maps), onClick = {})
            DetailsChipButton(
                stringResource(R.string.details_edit_location),
                onClick = {},
                outline = true,
            )
        }
    }
}

// ---------------- people ----------------

@Composable
private fun PeopleBlock(
    people: PeopleFacts,
    item: MediaItem,
    copy: DetailsCopy,
    state: DetailsSheetState,
    photo: @Composable (Modifier) -> Unit,
    onSelected: () -> Unit,
) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val list = (people as? PeopleFacts.Found)?.people
    Column(Modifier.fillMaxWidth().padding(top = 28.dp)) {
        DetailsSectionHeader(
            LumaIcons.People,
            stringResource(R.string.details_people),
            trailing = list?.let { copy.peopleCount(it.size) },
        )
        if (list != null) {
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 18.dp, end = 18.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                list.forEach { p ->
                    PersonFace(p, item, copy, state.selectedPerson == p.id, photo) {
                        state.selectedPerson = if (state.selectedPerson == p.id) null else p.id
                        onSelected()
                    }
                }
                TagFace()
            }
        } else {
            val panel = copy.peoplePanel(people) ?: return@Column
            Column(
                Modifier.padding(start = Margin, end = Margin, top = 12.dp)
                    .fillMaxWidth()
                    .background(colors.canvas, LumaTheme.shapes.control)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                LumaText(panel, style = styles.bodyNumeric, color = colors.contentSecondary)
                if (people is PeopleFacts.NotIndexed) {
                    val fraction =
                        if (people.total > 0) people.understood.toFloat() / people.total else 0f
                    val track = colors.divider
                    val fill = colors.accent
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier.fillMaxWidth().height(4.dp).drawBehind {
                            val r = CornerRadius(size.height / 2f)
                            drawRoundRect(track, cornerRadius = r)
                            drawRoundRect(
                                fill,
                                size = Size(size.width * fraction, size.height),
                                cornerRadius = r,
                            )
                        }
                    )
                    Spacer(Modifier.height(4.dp))
                    DetailsChipButton(
                        stringResource(R.string.details_understand_now),
                        onClick = {},
                        outline = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun PersonFace(
    p: DetailsPerson,
    item: MediaItem,
    copy: DetailsCopy,
    selected: Boolean,
    photo: @Composable (Modifier) -> Unit,
    onClick: () -> Unit,
) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val name = copy.personName(p)
    val status = copy.personStatus(p)
    val ring = if (selected) colors.accent else colors.divider
    val ringW = if (selected) 2.dp else 1.dp
    val outlined = stringResource(R.string.details_outlined, name)
    Column(
        Modifier.width(PersonColumn)
            .lumaClickable(shape = LumaTheme.shapes.control, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription =
                    if (selected) outlined else "$name. $status. Double-tap to outline in photo"
                role = Role.Button
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(68.dp).drawWithCache {
                val w = ringW.toPx()
                val stroke = Stroke(w)
                val radius = 30.dp.toPx() + 2.dp.toPx() + w / 2f
                onDrawBehind { drawCircle(ring, radius = radius, style = stroke) }
            },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(60.dp).clip(CircleShape).background(colors.surfacePlaceholder),
                contentAlignment = Alignment.Center,
            ) {
                val face = p.face
                if (face != null) photo(Modifier.faceCrop(face, item.widthPx, item.heightPx))
                else LumaIcon(LumaIcons.Person, null, tint = colors.contentSecondary, size = 28.dp)
            }
        }
        Spacer(Modifier.height(2.dp))
        LumaText(name, style = styles.personName, color = colors.content, maxLines = 1)
        LumaText(status, style = styles.caption, color = colors.contentSecondary, maxLines = 1)
    }
}

@Composable
private fun TagFace() {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val description = stringResource(R.string.details_tag_description)
    Column(
        Modifier.width(PersonColumn)
            .lumaClickable(shape = LumaTheme.shapes.control) {}
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
            }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(68.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(60.dp).border(1.dp, colors.outline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                LumaIcon(LumaIcons.Plus, null, tint = colors.contentSecondary, size = 22.dp)
            }
        }
        Spacer(Modifier.height(2.dp))
        LumaText(
            stringResource(R.string.details_tag),
            style = styles.personName,
            color = colors.content,
            maxLines = 1,
        )
        LumaText(" ", style = styles.caption, maxLines = 1)
    }
}

/** Lays the full photo out so [face] fills this (square) box, centred. Parent clips. */
private fun Modifier.faceCrop(face: FaceRegion, imageW: Int, imageH: Int): Modifier =
    layout { m, c ->
        val side = c.maxWidth
        val fw = (face.right - face.left).coerceAtLeast(0.01f)
        val wd = side / fw
        val hd = wd * imageH / imageW.coerceAtLeast(1)
        val faceH = (face.bottom - face.top) * hd
        val x = -face.left * wd
        val y = -face.top * hd + (side - faceH) / 2f
        val placeable = m.measure(Constraints.fixed(wd.roundToInt(), hd.roundToInt()))
        layout(side, side) { placeable.place(x.roundToInt(), y.roundToInt()) }
    }

/** Centre-crop: lays the photo out to cover this box at its own aspect. Parent clips. */
private fun Modifier.coverCrop(imageW: Int, imageH: Int): Modifier = layout { m, c ->
    val bw = c.maxWidth
    val bh = c.maxHeight
    val s = maxOf(bw.toFloat() / imageW.coerceAtLeast(1), bh.toFloat() / imageH.coerceAtLeast(1))
    val w = (imageW * s).roundToInt()
    val h = (imageH * s).roundToInt()
    val placeable = m.measure(Constraints.fixed(w, h))
    layout(bw, bh) { placeable.place((bw - w) / 2, (bh - h) / 2) }
}

// ---------------- things and text ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThingsBlock(d: MediaDetails, copy: DetailsCopy, state: DetailsSheetState) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val title =
        stringResource(
            if (d.origin is StoryOrigin.Generated) R.string.details_items_in_preview
            else R.string.details_in_this_photo
        )
    Column(Modifier.fillMaxWidth().padding(top = 28.dp)) {
        DetailsSectionHeader(if (d.text != null) LumaIcons.Pencil else LumaIcons.Image, title)
        if (d.things.isNotEmpty()) {
            val shown = d.things.take(6)
            FlowRow(
                Modifier.padding(start = Margin, end = Margin, top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                shown.forEach { t ->
                    DetailsThingChip(
                        t,
                        state.selectedThing == t,
                        onClick = {
                            state.selectedThing = if (state.selectedThing == t) null else t
                        },
                    )
                }
                if (d.things.size > 6)
                    DetailsThingChip("+${d.things.size - 6}", false, onClick = {})
            }
            if (d.origin !is StoryOrigin.Generated)
                LumaText(
                    stringResource(R.string.details_things_evidence),
                    Modifier.padding(start = Margin, end = Margin, top = 2.dp),
                    style = styles.caption,
                    color = colors.contentSecondary,
                )
        }
        val text = d.text
        if (text != null) {
            val mark = colors.accent.copy(alpha = 0.22f)
            val quoted =
                remember(text, mark) {
                    buildAnnotatedString {
                        val lines = text.text.lines().take(3).joinToString("\n")
                        append(lines)
                        text.marks.forEach { m ->
                            val i = lines.indexOf(m)
                            if (i >= 0) addStyle(SpanStyle(background = mark), i, i + m.length)
                        }
                    }
                }
            LumaText(
                quoted,
                Modifier.padding(start = Margin, end = Margin, top = 12.dp)
                    .fillMaxWidth()
                    .background(colors.canvas, LumaTheme.shapes.control)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                style = styles.quote,
                color = colors.content,
            )
            text.sensitive?.let {
                LumaText(
                    copy.sensitiveNote(it),
                    Modifier.padding(start = Margin, end = Margin, top = 8.dp),
                    style = styles.caption,
                    color = colors.contentSecondary,
                )
            }
            FlowRow(
                Modifier.padding(start = Margin, end = Margin, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DetailsChipButton(stringResource(R.string.details_copy_text), onClick = {})
                DetailsChipButton(
                    stringResource(R.string.details_select_text),
                    onClick = {},
                    outline = true,
                )
                if (text.sensitive != null)
                    DetailsChipButton(
                        stringResource(R.string.details_share_safely),
                        onClick = {},
                        outline = true,
                    )
            }
        }
    }
}

@Composable
private fun QuietLine(text: String) {
    LumaText(
        text,
        Modifier.padding(start = Margin, end = Margin, top = 24.dp),
        style = LocalDetailsStyles.current.body,
        color = LumaTheme.colors.contentSecondary,
    )
}

// ---------------- rows ----------------

@Composable
private fun RowDivider(first: Boolean) {
    if (first) Spacer(Modifier.height(20.dp))
    else {
        val c = LumaTheme.colors.divider
        Box(
            Modifier.fillMaxWidth().padding(horizontal = Margin).height(1.dp).drawBehind {
                drawRect(c)
            }
        )
    }
}

@Composable
private fun SimilarRow(
    s: SimilarFacts,
    copy: DetailsCopy,
    state: DetailsSheetState,
    item: MediaItem,
    photo: @Composable (Modifier) -> Unit,
) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    Column {
        RowDivider(first = true)
        LumaFactRow(
            LumaIcons.Burst,
            stringResource(R.string.details_row_similar),
            copy.similarSummary(s) ?: "",
            state.isExpanded(Keys.SIMILAR),
            { state.toggle(Keys.SIMILAR) },
        ) {
            Column {
                if (s.sameMinute > 0) {
                    val stroke = colors.selectionStroke
                    val gap = colors.surfaceRaised
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        repeat(min(s.sameMinute, 4)) { i ->
                            Box(
                                Modifier.size(56.dp)
                                    .then(
                                        if (i == 0)
                                            Modifier.drawBehind {
                                                val r = CornerRadius(10.dp.toPx())
                                                drawRoundRect(
                                                    stroke,
                                                    Offset(-3.5f.dp.toPx(), -3.5f.dp.toPx()),
                                                    Size(
                                                        size.width + 7.dp.toPx(),
                                                        size.height + 7.dp.toPx(),
                                                    ),
                                                    r,
                                                )
                                                drawRoundRect(
                                                    gap,
                                                    Offset(-2.dp.toPx(), -2.dp.toPx()),
                                                    Size(
                                                        size.width + 4.dp.toPx(),
                                                        size.height + 4.dp.toPx(),
                                                    ),
                                                    r,
                                                )
                                            }
                                        else Modifier
                                    )
                                    .clip(ThumbShape)
                                    .graphicsLayer { alpha = if (i == 0) 1f else 0.92f }
                            ) {
                                photo(Modifier.coverCrop(item.widthPx, item.heightPx))
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.sameMinute > 0)
                        DetailsChipButton(
                            stringResource(R.string.details_compare),
                            onClick = {},
                            outline = true,
                        )
                    if (s.exactCopies > 0)
                        DetailsChipButton(
                            stringResource(R.string.details_review_copies),
                            onClick = {},
                            outline = true,
                        )
                }
                LumaText(
                    stringResource(R.string.details_similar_caption),
                    style = styles.caption,
                    color = colors.contentSecondary,
                )
            }
        }
    }
}

private val ThumbShape = RoundedCornerShape(8.dp)

@Composable
private fun LivesRow(s: StorageFacts, copy: DetailsCopy, state: DetailsSheetState, first: Boolean) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    Column {
        RowDivider(first = first)
        LumaFactRow(
            LumaIcons.Folder,
            stringResource(R.string.details_row_lives),
            copy.storageSummary(s),
            state.isExpanded(Keys.LIVES),
            { state.toggle(Keys.LIVES) },
        ) {
            Column {
                DetailsKeyValue(stringResource(R.string.details_folder), s.folder)
                DetailsKeyValue(stringResource(R.string.details_storage), s.location)
                DetailsKeyValue(
                    stringResource(R.string.details_collections),
                    if (s.collections.isEmpty()) stringResource(R.string.details_none)
                    else s.collections.joinToString(", "),
                )
                if (s.hiddenFromAll)
                    LumaText(
                        stringResource(R.string.details_hidden_folder),
                        style = styles.caption,
                        color = colors.contentSecondary,
                    )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    DetailsChipButton(
                        stringResource(R.string.details_open_folder),
                        onClick = {},
                        outline = true,
                        enabled = s.connected,
                    )
                    DetailsChipButton(
                        stringResource(R.string.details_add_to_collection),
                        onClick = {},
                        outline = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditsRow(d: MediaDetails, copy: DetailsCopy, state: DetailsSheetState) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val reverted = state.reverted ?: d.edits.reverted
    val edits = d.edits.copy(reverted = reverted)
    val connected = d.storage.connected
    Column {
        RowDivider(first = false)
        LumaFactRow(
            LumaIcons.Adjust,
            stringResource(R.string.details_row_edits),
            copy.editsSummary(edits),
            state.isExpanded(Keys.EDITS),
            { state.toggle(Keys.EDITS) },
        ) {
            Column {
                if (!edits.edited) {
                    LumaText(
                        stringResource(R.string.details_not_edited_caption),
                        style = styles.body,
                        color = colors.contentSecondary,
                    )
                    return@Column
                }
                val accent = colors.accent
                val outline = colors.outline
                edits.steps.forEach { step ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(12.dp).drawBehind {
                                val r = 4.dp.toPx()
                                if (reverted) drawCircle(outline, r, style = Stroke(1.5.dp.toPx()))
                                else drawCircle(accent, r)
                            }
                        )
                        Spacer(Modifier.width(12.dp))
                        LumaText(
                            step.label,
                            Modifier.weight(1f),
                            style = if (reverted) styles.bodyStruck else styles.body,
                            color = if (reverted) colors.contentSecondary else colors.content,
                        )
                        LumaText(
                            copy.stepTime(step.at),
                            style = styles.caption,
                            color = colors.contentSecondary,
                        )
                    }
                }
                LumaText(
                    if (connected) stringResource(R.string.details_edits_caption)
                    else stringResource(R.string.details_edits_locked),
                    Modifier.padding(top = 4.dp),
                    style = styles.caption,
                    color = colors.contentSecondary,
                )
                if (edits.exportedCopies > 0)
                    LumaText(
                        if (edits.exportedCopies == 1) "1 exported copy in Pictures/Gallery"
                        else "${edits.exportedCopies} exported copies in Pictures/Gallery",
                        Modifier.padding(top = 4.dp),
                        style = styles.body,
                        color = colors.content,
                    )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 4.dp),
                ) {
                    DetailsChipButton(
                        stringResource(
                            if (reverted) R.string.details_reapply else R.string.details_revert
                        ),
                        onClick = { state.reverted = !reverted },
                        outline = true,
                        enabled = connected,
                    )
                    DetailsChipButton(
                        stringResource(R.string.details_open_editor),
                        onClick = {},
                        outline = true,
                        enabled = connected,
                    )
                }
            }
        }
    }
}

@Composable
private fun AiRow(a: AiInfo, copy: DetailsCopy, state: DetailsSheetState) {
    val colors = LumaTheme.colors
    val styles = LocalDetailsStyles.current
    val row = remember(a) { copy.aiRow(a) }
    val badge = copy.aiRowBadge(a)
    val icon =
        when (a.state) {
            AiState.CAMERA_CREDENTIALED -> SealCheck
            AiState.SIGNED_UNTRUSTED -> SealQuestion
            else -> LumaIcons.Sparkle
        }
    Column {
        RowDivider(first = false)
        LumaFactRow(
            icon,
            stringResource(R.string.details_row_ai),
            row.title,
            state.isExpanded(Keys.AI),
            { state.toggle(Keys.AI) },
            badge = badge?.let { b -> { LumaEvidenceBadge(copy.tierLabel(b), b.solid) } },
        ) {
            Column {
                LumaText(row.title, style = styles.small, color = colors.content)
                Spacer(Modifier.height(2.dp))
                LumaText(row.body, style = styles.body, color = colors.contentSecondary)
                Spacer(Modifier.height(10.dp))
                row.evidence.forEach { e ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(
                            mergeDescendants = true
                        ) {},
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(Modifier.weight(1f)) {
                            LumaText(e.label, style = styles.body, color = colors.content)
                            LumaText(
                                e.value,
                                style = styles.caption,
                                color = colors.contentSecondary,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        LumaEvidenceBadge(
                            copy.tierLabel(e.tier),
                            e.tier.solid,
                            Modifier.padding(top = 2.dp),
                        )
                    }
                }
                if (row.checkedLine.isNotEmpty())
                    LumaText(
                    row.checkedLine,
                    Modifier.padding(top = 6.dp),
                    style = styles.caption,
                    color = colors.contentSecondary,
                )
                if (row.offersCheck) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        DetailsChipButton(
                            stringResource(R.string.details_check_google),
                            onClick = {},
                            outline = true,
                        )
                        DetailsChipButton(
                            stringResource(R.string.details_check_openai),
                            onClick = {},
                            outline = true,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FileRow(d: MediaDetails, state: DetailsSheetState) {
    val summary = d.ledger.firstOrNull { it.key == "Name" }?.value ?: d.camera.format.label
    Column {
        RowDivider(first = false)
        LumaFactRow(
            FileGlyph,
            stringResource(R.string.details_row_file),
            summary,
            state.isExpanded(Keys.FILE),
            { state.toggle(Keys.FILE) },
        ) {
            Column {
                d.ledger.forEach { DetailsKeyValue(it.key, it.value) }
                DetailsChipButton(
                    stringResource(R.string.details_copy_all),
                    onClick = {},
                    outline = true,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}
