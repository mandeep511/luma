package app.luma.feature.people.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaSkeletonGrid
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.data.FaceFraming
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.model.PersonCard
import app.luma.feature.people.model.ReviewItem
import app.luma.feature.people.model.ReviewState
import java.text.NumberFormat
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList

/** Which review sheet is open. Saved, so rotation keeps the user's place. */
internal enum class ReviewSheet {
    None,
    Answers,
    Picker,
}

/** Review commands (the [app.luma.feature.people.model.ReviewModel] surface). */
@Immutable
internal class ReviewCommands(
    val confirm: () -> Unit,
    val skip: () -> Unit,
    val notThisPerson: () -> Unit,
    val stranger: () -> Unit,
    val notAFace: () -> Unit,
    val moveTo: (PersonCard) -> Unit,
    val moveToNewPerson: (String) -> Unit,
    val reviewSkipped: () -> Unit,
)

/**
 * Review matches (mock 08, spec 08): one ambiguous observation at a time, with the actual photo and
 * the actual face outlined, an enlarged crop of that face beside the suggested person's cover, then
 * Yes / No / Not sure. No opens every honest answer (move to someone else, not this person, someone
 * I don't know, not a face). Cancel on any sheet returns to the same candidate.
 */
@Composable
internal fun ReviewContent(
    state: ReviewState,
    people: ImmutableList<PersonCard>,
    images: FaceImageLoader,
    commands: ReviewCommands,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialSheet: ReviewSheet = ReviewSheet.None,
) {
    var sheet by rememberSaveable { mutableStateOf(initialSheet) }
    val photos = remember(images) { ReviewPhotos(images) }
    val item = state.current
    // A sheet belongs to its candidate: if the item changes under it (a decision, Undo), close it.
    val currentId = item?.faceId ?: NO_ID
    var sheetFor by rememberSaveable { mutableLongStateOf(currentId) }
    LaunchedEffect(currentId) {
        if (currentId != sheetFor) {
            sheetFor = currentId
            sheet = ReviewSheet.None
        }
    }
    val format = remember { NumberFormat.getIntegerInstance() }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            LumaTopAppBar(
                title = stringResource(R.string.people_review_title),
                subtitle =
                    if (item != null && state.total > 1)
                        stringResource(
                            R.string.people_review_progress,
                            format.format(state.position),
                            format.format(state.total),
                        )
                    else null,
                onBack = onBack,
                backContentDescription = stringResource(R.string.people_back),
            ) {
                if (item != null) {
                    LumaButton(onClick = commands.skip, style = LumaButtonStyle.Text) {
                        LumaText(
                            stringResource(R.string.people_skip),
                            color = LumaTheme.colors.accent,
                        )
                    }
                }
            }
            when {
                !state.loaded ->
                    // The first candidate is one read away: paint the two-photo comparison shape.
                    LumaSkeletonGrid(
                        modifier = Modifier.fillMaxSize().padding(16.dp),
                        columns = 2,
                        rows = 1,
                        withLabels = true,
                    )
                item == null ->
                    LumaStatePanel(
                        kind = LumaStateKind.Empty,
                        title = stringResource(R.string.people_review_done_title),
                        body = stringResource(R.string.people_review_done_body),
                        icon = LumaIcons.Check,
                        action =
                            if (state.skipped > 0) {
                                {
                                    LumaButton(
                                        pluralStringResource(
                                            R.plurals.people_review_skipped,
                                            state.skipped,
                                            format.format(state.skipped),
                                        ),
                                        onClick = commands.reviewSkipped,
                                    )
                                }
                            } else null,
                        secondaryAction = {
                            LumaButton(
                                stringResource(R.string.people_back),
                                onClick = onBack,
                                style = LumaButtonStyle.Text,
                            )
                        },
                    )
                else ->
                    ReviewStage(
                        item = item,
                        next = state.next,
                        photos = photos,
                        images = images,
                        onYes = commands.confirm,
                        onNo = { sheet = ReviewSheet.Answers },
                        onChoose = { sheet = ReviewSheet.Picker },
                        onStranger = commands.stranger,
                        onNotAFace = commands.notAFace,
                        onNotSure = commands.skip,
                    )
            }
        }

        val suggested = item?.suggested
        ReviewAnswersSheet(
            visible = item != null && sheet == ReviewSheet.Answers,
            suggestedName = suggested?.name,
            onMoveToSomeoneElse = { sheet = ReviewSheet.Picker },
            onNotThisPerson =
                if (suggested != null) {
                    {
                        sheet = ReviewSheet.None
                        commands.notThisPerson()
                    }
                } else null,
            onStranger = {
                sheet = ReviewSheet.None
                commands.stranger()
            },
            onNotAFace = {
                sheet = ReviewSheet.None
                commands.notAFace()
            },
            onDismiss = { sheet = ReviewSheet.None },
        )
        PersonPickerSheet(
            visible = item != null && sheet == ReviewSheet.Picker,
            title = stringResource(R.string.people_move_title),
            people = people,
            excludeId = item?.currentGroup?.key,
            suggestedId = item?.suggested?.key,
            images = images,
            confirmLabel = { moveLabel(it) },
            onPick = {
                sheet = ReviewSheet.None
                commands.moveTo(it)
            },
            onCreate = {
                sheet = ReviewSheet.None
                commands.moveToNewPerson(it)
            },
            onDismiss = { sheet = ReviewSheet.None },
        )
    }
}

@Composable
private fun ReviewStage(
    item: ReviewItem,
    next: ReviewItem?,
    photos: ReviewPhotos,
    images: FaceImageLoader,
    onYes: () -> Unit,
    onNo: () -> Unit,
    onChoose: () -> Unit,
    onStranger: () -> Unit,
    onNotAFace: () -> Unit,
    onNotSure: () -> Unit,
) {
    val maxSide = LocalWindowInfo.current.containerSize.width.coerceIn(MIN_DECODE, MAX_DECODE)
    var bitmap by remember(item.uri) { mutableStateOf(photos.peek(item.uri)) }
    var failed by remember(item.uri) { mutableStateOf(false) }
    LaunchedEffect(item.uri, maxSide) {
        if (bitmap == null) {
            val loaded = photos.load(item.uri, maxSide)
            if (loaded == null) failed = true else bitmap = loaded
        }
    }
    // Warm the next photo while the user decides.
    LaunchedEffect(next?.uri, maxSide) { next?.let { photos.load(it.uri, maxSide) } }

    val suggested = item.suggested
    val scroll = rememberScrollState()
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(scroll)
            .lumaScrollIndicator(scroll)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp)
    ) {
        EvidencePhoto(bitmap, item, failed, Modifier.fillMaxWidth())
        Spacer(Modifier.height(20.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FaceEvidence(bitmap, item, Modifier.size(72.dp))
            if (suggested != null) {
                Spacer(Modifier.width(10.dp))
                FaceDot(suggested, images, size = 72.dp)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                LumaText(
                    if (suggested != null)
                        stringResource(
                            R.string.people_is_this,
                            suggested.name ?: stringResource(R.string.people_unnamed),
                        )
                    else stringResource(R.string.people_new_person_question),
                    style = LumaTheme.typography.headline,
                )
                val context =
                    when {
                        suggested == null -> stringResource(R.string.people_new_person_body)
                        item.currentGroup != null -> stringResource(R.string.people_now_in_group)
                        else -> null
                    }
                if (context != null) {
                    LumaText(
                        context,
                        style = LumaTheme.typography.body,
                        color = LumaTheme.colors.contentSecondary,
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        if (suggested != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LumaButton(
                    stringResource(R.string.people_no),
                    onClick = onNo,
                    style = LumaButtonStyle.Secondary,
                    modifier = Modifier.weight(1f),
                )
                LumaButton(
                    stringResource(R.string.people_yes),
                    onClick = onYes,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            LumaButton(
                stringResource(R.string.people_pick_person),
                onClick = onChoose,
                leadingIcon = LumaIcons.Person,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            LumaButton(
                stringResource(R.string.people_stranger),
                onClick = onStranger,
                style = LumaButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(Modifier.fillMaxWidth().padding(top = 4.dp), contentAlignment = Alignment.Center) {
            if (suggested != null) {
                LumaButton(
                    stringResource(R.string.people_not_sure),
                    onClick = onNotSure,
                    style = LumaButtonStyle.Text,
                )
            } else {
                // "Who is this?" has no yes/no: offer the one answer not already on screen
                // ("Choose a person" and "Someone I don't know" are the primary buttons).
                LumaButton(
                    stringResource(R.string.people_not_a_face),
                    onClick = onNotAFace,
                    style = LumaButtonStyle.Text,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * The whole photo fitted into a fixed stage (no layout shift when the pixels land), rounded, with
 * the face under review outlined in the selection stroke plus a thin halo for contrast. All in one
 * cached draw node.
 */
@Composable
private fun EvidencePhoto(
    bitmap: ImageBitmap?,
    item: ReviewItem,
    failed: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val radius = LumaTheme.shapes.imageRadius
    val faceRadius = LumaTheme.shapes.faceBoxRadius
    val description = stringResource(R.string.people_photo_evidence)
    val unavailable = stringResource(R.string.people_photo_unavailable)
    Box(
        modifier
            .aspectRatio(STAGE_ASPECT)
            .semantics {
                contentDescription = if (failed) unavailable else description
                role = Role.Image
            }
            .drawWithCache {
                val img = bitmap
                val stroke = 2.dp.toPx()
                val halo = 1.dp.toPx()
                val r = radius.toPx()
                val fr = faceRadius.toPx()
                if (img == null) {
                    onDrawBehind {
                        drawRoundRect(colors.surfacePlaceholder, cornerRadius = CornerRadius(r))
                    }
                } else {
                    // Fit the photo inside the stage, centred.
                    val scale = min(size.width / img.width, size.height / img.height)
                    val w = img.width * scale
                    val h = img.height * scale
                    val left = (size.width - w) / 2f
                    val top = (size.height - h) / 2f
                    val clip =
                        Path().apply {
                            addRoundRect(RoundRect(left, top, left + w, top + h, CornerRadius(r)))
                        }
                    val box = item.box
                    val faceTopLeft = Offset(left + box.left * w, top + box.top * h)
                    val faceSize = Size(box.width * w, box.height * h)
                    val dstOffset = IntOffset(left.roundToInt(), top.roundToInt())
                    val dstSize = IntSize(w.roundToInt(), h.roundToInt())
                    onDrawBehind {
                        clipPath(clip) { drawImage(img, dstOffset = dstOffset, dstSize = dstSize) }
                        drawRoundRect(
                            colors.shadow.copy(alpha = 0.35f),
                            topLeft = faceTopLeft - Offset(halo, halo),
                            size = Size(faceSize.width + halo * 2, faceSize.height + halo * 2),
                            cornerRadius = CornerRadius(fr + halo),
                            style = Stroke(stroke + halo),
                        )
                        drawRoundRect(
                            colors.onMedia,
                            topLeft = faceTopLeft,
                            size = faceSize,
                            cornerRadius = CornerRadius(fr),
                            style = Stroke(stroke),
                        )
                    }
                }
            }
    )
}

/** The face itself, enlarged from the same pixels (no second decode), in a circle. */
@Composable
private fun FaceEvidence(bitmap: ImageBitmap?, item: ReviewItem, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val description = stringResource(R.string.people_face_evidence)
    Box(
        modifier
            .semantics {
                contentDescription = description
                role = Role.Image
            }
            .drawWithCache {
                val img = bitmap
                val circle = Path().apply { addOval(Rect(Offset.Zero, size)) }
                if (img == null) {
                    onDrawBehind { drawCircle(colors.surfacePlaceholder) }
                } else {
                    val crop =
                        FaceFraming.squareCrop(
                            item.box,
                            img.width,
                            img.height,
                            FaceFraming.EVIDENCE_SCALE,
                        )
                    val srcOffset =
                        IntOffset(
                            (crop.left * img.width).roundToInt(),
                            (crop.top * img.height).roundToInt(),
                        )
                    val side = (crop.width * img.width).roundToInt().coerceAtLeast(1)
                    val srcSize =
                        IntSize(
                            side.coerceAtMost(img.width - srcOffset.x),
                            side.coerceAtMost(img.height - srcOffset.y),
                        )
                    val dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
                    onDrawBehind {
                        clipPath(circle) {
                            drawImage(
                                img,
                                srcOffset = srcOffset,
                                srcSize = srcSize,
                                dstSize = dstSize,
                            )
                        }
                        drawCircle(
                            colors.selectionStroke,
                            style = Stroke(2.dp.toPx()),
                            radius = size.minDimension / 2f - 1.dp.toPx(),
                        )
                    }
                }
            }
    )
}

/**
 * The current and next review photos (at most [CAPACITY]), so a decision shows the next photo at
 * once. Plain holder: never snapshot state; the stage keeps its own state for the one it shows.
 */
@Stable
internal class ReviewPhotos(private val loader: FaceImageLoader) {
    private val entries = LinkedHashMap<String, ImageBitmap>(4, 0.75f, true)

    fun peek(uri: String): ImageBitmap? = entries[uri]

    suspend fun load(uri: String, maxSidePx: Int): ImageBitmap? {
        entries[uri]?.let {
            return it
        }
        val bmp: Bitmap = loader.photo(uri, maxSidePx) ?: return null
        val image = bmp.asImageBitmap()
        entries[uri] = image
        while (entries.size > CAPACITY) entries.remove(entries.keys.first())
        return image
    }

    private companion object {
        const val CAPACITY = 3
    }
}

private const val STAGE_ASPECT = 1.12f
private const val MIN_DECODE = 720
private const val MAX_DECODE = 2048
