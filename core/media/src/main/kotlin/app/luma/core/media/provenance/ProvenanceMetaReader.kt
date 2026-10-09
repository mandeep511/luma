package app.luma.core.media.provenance

import android.content.Context
import android.net.Uri
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.io.BufferedInputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Opens the original (never a thumbnail) and runs the cheap `prov.meta` pass. */
interface ProvenanceMetaSource {
    /** Null when the file cannot be opened (gone, revoked, offline). */
    suspend fun read(uri: String): ProvenanceMeta?
}

@Inject
@ContributesBinding(AppScope::class)
class ProvenanceMetaReader(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ProvenanceMetaSource {
    private val parser = ProvenanceMetaParser()

    override suspend fun read(uri: String): ProvenanceMeta? =
        withContext(io) {
            traceSection("Provenance.metaPass") {
                try {
                    context.contentResolver.openInputStream(Uri.parse(uri))?.use { raw ->
                        parser.parse(BufferedInputStream(raw, 16 * 1024))
                    }
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        }

    /** Parser and format version recorded with each result, for invalidation. */
    companion object {
        const val PARSER_VERSION: String = "prov.meta/1"
    }
}
