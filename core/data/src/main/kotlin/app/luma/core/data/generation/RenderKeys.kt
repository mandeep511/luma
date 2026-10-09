package app.luma.core.data.generation

import app.luma.core.model.ApiFormat
import app.luma.core.model.GenInput
import app.luma.core.model.GenerationRequest
import app.luma.core.model.ModelId
import app.luma.core.model.RenderKey
import java.security.MessageDigest

/**
 * Cache key of a render (generation-providers.md section 2.4, section 2.8 "Cache and redo"):
 * `H(feature, format + host, model, promptTemplateVersion, prompt, inputs (+ revisions),
 * includeReference, size, count, seed)`.
 *
 * Inputs keep their order (order is meaning: Person first, then garments in outfit order). A cutout
 * contributes its file key and mask revision; the reference contributes id and revision, so
 * changing the reference changes the key and never rewrites an older render. A deliberate retry
 * passes a new seed, which bypasses the cache.
 */
object RenderKeys {
    /** Bump when prompt templates change meaningfully (old renders stay valid, keys differ). */
    const val PROMPT_TEMPLATE_VERSION: Int = 1

    fun of(
        request: GenerationRequest,
        format: ApiFormat,
        host: String,
        model: ModelId,
        maxEdge: Int,
    ): RenderKey {
        val sb = StringBuilder(256)
        sb.append("v").append(PROMPT_TEMPLATE_VERSION).append('|')
        sb.append(request.feature.name).append('|')
        sb.append(format.name).append('|').append(host.lowercase()).append('|')
        sb.append(model.value).append('|')
        sb.append(request.size.widthPx).append('x').append(request.size.heightPx).append('|')
        sb.append("n").append(request.count).append('|')
        sb.append("seed=").append(request.seed ?: "none").append('|')
        sb.append("edge=").append(maxEdge).append('|')
        sb.append("ref=").append(request.includesReference).append('|')
        for (input in request.inputs) {
            when (input) {
                is GenInput.GarmentCutout ->
                    sb.append("g:")
                        .append(input.item.value)
                        .append(':')
                        .append(input.cutout.key)
                        .append(':')
                        .append(input.cutout.revision)
                is GenInput.Reference ->
                    sb.append("r:").append(input.reference.value).append(':').append(input.revision)
            }
            sb.append(';')
        }
        sb.append('|').append(request.prompt)
        return RenderKey(sha256Hex(sb.toString()))
    }

    internal fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray())
        val hex = CharArray(digest.size * 2)
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            hex[i * 2] = HEX[v ushr 4]
            hex[i * 2 + 1] = HEX[v and 0x0F]
        }
        return String(hex)
    }

    private val HEX = "0123456789abcdef".toCharArray()
}
