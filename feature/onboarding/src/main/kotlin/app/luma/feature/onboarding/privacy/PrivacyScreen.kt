package app.luma.feature.onboarding.privacy

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import app.luma.designsystem.component.LumaDivider
import app.luma.designsystem.component.LumaIconWell
import app.luma.designsystem.component.LumaTopAppBar
import app.luma.designsystem.component.lumaScrollIndicator
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R
import kotlinx.serialization.Serializable

/** The privacy promise (first-run.md §11): a child screen with a task app bar. */
@Serializable data object PrivacyRoute : NavKey

@Immutable private data class Promise(val icon: ImageVector, val title: Int, val body: Int)

private val Stays =
    listOf(
        Promise(
            LumaIcons.Image,
            R.string.onb_privacy_photos_title,
            R.string.onb_privacy_photos_body,
        ),
        Promise(
            LumaIcons.Sparkle,
            R.string.onb_privacy_learns_title,
            R.string.onb_privacy_learns_body,
        ),
        Promise(
            LumaIcons.Search,
            R.string.onb_privacy_searches_title,
            R.string.onb_privacy_searches_body,
        ),
        Promise(LumaIcons.Clock, R.string.onb_privacy_stats_title, R.string.onb_privacy_stats_body),
    )

private val Leaves =
    listOf(
        Promise(
            LumaIcons.Download,
            R.string.onb_privacy_packs_title,
            R.string.onb_privacy_packs_body,
        ),
        Promise(LumaIcons.Link, R.string.onb_privacy_ask_title, R.string.onb_privacy_ask_body),
    )

private val Never =
    listOf(
        Promise(LumaIcons.Lock, R.string.onb_privacy_never_title, R.string.onb_privacy_never_body)
    )

/**
 * Reached from the access caption ("What Gallery can see"), sheet 1's privacy fact, the status
 * sheet and Settings › Privacy. Static: composed once, nothing live.
 */
@Composable
fun PrivacyScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onBack)
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val scroll = rememberScrollState()
    Column(modifier.fillMaxSize()) {
        LumaTopAppBar(title = stringResource(R.string.onb_privacy_appbar), onBack = onBack)
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(scroll)
                .lumaScrollIndicator(scroll)
                .padding(horizontal = LumaTheme.spacing.screenMargin)
        ) {
            Spacer(Modifier.height(8.dp))
            LumaText(
                stringResource(R.string.onb_privacy_title),
                style = type.display,
                color = colors.content,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(10.dp))
            LumaText(
                stringResource(R.string.onb_privacy_lede),
                style = type.body,
                color = colors.contentSecondary,
                modifier = Modifier.widthIn(max = LumaTheme.layout.maxTextWidth),
            )
            Section(R.string.onb_privacy_stays, Stays)
            Section(R.string.onb_privacy_leaves, Leaves)
            Section(R.string.onb_privacy_never, Never)
            Spacer(Modifier.height(32.dp))
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

@Composable
private fun Section(heading: Int, items: List<Promise>) {
    val type = LumaTheme.typography
    val colors = LumaTheme.colors
    Spacer(Modifier.height(28.dp))
    LumaText(
        stringResource(heading),
        style = type.section,
        color = colors.content,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(4.dp))
    items.forEachIndexed { i, item ->
        if (i > 0) LumaDivider(inset = 56.dp)
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.Top) {
            LumaIconWell(item.icon, size = 40.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                LumaText(stringResource(item.title), style = type.title, color = colors.content)
                Spacer(Modifier.height(2.dp))
                LumaText(
                    stringResource(item.body),
                    style = type.body,
                    color = colors.contentSecondary,
                )
            }
        }
    }
}
