package app.luma.lint

import com.android.tools.lint.checks.infrastructure.LintDetectorTest
import com.android.tools.lint.client.api.IssueRegistry
import java.util.ServiceLoader
import org.junit.Assert.assertEquals
import org.junit.Test

class PerformanceDetectorTest : LintDetectorTest() {
    override fun getDetector() = PerformanceDetector()

    override fun getIssues() = PerformanceDetector.issues

    private val lazyList =
        kotlin(
                """
                package androidx.compose.foundation.lazy

                interface LazyListScope {
                    fun items(count: Int, key: ((Int) -> Any)? = null,
                              contentType: (Int) -> Any? = { null }, itemContent: (Int) -> Unit)
                }

                fun <T> LazyListScope.items(items: List<T>, key: ((T) -> Any)? = null,
                                           contentType: (T) -> Any? = { null },
                                           itemContent: (T) -> Unit) = Unit
                """
            )
            .indented()

    private val composable =
        kotlin(
                """
                package androidx.compose.runtime

                annotation class Composable
                @Composable fun <T> remember(calculation: () -> T): T = calculation()
                """
            )
            .indented()

    private val room =
        kotlin(
                """
                package androidx.room3

                abstract class RoomDatabase {
                    class Builder {
                        fun allowMainThreadQueries(): Builder = this
                    }
                }
                """
            )
            .indented()

    @Test
    fun testLintCanLoadTheGalleryRegistry() {
        val registry =
            ServiceLoader.load(IssueRegistry::class.java)
                .filterIsInstance<PerformanceIssueRegistry>()
                .single()
        assertEquals(PerformanceDetector.issues.map { it.id }, registry.issues.map { it.id })
    }

    @Test
    fun testRequiresStableKeysAndContentTypesOnComposeRepeatedItems() {
        lint()
            .allowMissingSdk()
            .files(
                lazyList,
                kotlin(
                        """
                        package gallery
                        import androidx.compose.foundation.lazy.LazyListScope
                        import androidx.compose.foundation.lazy.items as rows

                        fun LazyListScope.feed(ids: List<String>) {
                            items(ids.size) { }
                            rows(ids, key = { it }) { }
                            items(ids.size, key = null, contentType = { "row" }) { }
                            rows(ids, { it }, { "row" }) { }
                        }

                        fun items(count: Int, row: (Int) -> Unit) = Unit
                        fun unrelated() { items(3) { } }
                        """
                    )
                    .indented(),
            )
            .run()
            .expectErrorCount(3)
            .expectContains("[LumaLazyItemReuse]")
    }

    @Test
    fun testAcceptsNamedGridItemMetadataWithASpan() {
        lint()
            .allowMissingSdk()
            .files(
                kotlin(
                        """
                        package androidx.compose.foundation.lazy.grid

                        @JvmInline value class GridItemSpan(val packedValue: Int)

                        interface LazyGridScope {
                            fun items(count: Int,
                                      key: ((Int) -> Any)? = null,
                                      span: ((Int) -> GridItemSpan)? = null,
                                      contentType: (Int) -> Any? = { null },
                                      itemContent: (Int) -> Unit)
                        }
                        """
                    )
                    .indented(),
                kotlin(
                        """
                        package gallery
                        import androidx.compose.foundation.lazy.grid.GridItemSpan
                        import androidx.compose.foundation.lazy.grid.LazyGridScope

                        fun LazyGridScope.feed(ids: List<String>) {
                            val key = { index: Int -> ids[index] }
                            val type = { _: Int -> "tile" }
                            items(count = ids.size, key = key,
                                  span = { GridItemSpan(1) }, contentType = type) { }
                        }
                        """
                    )
                    .indented(),
            )
            .run()
            .expectClean()
    }

    @Test
    fun testBlocksRoomEscapeHatchAndSynchronousCompositionWork() {
        lint()
            .allowMissingSdk()
            .files(
                composable,
                room,
                kotlin(
                        """
                        package kotlinx.coroutines
                        fun <T> runBlocking(block: () -> T): T = block()
                        """
                    )
                    .indented(),
                kotlin(
                        """
                        package gallery
                        import androidx.compose.runtime.Composable
                        import androidx.compose.runtime.remember
                        import androidx.room3.RoomDatabase
                        import kotlinx.coroutines.runBlocking as blockThread

                        @Composable fun bad(builder: RoomDatabase.Builder) {
                            blockThread { 1 }
                            remember { Thread.sleep(50) }
                            builder.allowMainThreadQueries()
                        }

                        @Composable fun good(onClick: (() -> Unit) -> Unit) {
                            onClick { Thread.sleep(10) }
                            val fixture = NonRoomBuilder().allowMainThreadQueries()
                        }

                        class NonRoomBuilder { fun allowMainThreadQueries() = this }
                        """
                    )
                    .indented(),
            )
            .run()
            .expectErrorCount(3)
            .expectContains("[LumaBlockingComposition]")
            .expectContains("[LumaRoomMainThread]")
    }
}
