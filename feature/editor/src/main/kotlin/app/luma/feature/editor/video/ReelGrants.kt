package app.luma.feature.editor.video

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** SAF grants outlive this process. Own only grants first taken by the reel picker. */
internal object ReelGrants {
    private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private val active = AtomicInteger()
    private val cleaner = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun ledger(context: Context) =
        context.getSharedPreferences("reel-access", Context.MODE_PRIVATE)

    /** Called on IO before committing a selected clip. Serializes with the final cleanup scan. */
    @Synchronized
    fun acquire(context: Context, uri: Uri) {
        require(uri.scheme == "content")
        val resolver = context.contentResolver
        if (resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }) return
        resolver.takePersistableUriPermission(uri, READ)
        if (!ledger(context).edit().putBoolean(uri.toString(), true).commit()) {
            resolver.releasePersistableUriPermission(uri, READ)
            throw java.io.IOException("Could not retain reel access")
        }
        if (active.get() == 0) cleaner.launch { sweep(context.applicationContext) }
    }

    /** Keep Undo and Redo usable until the last editor owner is cleared, including rotation. */
    fun open(context: Context): AutoCloseable {
        val app = context.applicationContext
        active.incrementAndGet()
        return AutoCloseable {
            if (active.decrementAndGet() == 0) cleaner.launch { sweep(app) }
        }
    }

    @Synchronized
    private fun sweep(context: Context) {
        if (active.get() != 0) return
        val prefs = ledger(context)
        val unused = prefs.all.keys.toMutableSet()
        if (unused.isEmpty()) return
        val directory = File(context.filesDir, "editor/video")
        if (directory.exists()) {
            for (file in directory.listFiles() ?: return) {
                if (file.extension != "json") continue
                val reel =
                    runCatching { VideoDraftCodec.decode(file.readText()) }
                        .getOrNull()
                        ?.treatment
                        ?.reel ?: return
                reel.clips.forEach { unused.remove(it.uri) }
                reel.music?.let { unused.remove(it.uri) }
                if (unused.isEmpty() || active.get() != 0) return
            }
        }
        val edit = prefs.edit()
        for (uri in unused) {
            if (active.get() != 0) break
            try {
                context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), READ)
            } catch (_: SecurityException) {
                // Already revoked by the provider.
            }
            edit.remove(uri)
        }
        edit.apply()
    }
}
