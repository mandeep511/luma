package app.luma.app.automation

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import app.luma.app.LumaApplication
import app.luma.core.common.automation.AutomationContract
import app.luma.core.common.automation.AutomationEventLog

/**
 * The one transport for agent commands: `adb shell content call`.
 *
 * Why a ContentProvider: `call` is synchronous and returns a `Bundle`, so an agent gets a typed
 * answer instead of tailing logcat. The provider holds no state of its own; [AutomationRuntime]
 * owns the queue and the snapshot.
 *
 * Access: exported (adb's shell process must be able to reach it) but every call is checked against
 * the caller UID in [AutomationRuntime.handle]. A normal app on the device is rejected; only adb
 * shell, root, or Gallery itself may drive the UI. No read/write surface is exposed: this provider
 * cannot query the photo catalog or mutate media.
 */
class AutomationProvider : ContentProvider() {
    override fun onCreate(): Boolean {
        val app = context?.applicationContext as? LumaApplication ?: return true
        // Providers can be installed before Application.onCreate finishes wiring the graph; the
        // graph is attached again by LumaApplication and by MainActivity. Never crash the process
        // for a diagnostic surface.
        val graph = runCatching { app.graph }.getOrNull()
        AutomationRuntime.attachApplication(app, graph)
        Log.i(AutomationEventLog.TAG, "automation provider ready at ${app.packageName}${AutomationContract.AUTHORITY_SUFFIX}")
        return true
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle =
        AutomationRuntime.handle(method, arg)

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0
}
