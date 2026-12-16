package app.luma.feature.editor.video

import kotlinx.serialization.Serializable

/** Every cut is expressed against the original file. Splits copy metadata only. */
@Serializable
data class ReelClip(
    val uri: String,
    val name: String,
    val durationMs: Long,
    val hasAudio: Boolean,
    val startMs: Long = 0,
    val endMs: Long = durationMs,
) {
    init {
        require(uri.isNotBlank() && durationMs in 200..Long.MAX_VALUE / 12000)
        require(startMs >= 0 && endMs <= durationMs && endMs - startMs >= 200)
    }
}

@Serializable
data class ReelMusic(
    val uri: String,
    val name: String,
    val level: Int = 25,
    val durationMs: Long,
    val loop: Boolean = true,
) {
    init {
        require(uri.isNotBlank() && level in 1..100 && durationMs in 200..Long.MAX_VALUE / 1000)
    }
}

@Serializable
data class Reel(
    val clips: List<ReelClip> = emptyList(),
    val primaryIndex: Int = 0,
    val music: ReelMusic? = null,
    val dip: Boolean = false,
) {
    init {
        require(clips.size <= 11 && primaryIndex in 0..clips.size)
    }

    val active: Boolean
        get() = clips.isNotEmpty() || music != null

    val extraMs: Long
        get() = clips.sumOf { it.endMs - it.startMs }

    fun clipAudio(primaryHasSound: Boolean, muted: Boolean) =
        !muted && (primaryHasSound || clips.any { it.hasAudio })

    fun move(from: Int, to: Int): Reel {
        if (from == to || from !in 0..clips.size || to !in 0..clips.size) return this
        val order = clips.toMutableList<ReelClip?>()
        order.add(primaryIndex, null)
        order.add(to, order.removeAt(from))
        return copy(clips = order.filterNotNull(), primaryIndex = order.indexOf(null))
    }

    fun remove(index: Int): Reel {
        if (index == primaryIndex || index !in 0..clips.size) return this
        val next = clips.toMutableList()
        next.removeAt(if (index < primaryIndex) index else index - 1)
        return copy(
            clips = next,
            primaryIndex = if (index < primaryIndex) primaryIndex - 1 else primaryIndex,
            dip = dip && next.isNotEmpty(),
        )
    }
}
