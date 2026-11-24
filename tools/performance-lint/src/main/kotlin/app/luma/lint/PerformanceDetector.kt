package app.luma.lint

import com.android.tools.lint.detector.api.Category
import com.android.tools.lint.detector.api.Detector
import com.android.tools.lint.detector.api.Implementation
import com.android.tools.lint.detector.api.Issue
import com.android.tools.lint.detector.api.JavaContext
import com.android.tools.lint.detector.api.Scope
import com.android.tools.lint.detector.api.Severity
import com.android.tools.lint.detector.api.SourceCodeScanner
import com.intellij.psi.PsiMethod
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.uast.UCallExpression
import org.jetbrains.uast.ULambdaExpression
import org.jetbrains.uast.ULiteralExpression
import org.jetbrains.uast.UMethod

class PerformanceDetector : Detector(), SourceCodeScanner {
    override fun getApplicableMethodNames() =
        listOf(
            "items",
            "itemsIndexed",
            "allowMainThreadQueries",
            "runBlocking",
            "sleep",
            "decodeBitmap",
            "decodeDrawable",
            "createBitmap",
            "createScaledBitmap",
            "getFrameAtTime",
            "getFrameAtIndex",
            "extractMetadata",
            "setDataSource",
        ) + bitmapDecodeMethods + resolverMethods

    override fun visitMethodCall(context: JavaContext, node: UCallExpression, method: PsiMethod) {
        if (context.isTestSource) return
        val owner = method.containingClass?.qualifiedName ?: return
        val pkg = owner.substringBeforeLast('.')
        when {
            method.name in lazyItemMethods && pkg in lazyPackages ->
                checkLazyItems(context, node, method)
            method.name == "allowMainThreadQueries" && owner in roomBuilders ->
                context.report(
                    ROOM_MAIN_THREAD,
                    node,
                    context.getNameLocation(node),
                    "Keep Room's main-thread guard enabled. Use suspend DAO calls or observable queries.",
                )
            isBlockingCall(method.name, pkg, owner) && runsDuringRender(node) ->
                context.report(
                    BLOCKING_RENDER,
                    node,
                    context.getNameLocation(node),
                    "Move decode, file or metadata work out of draw; render a bitmap or value prepared off the frame.",
                )
            isBlockingCall(method.name, pkg, owner) && runsDuringComposition(node) ->
                context.report(
                    BLOCKING_COMPOSITION,
                    node,
                    context.getNameLocation(node),
                    "Move this blocking call off the composition thread and render from observable state.",
                )
        }
    }

    private fun checkLazyItems(context: JavaContext, node: UCallExpression, method: PsiMethod) {
        // The compiled LazyGrid signature with a value-class span can lose its UAST argument
        // mapping. Kotlin source still has the exact names for explicitly named arguments.
        val named =
            (node.sourcePsi as? KtCallExpression)
                ?.valueArguments
                .orEmpty()
                .mapNotNull { argument ->
                    val name =
                        argument.getArgumentName()?.asName?.asString() ?: return@mapNotNull null
                    name to (argument.getArgumentExpression()?.text != "null")
                }
                .toMap()
        val required = listOf("key", "contentType")
        val arguments =
            if (required.all { it in named }) emptyMap()
            else context.evaluator.computeArgumentMapping(node, method)
        val missing = required.filterNot { name ->
            named[name]
                ?: arguments.any { (argument, parameter) ->
                    parameter.name == name &&
                        !(argument is ULiteralExpression && argument.value == null)
                }
        }
        if (missing.isEmpty()) return
        context.report(
            LAZY_ITEM_REUSE,
            node,
            context.getNameLocation(node),
            "Supply ${missing.joinToString(" and ")} for repeated lazy items using stable item identity and reusable row types.",
        )
    }

    private fun runsDuringComposition(node: UCallExpression): Boolean {
        for (parent in generateSequence(node.uastParent) { it.uastParent }) {
            when (parent) {
                is UMethod -> return parent.findAnnotation(COMPOSABLE) != null
                is ULambdaExpression -> {
                    // remember executes its calculation inline during composition. Stop at
                    // other lambdas because callbacks and effects may run on another thread.
                    val call = parent.uastParent as? UCallExpression ?: return false
                    val owner = call.resolve()?.containingClass?.qualifiedName ?: return false
                    if (
                        call.methodName != "remember" ||
                            owner.substringBeforeLast('.') != "androidx.compose.runtime"
                    ) {
                        return false
                    }
                }
            }
        }
        return false
    }

    /**
     * True when [node] is inside a lambda that Compose runs to draw a frame. Only known Compose
     * draw APIs count, so a callback with a colliding name never becomes a false positive.
     */
    private fun runsDuringRender(node: UCallExpression): Boolean {
        for (parent in generateSequence(node.uastParent) { it.uastParent }) {
            if (parent is UMethod) return false
            val lambda = parent as? ULambdaExpression ?: continue
            val call = lambda.uastParent as? UCallExpression ?: continue
            val owner = call.resolve()?.containingClass?.qualifiedName ?: continue
            if (call.methodName in renderLambdaMethods && isComposeDrawOwner(owner)) return true
        }
        return false
    }

    private fun isComposeDrawOwner(owner: String): Boolean =
        owner.startsWith("androidx.compose.ui.") ||
            owner.startsWith("androidx.compose.foundation.") ||
            owner.startsWith("androidx.compose.material")

    private fun isBlockingCall(name: String, pkg: String, owner: String): Boolean =
        when {
            owner == "java.lang.Thread" -> name == "sleep"
            owner == "android.graphics.BitmapFactory" -> name in bitmapDecodeMethods
            owner == "android.graphics.ImageDecoder" -> name in imageDecoderMethods
            owner == "android.graphics.Bitmap" -> name in bitmapCreateMethods
            owner == "android.media.MediaMetadataRetriever" -> name in metadataRetrieverMethods
            owner == "android.content.ContentResolver" -> name in resolverMethods
            pkg == "kotlinx.coroutines" -> name == "runBlocking"
            else -> false
        }

    companion object {
        internal val issues
            get() = listOf(LAZY_ITEM_REUSE, ROOM_MAIN_THREAD, BLOCKING_COMPOSITION, BLOCKING_RENDER)

        private const val COMPOSABLE = "androidx.compose.runtime.Composable"
        private val lazyItemMethods = setOf("items", "itemsIndexed")
        private val lazyPackages =
            setOf(
                "androidx.compose.foundation.lazy",
                "androidx.compose.foundation.lazy.grid",
                "androidx.compose.foundation.lazy.staggeredgrid",
            )
        private val roomBuilders =
            setOf("androidx.room.RoomDatabase.Builder", "androidx.room3.RoomDatabase.Builder")
        private val renderLambdaMethods =
            setOf(
                "Canvas",
                "drawBehind",
                "drawWithContent",
                "drawWithCache",
                "onDrawBehind",
                "onDrawWithContent",
            )
        private val imageDecoderMethods = setOf("decodeBitmap", "decodeDrawable")
        private val bitmapCreateMethods = setOf("createBitmap", "createScaledBitmap")
        private val metadataRetrieverMethods =
            setOf("getFrameAtTime", "getFrameAtIndex", "extractMetadata", "setDataSource")
        private val bitmapDecodeMethods =
            setOf(
                "decodeFile",
                "decodeFileDescriptor",
                "decodeStream",
                "decodeByteArray",
                "decodeResource",
            )
        private val resolverMethods =
            setOf("query", "loadThumbnail", "openInputStream", "openFileDescriptor")
        private val implementation =
            Implementation(PerformanceDetector::class.java, Scope.JAVA_FILE_SCOPE)

        private val LAZY_ITEM_REUSE =
            issue(
                "LumaLazyItemReuse",
                "Lazy items need stable keys and content types",
                "Stable keys preserve item identity when data moves. Content types let Compose reuse compatible item compositions.",
            )
        private val ROOM_MAIN_THREAD =
            issue(
                "LumaRoomMainThread",
                "Keep Room queries off the main thread",
                "Disabling Room's main-thread guard permits synchronous database access during input and rendering.",
            )
        private val BLOCKING_COMPOSITION =
            issue(
                "LumaBlockingComposition",
                "Blocking work during composition",
                "Synchronous waits, bitmap decoding and content-provider access can delay the first frame and repeat during recomposition.",
            )
        private val BLOCKING_RENDER =
            issue(
                "LumaBlockingRender",
                "Blocking work during drawing",
                "Decoding, metadata extraction and provider reads inside a draw lambda run on the frame that needs pixels and repeat on every redraw.",
            )

        private fun issue(id: String, description: String, explanation: String): Issue =
            Issue.create(
                id,
                description,
                explanation,
                Category.PERFORMANCE,
                7,
                Severity.ERROR,
                implementation,
            )
    }
}
