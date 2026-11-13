package app.luma.feature.memories

import androidx.navigation3.runtime.NavKey
import app.luma.core.data.api.MemoriesRepository
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryNotification
import app.luma.core.model.MemoryType
import java.net.URI

/** A parsed `gallery://memories/...` link. Paths are the public contract in `page.md` §14. */
sealed interface MemoriesLink {
    data object Page : MemoriesLink

    data class Story(val storyId: String) : MemoriesLink

    data class Person(val personId: Long) : MemoriesLink
}

/**
 * What a link or notification tap actually opens after the policy gate. [Neutral] is the only
 * answer for suppressed, expired and missing content; it never carries a title, reason or name.
 */
sealed interface MemoriesLinkTarget {
    data object Page : MemoriesLinkTarget

    data class Story(val storyId: String) : MemoriesLinkTarget

    data class Person(val storyId: String) : MemoriesLinkTarget

    data object Neutral : MemoriesLinkTarget
}

/**
 * One parser and one resolver for every entrance: the manifest's `gallery://memories` filters, a
 * notification tap and a widget tap. Resolution is asynchronous because a story can be suppressed
 * between the link being shared and the app opening; the answer is always ready or neutral.
 */
object MemoriesDeepLinks {
    private const val SCHEME = "gallery"
    private const val HOST = "memories"

    fun parse(uri: String?): MemoriesLink? {
        if (uri.isNullOrBlank()) return null
        val parsed = runCatching { URI(uri) }.getOrNull() ?: return null
        if (!parsed.scheme.equals(SCHEME, ignoreCase = true)) return null
        if (!parsed.host.equals(HOST, ignoreCase = true)) return null
        val segments = parsed.path.orEmpty().split('/').filter { it.isNotEmpty() }
        return when {
            segments.isEmpty() -> MemoriesLink.Page
            segments.size == 2 && segments[0] == "story" ->
                segments[1].takeIf { it.isNotBlank() }?.let(MemoriesLink::Story)
            segments.size == 2 && segments[0] == "person" ->
                segments[1].toLongOrNull()?.let(MemoriesLink::Person)
            else -> null
        }
    }

    suspend fun resolve(
        link: MemoriesLink,
        repository: MemoriesRepository,
    ): MemoriesLinkTarget =
        when (link) {
            MemoriesLink.Page -> MemoriesLinkTarget.Page
            is MemoriesLink.Story -> resolveStory(link.storyId, repository)
            is MemoriesLink.Person -> resolvePerson(link.personId, repository)
        }

    /** The notification tap is a story link; the same gate decides ready or neutral. */
    suspend fun resolveNotificationTap(
        storyId: String,
        repository: MemoriesRepository,
    ): MemoriesLinkTarget = resolveStory(storyId, repository)

    /**
     * The routes a resolved target opens. A story or person sits above the page so Back lands on
     * the page; a neutral result is the page with its notice, not a broken child screen.
     */
    fun routesFor(target: MemoriesLinkTarget): List<NavKey> =
        when (target) {
            MemoriesLinkTarget.Page -> listOf(MemoriesRoute())
            is MemoriesLinkTarget.Story ->
                listOf(MemoriesRoute(), MemoriesStoryRoute(storyId = target.storyId))
            is MemoriesLinkTarget.Person ->
                listOf(MemoriesRoute(), MemoriesPersonRoute(storyId = target.storyId))
            MemoriesLinkTarget.Neutral -> listOf(MemoriesRoute(notice = true))
        }

    private suspend fun resolveStory(
        storyId: String,
        repository: MemoriesRepository,
    ): MemoriesLinkTarget =
        when (repository.resolveNotification(MemoryId(storyId))) {
            is MemoryNotification.Ready -> MemoriesLinkTarget.Story(storyId)
            MemoryNotification.Expired,
            is MemoryNotification.Suppressed,
            MemoryNotification.NotFound -> MemoriesLinkTarget.Neutral
        }

    private suspend fun resolvePerson(
        personId: Long,
        repository: MemoriesRepository,
    ): MemoriesLinkTarget {
        val storyId = "person:$personId"
        val story = repository.story(MemoryId(storyId))
        return if (story != null && story.card.type == MemoryType.PersonOverYears) {
            MemoriesLinkTarget.Person(storyId)
        } else {
            MemoriesLinkTarget.Neutral
        }
    }
}
