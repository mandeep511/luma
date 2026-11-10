package app.luma.feature.onboarding.access

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import app.luma.core.model.MediaAccessLevel
import app.luma.feature.onboarding.flow.AccessOutcome
import app.luma.feature.onboarding.flow.classifyPermissionResult

private const val READ_MEDIA_VISUAL_USER_SELECTED =
    "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
private const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
private const val READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO"

/**
 * The permissions one media request asks for (first-run.md §5.2). `ACCESS_MEDIA_LOCATION` rides
 * along everywhere (un-redacted EXIF GPS). Never `MANAGE_EXTERNAL_STORAGE`, never notifications.
 */
fun mediaPermissionsFor(sdk: Int): List<String> =
    when {
        sdk >= 34 ->
            listOf(
                READ_MEDIA_IMAGES,
                READ_MEDIA_VIDEO,
                READ_MEDIA_VISUAL_USER_SELECTED,
                Manifest.permission.ACCESS_MEDIA_LOCATION,
            )
        sdk >= 33 ->
            listOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION)
        else ->
            listOf(
                Manifest.permission.READ_EXTERNAL_STORAGE,
                Manifest.permission.ACCESS_MEDIA_LOCATION,
            )
    }

/**
 * The media level a permission result grants. Full: images and video (or READ_EXTERNAL_STORAGE
 * below API 33). Partial: Android 14+ "Select photos", which grants only
 * `READ_MEDIA_VISUAL_USER_SELECTED`. Otherwise None. `ACCESS_MEDIA_LOCATION` never changes the
 * level.
 */
fun accessLevelFrom(granted: Map<String, Boolean>, sdk: Int): MediaAccessLevel {
    if (sdk < 33) {
        return if (granted[Manifest.permission.READ_EXTERNAL_STORAGE] == true) MediaAccessLevel.Full
        else MediaAccessLevel.None
    }
    if (granted[READ_MEDIA_IMAGES] == true && granted[READ_MEDIA_VIDEO] == true) {
        return MediaAccessLevel.Full
    }
    if (sdk >= 34 && granted[READ_MEDIA_VISUAL_USER_SELECTED] == true)
        return MediaAccessLevel.Partial
    return MediaAccessLevel.None
}

/** Launches the system media permission dialog. Create with [rememberMediaAccessRequest]. */
@Stable
class MediaAccessRequest
internal constructor(
    private val launcher: ManagedActivityResultLauncher<Array<String>, Map<String, Boolean>>,
    /** What [launch] asks for on this device. */
    val permissions: List<String>,
) {
    fun launch() = launcher.launch(permissions.toTypedArray())
}

/**
 * Remembers a media permission request for this device's API level. The result is classified with
 * [classifyPermissionResult]: the granted map gives the level, the Activity's
 * `shouldShowRequestPermissionRationale` plus [priorDenials] tell Denied from Blocked.
 */
@Composable
fun rememberMediaAccessRequest(
    priorDenials: () -> Int,
    onResult: (AccessOutcome) -> Unit,
): MediaAccessRequest {
    val context = LocalContext.current
    val currentPriorDenials by rememberUpdatedState(priorDenials)
    val currentOnResult by rememberUpdatedState(onResult)
    val sdk = Build.VERSION.SDK_INT
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            granted ->
            val level = accessLevelFrom(granted, sdk)
            val gate =
                if (sdk >= 33) READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
            val rationale =
                context.findActivity()?.shouldShowRequestPermissionRationale(gate) ?: false
            currentOnResult(classifyPermissionResult(level, currentPriorDenials(), rationale))
        }
    return remember(launcher, sdk) { MediaAccessRequest(launcher, mediaPermissionsFor(sdk)) }
}

/** Opens this app's page in Android settings (the Blocked panel's "Open Settings"). */
fun openAppSettings(context: Context) {
    val intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        )
    if (context.findActivity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
