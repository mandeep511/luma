package app.luma.app.settings

import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.PackFile
import app.luma.feature.settings.ai.ModelPackSpec

/**
 * Catalog -> Settings rows. The inventory is [ModelCatalog.packs], never a hand-written list, so a
 * new text or objects pack appears without another UI change. Friendly names are presentation only;
 * bytes, license and publish state come from the pinned catalog entries.
 */
internal fun catalogSpecs(packs: List<ModelPack> = ModelCatalog.packs): List<ModelPackSpec> =
    orderedPacks(packs).map { it.toSpec() }

internal fun orderedPacks(packs: List<ModelPack> = ModelCatalog.packs): List<ModelPack> =
    packs.sortedBy { pack ->
        val i = PACK_ORDER.indexOf(pack.id)
        if (i < 0) PACK_ORDER.size else i
    }

private fun ModelPack.toSpec(): ModelPackSpec {
    val pinned = files.filter { it.pinned }
    val unpublished = files.filter { !it.pinned }
    return ModelPackSpec(
        id = id,
        name = titleFor(id, displayName),
        role = ROLE_BY_PACK[id] ?: "Runs on this phone.",
        license = license,
        totalBytes = totalBytes,
        published = pinned.isNotEmpty(),
        unavailableNote = unpublishedNote(pinned.isNotEmpty(), unpublished),
    )
}

private fun titleFor(id: String, catalogName: String): String =
    TITLE_BY_PACK[id] ?: catalogName.replaceFirstChar { it.uppercaseChar() }

/** A note derived from the unpinned files, so it disappears when the runtime builder pins them. */
private fun unpublishedNote(hasPinned: Boolean, unpublished: List<PackFile>): String? {
    if (unpublished.isEmpty()) return null
    if (!hasPinned) return "No published file yet."
    val labels = unpublished.mapNotNull { artifactLabel(it.name) }.distinct()
    val subject = if (labels.isEmpty()) "Some files" else labels.joinToString(" and ")
    return "Not published yet: $subject. Everything else works without it."
}

private fun artifactLabel(name: String): String? {
    val n = name.lowercase()
    return when {
        "rfdetr" in n || "detr" in n || "yolo" in n -> "The object detector"
        "ocr" in n -> "Text reading"
        "face" in n || "arcface" in n -> "Face tools"
        "edgetam" in n || "birefnet" in n || "interactive_segmentation" in n -> "Cutouts"
        else -> null
    }
}

private val PACK_ORDER = listOf("search", "objects", "people", "text", "ocr", "editing")

private val TITLE_BY_PACK =
    mapOf(
        "search" to "Search and objects",
        "objects" to "Objects",
        "people" to "People and faces",
        "text" to "Text in photos",
        "ocr" to "Text in photos",
        "editing" to "Editing",
    )

private val ROLE_BY_PACK =
    mapOf(
        "search" to "Finds photos by what they show, and things in them",
        "objects" to "Finds things in your photos",
        "people" to "Groups faces and recognises people you name",
        "text" to "Finds photos by the words in them",
        "ocr" to "Finds photos by the words in them",
        "editing" to "Cutouts and subject masks for editing",
    )
