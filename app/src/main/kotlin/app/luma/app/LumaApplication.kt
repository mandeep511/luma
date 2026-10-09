package app.luma.app

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import app.luma.app.di.AppGraph
import app.luma.core.common.LumaTrace
import app.luma.core.common.traceSection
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
        LumaTrace.install(AndroidTracer)
        DebugHooks.onApplicationCreate(this)
        graph =
            traceSection("Luma.createGraph") { createGraphFactory<AppGraph.Factory>().create(this) }
        registerComponentCallbacks(
            object : ComponentCallbacks2 {
                // Drop prefetch, then shrink the thumbnail cache (pipeline contract).
                override fun onTrimMemory(level: Int) = graph.thumbnailPipeline.onTrimMemory(level)

                override fun onConfigurationChanged(newConfig: Configuration) = Unit

                @Deprecated("Superseded by onTrimMemory")
                override fun onLowMemory() =
                    graph.thumbnailPipeline.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
            }
        )
    }
}
