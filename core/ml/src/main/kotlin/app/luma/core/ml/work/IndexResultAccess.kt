package app.luma.core.ml.work

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** The main process may request catalog pages only when visible or hosting a bulk window. */
object IndexResultAccess {
    private val readable = MutableStateFlow(false)
    private var windows = 0
    @Volatile private var appVisible = false

    var visible: Boolean
        get() = appVisible
        @Synchronized
        set(value) {
            appVisible = value
            readable.value = value || windows > 0
        }

    val canReadIndexResults: Boolean
        get() = readable.value

    suspend fun awaitReadable() {
        readable.first { it }
    }

    @Synchronized
    fun openIndexResultWindow(): AutoCloseable {
        windows++
        readable.value = true
        var closed = false
        return AutoCloseable {
            synchronized(this) {
                if (!closed) {
                    closed = true
                    windows--
                    readable.value = appVisible || windows > 0
                }
            }
        }
    }
}
