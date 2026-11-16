package app.luma.feature.settings.wardrobe

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.ui.SettingRow
import app.luma.feature.settings.ui.state
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch

/** Where a preview will be made first, and why (`LumaRouteSummary`). */
@Composable
fun RouteSummary(c: SettingsController) {
    val providers by c.env.wardrobe.providers.collectAsState()
    val preferRemote by c.state(SettingKeys.GenPreferRemote)
    val eligible = c.env.wardrobe.onDeviceEligible
    val (title, reason) = routeCopy(eligible, preferRemote, providers)
    SettingRow(
        label = title,
        staticSubtitle = reason,
        leadingIcon = if (title.startsWith("This phone")) LumaIcons.Phone else LumaIcons.Sparkle,
        role = null,
    )
}

/** Pure copy for the route summary (docs section 2.4 and 11). */
fun routeCopy(
    eligible: Boolean,
    preferRemote: Boolean,
    providers: List<ProviderRow>,
): Pair<String, String> {
    val on = providers.filter { it.enabled }
    return when {
        eligible && !preferRemote ->
            "This phone first" to "Free and private. About 3 minutes each, and it uses battery."
        on.isNotEmpty() ->
            "Online first, with ${on.first().name}" to
                if (eligible) "Preferred in settings. Previews cost money and need a connection."
                else "On-device previews aren't available in this build, so online is used."
        providers.isNotEmpty() -> "No provider is on" to "Turn one on or add one."
        else -> "No provider yet" to "Add a provider to make previews online."
    }
}

/** Shape-coded status dot: filled, ring, diamond, slashed ring. Never colour alone. */
@Composable
fun StatusDot(status: ProviderStatus, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val ok = colors.success
    val warn = colors.error
    val quiet = colors.contentSecondary
    Box(
        modifier.size(12.dp).drawBehind {
            val r = size.minDimension / 2f
            val w = 1.5.dp.toPx()
            when (status) {
                ProviderStatus.Ready -> drawCircle(ok, r)
                ProviderStatus.Offline -> drawCircle(quiet, r - w / 2, style = Stroke(w))
                ProviderStatus.Off ->
                    drawCircle(quiet.copy(alpha = 0.5f), r - w / 2, style = Stroke(w))
                ProviderStatus.Problem -> diamond(warn)
                ProviderStatus.Unavailable -> {
                    drawCircle(quiet, r - w / 2, style = Stroke(w))
                    drawLine(quiet, Offset(w, size.height - w), Offset(size.width - w, w), w)
                }
            }
        }
    )
}

private fun DrawScope.diamond(color: Color) {
    val p =
        Path().apply {
            moveTo(size.width / 2, 0f)
            lineTo(size.width, size.height / 2)
            lineTo(size.width / 2, size.height)
            lineTo(0f, size.height / 2)
            close()
        }
    drawPath(p, color)
}

/**
 * `LumaReorderList` (registry `gen.providers`): the order providers are tried. "This phone" is
 * pinned first when it is preferred and eligible, otherwise last, and has no handle. Remote rows
 * reorder by dragging the handle or with the Move up / Move down actions.
 */
@Composable
fun ProviderListBlock(c: SettingsController) {
    val providers by c.env.wardrobe.providers.collectAsState()
    val preferRemote by c.state(SettingKeys.GenPreferRemote)
    val eligible = c.env.wardrobe.onDeviceEligible
    val localFirst = eligible && !preferRemote
    Column {
        if (localFirst) LocalRow(1, eligible)
        ProviderReorder(providers, if (localFirst) 2 else 1, c)
        if (!localFirst) LocalRow(providers.size + 1, eligible)
    }
}

@Composable
private fun LocalRow(number: Int, eligible: Boolean) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NumberCircle(number, dim = !eligible)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            LumaText(
                "This phone",
                style = LumaTheme.typography.controlRegular,
                color =
                    if (eligible) LumaTheme.colors.content else LumaTheme.colors.contentSecondary,
            )
            StatusLine(
                if (eligible) ProviderStatus.Ready else ProviderStatus.Unavailable,
                // [WardrobeEnvironment.onDeviceEligible] means "available in this build", not
                // "this phone failed a memory test". Say the true reason.
                if (eligible) "Ready" else "Not available on this build",
            )
        }
    }
}

@Composable
private fun NumberCircle(n: Int, dim: Boolean = false) {
    val line = LumaTheme.colors.divider
    Box(
        Modifier.size(28.dp).drawBehind {
            drawCircle(line, size.minDimension / 2, style = Stroke(1.5.dp.toPx()))
        },
        contentAlignment = Alignment.Center,
    ) {
        LumaText(
            "$n",
            style = LumaTheme.typography.caption.copy(fontFeatureSettings = "tnum"),
            color = if (dim) LumaTheme.colors.contentSecondary else LumaTheme.colors.content,
        )
    }
}

@Composable
private fun StatusLine(status: ProviderStatus, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusDot(status)
        Spacer(Modifier.width(8.dp))
        LumaText(
            text,
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
            maxLines = 2,
        )
    }
}

@Composable
private fun ProviderReorder(
    rows: ImmutableList<ProviderRow>,
    firstNumber: Int,
    c: SettingsController,
) {
    val from = remember { mutableIntStateOf(-1) }
    val target = remember { mutableIntStateOf(-1) }
    val offset = remember { mutableFloatStateOf(0f) }
    val rowHeight = remember { FloatArray(1) }
    val current by rememberUpdatedState(rows)

    fun commit() {
        val f = from.intValue
        val t = target.intValue
        from.intValue = -1
        target.intValue = -1
        offset.floatValue = 0f
        if (f < 0 || t < 0 || f == t) return
        val ids = current.map { it.id }.toMutableList()
        ids.add(t, ids.removeAt(f))
        c.scope.launch { c.env.wardrobe.reorder(ids) }
    }

    fun moveBy(index: Int, delta: Int) {
        val to = (index + delta).coerceIn(0, current.lastIndex)
        if (to == index) return
        val ids = current.map { it.id }.toMutableList()
        ids.add(to, ids.removeAt(index))
        c.scope.launch { c.env.wardrobe.reorder(ids) }
    }

    Column {
        rows.forEachIndexed { index, row ->
            key(row.id) {
                ProviderRowItem(
                    row = row,
                    number = firstNumber + index,
                    count = rows.size,
                    onOpen = { c.open("provider", arg = row.id) },
                    onMove = { d -> moveBy(index, d) },
                    modifier =
                        Modifier.onSizeChanged { rowHeight[0] = it.height.toFloat() }
                            .graphicsLayer {
                                val f = from.intValue
                                val t = target.intValue
                                val h = rowHeight[0]
                                translationY =
                                    when {
                                        f < 0 -> 0f
                                        index == f -> offset.floatValue
                                        f < t && index in (f + 1)..t -> -h
                                        f > t && index in t until f -> h
                                        else -> 0f
                                    }
                                if (f == index) {
                                    scaleX = 1.02f
                                    scaleY = 1.02f
                                    shadowElevation = 8.dp.toPx()
                                }
                            },
                    handle = {
                        Box(
                            Modifier.size(48.dp)
                                .pointerInput(row.id) {
                                    detectDragGestures(
                                        onDragStart = {
                                            from.intValue = index
                                            target.intValue = index
                                            offset.floatValue = 0f
                                        },
                                        onDragEnd = { commit() },
                                        onDragCancel = {
                                            from.intValue = -1
                                            target.intValue = -1
                                            offset.floatValue = 0f
                                        },
                                    ) { change, amount ->
                                        change.consume()
                                        offset.floatValue += amount.y
                                        val h = rowHeight[0].coerceAtLeast(1f)
                                        target.intValue =
                                            (from.intValue + (offset.floatValue / h).roundToInt())
                                                .coerceIn(0, current.lastIndex)
                                    }
                                }
                                .drawHandle(LumaTheme.colors.contentSecondary)
                        )
                    },
                )
            }
        }
    }
}

private fun Modifier.drawHandle(color: Color): Modifier = drawBehind {
    val w = 18.dp.toPx()
    val x = (size.width - w) / 2
    for (i in -1..1) {
        val y = size.height / 2 + i * 5.dp.toPx()
        drawLine(color, Offset(x, y), Offset(x + w, y), 2.dp.toPx())
    }
}

@Composable
private fun ProviderRowItem(
    row: ProviderRow,
    number: Int,
    count: Int,
    onOpen: () -> Unit,
    onMove: (Int) -> Unit,
    modifier: Modifier,
    handle: @Composable () -> Unit,
) {
    val canvas = LumaTheme.colors.canvas
    Row(
        modifier
            .drawBehind { drawRect(canvas) }
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .lumaClickable(onClick = onOpen)
            .semantics {
                stateDescription = "Position $number"
                customActions =
                    listOf(
                        CustomAccessibilityAction("Move up") {
                            onMove(-1)
                            true
                        },
                        CustomAccessibilityAction("Move down") {
                            onMove(1)
                            true
                        },
                    )
            }
            .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NumberCircle(number)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LumaText(row.name, style = LumaTheme.typography.controlRegular)
                if (row.lan) {
                    Spacer(Modifier.width(8.dp))
                    app.luma.designsystem.component.LumaLabelChip("not encrypted")
                }
            }
            StatusLine(row.status, row.statusText)
        }
        if (count > 1) handle()
        else LumaIcon(LumaIcons.ChevronRight, null, tint = LumaTheme.colors.contentSecondary)
    }
}
