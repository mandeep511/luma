package app.luma.core.imageloading

/**
 * Byte budgets for the decoded-thumbnail memory LRU and the on-disk thumbnail cache, plus decode
 * concurrency. Starting points from docs/research/android-performance.md; ratify against measured
 * total PSS (Java + native + GPU) on named devices before changing.
 */
data class CacheBudgets(
    val memoryCacheBytes: Long,
    val diskCacheBytes: Long,
    val maxConcurrentThumbnailDecodes: Int,
) {
    companion object {
        private const val MIB = 1024L * 1024L

        /** [memoryClassMb] is `ActivityManager.memoryClass`; [isLowRam] is `isLowRamDevice`. */
        fun forDevice(memoryClassMb: Int, isLowRam: Boolean): CacheBudgets =
            when {
                isLowRam || memoryClassMb <= 192 -> CacheBudgets(24 * MIB, 256 * MIB, 2)
                memoryClassMb <= 384 -> CacheBudgets(40 * MIB, 384 * MIB, 3)
                else -> CacheBudgets(64 * MIB, 512 * MIB, 4)
            }
    }
}
