package app.luma.core.data.ml

import app.luma.core.database.dao.MediaDao
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.client.AssetRefResolver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject

/**
 * Catalog-side hints that a file is a document/scan. The visual `texty` probe is a hint, not a
 * veto: a clean printed Aadhaar scan can fall below the screenshot/document cosine while still
 * being exactly the text OCR exists for. Tokens are deliberately specific; a generic `Pictures`
 * or `Camera` path never triggers OCR.
 */
internal object TextHints {
    private val WORDS = Regex("[^a-z0-9]+")
    private val HINTS =
        setOf(
            "scan",
            "aadhar",
            "aadhaar",
            "pan",
            "passport",
            "receipt",
            "invoice",
            "certificate",
            "document",
            "voter",
            "license",
            "licence",
            "statement",
            "bill",
            "cheque",
            "check",
            "bank",
            "form",
        )

    fun likelyText(displayName: String?, relativePath: String?): Boolean {
        val text = "${displayName.orEmpty()} ${relativePath.orEmpty()}".lowercase()
        return text.split(WORDS).any { token ->
            token.isNotEmpty() && HINTS.any { hint -> token == hint || token.startsWith(hint) }
        }
    }
}

/** Bounded catalog reads; inaccessible or hidden originals never reach the ML process. */
@Inject
@ContributesBinding(AppScope::class)
class CatalogAssetRefResolver(private val dao: MediaDao) : AssetRefResolver {
    override suspend fun resolve(ids: List<AssetId>): List<AssetRef> =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ids.chunked(256).flatMap { batch ->
                dao.byIds(batch.map { it.value })
                    .filter { it.accessible == 1 && it.hidden == 0 }
                    .map {
                        AssetRef(
                            AssetId(it.id),
                            it.uri,
                            it.revision,
                            it.sizeBytes,
                            it.dateModifiedMillis,
                            it.orientationDegrees,
                            it.mimeType,
                            null,
                            it.relativePath?.contains("Screenshots", ignoreCase = true) == true,
                            it.widthPx,
                            it.heightPx,
                            likelyText = TextHints.likelyText(it.displayName, it.relativePath),
                        )
                    }
            }
        }
}
