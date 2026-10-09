package app.luma.app.di

import android.content.Context
import app.luma.core.data.LibrarySync
import app.luma.core.imageloading.ThumbnailPipeline
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metrox.viewmodel.ViewModelGraph

/**
 * Root graph. Modules contribute bindings with `@ContributesTo` / `@ContributesBinding` /
 * `@ContributesIntoMap(AppScope::class)`; Metro merges them at compile time, so a missing binding
 * fails the build instead of crashing at runtime.
 */
@DependencyGraph(AppScope::class)
interface AppGraph : ViewModelGraph {
    val librarySync: LibrarySync

    val thumbnailPipeline: ThumbnailPipeline

    @DependencyGraph.Factory
    fun interface Factory {
        /** [context] is the Application context. */
        fun create(@Provides context: Context): AppGraph
    }
}
