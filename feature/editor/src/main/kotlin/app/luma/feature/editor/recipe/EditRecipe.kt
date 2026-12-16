package app.luma.feature.editor.recipe

import androidx.compose.runtime.Immutable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A crop rectangle in normalized *base* coordinates. Base space is the oriented source after the
 * quarter turns and the flip, so it is resolution independent: the same recipe drives the
 * screen-sized preview and the full-resolution export.
 *
 * [cx]/[w] are fractions of the base width, [cy]/[h] fractions of the base height. The rectangle is
 * rotated by the straighten angle about its centre (see [CropMath]).
 */
@Immutable
@Serializable
data class NormRect(val cx: Float, val cy: Float, val w: Float, val h: Float) {
    companion object {
        val Full = NormRect(0.5f, 0.5f, 1f, 1f)
    }
}

/**
 * Geometry nodes in their canonical order: orient (EXIF, applied by the decoder) -> quarter turns
 * -> horizontal flip -> straighten about the crop centre -> crop.
 */
@Immutable
@Serializable
data class Geometry(
    /** Clockwise quarter turns, 0..3. */
    val quarterTurns: Int = 0,
    val flipH: Boolean = false,
    /**
     * Degrees, positive turns the photo clockwise under the frame. Range ±[CropMath.MaxStraighten].
     */
    val straighten: Float = 0f,
    val crop: NormRect = NormRect.Full,
) {
    val isIdentity: Boolean
        get() = quarterTurns == 0 && !flipH && straighten == 0f && crop == NormRect.Full

    companion object {
        val Identity = Geometry()
    }
}

/** The adjustments the Adjust mode offers, grouped as the spec asks: light, colour and detail. */
enum class AdjustGroup(val label: String) {
    Light("Light"),
    Color("Colour"),
    Detail("Detail"),
    Mixer("Mixer"),
}

enum class AdjustParam(val label: String, val group: AdjustGroup) {
    Exposure("Exposure", AdjustGroup.Light),
    Contrast("Contrast", AdjustGroup.Light),
    Highlights("Highlights", AdjustGroup.Light),
    Shadows("Shadows", AdjustGroup.Light),
    Whites("Whites", AdjustGroup.Light),
    Blacks("Blacks", AdjustGroup.Light),
    Warmth("Warmth", AdjustGroup.Color),
    Tint("Tint", AdjustGroup.Color),
    Saturation("Saturation", AdjustGroup.Color),
    Vibrance("Vibrance", AdjustGroup.Color),
    Sharpness("Sharpness", AdjustGroup.Detail),
    Vignette("Vignette", AdjustGroup.Detail),
    CurveLow("Low curve", AdjustGroup.Light),
    CurveMid("Mid curve", AdjustGroup.Light),
    CurveHigh("High curve", AdjustGroup.Light),
    RedHue("Red hue", AdjustGroup.Mixer),
    RedSaturation("Red saturation", AdjustGroup.Mixer),
    RedLightness("Red lightness", AdjustGroup.Mixer),
    YellowHue("Yellow hue", AdjustGroup.Mixer),
    YellowSaturation("Yellow saturation", AdjustGroup.Mixer),
    YellowLightness("Yellow lightness", AdjustGroup.Mixer),
    GreenHue("Green hue", AdjustGroup.Mixer),
    GreenSaturation("Green saturation", AdjustGroup.Mixer),
    GreenLightness("Green lightness", AdjustGroup.Mixer),
    CyanHue("Cyan hue", AdjustGroup.Mixer),
    CyanSaturation("Cyan saturation", AdjustGroup.Mixer),
    CyanLightness("Cyan lightness", AdjustGroup.Mixer),
    BlueHue("Blue hue", AdjustGroup.Mixer),
    BlueSaturation("Blue saturation", AdjustGroup.Mixer),
    BlueLightness("Blue lightness", AdjustGroup.Mixer),
    MagentaHue("Magenta hue", AdjustGroup.Mixer),
    MagentaSaturation("Magenta saturation", AdjustGroup.Mixer),
    MagentaLightness("Magenta lightness", AdjustGroup.Mixer),
}

/**
 * Adjustment values, each -1..1 with 0 neutral (the UI shows -100..100). Stored as a fixed-size
 * array indexed by [AdjustParam.ordinal], wrapped so the class stays immutable.
 */
@Immutable
@Serializable(with = AdjustmentsSerializer::class)
class Adjustments private constructor(private val values: FloatArray) {
    operator fun get(param: AdjustParam): Float = values[param.ordinal]

    fun with(param: AdjustParam, value: Float): Adjustments {
        val copy = values.copyOf()
        copy[param.ordinal] = value.coerceIn(-1f, 1f)
        return Adjustments(copy)
    }

    val isNeutral: Boolean
        get() = values.all { it == 0f }

    /** Copies into [out] (size >= [AdjustParam] count) without allocating. */
    fun copyInto(out: FloatArray) {
        values.copyInto(out)
    }

    override fun equals(other: Any?): Boolean =
        other is Adjustments && values.contentEquals(other.values)

    override fun hashCode(): Int = values.contentHashCode()

    override fun toString(): String =
        AdjustParam.entries
            .filter { this[it] != 0f }
            .joinToString(prefix = "Adjustments(", postfix = ")") { "${it.name}=${this[it]}" }

    companion object {
        val Count = AdjustParam.entries.size
        val Neutral = Adjustments(FloatArray(Count))

        fun of(values: FloatArray): Adjustments {
            require(values.size == Count)
            return Adjustments(FloatArray(Count) { values[it].coerceIn(-1f, 1f) })
        }
    }
}

/**
 * A complete original-preserving edit. Never holds pixels. [markup] is drawn in list order (see
 * [MarkupNode] for its coordinate space and where it sits in the pipeline). The list is never
 * mutated after construction.
 */
@Immutable
@Serializable
data class EditRecipe(
    val geometry: Geometry = Geometry.Identity,
    val adjustments: Adjustments = Adjustments.Neutral,
    val markup: List<MarkupNode> = emptyList(),
) {
    val isIdentity: Boolean
        get() = geometry.isIdentity && adjustments.isNeutral && markup.isEmpty()

    companion object {
        val Identity = EditRecipe()
    }
}

/**
 * The persisted form: an ordered node graph (the shape docs/research/android-performance.md
 * describes). Neutral nodes are omitted. Unknown future node types fail closed (the decoder rejects
 * the whole document) so an older build never applies half of a newer recipe silently: see
 * [RecipeCodec.decode]. Markup nodes ([MarkupNode]) are part of this hierarchy and follow the
 * adjust nodes.
 */
@Serializable
sealed interface EditNode {
    @Serializable @SerialName("rotate") data class Rotate(val quarterTurns: Int) : EditNode

    @Serializable @SerialName("flip") data class Flip(val horizontal: Boolean = true) : EditNode

    @Serializable @SerialName("straighten") data class Straighten(val degrees: Float) : EditNode

    @Serializable @SerialName("crop") data class Crop(val rect: NormRect) : EditNode

    @Serializable
    @SerialName("adjust")
    data class Adjust(val param: AdjustParam, val value: Float) : EditNode
}

@Serializable
data class RecipeDocument(
    val schema: Int = SCHEMA,
    /** Source identity the geometry was authored against (revision, size, modified time). */
    val sourceFingerprint: String,
    val nodes: List<EditNode>,
) {
    companion object {
        const val SCHEMA = 1
    }
}

fun EditRecipe.toNodes(): List<EditNode> = buildList {
    val g = geometry
    if (g.quarterTurns != 0) add(EditNode.Rotate(g.quarterTurns))
    if (g.flipH) add(EditNode.Flip())
    if (g.straighten != 0f) add(EditNode.Straighten(g.straighten))
    if (g.crop != NormRect.Full) add(EditNode.Crop(g.crop))
    for (p in AdjustParam.entries) {
        val v = adjustments[p]
        if (v != 0f) add(EditNode.Adjust(p, v))
    }
    addAll(markup)
}

fun recipeOf(nodes: List<EditNode>): EditRecipe {
    var g = Geometry.Identity
    var a = Adjustments.Neutral
    val markup = ArrayList<MarkupNode>()
    for (n in nodes) {
        when (n) {
            is EditNode.Rotate -> g = g.copy(quarterTurns = Math.floorMod(n.quarterTurns, 4))
            is EditNode.Flip -> g = g.copy(flipH = n.horizontal)
            is EditNode.Straighten ->
                g =
                    g.copy(
                        straighten =
                            n.degrees.coerceIn(-CropMath.MaxStraighten, CropMath.MaxStraighten)
                    )
            is EditNode.Crop -> g = g.copy(crop = n.rect)
            is EditNode.Adjust -> a = a.with(n.param, n.value)
            is MarkupNode -> MarkupLimits.sanitize(n)?.let(markup::add)
        }
    }
    return EditRecipe(g, a, if (markup.isEmpty()) emptyList() else markup.toList())
}

object RecipeCodec {
    val json = Json {
        ignoreUnknownKeys = true
        classDiscriminator = "op"
        encodeDefaults = false
    }

    fun encode(recipe: EditRecipe, sourceFingerprint: String): String =
        json.encodeToString(
            RecipeDocument.serializer(),
            RecipeDocument(sourceFingerprint = sourceFingerprint, nodes = recipe.toNodes()),
        )

    /** Null when the text is not a recipe this build understands (newer schema, corrupt). */
    fun decode(text: String): Pair<EditRecipe, String>? = runCatching {
        val doc = json.decodeFromString(RecipeDocument.serializer(), text)
        if (doc.schema > RecipeDocument.SCHEMA) null
        else recipeOf(doc.nodes) to doc.sourceFingerprint
    }
        .getOrNull()
}
