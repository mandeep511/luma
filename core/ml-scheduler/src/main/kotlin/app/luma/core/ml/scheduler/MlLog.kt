package app.luma.core.ml.scheduler

/**
 * Diagnostics sink for the pure-JVM scheduler. The Android host installs it once (`MlHost`), so
 * scheduling decisions and stream failures are visible in logcat without coupling this module to
 * Android. A missing sink is fine: tests stay silent.
 */
public object MlLog {
    @Volatile public var sink: ((level: Char, message: String, error: Throwable?) -> Unit)? = null

    public fun info(message: String) {
        sink?.invoke('I', message, null)
    }

    public fun error(message: String, error: Throwable?) {
        sink?.invoke('E', message, error)
    }
}
