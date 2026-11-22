package app.luma.core.data.search

import android.content.Context
import android.util.Log
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * A small, durable record of what Search actually did, so an intermittent empty result can be
 * diagnosed after the fact without reproducing it under a debugger.
 *
 * The file is private to the app (`files/search-doctor.log`), bounded to the most recent
 * [MAX_BYTES] and written on one background thread. Each line is `time key=value ...`; text is
 * quoted and truncated. Nothing here is uploaded and no image or vector is stored.
 *
 * Pull it with: `adb exec-out run-as app.luma.gallery.debug cat files/search-doctor.log`
 */
interface SearchDoctor {
    fun record(message: String)

    /** For tests and previews that should not touch the filesystem. */
    object None : SearchDoctor {
        override fun record(message: String) = Unit
    }
}

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class FileSearchDoctor(context: Context) : SearchDoctor {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "search-doctor").apply { isDaemon = true }
    }
    private val format = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    override fun record(message: String) {
        val line = "${format.format(Date())} ${message.take(MAX_LINE)}"
        Log.i(TAG, line)
        executor.execute { append(line) }
    }

    private fun append(line: String) {
        runCatching {
            val file = File(appContext.filesDir, FILE_NAME)
            file.appendText(line + "\n")
            if (file.length() > MAX_BYTES) {
                val kept = file.readLines().takeLast(KEEP_LINES)
                file.writeText(kept.joinToString("\n") + "\n")
            }
        }
    }

    private companion object {
        const val TAG = "LumaSearchDiag"
        const val FILE_NAME = "search-doctor.log"
        const val MAX_BYTES = 512_000L
        const val KEEP_LINES = 2_000
        const val MAX_LINE = 2_000
    }
}
