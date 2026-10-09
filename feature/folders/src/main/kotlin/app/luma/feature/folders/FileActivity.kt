package app.luma.feature.folders

import androidx.compose.runtime.Immutable
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

public enum class FileActivityKind {
    Move,
    Copy,
    Trash,
    Restore,
    DeleteForever,
}

/**
 * One line of "Recent file activity" (mock 18): what changed on disk, and whether it finished.
 * Interrupted operations (process death, SD removal, consent denied) keep their ledger row so the
 * rest can be finished: "Move to Goa stopped after 3 of 8".
 */
@Immutable
public data class FileActivity(
    val id: Long,
    val kind: FileActivityKind,
    /** Items the operation covered. */
    val total: Int,
    /** Items already done. Equals [total] when finished. */
    val done: Int,
    /** Destination folder label for moves and copies; null otherwise. */
    val destinationLabel: String?,
    val atMillis: Long,
) {
    val interrupted: Boolean
        get() = done < total
}

/**
 * The operation journal as Folders needs it. Not part of `:core:data` yet: `FoldersRepository`
 * keeps the durable move ledger internally (see contracts) but exposes no read API for it, so this
 * feature-local port is the seam. WIRING.md lists the contract to add; until then
 * [NoFileActivitySource] is bound and the section shows its empty state.
 */
public interface FileActivitySource {
    /** Newest first. Re-emits on change. */
    public fun observeRecent(limit: Int): Flow<List<FileActivity>>

    /** Resumes an interrupted operation for its remaining items only. */
    public suspend fun finish(id: Long): Outcome<Unit>
}

/** Default binding until the repository exposes its ledger. Delete it when the real one lands. */
@Inject
@ContributesBinding(AppScope::class)
public class NoFileActivitySource : FileActivitySource {
    override fun observeRecent(limit: Int): Flow<List<FileActivity>> = flowOf(emptyList())

    override suspend fun finish(id: Long): Outcome<Unit> = Outcome.Failure(LumaError.NotFound)
}
