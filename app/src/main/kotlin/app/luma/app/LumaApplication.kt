package app.luma.app

import android.app.Application
import app.luma.app.di.AppGraph
import dev.zacsweers.metro.createGraphFactory

class LumaApplication : Application() {
    /**
     * Process-wide DI graph. Construction only wires factories; every @SingleIn binding is created
     * on first use, so nothing heavy (database open, model load) happens at startup.
     */
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        DebugHooks.onApplicationCreate(this)
        graph =
            traceSection("Luma.createGraph") { createGraphFactory<AppGraph.Factory>().create(this) }
    }
}
