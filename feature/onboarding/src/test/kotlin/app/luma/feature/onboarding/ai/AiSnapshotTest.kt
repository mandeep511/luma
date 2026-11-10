package app.luma.feature.onboarding.ai

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaRootDock
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.PHONE
import app.luma.feature.onboarding.Snapshotter
import app.luma.feature.onboarding.Themes
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders for the AI awakening. Record: `-Proborazzi.test.record=true`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class AiSnapshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val shots by lazy { Snapshotter(rule) }

    private val understanding =
        IndexProgress(
            IndexPhase.Understanding,
            downloadedMb = 388,
            understood = 2_140,
            accessible = 8_240,
            charging = true,
        )

    @Test
    fun ringPhases() {
        Themes.forEach { (dark, theme) ->
            // 600ms: sweeps settled, Done still inside its 1.4s hold.
            shots.shot("ai/ring_phases_$theme", dark, settleMillis = 600) { RingGallery() }
        }
    }

    @Test
    fun calloutOverDock() {
        Themes.forEach { (dark, theme) ->
            shots.screen("ai/invite_callout_$theme", dark, settleMillis = 600) {
                MockAll {
                    InvitationCallout(
                        onNotNow = {},
                        onSetUp = {},
                        modifier =
                            Modifier.align(Alignment.BottomEnd)
                                .padding(
                                    end = InvitationCalloutDefaults.EndMargin,
                                    bottom = DockTop + InvitationCalloutDefaults.AboveDock,
                                ),
                    )
                }
            }
        }
    }

    @Test
    fun searchSheet() {
        Themes.forEach { (dark, theme) ->
            shots.screen("ai/search_sheet_$theme", dark) {
                MockAll {
                    SearchConsentSheet(
                        visible = true,
                        variant = SearchConsentVariant.OnWifi,
                        onTurnOn = {},
                        onNotNow = {},
                    )
                }
            }
            shots.screen("ai/search_sheet_low_storage_$theme", dark) {
                MockAll {
                    SearchConsentSheet(
                        visible = true,
                        variant = SearchConsentVariant.LowStorage,
                        onTurnOn = {},
                        onNotNow = {},
                        freeMb = 260,
                    )
                }
            }
        }
        shots.screen("ai/search_sheet_mobile_expanded_light", false) {
            MockAll {
                SearchConsentSheet(
                    visible = true,
                    variant = SearchConsentVariant.MobileData,
                    onTurnOn = {},
                    onNotNow = {},
                    initiallyExpanded = true,
                )
            }
        }
    }

    @Test
    fun faceSheet() {
        Themes.forEach { (dark, theme) ->
            shots.screen("ai/face_sheet_$theme", dark) {
                MockAll {
                    FaceConsentSheet(
                        visible = true,
                        onDontUseFaces = {},
                        onTurnOnFaceGroups = {},
                        onDismissRequest = {},
                    )
                }
            }
        }
    }

    @Test
    fun readyPills() {
        Themes.forEach { (dark, theme) ->
            shots.shot("ai/ready_pill_$theme", dark, settleMillis = 600) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SearchReadyPill(readyCount = readyAt(8_240), onTryIt = {})
                    SearchDonePill(total = 8_240, people = 14, onSearch = {})
                    SearchDonePill(total = 8_240, people = null, onSearch = {})
                }
            }
        }
    }

    @Test
    fun statusLines() {
        val rows =
            listOf(
                "Understanding" to understanding,
                "Paused, first pass" to
                    understanding.copy(
                        phase = IndexPhase.Paused(PauseReason.Charger),
                        understood = 4_200,
                        charging = false,
                    ),
                "Downloading" to IndexProgress(IndexPhase.Downloading, downloadedMb = 212),
                "Waiting for Wi-Fi" to IndexProgress(IndexPhase.Waiting(WaitReason.Wifi)),
                "Waiting for space" to
                    IndexProgress(IndexPhase.Waiting(WaitReason.Space), freeMb = 260),
                "Done" to
                    understanding.copy(
                        phase = IndexPhase.Done,
                        understood = 8_240,
                        firstIndexComplete = true,
                    ),
                "Off" to IndexProgress.Off,
            )
        Themes.forEach { (dark, theme) ->
            shots.shot("ai/status_line_$theme", dark) {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rows.forEach { (label, p) ->
                        Column(
                            Modifier.fillMaxWidth()
                                .background(LumaTheme.colors.surface, LumaTheme.shapes.card)
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            LumaText(
                                label,
                                style = LumaTheme.typography.caption,
                                color = LumaTheme.colors.contentSecondary,
                            )
                            AiStatusLine(phase = p.phase, progress = { p }, onTurnOn = {})
                        }
                    }
                }
            }
        }
    }
}

private val DockTop = 80.dp

/** A stand-in All screen: sand tiles and the root dock at the reference position. */
@Composable
private fun MockAll(content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().padding(top = 56.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            repeat(9) {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    repeat(3) {
                        Box(
                            Modifier.weight(1f)
                                .aspectRatio(1f)
                                .background(LumaTheme.colors.surfacePlaceholder)
                        )
                    }
                }
            }
        }
        LumaRootDock(
            selectedIndex = 0,
            onSelect = {},
            onSearch = {},
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = DockTop - 52.dp),
        )
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RingGallery() {
    val p =
        IndexProgress(
            IndexPhase.Understanding,
            understood = 2_555,
            accessible = 8_240,
            charging = true,
        )
    val states =
        listOf(
            "Off" to AiRingState.Off,
            "Waiting" to ringStateOf(IndexProgress(IndexPhase.Waiting(WaitReason.Wifi))),
            "Downloading" to ringStateOf(IndexProgress(IndexPhase.Downloading, downloadedMb = 212)),
            "Understanding" to ringStateOf(p.copy(understood = 1_200)),
            "Ready" to ringStateOf(p),
            "Paused" to ringStateOf(p.copy(phase = IndexPhase.Paused(PauseReason.User))),
            "Charger" to ringStateOf(p.copy(charging = false, understood = 6_000)),
            "Done" to ringStateOf(p.copy(phase = IndexPhase.Done, firstIndexComplete = true)),
        )
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 24.dp, horizontal = 12.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalArrangement = Arrangement.spacedBy(20.dp),
        maxItemsInEachRow = 4,
    ) {
        states.forEach { (label, s) ->
            Column(Modifier.width(88.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AiSearchButtonWithRing(state = { s }, onClick = {})
                Spacer(Modifier.height(8.dp))
                LumaText(
                    label,
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
                val pct = (s.fraction * 1000).toInt() / 10f
                LumaText(
                    if (s.phase == AiRingPhase.Off) "–" else "$pct%",
                    style = LumaTheme.typography.caption,
                    color = LumaTheme.colors.contentSecondary,
                )
            }
        }
    }
}
