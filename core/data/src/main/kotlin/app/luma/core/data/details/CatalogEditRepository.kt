package app.luma.core.data.details

import androidx.room3.withWriteTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.EditRepository
import app.luma.core.data.json.EditRecipeCodec
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.EditStateRow
import app.luma.core.database.model.EditRecipeEntity
import app.luma.core.model.EditRecipe
import app.luma.core.model.MediaId
import app.luma.core.model.RecipeState
import app.luma.core.model.RecipeStatus
import app.luma.core.model.RecipeVersion
import app.luma.core.model.RecipeVersionId
import app.luma.core.model.UndoToken
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Original-preserving edit recipes: one row per saved version, at most one active. JSON encode and
 * decode run on IO (never Main). The state flow is a few indexed sub-selects, cheap enough for grid
 * badges and Details.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogEditRepository(
    private val db: LumaDatabase,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : EditRepository {
    private val dao = db.detailsDao()

    override fun observeActiveRecipe(id: MediaId): Flow<EditRecipe?> =
        dao.observeActiveRecipe(id.value)
            .map { it?.recipeJson }
            .distinctUntilChanged()
            .map { json -> json?.let(EditRecipeCodec::decode) }
            .flowOn(io)

    override fun observeState(id: MediaId): Flow<RecipeState> =
        dao.observeEditState(id.value).map { it.toState() }.distinctUntilChanged().flowOn(io)

    override fun observeHistory(id: MediaId): Flow<List<RecipeVersion>> =
        dao.observeHistory(id.value)
            .distinctUntilChanged()
            .map { rows ->
                rows.mapNotNull { r ->
                    EditRecipeCodec.decode(r.recipeJson)?.let {
                        RecipeVersion(
                            RecipeVersionId(r.id),
                            MediaId(r.mediaId),
                            it,
                            r.savedAtMillis,
                            r.active,
                        )
                    }
                }
            }
            .flowOn(io)

    override suspend fun save(id: MediaId, recipe: EditRecipe): Outcome<RecipeVersionId> =
        withContext(io) {
            if (db.mediaDao().byId(id.value) == null)
                return@withContext Outcome.Failure(LumaError.NotFound)
            if (recipe.isIdentity) {
                // "An identity recipe reverts instead": keep history, show the original.
                dao.deactivateRecipes(id.value)
                return@withContext Outcome.Success(
                    RecipeVersionId(dao.latestRecipe(id.value)?.id ?: 0L)
                )
            }
            if (recipe.hasUnsupported) {
                // Saving would drop nodes written by a newer build.
                return@withContext Outcome.Failure(
                    LumaError.Io("recipe contains unsupported edits")
                )
            }
            guarded {
                val json = EditRecipeCodec.encode(recipe)
                val steps = EditRecipeCodec.stepCount(recipe)
                val versionId = db.withWriteTransaction {
                    dao.deactivateRecipes(id.value)
                    dao.insertRecipe(
                        EditRecipeEntity(
                            mediaId = id.value,
                            recipeJson = json,
                            sourceFingerprint = recipe.sourceFingerprint,
                            stepCount = steps,
                            savedAtMillis = clock.now(),
                            active = true,
                        )
                    )
                }
                RecipeVersionId(versionId)
            }
        }

    override suspend fun revert(id: MediaId): Outcome<UndoToken> =
        withContext(io) {
            val active =
                dao.activeRecipe(id.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                dao.deactivateRecipes(id.value)
                undo.register(OWNER) {
                    db.withWriteTransaction {
                        dao.deactivateRecipes(id.value)
                        dao.activateRecipe(active.id)
                    }
                }
            }
        }

    override suspend fun reapply(id: MediaId, version: RecipeVersionId?): Outcome<Unit> =
        withContext(io) {
            val target =
                (if (version != null) dao.recipe(version.value) else dao.latestRecipe(id.value))
                    ?.takeIf { it.mediaId == id.value }
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                db.withWriteTransaction {
                    dao.deactivateRecipes(id.value)
                    dao.activateRecipe(target.id)
                }
            }
        }

    override suspend fun sourceFingerprint(id: MediaId): Outcome<String> =
        withContext(io) {
            val m =
                db.mediaDao().byId(id.value)
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            Outcome.Success(
                EditFingerprint.of(
                    m.revision,
                    m.sizeBytes,
                    m.dateModifiedMillis,
                    m.widthPx,
                    m.heightPx,
                )
            )
        }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(io) { undo.undo(OWNER, token) }

    private fun EditStateRow.toState(): RecipeState {
        // Snapshot cross-module nullable values once so Kotlin can safely refine their types.
        val revision = revision
        val sizeBytes = sizeBytes
        val dateModifiedMillis = dateModifiedMillis
        val widthPx = widthPx
        val heightPx = heightPx
        val activeSteps = activeSteps
        val lastSteps = lastSteps
        val fp =
            if (
                revision != null &&
                    sizeBytes != null &&
                    dateModifiedMillis != null &&
                    widthPx != null &&
                    heightPx != null
            ) {
                EditFingerprint.of(revision, sizeBytes, dateModifiedMillis, widthPx, heightPx)
            } else null
        return when {
            activeSteps != null ->
                RecipeState(
                    if (activeFingerprint != null && fp != null && activeFingerprint != fp)
                        RecipeStatus.SourceChanged
                    else RecipeStatus.Active,
                    activeSteps,
                    activeAt,
                )
            lastSteps != null -> RecipeState(RecipeStatus.Reverted, lastSteps, lastAt)
            else -> RecipeState.None
        }
    }

    private companion object {
        const val OWNER = "edits"
    }
}
