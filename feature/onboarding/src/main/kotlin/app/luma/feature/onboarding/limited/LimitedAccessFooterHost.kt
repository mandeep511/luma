package app.luma.feature.onboarding.limited

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.OnboardingController
import app.luma.feature.onboarding.access.AccessRecovery
import java.time.LocalDate

/**
 * [LimitedAccessFooter] wired to the app: memory from [controller], Allow all photos through
 * [recovery] (re-request, or app settings when Android won't show a dialog), Not now persisted,
 * Show more photos reopening Android's picker.
 *
 * feature/all places it as ONE full-span item after the last tile (key `"limited-access-card"`, its
 * own contentType), so it is composed only when the person scrolls to the end. It composes nothing
 * when no placard may show (full access, Android 13 and earlier, 0 items chosen).
 */
@Composable
fun LimitedAccessFooterHost(
    controller: OnboardingController,
    recovery: AccessRecovery,
    access: MediaAccessLevel,
    selectedCount: Int,
    hasPhotos: Boolean,
    hasVideos: Boolean,
    modifier: Modifier = Modifier,
    onShown: () -> Unit = {},
) {
    LimitedAccessFooter(
        selectedCount = selectedCount,
        hasPhotos = hasPhotos,
        hasVideos = hasVideos,
        memory = controller.limitedCardMemory(),
        todayEpochDay = LocalDate.now().toEpochDay(),
        access = access,
        sdkInt = Build.VERSION.SDK_INT,
        onAllowAll = recovery::allowAllPhotos,
        onNotNow = { controller.dismissLimitedCard(LocalDate.now().toEpochDay()) },
        onShowMore = recovery::pickPhotos,
        modifier = modifier,
        onShown = onShown,
    )
}
