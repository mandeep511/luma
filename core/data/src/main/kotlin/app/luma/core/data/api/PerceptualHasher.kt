package app.luma.core.data.api

/** A tiny perceptual identity for one decoded thumbnail: 64-bit dHash + cheap sharpness. */
data class PerceptualHash(val value: Long, val sharpness: Float)

/**
 * Cheap thumbnail hashing for the similar-shots provider when no stored image vector exists.
 * Implementations decode a small thumbnail off the main thread; tests inject a deterministic fake.
 */
fun interface PerceptualHasher {
    suspend fun hash(uri: String, video: Boolean): PerceptualHash?
}
