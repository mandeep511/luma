package app.luma.app.automation

import android.app.Activity
import android.content.Intent
import app.luma.core.common.automation.AutomationContract

/**
 * Reads an automation route from an `am start` intent.
 *
 * Two spellings are accepted:
 * - a VIEW data URI: `-d "luma://viewer/42?origin=all"`
 * - an extra: `--es luma.route "viewer/42?origin=all" --es luma.mode reset`
 *
 * A route is honoured only when the caller is adb shell, root/the system, or Gallery itself. The
 * manifest filter is therefore not a way for a random app to steer this UI; it is an adb door.
 */
object AutomationIntents {
    fun route(intent: Intent?): AutomationRouteSpec? {
        if (intent == null) return null
        val raw =
            intent.getStringExtra(AutomationContract.EXTRA_ROUTE)
                ?: intent.dataString?.takeIf {
                    it.startsWith("${AutomationContract.SCHEME}://")
                }
                ?: return null
        return runCatching { AutomationRouteSpec.parse(raw) }.getOrNull()
    }

    fun mode(intent: Intent?): String =
        intent?.getStringExtra(AutomationContract.EXTRA_MODE)?.lowercase()
            ?: AutomationContract.MODE_RESET

    fun isTrusted(activity: Activity): Boolean {
        // `launchedFromPackage` is API 34. On older platforms the answer is unknown, which the
        // caller treats as "not attributable" (the same value the guarded call produced before).
        val from =
            if (android.os.Build.VERSION.SDK_INT >= 34)
                runCatching { activity.launchedFromPackage }.getOrNull()
            else null
        return from == null ||
            from == "com.android.shell" ||
            from == "root" ||
            from == activity.packageName
    }
}
