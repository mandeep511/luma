package app.luma.app.settings

import android.content.Context
import app.luma.app.LumaApplication
import app.luma.app.ai.SearchSetupCoordinator
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/**
 * Exposes the application-owned [SearchSetupCoordinator] to the Settings factory. The coordinator
 * is created lazily by [LumaApplication]; the graph only proves it is available, so no startup work
 * is added.
 */
@BindingContainer
@ContributesTo(AppScope::class)
object AppSettingsBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun provideSearchSetup(context: Context): SearchSetupCoordinator =
        (context as LumaApplication).searchSetup
}
