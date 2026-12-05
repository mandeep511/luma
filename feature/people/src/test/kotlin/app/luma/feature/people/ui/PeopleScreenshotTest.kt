package app.luma.feature.people.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.IndexingPhase
import app.luma.feature.people.data.FaceIndexProgress
import app.luma.feature.people.data.SyntheticPeople
import app.luma.feature.people.model.MergeSuggestion
import app.luma.feature.people.model.PeopleList
import app.luma.feature.people.model.PersonHeader
import app.luma.feature.people.model.ReviewItem
import app.luma.feature.people.model.ReviewState
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal val NoRootActions =
    RootActions(
        onBack = {},
        onOpenPerson = {},
        onReview = {},
        onTurnOn = {},
        onNotNow = {},
        onNameAFace = {},
        onOpenSettings = {},
        onMerge = { _, _ -> },
        onHide = {},
        onUnhide = {},
        onChooseMe = {},
        onPause = {},
        onResume = {},
        onTurnOff = {},
        onToggleNearby = {},
    )

internal val NoDetailCommands =
    DetailCommands(
        rename = {},
        setHidden = {},
        setMe = {},
        resetCover = {},
        mergeIn = {},
        mergeInto = {},
        acceptSuggestion = {},
        rejectSuggestion = {},
        splitOff = {},
        removeFrom = {},
        moveTo = { _, _ -> },
        loadMore = {},
    )

internal val NoReviewCommands = ReviewCommands({}, {}, {}, {}, {}, {}, {}, {})

/**
 * Every People state from the spec and empty-edge-states.md, light and dark. Written, not yet
 * recorded.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE)
class PeopleScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val images = FakeFaceImageLoader()
    private val loaded =
        PeopleList(
            MockPeople.toImmutableList(),
            persistentListOf(card(6, "Kabir", 40, hidden = true)),
            true,
        )
    private val complete = mutableStateOf(FaceIndexProgress.Complete)

    @Test
    fun root() {
        val shots = PeopleSnapshotter(rule)
        for ((dark, suffix) in Themes) {
            shots.screen("people_root_$suffix", dark) {
                PeopleRootContent(
                    FaceGroupingConsent.Granted,
                    loaded,
                    4,
                    remember { mutableStateOf(false) },
                    complete,
                    stagesOf(complete),
                    images,
                    NoRootActions,
                )
            }
        }
    }

    @Test
    fun states() {
        val shots = PeopleSnapshotter(rule)
        val clustering =
            mutableStateOf(FaceIndexProgress(2_180, 8_240, phase = IndexingPhase.Running))
        val empty = PeopleList(persistentListOf(), persistentListOf(), true)
        for ((dark, suffix) in Themes) {
            shots.screen("people_faces_off_$suffix", dark) {
                PeopleRootContent(
                    FaceGroupingConsent.NotAsked,
                    empty,
                    0,
                    remember { mutableStateOf(false) },
                    complete,
                    stagesOf(complete),
                    images,
                    NoRootActions,
                )
            }
            shots.screen("people_clustering_$suffix", dark) {
                PeopleRootContent(
                    FaceGroupingConsent.Granted,
                    loaded,
                    4,
                    remember { mutableStateOf(false) },
                    clustering,
                    stagesOf(clustering),
                    images,
                    NoRootActions,
                )
            }
            shots.screen("people_clustering_first_$suffix", dark) {
                PeopleRootContent(
                    FaceGroupingConsent.Granted,
                    empty,
                    0,
                    remember { mutableStateOf(false) },
                    clustering,
                    stagesOf(clustering),
                    images,
                    NoRootActions,
                )
            }
            shots.screen("people_none_$suffix", dark) {
                PeopleRootContent(
                    FaceGroupingConsent.Granted,
                    empty,
                    0,
                    remember { mutableStateOf(false) },
                    complete,
                    stagesOf(complete),
                    images,
                    NoRootActions,
                )
            }
        }
    }

    @Test
    fun person() {
        val shots = PeopleSnapshotter(rule)
        val thumbs = FakeThumbnails()
        val actions = DetailActions(onBack = {}, onOpenMedia = {}, onReview = {}, onGone = {})
        for ((dark, suffix) in Themes) {
            shots.screen("people_person_$suffix", dark) {
                PersonDetailBody(
                    header = PersonHeader(MockPeople[2], loaded = true),
                    photos = photos(30).toImmutableList(),
                    nearbyCount = 0,
                    endReached = true,
                    started = true,
                    suggestions = persistentListOf(MergeSuggestion(MockPeople[3], faceId = 99)),
                    others = MockPeople.filter { it.key != 3L }.toImmutableList(),
                    images = images,
                    thumbnails = thumbs,
                    actions = actions,
                    commands = NoDetailCommands,
                )
            }
            shots.screen("people_person_unnamed_$suffix", dark) {
                PersonDetailBody(
                    header = PersonHeader(MockPeople[3], loaded = true),
                    photos = photos(8).toImmutableList(),
                    nearbyCount = 0,
                    endReached = true,
                    started = true,
                    suggestions = persistentListOf(),
                    others = MockPeople.take(3).toImmutableList(),
                    images = images,
                    thumbnails = thumbs,
                    actions = actions,
                    commands = NoDetailCommands,
                )
            }
        }
    }

    @Test
    fun review() {
        val shots = PeopleSnapshotter(rule)
        val item =
            ReviewItem(
                faceId = 77,
                mediaId = 900_002,
                uri = SyntheticPeople.uri(900_002),
                revision = 1,
                box = SyntheticPeople.RIGHT_FACE,
                suggested = MockPeople[2],
                currentGroup = null,
            )
        val state =
            ReviewState(
                loaded = true,
                current = item,
                position = 1,
                total = 4,
                skipped = 0,
                next = null,
            )
        val people = MockPeople.toImmutableList()
        for ((dark, suffix) in Themes) {
            shots.screen("people_review_$suffix", dark) {
                ReviewContent(state, people, images, NoReviewCommands, onBack = {})
            }
            // No suggestion: "Who is this?" with Choose a person / Someone I don't know / Not a
            // face.
            shots.screen("people_review_new_face_$suffix", dark) {
                ReviewContent(
                    state.copy(current = item.copy(faceId = 78, suggested = null)),
                    people,
                    images,
                    NoReviewCommands,
                    onBack = {},
                )
            }
            // Mock 08: the move sheet open over the candidate, Meera preselected.
            shots.screen("people_review_move_$suffix", dark) {
                ReviewContent(
                    state,
                    people,
                    images,
                    NoReviewCommands,
                    onBack = {},
                    initialSheet = ReviewSheet.Picker,
                )
            }
            shots.screen("people_review_done_$suffix", dark) {
                ReviewContent(
                    ReviewState(true, null, 5, 4, skipped = 1, next = null),
                    people,
                    images,
                    NoReviewCommands,
                    onBack = {},
                )
            }
        }
    }

    @Test
    fun chooseMe() {
        val shots = PeopleSnapshotter(rule)
        for ((dark, suffix) in Themes) {
            shots.screen("people_choose_me_$suffix", dark) {
                ChooseMeContent(
                    FaceGroupingConsent.Granted,
                    loaded,
                    images,
                    onChoose = {},
                    onTurnOn = {},
                    onBack = {},
                )
            }
        }
    }

    @Test
    @Config(qualifiers = TABLET)
    fun listDetail() {
        val shots = PeopleSnapshotter(rule)
        val thumbs = FakeThumbnails()
        for ((dark, suffix) in Themes) {
            shots.screen("people_list_detail_$suffix", dark) {
                Row(Modifier.fillMaxSize()) {
                    PeopleRootContent(
                        FaceGroupingConsent.Granted,
                        loaded,
                        4,
                        remember { mutableStateOf(false) },
                        complete,
                        stagesOf(complete),
                        images,
                        NoRootActions,
                        Modifier.width(400.dp).fillMaxHeight(),
                        selectedId = 1L,
                    )
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        PersonDetailBody(
                            header = PersonHeader(MockPeople[0], loaded = true),
                            photos = photos(40).toImmutableList(),
                            nearbyCount = 0,
                            endReached = true,
                            started = true,
                            suggestions = persistentListOf(),
                            others = MockPeople.drop(1).toImmutableList(),
                            images = images,
                            thumbnails = thumbs,
                            actions = DetailActions(null, {}, {}, {}),
                            commands = NoDetailCommands,
                        )
                    }
                }
            }
        }
    }
}
