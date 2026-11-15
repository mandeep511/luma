package app.luma.core.data.memories

import app.luma.core.data.api.PerceptualHash
import app.luma.core.data.api.PerceptualHasher
import app.luma.core.database.dao.MemoriesDao
import app.luma.core.database.dao.MemoryMediaRow
import app.luma.core.database.dao.SearchDao
import app.luma.core.model.MemoryTitleSource
import app.luma.core.model.MemoryType
import app.luma.core.model.MemoryWindowKind
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Similar shots are **temporal bursts only**: frames captured seconds apart. Visual agreement then
 * separates a burst from unrelated rapid shots. A stored image vector is preferred; a 64-bit pHash
 * over a small decoded thumbnail is the fallback. Semantic neighbours are never consulted here, so
 * two lookalike scenes from different days never merge.
 */
internal class SimilarShotsProvider(
    private val dao: MemoriesDao,
    private val vectors: SearchDao,
    private val hasher: PerceptualHasher,
) {
    private val hashes = HashMap<Long, PerceptualHash?>()
    private var vectorModel: String? = null

    suspend fun candidates(today: LocalDate): List<Candidate> {
        hashes.clear()
        vectorModel = vectors.activeSpace("image")?.model
        val endDay = MemoryWindows.dayOf(today)
        val startDay = MemoryWindows.dayOf(today.minusDays(SCAN_DAYS.toLong()))
        val rows = dao.burstMedia(startDay, endDay, BURST_LIMIT)
        if (rows.size < 2) return emptyList()

        val out = ArrayList<Candidate>(8)
        var group = ArrayList<MemoryMediaRow>()
        var last: MemoryMediaRow? = null
        for (row in rows) {
            val startsNew =
                last == null ||
                    row.dayTaken != last.dayTaken ||
                    row.sortTakenMillis - last.sortTakenMillis > BURST_GAP_MS ||
                    group.size >= MAX_FRAMES
            if (startsNew) {
                addGroup(group, out)
                group = ArrayList()
            }
            group += row
            last = row
        }
        addGroup(group, out)
        return out
    }

    private suspend fun addGroup(rows: List<MemoryMediaRow>, out: MutableList<Candidate>) {
        if (rows.size < 2 || out.size >= MAX_STORIES) return
        val anchor = rows.minWithOrNull(frameOrder) ?: return
        val kept = ArrayList<MemoryMediaRow>(rows.size)
        for (row in rows) {
            if (row.mediaId == anchor.mediaId || similar(anchor, row)) kept += row
        }
        if (kept.size < 2) return
        kept.sortBy { it.sortTakenMillis }
        val day = kept.first().dayTaken
        val id = "similar:$day:${kept.minOf { it.mediaId }}"
        val cover = bestShot(kept)
        out +=
            Candidate(
                id = id,
                type = MemoryType.SimilarShots,
                windowKind = MemoryWindowKind.Moment,
                windowStartDay = day,
                windowEndDay = day,
                anchorYear = null,
                title = "Similar shots",
                titleSource = MemoryTitleSource.Fallback,
                subtitle =
                    "${MemoryWindows.shortDate(day)} · ${kept.size} " +
                        if (kept.size == 1) "item" else "items",
                ranking = 650 + kept.size * 20,
                approximateDate = false,
                items = kept.map(::toItem),
                eventKey = id,
                coverId = cover,
            )
    }

    private suspend fun similar(a: MemoryMediaRow, b: MemoryMediaRow): Boolean {
        val va = vectorBits(a.mediaId)
        val vb = vectorBits(b.mediaId)
        if (va != null && vb != null) {
            return hamming(va, vb) <= VECTOR_MAX_HAMMING
        }
        val ha = hashOf(a.mediaId, a.uri) ?: return false
        val hb = hashOf(b.mediaId, b.uri) ?: return false
        return java.lang.Long.bitCount(ha.value xor hb.value) <= PHASH_MAX_HAMMING
    }

    private suspend fun bestShot(rows: List<MemoryMediaRow>): Long? {
        var best = rows.firstOrNull() ?: return null
        var bestSharpness = hashOf(best.mediaId, best.uri)?.sharpness ?: -1f
        for (row in rows.drop(1)) {
            val sharpness = hashOf(row.mediaId, row.uri)?.sharpness ?: -1f
            val better =
                when {
                    sharpness > bestSharpness -> true
                    sharpness < bestSharpness -> false
                    else -> frameOrder.compare(row, best) < 0
                }
            if (better) {
                best = row
                bestSharpness = sharpness
            }
        }
        return best.mediaId
    }

    private suspend fun hashOf(mediaId: Long, uri: String): PerceptualHash? {
        if (hashes.containsKey(mediaId)) return hashes[mediaId]
        val hash = hasher.hash(uri, video = false)
        hashes[mediaId] = hash
        return hash
    }

    private suspend fun vectorBits(mediaId: Long): ByteArray? {
        val model = vectorModel ?: return null
        val row = vectors.vectorOf(mediaId, model) ?: return null
        if (row.bits.size < WORDS * 8) return null
        // Only a current identity vector may prove similarity; a changed file is not its old self.
        if (vectors.currentImageSequence(model, mediaId) != row.seq) return null
        return row.bits
    }

    private fun hamming(a: ByteArray, b: ByteArray): Int {
        if (a.size < WORDS * 8 || b.size < WORDS * 8) return Int.MAX_VALUE
        val ba = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        var distance = 0
        for (i in 0 until WORDS) {
            distance += java.lang.Long.bitCount(ba.getLong(i * 8) xor bb.getLong(i * 8))
        }
        return distance
    }

    private fun toItem(row: MemoryMediaRow): CandidateItem =
        CandidateItem(
            mediaId = row.mediaId,
            uri = row.uri,
            kind = row.kind,
            durationMillis = row.durationMillis ?: 0,
            revision = row.revision,
            orientationDegrees = row.orientationDegrees,
            sortTakenMillis = row.sortTakenMillis,
            dayTaken = row.dayTaken,
            widthPx = row.widthPx,
            heightPx = row.heightPx,
            favorite = row.favorite,
        )

    private val frameOrder: Comparator<MemoryMediaRow> =
        compareByDescending<MemoryMediaRow> { it.favorite }
            .thenByDescending { it.widthPx.toLong() * it.heightPx.toLong() }
            .thenByDescending { it.sortTakenMillis }
            .thenBy { it.mediaId }

    private companion object {
        const val SCAN_DAYS = 365
        const val BURST_LIMIT = 1_200
        const val MAX_FRAMES = 8
        const val MAX_STORIES = 8
        const val WORDS = 4
        const val VECTOR_MAX_HAMMING = 72
        const val PHASH_MAX_HAMMING = 12
        val BURST_GAP_MS: Long = TimeUnit.SECONDS.toMillis(4)
    }
}
