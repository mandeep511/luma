package app.luma.feature.people.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.luma.core.model.NormBox
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaStateKind
import app.luma.designsystem.component.LumaStatePanel
import app.luma.designsystem.component.LumaTextField
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.R
import app.luma.feature.people.data.FaceImageLoader
import app.luma.feature.people.model.NameRules
import app.luma.feature.people.model.PersonCard
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch

/**
 * Manual tag for a face the detector missed (research: "the missing person repair"): the photo, a
 * frame the user drags onto the face (corner handle resizes), and who it is. It becomes an "Added
 * by you" observation that clustering never overwrites.
 *
 * The frame is three float states read only in the draw block, so dragging redraws one node and
 * never recomposes.
 */
@Composable
internal fun TagFaceContent(
    uri: String?,
    uriResolved: Boolean,
    people: ImmutableList<PersonCard>,
    images: FaceImageLoader,
    onTag: suspend (NormBox, PersonCard) -> Boolean,
    onTagNewPerson: suspend (NormBox, String) -> Boolean,
    onDone: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val maxSide = LocalWindowInfo.current.containerSize.width.coerceIn(720, 2048)
    var bitmap by remember(uri) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(uri) { mutableStateOf(false) }
    LaunchedEffect(uri, maxSide) {
        if (uri == null) return@LaunchedEffect
        val bmp = images.photo(uri, maxSide)
        if (bmp == null) failed = true else bitmap = bmp.asImageBitmap()
    }
    // Frame centre and side, normalized to the photo's width (a square in pixels).
    val cx = rememberSaveable { mutableFloatStateOf(0.5f) }
    val cy = rememberSaveable { mutableFloatStateOf(0.4f) }
    val side = rememberSaveable { mutableFloatStateOf(0.28f) }
    var chosen by rememberSaveable { mutableLongStateOf(NO_ID) }
    var newName by rememberSaveable { mutableStateOf("") }
    var busy by rememberSaveable { mutableStateOf(false) }
    // The write committed and the host is showing its Undo snackbar: further taps would add a
    // second observation for the same face while the first is still undoable.
    var tagged by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // A write owns the screen until it commits; Back cannot cancel it mid-flight.
    BackHandler(enabled = busy) {}

    val creating = chosen == CREATE_ID
    val cleanName = NameRules.clean(newName)
    val target = people.firstOrNull { it.key == chosen }
    val canTag =
        !tagged &&
            bitmap != null &&
            !busy &&
            ((creating && cleanName != null) || (!creating && target != null))
    val confirm: () -> Unit = click@{
        if (!canTag) return@click
        val img = bitmap ?: return@click
        val box = frameBox(cx.floatValue, cy.floatValue, side.floatValue, img.width, img.height)
        busy = true
        scope.launch {
            completeTag(
                write = {
                    if (creating) {
                        val name = cleanName
                        if (name == null) false else onTagNewPerson(box, name)
                    } else {
                        val person = target
                        if (person == null) false else onTag(box, person)
                    }
                }
            ) {
                tagged = true
                onDone()
            }
            busy = false
        }
    }

    Column(modifier.fillMaxSize()) {
        LumaTopAppBar(
            title = stringResource(R.string.people_tag_title),
            onBack = { if (!busy) onBack() },
            backContentDescription = stringResource(R.string.people_back),
        )
        if (uriResolved && (uri == null || failed)) {
            LumaStatePanel(
                kind = LumaStateKind.Unavailable,
                title = stringResource(R.string.people_photo_unavailable),
                icon = LumaIcons.Image,
            )
            return@Column
        }
        val scroll = rememberScrollState()
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(scroll)
                .lumaScrollIndicator(scroll)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 16.dp)
        ) {
            LumaText(
                stringResource(R.string.people_tag_hint),
                style = LumaTheme.typography.body,
                color = LumaTheme.colors.contentSecondary,
            )
            Spacer(Modifier.height(12.dp))
            TagStage(bitmap, cx, cy, side)
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                for (p in people) {
                    PersonAvatar(
                        p,
                        images,
                        selected = chosen == p.key,
                        onClick = { chosen = p.key },
                        size = 80.dp,
                    )
                }
                // The empty People state has no one to pick: naming a face creates the first
                // person instead of leaving the confirm button permanently disabled.
                CreatePersonAvatar(
                    onClick = { chosen = CREATE_ID },
                    size = 80.dp,
                )
            }
            if (creating) {
                Spacer(Modifier.height(16.dp))
                LumaTextField(
                    value = newName,
                    onValueChange = { if (NameRules.accepts(it)) newName = it },
                    label = stringResource(R.string.people_name_label),
                    helper = stringResource(R.string.people_tag_create_helper),
                    enabled = !busy,
                    keyboardOptions =
                        KeyboardOptions(
                            capitalization = KeyboardCapitalization.Words,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { confirm() }),
                    notchColor = LumaTheme.colors.canvas,
                )
            }
            Spacer(Modifier.height(16.dp))
            LumaButton(
                when {
                    tagged -> stringResource(R.string.people_tag_done)
                    creating && cleanName != null ->
                        stringResource(R.string.people_tag_confirm_create, cleanName)
                    creating -> stringResource(R.string.people_tag_confirm_create_empty)
                    target?.name != null ->
                        stringResource(R.string.people_tag_confirm, target.name!!)
                    else -> stringResource(R.string.people_tag_confirm_unnamed)
                },
                onClick = confirm,
                enabled = canTag,
                leadingIcon = if (creating) LumaIcons.PersonAdd else LumaIcons.Person,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun TagStage(
    bitmap: ImageBitmap?,
    cx: MutableFloatState,
    cy: MutableFloatState,
    side: MutableFloatState,
) {
    val colors = LumaTheme.colors
    val description = stringResource(R.string.people_tag_frame)
    Box(
        Modifier.fillMaxWidth()
            .aspectRatio(1.12f)
            .semantics { contentDescription = description }
            .pointerInput(bitmap) {
                val img = bitmap ?: return@pointerInput
                var resizing = false
                detectDragGestures(
                    onDragStart = { start ->
                        val fit =
                            fitRect(
                                size.width.toFloat(),
                                size.height.toFloat(),
                                img.width,
                                img.height,
                            )
                        val s = side.floatValue * fit.w
                        val right = fit.left + cx.floatValue * fit.w + s / 2f
                        val bottom = fit.top + cy.floatValue * fit.h + s / 2f
                        val handle = 36.dp.toPx()
                        resizing = abs(start.x - right) < handle && abs(start.y - bottom) < handle
                    }
                ) { change, drag ->
                    change.consume()
                    val fit =
                        fitRect(size.width.toFloat(), size.height.toFloat(), img.width, img.height)
                    if (resizing) {
                        side.floatValue =
                            (side.floatValue + drag.x * 2f / fit.w).coerceIn(MIN_SIDE, MAX_SIDE)
                    } else {
                        val halfX = side.floatValue / 2f
                        val halfY = side.floatValue * fit.w / fit.h / 2f
                        cx.floatValue = (cx.floatValue + drag.x / fit.w).coerceIn(halfX, 1f - halfX)
                        cy.floatValue = (cy.floatValue + drag.y / fit.h).coerceIn(halfY, 1f - halfY)
                    }
                }
            }
            .drawWithContent {
                val img = bitmap
                if (img == null) {
                    drawRoundRect(
                        colors.surfacePlaceholder,
                        cornerRadius = CornerRadius(8.dp.toPx()),
                    )
                    return@drawWithContent
                }
                val fit = fitRect(size.width, size.height, img.width, img.height)
                drawImage(
                    img,
                    dstOffset = IntOffset(fit.left.roundToInt(), fit.top.roundToInt()),
                    dstSize = IntSize(fit.w.roundToInt(), fit.h.roundToInt()),
                )
                val s = side.floatValue * fit.w
                val topLeft =
                    Offset(
                        fit.left + cx.floatValue * fit.w - s / 2f,
                        fit.top + cy.floatValue * fit.h - s / 2f,
                    )
                val stroke = 2.dp.toPx()
                drawRoundRect(
                    colors.shadow.copy(alpha = 0.35f),
                    topLeft = topLeft,
                    size = Size(s, s),
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(stroke + 1.dp.toPx()),
                )
                drawRoundRect(
                    colors.onMedia,
                    topLeft = topLeft,
                    size = Size(s, s),
                    cornerRadius = CornerRadius(12.dp.toPx()),
                    style = Stroke(stroke),
                )
                // Resize handle, bottom-end corner.
                drawCircle(colors.onMedia, radius = 7.dp.toPx(), center = topLeft + Offset(s, s))
            }
    )
}

/** Where a [imgW] x [imgH] photo sits when fitted and centred in a [w] x [h] stage. */
private data class Fit(val left: Float, val top: Float, val w: Float, val h: Float)

private fun fitRect(w: Float, h: Float, imgW: Int, imgH: Int): Fit {
    val scale = min(w / imgW, h / imgH)
    val fw = imgW * scale
    val fh = imgH * scale
    return Fit((w - fw) / 2f, (h - fh) / 2f, fw, fh)
}

/** The frame as a normalized box of the displayed photo. */
internal fun frameBox(cx: Float, cy: Float, side: Float, imgW: Int, imgH: Int): NormBox {
    val halfX = side / 2f
    val halfY = side * imgW / imgH / 2f
    return NormBox(
        (cx - halfX).coerceIn(0f, 1f),
        (cy - halfY).coerceIn(0f, 1f),
        (cx + halfX).coerceIn(0f, 1f),
        (cy + halfY).coerceIn(0f, 1f),
    )
}

private const val MIN_SIDE = 0.06f
private const val MAX_SIDE = 0.9f

/** Chosen value for the "create person" target (no person id yet). */
private const val CREATE_ID = Long.MIN_VALUE + 1L

/**
 * Runs [write] first and [done] only after it succeeds. The tag entry is popped by [done], so a
 * fire-and-forget write would be cancelled with the entry's ViewModel; this is the ordering the
 * screen and its test hold to.
 */
internal suspend fun completeTag(write: suspend () -> Boolean, done: () -> Unit): Boolean {
    val ok = write()
    if (ok) done()
    return ok
}
