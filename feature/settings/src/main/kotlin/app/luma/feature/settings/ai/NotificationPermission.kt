package app.luma.feature.settings.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Gallery may post only when Android allows it and the app-level switch is on. */
internal fun notificationsAllowed(context: Context): Boolean =
    NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED)

/**
 * Asks `POST_NOTIFICATIONS` in context, never at first launch (design/notifications.md §2). The
 * callback always runs: `true` when progress notifications may be posted now, `false` when the user
 * declined or Android will not show the dialog again. Callers must continue their action either
 * way; notification permission never blocks indexing or a model download.
 */
@Composable
internal fun rememberNotificationPermission(): (onResult: (Boolean) -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val callback = pending
            pending = null
            callback?.invoke(granted && notificationsAllowed(context))
        }
    return remember(context, launcher) {
        { onResult ->
            when {
                notificationsAllowed(context) -> onResult(true)
                Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED -> {
                    pending = onResult
                    launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                // Permission is granted but Gallery notifications are switched off in Android.
                else -> onResult(false)
            }
        }
    }
}

/** Deep link to this app's notification page, used only as an explicit snackbar action. */
internal fun openAppNotificationSettings(context: Context) {
    val intent =
        if (Build.VERSION.SDK_INT >= 26)
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        else
            Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
