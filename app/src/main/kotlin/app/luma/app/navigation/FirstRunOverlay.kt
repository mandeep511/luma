package app.luma.app.navigation

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.luma.app.LumaApplication
import app.luma.core.model.MediaAccessLevel
import app.luma.feature.all.AllFirstGrid
import app.luma.feature.onboarding.OnboardingOverlay
import app.luma.feature.onboarding.access.accessLevelFrom
import app.luma.feature.onboarding.access.mediaPermissionsFor
import app.luma.feature.onboarding.ai.AiAwakeningController
import app.luma.feature.onboarding.ai.AiAwakeningLayer
import app.luma.feature.onboarding.ai.AiRingState
import app.luma.feature.onboarding.ai.IndexingProgressSource
import app.luma.feature.onboarding.ai.InviteSignals
import app.luma.feature.onboarding.ai.rememberAiRingState
import app.luma.feature.onboarding.flow.OnboardingStep
import app.luma.feature.onboarding.flow.StartupVariant
import app.luma.feature.onboarding.hang.FirstGridHost
import app.luma.feature.onboarding.hang.FrameHangController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Grant reads are off-main; indexing counts never recompose the first-run shell. */
@Composable
internal fun FirstRunOverlay(
    firstGrid: AllFirstGrid?,
    hang: FrameHangController,
    onSearch: () -> Unit,
    onRing: ((() -> AiRingState)?) -> Unit,
    selecting: Boolean,
    onPrivacy: () -> Unit,
) {
    val app = LocalContext.current.applicationContext as LumaApplication
    val sync = app.graph.librarySync
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf<MediaAccessLevel?>(null) }
    val environment =
        remember(app, scope) {
            AndroidIndexEnvironmentSource(app, app.graph.settingsStore, app.onboardingStore, scope)
        }
    val progress =
        remember(app, environment, scope) {
            IndexingProgressSource(app.graph.indexingStatus, environment, scope)
        }
    val ring = rememberAiRingState(progress)
    DisposableEffect(ring, onRing) {
        onRing(ring)
        onDispose { onRing(null) }
    }
    val awakening =
        remember(app, environment, scope) {
            AiAwakeningController(app.onboardingStore, app.aiConsentSink, app.onboardingScope) {
                environment.environment.value
            }
        }
    val host =
        remember(firstGrid) {
            firstGrid?.let { grid ->
                object : FirstGridHost {
                    override fun tileRectInRoot(position: Int) = grid.bounds(position)

                    override fun thumbnail(position: Int) =
                        grid.thumbnail(position)?.asImageBitmap()

                    override val readyThumbnails = grid.ready
                }
            }
        }
    val refresh: () -> Unit = {
        sync.refreshAccess()
        scope.launch {
            val level =
                withContext(Dispatchers.IO) {
                    accessLevelFrom(
                        mediaPermissionsFor(Build.VERSION.SDK_INT).associateWith {
                            app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
                        },
                        Build.VERSION.SDK_INT,
                    )
                }
            access = level
            app.onboardingController.onAccessObserved(level)
        }
    }
    LifecycleResumeEffect(app) {
        refresh()
        onPauseOrDispose {}
    }
    OnboardingOverlay(
        controller = app.onboardingController,
        hang = hang,
        access = access,
        firstGrid = host,
        onPrivacy = onPrivacy,
        onAccessGranted = {
            refresh()
            sync.requestSync()
        },
        onFirstRunFinished = { variant, _ ->
            if (variant == StartupVariant.ReinstallRestored) awakening.resumeRestoredConsents()
            else awakening.firstRunEndedUnasked()
        },
    )
    AiAwakeningLayer(
        controller = awakening,
        progress = progress,
        environment = environment,
        store = app.onboardingStore,
        signals = {
            InviteSignals(
                firstGrid?.viewportCompletedAtMs,
                firstGrid?.lastTouchAtMs,
                firstGrid?.scrolling == true,
                false,
                firstGrid?.visiblePhotos ?: 0,
            )
        },
        inviteEnabled =
            app.onboardingController.step is OnboardingStep.Done &&
                !selecting && firstGrid?.allowsInvitation == true &&
                access != MediaAccessLevel.None,
        onOpenSearch = onSearch,
        onPrivacy = onPrivacy,
        onFreeUpSpace = {
            app.startActivity(
                Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        },
    )
}
