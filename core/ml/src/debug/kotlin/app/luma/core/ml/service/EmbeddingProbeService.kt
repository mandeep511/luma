package app.luma.core.ml.service

import android.app.Service
import android.content.ContentUris
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.LITERTLM_RUNTIME_VERSION
import app.luma.core.ml.pipeline.ImageSource
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.Modality
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/** Debug-only direct native probe. No catalog, runtime host, index writes or model downloads. */
class EmbeddingProbeService : Service() {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "luma-embedding-probe") }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!busy.compareAndSet(false, true)) {
            Log.w(TAG, "rejected busy")
            return START_NOT_STICKY
        }
        val request = Intent(intent)
        executor.execute {
            try {
                runProbe(request)
            } catch (failure: Throwable) {
                Log.e(TAG, "probe failed type=${failure.javaClass.simpleName}", failure)
            } finally {
                busy.set(false)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Never interrupt an in-flight native call or close its engine from a second thread.
        executor.shutdown()
        super.onDestroy()
    }

    private fun runProbe(intent: Intent) {
        val name = intent.getStringExtra("runName") ?: "probe-${System.currentTimeMillis()}"
        require(name.matches(Regex("[A-Za-z0-9_-]{1,80}"))) { "invalid runName" }
        val root = File(filesDir, "embedding-probe").apply { mkdirs() }
        val output = File(root, "$name.json")
        require(!output.exists()) { "runName already exists" }
        val report = JSONObject().put("runName", name).put("status", "running")
        val stages = JSONArray()
        val images = JSONArray()
        val queries = JSONArray()
        report.put("stages", stages).put("images", images).put("queries", queries)
        val started = SystemClock.elapsedRealtime()
        val holdMs = intent.getIntExtra("holdMs", 0).coerceIn(0, 10_000).toLong()
        val maxDurationMs = intent.getLongExtra("maxDurationMs", 2_400_000L).coerceIn(1_000L, 2_400_000L)
        var engine: EmbeddingEngine? = null
        fun save() {
            val temp = File(root, "$name.json.tmp")
            temp.outputStream().use { stream -> stream.write(report.toString().toByteArray()); stream.fd.sync() }
            check(temp.renameTo(output)) { "cannot publish probe report" }
        }
        fun stage(label: String, hold: Boolean = false, safe: Boolean = true) {
            val now = SystemClock.elapsedRealtime()
            val environment = environment().put("stage", label).put("elapsedMs", now)
                .put("sinceStartMs", now - started).put("wallTimeMs", System.currentTimeMillis())
            stages.put(environment)
            save()
            Log.i(TAG, "run=$name stage=$label elapsedMs=$now thermal=${environment.getInt("thermal")} battery=${environment.getInt("batteryPercent")} charging=${environment.getBoolean("charging")}")
            if (safe) {
                check(environment.getInt("thermal") <= 2) { "stopped: thermal above 2" }
                check(environment.getInt("batteryPercent") >= 15) { "stopped: battery below 15" }
                check(now - started <= maxDurationMs) { "stopped: duration budget" }
            }
            if (hold && holdMs > 0) Thread.sleep(holdMs)
        }
        try {
            val textBackend = intent.getStringExtra("textBackend") ?: "gpu"
            val visionBackend = intent.getStringExtra("visionBackend") ?: "none"
            require(textBackend in setOf("cpu", "gpu")) { "invalid textBackend" }
            require(visionBackend in setOf("none", "cpu", "gpu")) { "invalid visionBackend" }
            val maxText = intent.getIntExtra("maxText", 0)
            val tokens = intent.getIntExtra("tokens", 0)
            val dtype = intent.getStringExtra("dtype") ?: "default"
            require(maxText in setOf(0, 32, 64, 128, 256, 512, 1024)) { "invalid maxText" }
            require(tokens in setOf(0, 70, 140)) { "invalid tokens" }
            require(dtype in setOf("default", "fp32")) { "invalid dtype" }
            require(visionBackend != "none" || tokens == 0) { "tokens require vision backend" }
            val ids = intent.getLongArrayExtra("ids") ?: longArrayOf()
            require(ids.size <= 128) { "too many ids" }
            require(ids.isEmpty() || visionBackend != "none") { "image input requires vision backend" }
            val queryText = intent.getStringExtra("queries") ?: ""
            val queryList = if (queryText.trimStart().startsWith("[")) {
                val array = JSONArray(queryText)
                List(array.length()) { array.getString(it) }
            } else queryText.split('~').filter { it.isNotBlank() }
            require(queryList.size <= 64 && queryList.all { it.length <= 4096 }) { "too many or oversized queries" }
            val repeatCount = intent.getIntExtra("repeat", 1)
            require(repeatCount in 1..1000) { "invalid repeat" }
            val model = File(filesDir, "models/search/${ModelCatalog.Semantic.name}")
            check(model.isFile && model.length() == ModelCatalog.Semantic.bytes) { "verified search model missing or wrong size" }
            val marker = File(model.parentFile, model.name + ".ok")
            check(marker.isFile && marker.readText().trim() == ModelCatalog.Semantic.sha256) { "model verification marker missing or different" }
            val config = JSONObject().put("textBackend", textBackend).put("visionBackend", visionBackend)
                .put("maxText", maxText).put("tokens", tokens).put("dtype", dtype)
                .put("repeat", repeatCount).put("imageCount", ids.size).put("queryCount", queryList.size)
                .put("holdMs", holdMs).put("maxDurationMs", maxDurationMs)
                .put("imagePrep", "ImageSource.encodedForEmbedding maxSide512 JPEG90 no-thumbnail")
            report.put("config", config).put("backend", textBackend)
                .put("modelIdentity", marker.readText().trim()).put("modelBytes", model.length())
                .put("sdk", android.os.Build.VERSION.SDK_INT).put("fingerprint", android.os.Build.FINGERPRINT)
            // ModelInfo is closed before open_begin: metadata inspection never overlaps an engine.
            runCatching {
                ModelInfo.from(model.absolutePath).use { info ->
                    val embedding = info as? ModelInfo.Embedding
                    val signatures = embedding?.signatureSelection()?.toList().orEmpty()
                    val selected = if (maxText == 0) signatures else {
                        val sorted = signatures.sorted()
                        val ceiling = sorted.firstOrNull { it >= maxText }
                        if (ceiling == null) emptyList() else sorted.takeWhile { it <= ceiling }
                    }
                    report.put("modelInfo", JSONObject()
                        .put("modelType", info.modelType.name)
                        .put("dimension", embedding?.dimension())
                        .put("reportedTextSignatures", JSONArray(signatures))
                        .put("inferredSelectedTextSignatures", JSONArray(selected))
                        .put("selectionMethod", "metadata capacities; tagged SelectSignaturesByCapacity algorithm, not a native compile trace")
                        .put("reportedVisionSignatures", JSONArray(info.visionSignatureSelection()?.toList().orEmpty()))
                        .put("maxContextTokens", info.maxContextTokens())
                        .put("minRuntimeVersion", info.minRuntimeVersion())
                        .put("textBackends", JSONArray(info.supportedBackends(Modality.TEXT).map { it.name }))
                        .put("visionBackends", JSONArray(info.supportedBackends(Modality.VISION).map { it.name })))
                }
            }.onFailure { report.put("modelInfoError", it.javaClass.name + ": " + it.message) }
            report.put("runtimeVersion", LITERTLM_RUNTIME_VERSION)
            val cache = File(model.parentFile, "probe-cache/$textBackend-$visionBackend-txt$maxText-img$tokens-$dtype").apply { mkdirs() }
            stage("open_begin")
            val openStart = SystemClock.elapsedRealtime()
            val current = EmbeddingEngine(EmbeddingEngineConfig(
                modelPath = model.absolutePath,
                backend = if (textBackend == "gpu") Backend.GPU() else Backend.CPU(),
                visionBackend = when (visionBackend) { "gpu" -> Backend.GPU(); "cpu" -> Backend.CPU(); else -> null },
                maxInputLength = maxText.takeIf { it > 0 },
                visionTokensPerImage = tokens.takeIf { it > 0 },
                activationDataType = if (dtype == "fp32") ActivationDataType.FLOAT32 else null,
                cacheDir = cache.absolutePath,
            ))
            engine = current
            current.initialize()
            report.put("openMs", SystemClock.elapsedRealtime() - openStart)
            stage("open_done", hold = true)
            val source = ImageSource(contentResolver)
            repeat(repeatCount) { cycle ->
                ids.forEachIndexed { index, id ->
                    stage("image_${cycle}_${index}_prep_begin")
                    val prepStart = SystemClock.elapsedRealtime()
                    val ref = asset(id)
                    val encoded = source.encodedForEmbedding(ref)
                    val prepMs = SystemClock.elapsedRealtime() - prepStart
                    stage("image_${cycle}_${index}_invoke_begin")
                    val begin = SystemClock.elapsedRealtime()
                    val vector = current.computeEmbedding(listOf(InputData.Image(encoded))).embedding
                    val ms = SystemClock.elapsedRealtime() - begin
                    images.put(vectorRow(vector).put("image_id", id.toString()).put("cycle", cycle)
                        .put("ms", ms).put("prepMs", prepMs).put("encodedBytes", encoded.size)
                        .put("source", JSONObject().put("width", ref.width).put("height", ref.height)
                            .put("orientationDegrees", ref.orientationDegrees).put("sizeBytes", ref.sizeBytes)
                            .put("modifiedMillis", ref.modifiedMillis).put("mimeType", ref.mimeType)))
                    stage("image_${cycle}_${index}_invoke_done", hold = true)
                }
                queryList.forEachIndexed { index, query ->
                    stage("query_${cycle}_${index}_invoke_begin")
                    val begin = SystemClock.elapsedRealtime()
                    val vector = current.computeEmbedding(listOf(InputData.Text("task: search result | query: $query"))).embedding
                    val ms = SystemClock.elapsedRealtime() - begin
                    queries.put(vectorRow(vector).put("query", query).put("cycle", cycle).put("ms", ms))
                    stage("query_${cycle}_${index}_invoke_done", hold = true)
                }
            }
            report.put("status", "complete")
        } catch (failure: Throwable) {
            report.put("status", "failed").put("errorType", failure.javaClass.name)
                .put("error", failure.message ?: "")
            Log.e(TAG, "run=$name failed type=${failure.javaClass.simpleName}", failure)
        } finally {
            runCatching { stage("close_begin", safe = false) }
                .onFailure { Log.e(TAG, "cannot record close_begin", it) }
            val begin = SystemClock.elapsedRealtime()
            try { engine?.close() } catch (failure: Throwable) {
                report.put("closeError", failure.javaClass.name).put("status", "failed")
            }
            report.put("closeMs", SystemClock.elapsedRealtime() - begin)
            report.put("totalMs", SystemClock.elapsedRealtime() - started)
            runCatching { stage("close_done", hold = true, safe = false) }
                .onFailure { Log.e(TAG, "cannot record close_done", it) }
            Log.i(TAG, "run=$name done status=${report.getString("status")} openMs=${report.optLong("openMs", -1)} images=${images.length()} queries=${queries.length()}")
        }
    }

    private fun vectorRow(vector: FloatArray): JSONObject {
        require(vector.isNotEmpty() && vector.all { it.isFinite() }) { "invalid embedding" }
        val size = minOf(256, vector.size)
        val norm = sqrt((0 until size).sumOf { vector[it].toDouble() * vector[it] })
        require(norm > 0.0) { "zero embedding" }
        return JSONObject().put("full_vector", JSONArray(vector.toList()))
            .put("vector", JSONArray(List(size) { vector[it] / norm }))
            .put("returnedNorm", sqrt(vector.sumOf { it.toDouble() * it }))
    }

    private fun environment(): JSONObject {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        return JSONObject().put("thermal", getSystemService(PowerManager::class.java).currentThermalStatus)
            .put("batteryPercent", if (level < 0) -1 else level * 100 / scale)
            .put("batteryTemperatureTenthsC", battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1)
            .put("charging", battery?.let(::isChargingBatteryIntent) ?: false)
            .put("pssKb", Debug.getPss()).put("nativeHeapBytes", Debug.getNativeHeapAllocatedSize())
    }

    private fun asset(id: Long): AssetRef {
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
        val columns = arrayOf(
            MediaStore.Images.Media.WIDTH, MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.ORIENTATION,
            MediaStore.Images.Media.SIZE, MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.RELATIVE_PATH,
        )
        return contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            check(cursor.moveToFirst()) { "image unavailable" }
            val modifiedMillis = cursor.getLong(5) * 1000L
            AssetRef(
                id = AssetId(id), uri = uri.toString(), revision = 0,
                sizeBytes = cursor.getLong(4), modifiedMillis = modifiedMillis,
                orientationDegrees = cursor.getInt(3), mimeType = cursor.getString(2),
                thumbnailPath = null,
                isScreenshot = cursor.getString(6)?.contains("Screenshots", ignoreCase = true) == true,
                width = cursor.getInt(0), height = cursor.getInt(1),
            )
        } ?: error("image unavailable")
    }

    private companion object {
        const val TAG = "LumaEmbeddingProbe"
        val busy = AtomicBoolean(false)
    }
}
