package app.luma.core.generation_remote

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.data.generation.CapabilityOverrides
import app.luma.core.data.generation.ConnectionReport
import app.luma.core.data.generation.MultiReferenceSupport
import app.luma.core.data.generation.RemoteEndpoint
import app.luma.core.data.generation.RemoteGenCall
import app.luma.core.data.generation.RemoteGenerationGateway
import app.luma.core.data.generation.RemoteImage
import app.luma.core.data.generation.RemoteResult
import app.luma.core.data.generation.UploadImage
import app.luma.core.model.ApiFormat
import app.luma.core.model.GenCapabilities
import app.luma.core.model.GenError
import app.luma.core.model.GenFeature
import app.luma.core.model.GenModel
import app.luma.core.model.GenSize
import app.luma.core.model.InputRole
import app.luma.core.model.ModelId
import app.luma.core.model.Progress
import app.luma.core.model.ProviderHealth
import app.luma.core.model.ProviderHealthState
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * [RemoteGenerationGateway] over OkHttp. Routes by [ApiFormat] to the three MVP adapters and is the
 * only place images are encoded for the wire: each upload is sanitized (re-encoded at `maxEdge`,
 * metadata stripped) on the Default dispatcher right before the request is built.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class DefaultRemoteGenerationGateway(
    http: RemoteHttp,
    private val sanitizer: ImageSanitizer,
    @Dispatcher(LumaDispatcher.Default) private val compute: CoroutineDispatcher,
) : RemoteGenerationGateway {
    private val openAi = OpenAiCompatibleImages(http)
    private val openRouter = OpenRouterImages(http)
    private val gemini = GeminiNativeImages(http)

    private fun adapter(format: ApiFormat): ImageApiAdapter? =
        when (format) {
            ApiFormat.OpenAiCompatible -> openAi
            ApiFormat.OpenRouter -> openRouter
            ApiFormat.Gemini -> gemini
            ApiFormat.OnDevice -> null
        }

    override suspend fun listModels(endpoint: RemoteEndpoint): RemoteResult<List<GenModel>> =
        adapter(endpoint.format)?.listModels(endpoint) ?: notRemote()

    override suspend fun testConnection(endpoint: RemoteEndpoint): ConnectionReport {
        val adapter =
            adapter(endpoint.format)
                ?: return ConnectionReport(
                    health(ProviderHealthState.Unverified, null, "Not an online provider"),
                    null,
                    null,
                )
        val started = System.nanoTime()
        val models = adapter.listModels(endpoint)
        val latency = (System.nanoTime() - started) / 1_000_000
        if (models is RemoteResult.Err) {
            return ConnectionReport(healthFor(models.error, latency), null, null)
        }
        val list = (models as RemoteResult.Ok).value
        val account = (adapter.account(endpoint) as? RemoteResult.Ok)?.value
        val remaining = account?.remainingMicrosUsd
        val state =
            when {
                remaining != null && remaining <= 0 -> ProviderHealthState.NoCredit
                list.isEmpty() -> ProviderHealthState.Degraded
                else -> ProviderHealthState.Ok
            }
        val detail = if (list.isEmpty()) "No image models found at this address" else null
        return ConnectionReport(health(state, latency, detail), list, account)
    }

    override fun capabilities(
        endpoint: RemoteEndpoint,
        model: ModelId,
        discovered: GenModel?,
        overrides: CapabilityOverrides,
    ): GenCapabilities =
        adapter(endpoint.format)?.capabilities(endpoint, model, discovered, overrides)
            ?: NO_CAPABILITIES

    override suspend fun generate(
        endpoint: RemoteEndpoint,
        model: ModelId,
        call: RemoteGenCall,
        onUpload: (Progress) -> Unit,
    ): RemoteResult<RemoteImage> {
        val adapter = adapter(endpoint.format) ?: return notRemote()
        val clean =
            withContext(compute) {
                traceSection("Gen.sanitizeUploads") {
                    call.images.map { sanitizer.sanitize(it, call.maxEdge) }
                }
            }
        if (clean.any { it == null }) {
            return RemoteResult.Err(
                GenError.BadResponse("A selected image couldn't be prepared"),
                false,
            )
        }
        return adapter.generate(endpoint, model, call, clean.filterNotNull(), onUpload)
    }

    override suspend fun probeMultiReference(
        endpoint: RemoteEndpoint,
        model: ModelId,
    ): RemoteResult<MultiReferenceSupport> {
        val adapter = adapter(endpoint.format) ?: return notRemote()
        val call =
            RemoteGenCall(
                feature = GenFeature.FlatLay,
                prompt = SyntheticImages.PROBE_PROMPT,
                images =
                    listOf(
                        UploadImage(SyntheticImages.redSquare(), InputRole.Base),
                        UploadImage(SyntheticImages.blueCircle(), InputRole.Base),
                    ),
                size = GenSize(PROBE_SIZE, PROBE_SIZE),
                count = 1,
                seed = null,
                maxEdge = PROBE_SIZE,
            )
        val clean =
            withContext(compute) { call.images.mapNotNull { sanitizer.sanitize(it, PROBE_SIZE) } }
        if (clean.size != 2)
            return RemoteResult.Err(GenError.BadResponse("Test images unavailable"), false)
        return when (val r = adapter.generate(endpoint, model, call, clean) {}) {
            is RemoteResult.Err ->
                when (r.error) {
                    is GenError.Unsupported,
                    is GenError.BadResponse -> RemoteResult.Ok(MultiReferenceSupport.NotSupported)
                    else -> r
                }
            is RemoteResult.Ok -> {
                val found =
                    withContext(compute) {
                        sanitizer.containsColors(
                            r.value.bytes,
                            intArrayOf(SyntheticImages.RED, SyntheticImages.BLUE),
                        )
                    }
                RemoteResult.Ok(
                    if (found.all { it }) MultiReferenceSupport.Works
                    else MultiReferenceSupport.Ignored
                )
            }
        }
    }

    private fun notRemote(): RemoteResult.Err =
        RemoteResult.Err(GenError.Unsupported("Not an online provider"), false)

    private fun health(state: ProviderHealthState, latency: Long?, detail: String?) =
        ProviderHealth(state, latency, detail, System.currentTimeMillis())

    private fun healthFor(error: GenError, latency: Long): ProviderHealth =
        when (error) {
            GenError.AuthFailed -> health(ProviderHealthState.AuthFailed, latency, "Key rejected")
            is GenError.NeedsVerification ->
                health(ProviderHealthState.AuthFailed, latency, error.hint)
            is GenError.NoCredit -> health(ProviderHealthState.NoCredit, latency, "Add credit")
            GenError.Offline ->
                health(ProviderHealthState.Offline, null, "Can't reach this address")
            is GenError.Timeout ->
                health(ProviderHealthState.Offline, null, "Can't reach this address")
            is GenError.BadResponse -> health(ProviderHealthState.Degraded, latency, error.detail)
            is GenError.Unsupported -> health(ProviderHealthState.Degraded, latency, error.what)
            else -> health(ProviderHealthState.Degraded, latency, null)
        }

    private companion object {
        const val PROBE_SIZE = 256
        val NO_CAPABILITIES =
            GenCapabilities(
                textToImage = false,
                imageEdit = false,
                maxReferenceImages = 0,
                maskSupport = app.luma.core.model.MaskSupport.None,
                maxOutputPixels = 0,
                streamingPreviews = false,
                dataLocation = app.luma.core.model.DataLocation.OnDevice,
                providerWatermarks = false,
            )
    }
}
