package app.luma.core.ml.models.backend

import com.google.ai.edge.litert.Environment

/** Keep accelerator plugin registration alive across model eviction for this ML process. */
internal object ProcessLiteRtEnvironment {
    val instance: Environment by lazy {
        Environment.create().also {
            android.util.Log.i(
                "LumaBackend",
                "process LiteRT environment accelerators=${it.getAvailableAccelerators()}",
            )
        }
    }

    fun <T> retainWhileCreating(create: () -> T): T {
        instance
        return create()
    }
}
