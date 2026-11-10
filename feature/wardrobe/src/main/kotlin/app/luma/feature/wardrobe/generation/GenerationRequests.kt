package app.luma.feature.wardrobe.generation

import androidx.compose.runtime.Immutable
import app.luma.core.model.GenCandidate
import app.luma.core.model.GenFeature
import app.luma.core.model.GenInput
import app.luma.core.model.GenSize
import app.luma.core.model.GenerationRequest
import app.luma.core.model.OutfitId
import app.luma.core.model.ProviderHealthState
import app.luma.core.model.ReferencePhoto
import app.luma.core.model.ReferenceSlot
import app.luma.core.model.WardrobeItem
import app.luma.feature.wardrobe.WardrobeFormat

/** What a preview is made of: a whole outfit, or one item (Studio on item detail). */
@Immutable
sealed interface GenSubject {
    val title: String
    val items: List<WardrobeItem>

    data class Outfit(
        val id: OutfitId?,
        override val title: String,
        override val items: List<WardrobeItem>,
    ) : GenSubject

    data class Item(val item: WardrobeItem) : GenSubject {
        override val title: String
            get() = item.name

        override val items: List<WardrobeItem>
            get() = listOf(item)
    }
}

/**
 * Builds requests for a subject (generation-providers.md section 2.8). Pure; unit-tested.
 *
 * Include on (and a usable reference): [GenFeature.OutfitOnYou], references first (full body, then
 * face close-up), then cutouts in outfit order. Include off: flat-lay (outfit) or ghost mannequin
 * (item), cutouts only. Original library photos are never inputs.
 */
object GenerationRequests {
    /** Prompt template version; part of the router's cache key. */
    const val TEMPLATE_VERSION = 1

    fun feature(subject: GenSubject, includeReference: Boolean): GenFeature =
        when {
            includeReference -> GenFeature.OutfitOnYou
            subject is GenSubject.Item -> GenFeature.GhostMannequin
            else -> GenFeature.FlatLay
        }

    /** "On you", "Flat-lay" or "Ghost mannequin": the result line under the switch. */
    fun resultLabel(subject: GenSubject, includeReference: Boolean): String =
        when (feature(subject, includeReference)) {
            GenFeature.OutfitOnYou -> "On you"
            GenFeature.GhostMannequin -> "Ghost mannequin"
            else -> "Flat-lay"
        }

    fun build(
        subject: GenSubject,
        references: List<ReferencePhoto>,
        includeReference: Boolean,
        seed: Long? = null,
    ): GenerationRequest {
        val include =
            includeReference && references.any { it.slot == ReferenceSlot.FullBody && !it.blocked }
        val inputs = buildList {
            if (include) {
                for (slot in listOf(ReferenceSlot.FullBody, ReferenceSlot.Face)) {
                    val p = references.firstOrNull { it.slot == slot && !it.blocked } ?: continue
                    add(GenInput.Reference(p.id, p.revision))
                }
            }
            for (item in subject.items) {
                val cutout = item.cover ?: continue
                add(GenInput.GarmentCutout(item.id, cutout))
            }
        }
        val feature = feature(subject, include)
        return GenerationRequest(
            feature = feature,
            prompt = prompt(feature, subject.items),
            inputs = inputs,
            size =
                if (feature == GenFeature.OutfitOnYou) GenSize(1024, 1280) else GenSize(1024, 1024),
            count = 1,
            seed = seed,
            outfitId = (subject as? GenSubject.Outfit)?.id,
        )
    }

    /**
     * Template prompt from the item names and categories the user sees. Never a person's name, a
     * caption, a place or any text from the user's photos.
     */
    fun prompt(feature: GenFeature, items: List<WardrobeItem>): String {
        val list =
            items.joinToString("; ") { "${it.name} (${WardrobeFormat.categoryOf(it).lowercase()})" }
        return when (feature) {
            GenFeature.OutfitOnYou ->
                "Dress the person in image 1 in the garments in the following images: $list. Keep " +
                    "the person's face, body shape, skin tone and hair unchanged. Keep each " +
                    "garment's colour, pattern and proportions. Neutral background. No text or logos added."
            GenFeature.GhostMannequin ->
                "Ghost mannequin product photo of this garment: $list. Reconstruct the hidden " +
                    "inside and back plausibly, keep colour, pattern and proportions. Plain light background."
            else ->
                "Flat-lay product photo of these garments arranged as one outfit: $list. Keep each " +
                    "garment's colour, pattern and proportions. Soft daylight, plain light background."
        }
    }

    /** Spec screen 19 upload summary, written from the current choices. */
    fun uploadSummary(
        cutouts: Int,
        includeReference: Boolean,
        providerName: String?,
        local: Boolean,
    ): String {
        val what = if (cutouts == 1) "This item cutout" else "These $cutouts item cutouts"
        return when {
            local -> "$what stay on this phone. Nothing is uploaded."
            includeReference ->
                "$what and your reference photo will be uploaded to ${providerName ?: "the provider"}. " +
                    "The rest of your library stays on your phone."
            else ->
                "Only ${what.replaceFirstChar { it.lowercase() }} will be uploaded. Your photo library stays on your phone."
        }
    }

    /**
     * Per-request indicator (generation-providers.md 4.7): "Sending 3 cutouts and your reference to
     * OpenRouter".
     */
    fun indicator(cutouts: Int, includeReference: Boolean, providerName: String): String {
        val c = WardrobeFormat.count(cutouts, "cutout")
        return if (includeReference) "Sending $c and your reference to $providerName"
        else "Sending $c to $providerName"
    }

    fun isLocal(c: GenCandidate): Boolean =
        c.disclosure.host == "localhost" || c.estimate.bytesUploaded == 0L

    fun isOffline(c: GenCandidate): Boolean = c.health?.state == ProviderHealthState.Offline
}
