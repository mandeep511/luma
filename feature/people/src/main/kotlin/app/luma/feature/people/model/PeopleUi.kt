package app.luma.feature.people.model

import androidx.compose.runtime.Immutable
import app.luma.core.model.Person
import app.luma.core.model.PersonId
import app.luma.core.model.UndoToken
import app.luma.feature.people.data.FaceRef
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * One person as the UI draws it: the contract's [Person] plus its resolved cover. Immutable and
 * compared by value, so an unchanged person never recomposes its cell.
 */
@Immutable
data class PersonCard(
    val id: PersonId,
    /** Null for an unnamed group. */
    val name: String?,
    val photoCount: Int,
    val isMe: Boolean,
    val hidden: Boolean,
    val pendingReview: Int,
    val coverPinned: Boolean,
    /** Null until resolved, or when the cover photo is unavailable (placeholder fill). */
    val cover: FaceRef?,
) {
    /** Stable lazy-list key. */
    val key: Long
        get() = id.value

    val named: Boolean
        get() = name != null

    companion object {
        fun of(person: Person, cover: FaceRef?): PersonCard =
            PersonCard(
                id = person.id,
                name = person.name,
                photoCount = person.photoCount,
                isMe = person.isMe,
                hidden = person.hidden,
                pendingReview = person.pendingReviewCount,
                coverPinned = person.coverPinned,
                cover = cover,
            )
    }
}

/** The People root's content. [loaded] is false until the first emission (no flash of "empty"). */
@Immutable
data class PeopleList(
    val people: ImmutableList<PersonCard>,
    val hidden: ImmutableList<PersonCard>,
    val loaded: Boolean,
) {
    val isEmpty: Boolean
        get() = people.isEmpty()

    companion object {
        val Loading = PeopleList(persistentListOf(), persistentListOf(), loaded = false)
    }
}

/** How a snackbar's Undo is carried out. */
@Immutable
sealed interface PeopleUndo {
    /** Undo every token, newest first. */
    data class Tokens(val tokens: List<UndoToken>) : PeopleUndo

    /** "This is me" has no token: restore the previous choice. */
    data class RestoreMe(val previous: PersonId?) : PeopleUndo
}

/** What a snackbar says. The screen maps each kind to a string resource. */
enum class MessageKind {
    Named,
    NameCleared,
    Hidden,
    Unhidden,
    Merged,
    Moved,
    MovedToNew,
    Confirmed,
    NotThisPerson,
    Stranger,
    NotAFace,
    Tagged,
    SplitOff,
    RemovedFromPerson,
    MeSet,
    MeCleared,
    CoverReset,
    UndoFailed,
    IndexingFailed,
    IndexingResumed,
    IndexFoldersFailed,
    Failed,
    NeedsConsent,
}

/**
 * One snackbar. [name] and [count] fill the message; [undo] adds the Undo action. Every reversible
 * correction posts one of these (spec: "Operations are reversible").
 */
@Immutable
data class PeopleMessage(
    val kind: MessageKind,
    val name: String? = null,
    val count: Int = 0,
    val undo: PeopleUndo? = null,
)

/** A whole-group merge hint on a person page: "Same person as this unnamed group?". */
@Immutable
data class MergeSuggestion(
    val other: PersonCard,
    /** The ambiguous face that produced the hint (the cannot-link target on "Not the same"). */
    val faceId: Long,
) {
    val key: Long
        get() = other.key
}
