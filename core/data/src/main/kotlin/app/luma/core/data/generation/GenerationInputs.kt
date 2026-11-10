package app.luma.core.data.generation

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.ReferencePhotoStore
import app.luma.core.model.CutoutRef
import app.luma.core.model.GenInput
import app.luma.core.model.GenerationRequest
import app.luma.core.model.InputRole
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Bytes of one garment cutout (app-private PNG). Never a library original: the cutout is the only
 * garment pixel source a request may upload (DG4).
 */
interface CutoutBytesSource {
    suspend fun read(cutout: CutoutRef): Outcome<ByteArray>
}

/**
 * Default: `filesDir/cutouts/<key>`. TODO(wardrobe): align with the wardrobe cutout store once it
 * lands (the key format is owned there); this impl only accepts plain file-name keys.
 */
@Inject
@ContributesBinding(AppScope::class)
class FileCutoutBytesSource(
    private val context: Context,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : CutoutBytesSource {
    override suspend fun read(cutout: CutoutRef): Outcome<ByteArray> =
        withContext(io) {
            if (!SAFE.matches(cutout.key)) return@withContext Outcome.Failure(LumaError.NotFound)
            val f = File(File(context.filesDir, "cutouts"), cutout.key)
            if (!f.isFile) Outcome.Failure(LumaError.NotFound)
            else
                try {
                    Outcome.Success(f.readBytes())
                } catch (e: java.io.IOException) {
                    Outcome.Failure(LumaError.Io(e.message))
                }
        }

    private companion object {
        val SAFE = Regex("[A-Za-z0-9._-]{1,128}")
    }
}

/** Validated-network state (section 2.7 "Detect"). */
interface NetworkStatus {
    fun isOnline(): Boolean

    fun isUnmetered(): Boolean
}

@SingleIn(AppScope::class)
@Inject
@ContributesBinding(AppScope::class)
class AndroidNetworkStatus(context: Context) : NetworkStatus {
    private val cm = context.getSystemService(ConnectivityManager::class.java)

    private fun caps(): NetworkCapabilities? {
        val manager = cm ?: return null
        return manager.getNetworkCapabilities(manager.activeNetwork)
    }

    override fun isOnline(): Boolean {
        val caps = caps() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    override fun isUnmetered(): Boolean {
        val caps = caps() ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}

/** What a request uploads after the section 2.8 ladder. */
data class ComposedInputs(
    /** Ordered as sent: the primary reference first (when included), then garments. */
    val inputs: List<GenInput>,
    /** "Used one reference photo" when extra reference angles were dropped (ladder step 1). */
    val compositionNote: String?,
)

/** Request composition rules (section 2.8). Pure. */
object InputComposer {
    /**
     * Orders inputs Person first then Garment, and applies ladder step 1 (keep only the primary
     * reference) when [maxReferences] is exceeded. Returns null when even that does not fit: the
     * caller asks (Choose another model / Make a flat-lay instead / Cancel), never silently.
     *
     * TODO(generation): ladder step 2 (Person + the exact collage image) needs the outfit collage
     *   bytes from the wardrobe module.
     */
    fun compose(request: GenerationRequest, maxReferences: Int): ComposedInputs? {
        val refs = request.inputs.filterIsInstance<GenInput.Reference>()
        val garments = request.inputs.filterIsInstance<GenInput.GarmentCutout>()
        val ordered = refs + garments
        if (ordered.size <= maxReferences) return ComposedInputs(ordered, null)
        if (refs.size > 1) {
            val reduced = listOf(refs.first()) + garments
            if (reduced.size <= maxReferences)
                return ComposedInputs(reduced, "Used one reference photo")
        }
        return null
    }
}

/** Loads the bytes of composed inputs. The reference is decrypted in memory only. */
@Inject
class GenerationInputLoader(
    private val cutouts: CutoutBytesSource,
    private val references: ReferencePhotoStore,
) {
    suspend fun load(inputs: List<GenInput>): Outcome<List<UploadImage>> {
        val out = ArrayList<UploadImage>(inputs.size)
        for (input in inputs) {
            val bytes =
                when (input) {
                    is GenInput.GarmentCutout -> cutouts.read(input.cutout)
                    is GenInput.Reference ->
                        references.openForGeneration(input.reference, input.revision)
                }
            when (bytes) {
                is Outcome.Success ->
                    out +=
                        UploadImage(
                            bytes.value,
                            if (input is GenInput.Reference) InputRole.Person
                            else InputRole.Garment,
                        )
                is Outcome.Failure -> return bytes
            }
        }
        return Outcome.Success(out.toList())
    }
}
