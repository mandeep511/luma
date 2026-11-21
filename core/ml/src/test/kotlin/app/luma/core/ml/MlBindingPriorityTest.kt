package app.luma.core.ml.client

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MlBindingPriorityTest {
    @Test
    fun boundInferenceInheritsTheWorkersOrForegroundServicesImportance() {
        var flags = 0
        val context =
            object : ContextWrapper(RuntimeEnvironment.getApplication()) {
                override fun bindService(
                    intent: Intent,
                    connection: ServiceConnection,
                    bindFlags: Int,
                ): Boolean {
                    flags = bindFlags
                    return false
                }
            }
        MlClient(context, AssetRefResolver.None).connect()
        assertEquals(Context.BIND_AUTO_CREATE, flags and Context.BIND_AUTO_CREATE)
        assertEquals(
            "The ML process must inherit its work host's CPU priority",
            0,
            flags and (Context.BIND_NOT_FOREGROUND or Context.BIND_WAIVE_PRIORITY),
        )
    }
}
