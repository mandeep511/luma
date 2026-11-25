package app.luma.feature.people.model

import app.luma.core.common.Outcome
import app.luma.core.data.api.FoldersRepository
import app.luma.core.model.FolderId
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.MoveEvent
import app.luma.core.model.MovePlan
import app.luma.core.model.SourceId
import app.luma.core.model.TimelineItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** The People tests do not page a library; only the empty AI folder scope is needed. */
internal object NoFolders : FoldersRepository {
    override fun observeFolders(): Flow<List<FolderSummary>> = flowOf(emptyList())

    override fun observeFolder(id: FolderId): Flow<FolderSummary?> = flowOf(null)

    override suspend fun mediaPage(
        id: FolderId,
        sort: MediaSort,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> = emptyList()

    override suspend fun setPinned(id: FolderId, pinned: Boolean): Outcome<Unit> = ok()

    override suspend fun reorderPinned(ordered: List<FolderId>): Outcome<Unit> = ok()

    override suspend fun setExcluded(id: FolderId, excluded: Boolean): Outcome<Unit> = ok()

    override suspend fun setIndexed(id: FolderId, indexed: Boolean): Outcome<Unit> = ok()

    override suspend fun setCustomLabel(id: FolderId, label: String?): Outcome<Unit> = ok()

    override suspend fun planMove(
        items: List<MediaId>,
        destinationSourceId: SourceId,
        destinationRelativePath: String,
        copy: Boolean,
    ): Outcome<MovePlan> = Outcome.Failure(app.luma.core.common.LumaError.NotFound)

    override fun executeMove(plan: MovePlan): Flow<MoveEvent> = flowOf()

    private fun ok(): Outcome<Unit> = Outcome.Success(Unit)
}
