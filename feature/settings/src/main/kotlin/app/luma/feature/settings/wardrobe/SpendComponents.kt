package app.luma.feature.settings.wardrobe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.luma.core.preferences.InternalKeys
import app.luma.core.preferences.SettingKeys
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaFilterChip
import app.luma.designsystem.component.LumaLinearProgress
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.settings.SettingsController
import app.luma.feature.settings.SettingsCopy
import app.luma.feature.settings.ui.state

/** Presets of the two money sheets (cents). */
object SpendPresets {
    val AskAbove: List<Int?> = listOf(10, 25, 50, 100)
    val MonthlyCap: List<Int?> = listOf(null, 200, 500, 1000, 2000)
    const val OfferedCap: Int = 500
}

/** Step and bounds for the sheet's -/+ buttons. */
object MoneyMath {
    const val MAX_CENTS = 100_000

    fun plus(value: Int?, step: Int, startAt: Int): Int =
        if (value == null) startAt else (value + step).coerceAtMost(MAX_CENTS)

    /** Below one step the value stops at one step, or becomes "No limit" when [allowNone]. */
    fun minus(value: Int?, step: Int, allowNone: Boolean): Int? =
        when {
            value == null -> null
            value - step >= step -> value - step
            allowNone -> null
            else -> step
        }
}

/**
 * `LumaMoneySheet` content: a large tabular value, -/+ steppers and preset chips; Save/Cancel.
 * State is local to the sheet and committed only on Save.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MoneySheetContent(
    initial: Int?,
    presets: List<Int?>,
    defaultCents: Int?,
    step: Int,
    allowNone: Boolean,
    startAt: Int,
    onSave: (Int?) -> Unit,
    onCancel: () -> Unit,
    primaryLabel: String? = null,
    quietLabel: String? = null,
    onQuiet: (() -> Unit)? = null,
) {
    var value by remember { mutableStateOf(initial) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaButton(
                "−",
                { value = MoneyMath.minus(value, step, allowNone) },
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
                enabled = value != null,
            )
            LumaText(
                SettingsCopy.money(value),
                Modifier.widthIn(min = 160.dp).padding(horizontal = 12.dp),
                style = LumaTheme.typography.display.copy(fontFeatureSettings = "tnum"),
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            LumaButton(
                "+",
                { value = MoneyMath.plus(value, step, startAt) },
                style = LumaButtonStyle.Secondary,
                size = LumaButtonSize.Compact,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            presets.forEach { p ->
                val base = SettingsCopy.money(p)
                LumaFilterChip(
                    if (p == defaultCents) "$base · default" else base,
                    selected = value == p,
                    onSelectedChange = { value = p },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LumaButton(
                primaryLabel ?: "Save",
                { onSave(value) },
                modifier = Modifier.weight(1f),
            )
            if (quietLabel != null && onQuiet != null) {
                LumaButton(quietLabel, onQuiet, style = LumaButtonStyle.Text)
            } else {
                LumaButton("Cancel", onCancel, style = LumaButtonStyle.Secondary)
            }
        }
    }
}

fun SettingsController.openAskAboveSheet() {
    val current = observe(SettingKeys.GenAskAbove).value
    showSheet("Ask before a preview costs more than") { dismiss ->
        MoneySheetContent(
            initial = current,
            presets = SpendPresets.AskAbove,
            defaultCents = SettingKeys.GenAskAbove.default,
            step = 5,
            allowNone = false,
            startAt = 25,
            onSave = {
                set(SettingKeys.GenAskAbove, it ?: 25)
                dismiss()
            },
            onCancel = dismiss,
        )
    }
}

/**
 * Monthly limit sheet. With [offer] true it is the first-use offer: $5.00 is already selected, the
 * primary button reads "Set $5.00 limit" and the quiet one "No limit" (generation-providers 4.4).
 */
fun SettingsController.openCapSheet(offer: Boolean = false) {
    val current = observe(SettingKeys.GenMonthlyCap).value
    if (offer) set(InternalKeys.SpendOfferShown, true)
    showSheet(if (offer) "Set a monthly limit?" else "Monthly limit") { dismiss ->
        MoneySheetContent(
            initial = if (offer) SpendPresets.OfferedCap else current,
            presets = SpendPresets.MonthlyCap,
            defaultCents = null,
            step = 100,
            allowNone = true,
            startAt = SpendPresets.OfferedCap,
            onSave = {
                set(SettingKeys.GenMonthlyCap, it)
                dismiss()
            },
            onCancel = dismiss,
            primaryLabel =
                if (offer) "Set ${SettingsCopy.money(SpendPresets.OfferedCap)} limit" else null,
            quietLabel = if (offer) "No limit" else null,
            onQuiet = {
                set(SettingKeys.GenMonthlyCap, null)
                dismiss()
            },
        )
    }
}

/** The first-use offer, once, after the first provider is added. */
fun SettingsController.offerSpendLimitOnce() {
    val shown = observe(InternalKeys.SpendOfferShown).value
    val capSet = observe(SettingKeys.GenMonthlyCap).value != null
    if (!shown && !capSet) openCapSheet(offer = true)
}

/** `LumaSpendSentence`: two sentences with tappable values, a meter and the month line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpendBlock(c: SettingsController) {
    val ask by c.state(SettingKeys.GenAskAbove)
    val cap = c.state(SettingKeys.GenMonthlyCap)
    val capValue = cap.value
    val spent = remember { c.env.facts.spentCents }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            SentenceText("Ask me before a preview costs more than")
            ValueButton(SettingsCopy.money(ask), "Change the ask limit") { c.openAskAboveSheet() }
            SentenceText(".")
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (capValue == null) {
                SentenceText("No monthly limit.")
                ValueButton("Set one", "Set a monthly limit") { c.openCapSheet() }
            } else {
                SentenceText("Stop for the month at")
                ValueButton(SettingsCopy.money(capValue), "Change the monthly limit") {
                    c.openCapSheet()
                }
                SentenceText(".")
            }
        }
        if (capValue != null) {
            Spacer(Modifier.height(8.dp))
            LumaLinearProgress(
                progress = {
                    val cents = spent.value
                    if (capValue <= 0 || cents == null) 0f else cents.toFloat() / capValue
                },
                height = 6.dp,
                contentDescription = "Spent this month",
            )
        }
        SpentCaption(spent, c.env.facts.spendResetLabel)
    }
}

@Composable
private fun SpentCaption(spent: kotlinx.coroutines.flow.StateFlow<Int?>, reset: String) {
    val cents by spent.collectAsState()
    LumaText(
        cents?.let { "${SettingsCopy.money(it)} spent this month · resets $reset · counted on this phone" }
            ?: "Spend isn't available yet on this phone.",
        Modifier.padding(top = 8.dp),
        style = LumaTheme.typography.caption.copy(fontFeatureSettings = "tnum"),
        color = LumaTheme.colors.contentSecondary,
    )
}

@Composable
private fun SentenceText(text: String) {
    LumaText(text, style = LumaTheme.typography.controlRegular)
}

/** Dotted-underlined bronze value; 48dp hit area around 17sp text. */
@Composable
private fun ValueButton(text: String, description: String, onClick: () -> Unit) {
    val accent = LumaTheme.colors.accent
    Box(
        Modifier.heightIn(min = 48.dp)
            .lumaClickable(role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        LumaText(
            text,
            Modifier.drawBehind {
                val y = size.height + 1.dp.toPx()
                drawLine(
                    accent,
                    Offset(0f, y),
                    Offset(size.width, y),
                    1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())),
                )
            },
            style = LumaTheme.typography.controlRegular.copy(fontFeatureSettings = "tnum"),
            color = accent,
        )
    }
}
