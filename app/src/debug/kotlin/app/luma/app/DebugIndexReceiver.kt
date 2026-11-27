package app.luma.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import app.luma.app.people.PeopleMaintenanceScheduler
import app.luma.core.data.ml.Embedding
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.search.SearchAttributes
import app.luma.core.ml.client.AssetRefResolver
import app.luma.core.ml.client.MlClient
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.work.IndexScheduler
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.core.model.AnalysisVersions
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.FaceId
import app.luma.core.model.ImageQuery
import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaId
import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import app.luma.core.model.PersonCorrection
import app.luma.core.model.PersonId
import app.luma.core.model.SearchQuery
import app.luma.core.preferences.SettingKeys
import java.io.File
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Debug-only entry point for the real indexing path, used by device qualification and automation.
 * It is contributed by the `debug` source set only, so release builds never expose it.
 */
class DebugIndexReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as LumaApplication
        Log.i("LumaIndex", "debug receive ${intent.action}")
        when (intent.action) {
            "app.luma.debug.CUTOUT_PROBE" -> {
                val id = intent.getLongExtra("mediaId", -1)
                if (id <= 0) return
                app.onboardingScope.launch(Dispatchers.IO) {
                    val start = android.os.SystemClock.elapsedRealtime()
                    try {
                        val result =
                            app.graph.mlGateway.segmentSubject(
                                MediaId(id),
                                NormPoint(
                                    intent.getFloatExtra("x", 0.5f),
                                    intent.getFloatExtra("y", 0.5f),
                                ),
                                "debug.cutout",
                            )
                        val detail =
                            when (result) {
                                is app.luma.core.data.ml.SubjectCutoutResult.Ok ->
                                    "ready source=${result.source} coverage=${result.coverage}"
                                is app.luma.core.data.ml.SubjectCutoutResult.Failure ->
                                    "failure=${result.reason}"
                            }
                        Log.i(
                            "LumaCutout",
                            "$detail elapsedMs=${android.os.SystemClock.elapsedRealtime()-start}",
                        )
                    } catch (error: Exception) {
                        Log.e("LumaCutout", "probe failed", error)
                    }
                }
            }
            "app.luma.debug.REGROUP_PEOPLE" -> {
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val changed =
                            (app.graph.peopleRepository
                                    as app.luma.core.data.people.CatalogPeopleRepository)
                                .rebuildAutomaticGroups()
                        Log.i("LumaPeople", "clean regroup completed changed=$changed")
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "clean regroup failed", error)
                    }
                }
            }
            "app.luma.debug.REBUILD_PEOPLE_NOW" -> {
                // Direct in-process generation. WorkManager's foreground worker is rejected when
                // the app is not visibly resumed (ForegroundServiceStartNotAllowedException), which
                // makes device and emulator qualification brittle; this runs under the app scope.
                val force = intent.getBooleanExtra("force", true)
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val start = android.os.SystemClock.elapsedRealtime()
                        val changed =
                            (app.graph.peopleRepository
                                    as app.luma.core.data.people.CatalogPeopleRepository)
                                .rebuildAutomaticGroups(force)
                        Log.i(
                            "LumaPeople",
                            "direct rebuild changed=$changed force=$force " +
                                "ms=${android.os.SystemClock.elapsedRealtime() - start}",
                        )
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "direct rebuild failed", error)
                    }
                }
            }
            "app.luma.debug.RUN_PEOPLE_MAINTENANCE" -> {
                val force = intent.getBooleanExtra("force", false)
                PeopleMaintenanceScheduler.scheduleNow(context, force)
                Log.i("LumaPeople", "durable maintenance requested force=$force")
            }
            "app.luma.debug.LIGHT_REFRESH_PEOPLE" -> {
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val start = android.os.SystemClock.elapsedRealtime()
                        val scanAll = intent.getBooleanExtra("scanAll", false)
                        val attached =
                            (app.graph.peopleRepository
                                    as app.luma.core.data.people.CatalogPeopleRepository)
                                .lightRefreshNow(scanAll)
                        Log.i(
                            "LumaPeople",
                            "light refresh attached=$attached scanAll=$scanAll " +
                                "ms=${android.os.SystemClock.elapsedRealtime() - start}",
                        )
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "light refresh failed", error)
                    }
                }
            }
            "app.luma.debug.RECONCILE_PEOPLE" -> {
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val start = android.os.SystemClock.elapsedRealtime()
                        val merged =
                            (app.graph.peopleRepository
                                    as app.luma.core.data.people.CatalogPeopleRepository)
                                .reconcileDuplicatePeopleNow()
                        Log.i(
                            "LumaPeople",
                            "duplicate reconciliation merged=$merged " +
                                "ms=${android.os.SystemClock.elapsedRealtime() - start}",
                        )
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "duplicate reconciliation failed", error)
                    }
                }
            }
            "app.luma.debug.DETACH_ANCHORS" -> {
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val detached =
                            (app.graph.peopleRepository
                                    as app.luma.core.data.people.CatalogPeopleRepository)
                                .detachAnchoredClustersNow()
                        Log.i("LumaPeople", "anchor detachment detached=$detached")
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "anchor detachment failed", error)
                    }
                }
            }
            "app.luma.debug.NOT_A_FACE" -> {
                val faceIds =
                    intent
                        .getStringExtra("faces")
                        ?.split(',')
                        ?.mapNotNull { it.trim().toLongOrNull() }
                        .orEmpty()
                if (faceIds.isEmpty()) return
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        for (id in faceIds) {
                            app.graph.peopleRepository.correct(
                                PersonCorrection.NotAFace(FaceId(id))
                            )
                        }
                        (app.graph.peopleRepository
                                as app.luma.core.data.people.CatalogPeopleRepository)
                            .pruneEmptyAutomaticPeopleNow()
                        Log.i("LumaPeople", "not-a-face marked=${faceIds.size}")
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "not-a-face failed", error)
                    }
                }
            }
            "app.luma.debug.ATTACH_STRONG_PEOPLE" -> {
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val attached =
                            (app.graph.peopleRepository
                                    as app.luma.core.data.people.CatalogPeopleRepository)
                                .attachStrongToPeopleNow()
                        Log.i("LumaPeople", "person-level strong attached=$attached")
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "person-level strong failed", error)
                    }
                }
            }
            "app.luma.debug.MOVE_FACE" -> {
                val personId = intent.getLongExtra("personId", -1L)
                val faceId = intent.getLongExtra("faceId", -1L)
                if (personId <= 0L || faceId <= 0L) return
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val result =
                            app.graph.peopleRepository.correct(
                                PersonCorrection.MoveFace(FaceId(faceId), PersonId(personId))
                            )
                        Log.i(
                            "LumaPeople",
                            "manual move face=$faceId person=$personId result=$result",
                        )
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "manual move failed", error)
                    }
                }
            }
            "app.luma.debug.DETACH_FACE" -> {
                val personId = intent.getLongExtra("personId", -1L)
                val faceId = intent.getLongExtra("faceId", -1L)
                if (personId <= 0L || faceId <= 0L) return
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val result =
                            app.graph.peopleRepository.correct(
                                PersonCorrection.DetachFace(FaceId(faceId), PersonId(personId))
                            )
                        Log.i(
                            "LumaPeople",
                            "detach face=$faceId person=$personId result=$result",
                        )
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "detach failed", error)
                    }
                }
            }
            "app.luma.debug.RESET_FACE_AUTOMATIC" -> {
                val faceId = intent.getLongExtra("faceId", -1L)
                if (faceId <= 0L) return
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val reset =
                            (app.graph.peopleRepository
                                    as app.luma.core.data.people.CatalogPeopleRepository)
                                .resetFaceToAutomaticNow(faceId)
                        Log.i("LumaPeople", "reset face=$faceId reset=$reset")
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "reset face failed", error)
                    }
                }
            }
            "app.luma.debug.PRUNE_EMPTY_PERSON" -> {
                val personId = intent.getLongExtra("personId", -1L)
                if (personId <= 0L) return
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val pruned =
                            (app.graph.peopleRepository
                                    as app.luma.core.data.people.CatalogPeopleRepository)
                                .pruneEmptyPersonNow(personId)
                        Log.i("LumaPeople", "prune empty person=$personId pruned=$pruned")
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "prune empty person failed", error)
                    }
                }
            }
            "app.luma.debug.SPLIT_PERSON" -> {
                val personId = intent.getLongExtra("personId", -1L)
                val faceIds =
                    intent
                        .getStringExtra("faces")
                        ?.split(',')
                        ?.mapNotNull { it.trim().toLongOrNull() }
                        .orEmpty()
                if (personId <= 0L || faceIds.isEmpty()) return
                app.onboardingScope.launch(Dispatchers.IO) {
                    try {
                        val result =
                            app.graph.peopleRepository.correct(
                                PersonCorrection.Split(
                                    PersonId(personId),
                                    faceIds.map { FaceId(it) },
                                    null,
                                )
                            )
                        Log.i(
                            "LumaPeople",
                            "manual split person=$personId faces=${faceIds.size} result=$result",
                        )
                    } catch (error: Exception) {
                        Log.e("LumaPeople", "manual split failed", error)
                    }
                }
            }
            "app.luma.debug.SEARCH_TIMING" -> {
                val q = intent.getStringExtra("q")?.trim().orEmpty()
                if (q.isEmpty()) return
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val engine = app.graph.searchEngine
                        app.graph.mlGateway.hintSearchLikely()
                        val plan = engine.plan(SearchQuery(text = q))
                        val start = android.os.SystemClock.elapsedRealtime()
                        val result = engine.semanticHits(plan, coarse = false)
                        Log.i(
                            "LumaSearchDebug",
                            "interactive semantic hits=${result.first.size} unavailable=${result.second} encoder=${app.graph.mlGateway.textEncoderState()} ms=${android.os.SystemClock.elapsedRealtime() - start}",
                        )
                    } catch (error: Exception) {
                        Log.e("LumaSearchDebug", "interactive semantic probe failed", error)
                    } finally {
                        pending.finish()
                    }
                }
            }
            "app.luma.debug.ML_STATE" -> {
                val pending = goAsync()
                app.onboardingScope.launch {
                    val client = MlClient(context.applicationContext, AssetRefResolver.None)
                    try {
                        client.connect()
                        kotlinx.coroutines.delay(500)
                        if (intent.hasExtra("pause"))
                            client.setBulkPaused(intent.getBooleanExtra("pause", false))
                        val state = client.state.value
                        Log.i(
                            "LumaSearchDebug",
                            "runtime connected=${state.connected} mode=${state.mode} thermal=${state.thermalHeadroom} residency=${state.residency}",
                        )
                    } finally {
                        client.disconnect()
                        pending.finish()
                    }
                }
            }
            ACTION_EMBED_TEXT -> {
                val queryJson = intent.getStringExtra("queries") ?: "[]"
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val queries = withContext(Dispatchers.Default) { JSONArray(queryJson) }
                        val results = JSONArray()
                        for (i in 0 until minOf(queries.length(), 12)) {
                            val query = queries.getString(i).take(512)
                            val row = JSONObject().put("query", query)
                            when (val result = app.graph.mlGateway.embedText(query, null)) {
                                is Embedding.Ok -> {
                                    row.put("model", result.model)
                                    row.put("vector", JSONArray(result.vector.toList()))
                                }
                                is Embedding.Unavailable -> row.put("error", result.toString())
                            }
                            results.put(row)
                        }
                        withContext(Dispatchers.IO) {
                            File(context.filesDir, "search-query-vectors.json")
                                .writeText(results.toString())
                        }
                        Log.i(
                            "LumaSearchDebug",
                            "written files/search-query-vectors.json queries=${results.length()}",
                        )
                    } catch (t: Throwable) {
                        Log.e("LumaSearchDebug", "query diagnostic failed", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_FINISH_NOW -> {
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val result = app.graph.indexingControl.finishNow()
                        Log.i("LumaIndex", "debug finishNow -> $result")
                    } catch (t: Throwable) {
                        Log.e("LumaIndex", "debug finishNow failed", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_STATE -> {
                app.onboardingScope.launch {
                    val status = app.graph.indexingStatus.status.value
                    // The user-facing number is vectors in the active space; the ledger's per-run
                    // count is engineer-only and never reaches a notification or a screen.
                    val ledger =
                        app.graph.mlGateway.coverage(IndexSpace.Visual).firstOrNull()?.let {
                            "ledger=${it.done}/${it.total}"
                        } ?: "ledger=unreported"
                    Log.i(
                        "LumaIndex",
                        "debug status phase=${status.phase} wait=${status.waitingFor} " +
                            "searchable=${status.searchable}/${status.total} " +
                            "percent=${status.percent} $ledger spaces=${status.spaces}",
                    )
                }
            }
            ACTION_WORKER -> {
                IndexScheduler.indexFreshCapture(context)
                Log.i("LumaIndex", "debug index worker enqueued")
            }
            ACTION_BACKGROUND,
            ACTION_BACKGROUND_ARMED -> {
                // Arm a *keyed* capture window, exactly as the app does when it closes on a new
                // photo. The previous version enqueued an unkeyed request under a non-window unique
                // name, which is how a debug arming produced `window=fresh` on a row named
                // `luma-index-charging` — and how the successor was lost for 8 minutes.
                IndexScheduler.indexFreshCapture(context)
                Log.i("LumaIndex", "debug background index enqueued window=fresh")
            }
            ACTION_DOWNLOAD -> {
                val pack = intent.getStringExtra("pack") ?: return
                ModelDownloadWorker.enqueue(context, pack, allowMetered = true)
                Log.i("LumaIndex", "debug download pack=$pack")
            }
            ACTION_SET_AI -> {
                app.onboardingScope.launch {
                    try {
                        val store = app.graph.settingsStore
                        if (intent.getBooleanExtra("purge_faces", false)) {
                            app.graph.peopleRepository.setConsent(
                                FaceGroupingConsent.Declined,
                                purge = true,
                            )
                        }
                        if (intent.hasExtra("understanding"))
                            store.set(
                                SettingKeys.AiUnderstandEnabled,
                                intent.getBooleanExtra("understanding", false),
                            )
                        if (intent.hasExtra("read_text"))
                            store.set(
                                SettingKeys.AiReadText,
                                intent.getBooleanExtra("read_text", false),
                            )
                        if (intent.hasExtra("faces")) {
                            val on = intent.getBooleanExtra("faces", false)
                            store.set(SettingKeys.AiFaces, on)
                            app.graph.peopleRepository.setConsent(
                                if (on) FaceGroupingConsent.Granted
                                else FaceGroupingConsent.Declined
                            )
                        }
                        // Planning walks the whole library over binder; it must never be awaited
                        // inside a broadcast receiver (that ANR killed the process and the worker).
                        Log.i("LumaIndex", "debug ai settings applied")
                        app.graph.mlGateway.enqueueLibraryIndex()
                        Log.i("LumaIndex", "debug plan enqueued")
                    } catch (t: Throwable) {
                        Log.e("LumaIndex", "debug ai settings failed", t)
                    }
                }
            }
            ACTION_PLAN -> {
                app.onboardingScope.launch {
                    try {
                        app.graph.mlGateway.enqueueLibraryIndex()
                        Log.i("LumaIndex", "debug library plan enqueued")
                    } catch (t: Throwable) {
                        Log.e("LumaIndex", "debug library plan failed", t)
                    }
                }
            }
            ACTION_SEARCH_PROBE -> {
                val q = intent.getStringExtra("q")?.trim().orEmpty()
                if (q.isEmpty()) return
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val engine = app.graph.searchEngine
                        val index = app.graph.searchIndex
                        val plan = engine.plan(SearchQuery(text = q))
                        val out = StringBuilder(64 * 1024)
                        out.appendLine("query=$q")
                        out.appendLine("fts=${plan.fts}")
                        out.appendLine("semantic=${plan.semanticText}")
                        out.appendLine("indexSize=${index.size}")
                        out.appendLine("spaceModel=${index.modelName()}")
                        out.appendLine("exact=${engine.textHits(plan).size}")
                        when (val e = app.graph.mlGateway.embedText(q, "debug.probe")) {
                            is Embedding.Ok -> {
                                val v = FlatVectorIndex.normalized(e.vector)
                                out.appendLine("model=${e.model}")
                                out.appendLine("dim=${v.size}")
                                out.appendLine("norm=" + sqrt(v.sumOf { (it * it).toDouble() }))
                                out.appendLine("vector=" + v.joinToString(","))
                                // Raw ranked list, no floor and no UI cut, so the caller can see
                                // the real score distribution rather than only surviving hits.
                                val scanned = index.search(v, null, 600, coarse = false)
                                out.appendLine("scan=${scanned.size}")
                                for (s in scanned) out.appendLine("hit=${s.mediaId},${s.score}")
                                val ui = engine.semanticHits(plan, coarse = false).first
                                out.appendLine("ui=${ui.size}")
                                for (h in ui) out.appendLine("uihit=${h.mediaId.value},${h.score}")
                                // Component evidence: the same corpus scored against colour and
                                // garment queries separately, with the hybrid band applied.
                                val attributes = SearchAttributes.parse(q)
                                out.appendLine("attributes=${attributes?.label ?: "none"}")
                                if (attributes != null) {
                                    val colour =
                                        when (
                                            val c =
                                                app.graph.mlGateway.embedText(
                                                    attributes.colour,
                                                    "debug.probe.colour",
                                                )
                                        ) {
                                            is Embedding.Ok -> FlatVectorIndex.normalized(c.vector)
                                            is Embedding.Unavailable -> null
                                        }
                                    val item =
                                        when (
                                            val t =
                                                app.graph.mlGateway.embedText(
                                                    attributes.item,
                                                    "debug.probe.item",
                                                )
                                        ) {
                                            is Embedding.Ok -> FlatVectorIndex.normalized(t.vector)
                                            is Embedding.Unavailable -> null
                                        }
                                    if (colour != null && item != null) {
                                        val stored = index.vectorsFor(scanned.map { it.mediaId })
                                        val rows = scanned.mapNotNull { candidate ->
                                            val vector =
                                                stored[candidate.mediaId] ?: return@mapNotNull null
                                            doubleArrayOf(
                                                candidate.mediaId.toDouble(),
                                                dot(v, vector).toDouble(),
                                                dot(colour, vector).toDouble(),
                                                dot(item, vector).toDouble(),
                                            )
                                        }
                                        val topFull = rows.maxOf { it[1] }.coerceAtLeast(1e-3)
                                        val topColour = rows.maxOf { it[2] }.coerceAtLeast(1e-3)
                                        val topItem = rows.maxOf { it[3] }.coerceAtLeast(1e-3)
                                        out.appendLine(
                                            "componentTop full=$topFull colour=$topColour item=$topItem"
                                        )
                                        rows
                                            .sortedByDescending { it[1] }
                                            .take(20)
                                            .forEach { r ->
                                                val cRatio = r[2] / topColour
                                                val iRatio = r[3] / topItem
                                                val pass = cRatio >= 0.90 && iRatio >= 0.90
                                                out.appendLine(
                                                    "component=${r[0].toLong()},${r[1]},${cRatio},${iRatio},$pass"
                                                )
                                            }
                                    }
                                }
                            }
                            is Embedding.Unavailable -> out.appendLine("unavailable=${e.reason}")
                        }
                        val dir = File(context.filesDir, "search-probe").apply { mkdirs() }
                        val file = File(dir, "probe-${System.currentTimeMillis()}.txt")
                        file.writeText(out.toString())
                        Log.i("LumaSearch", "probe written q=\"$q\" -> ${file.absolutePath}")
                    } catch (t: Throwable) {
                        Log.e("LumaSearch", "probe failed", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
            "app.luma.debug.IMAGE_PROBE" -> {
                // Exercises the exact image-query path the viewer uses: plan -> optional stored
                // vector -> on-demand EmbedImage -> semantic ranking. Writes scores, not pictures.
                val id = intent.getLongExtra("mediaId", -1L)
                if (id <= 0) return
                val hasRegion =
                    intent.hasExtra("left") &&
                        intent.hasExtra("top") &&
                        intent.hasExtra("right") &&
                        intent.hasExtra("bottom")
                val region =
                    if (hasRegion)
                        NormBox(
                            intent.getFloatExtra("left", 0f),
                            intent.getFloatExtra("top", 0f),
                            intent.getFloatExtra("right", 1f),
                            intent.getFloatExtra("bottom", 1f),
                        )
                    else null
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val engine = app.graph.searchEngine
                        val index = app.graph.searchIndex
                        val out = StringBuilder(16 * 1024)
                        out.appendLine("mediaId=$id region=$region")
                        out.appendLine("storedVector=${index.vectorOf(id) != null}")
                        out.appendLine("indexSize=${index.size}")
                        out.appendLine("encoder=${app.graph.mlGateway.textEncoderState()}")
                        val plan = engine.plan(SearchQuery(image = ImageQuery(MediaId(id), region)))
                        val t0 = android.os.SystemClock.elapsedRealtime()
                        val coarse = engine.semanticHits(plan, coarse = true)
                        out.appendLine(
                            "coarse hits=${coarse.first.size} reason=${coarse.second} " +
                                "ms=${android.os.SystemClock.elapsedRealtime()-t0}"
                        )
                        val t1 = android.os.SystemClock.elapsedRealtime()
                        val fine = engine.semanticHits(plan, coarse = false)
                        out.appendLine(
                            "fine hits=${fine.first.size} reason=${fine.second} " +
                                "ms=${android.os.SystemClock.elapsedRealtime()-t1}"
                        )
                        for (h in fine.first.take(40)) out.appendLine(
                            "hit=${h.mediaId.value},${h.score},${h.evidence}"
                        )
                        val dir = File(context.filesDir, "search-probe").apply { mkdirs() }
                        val file = File(dir, "image-${System.currentTimeMillis()}.txt")
                        file.writeText(out.toString())
                        Log.i(
                            "LumaSearch",
                            "image probe id=$id region=$region stored=${index.vectorOf(id) != null} " +
                                "coarse=${coarse.first.size}/${coarse.second} " +
                                "fine=${fine.first.size}/${fine.second} -> ${file.absolutePath}",
                        )
                    } catch (t: Throwable) {
                        Log.e("LumaSearch", "image probe failed", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
            "app.luma.debug.IMAGE_SEARCH_PROBE" -> {
                // The exact repository the Search surface collects: coarse -> final phases,
                // delivered hits, and the reason a phase was unavailable. Headless, so image
                // search can be qualified without the picker or the UI.
                val id = intent.getLongExtra("mediaId", -1L)
                if (id <= 0) return
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        app.graph.mlGateway.hintSearchLikely()
                        val query = SearchQuery(image = ImageQuery(MediaId(id)))
                        val out = StringBuilder(32 * 1024)
                        out.appendLine("mediaId=$id")
                        out.appendLine("query=$query")
                        out.appendLine("indexSize=${app.graph.searchIndex.size}")
                        out.appendLine("storedVector=${app.graph.searchIndex.vectorOf(id) != null}")
                        out.appendLine("encoder=${app.graph.mlGateway.textEncoderState()}")
                        val started = android.os.SystemClock.elapsedRealtime()
                        val completed =
                            withTimeoutOrNull(20_000) {
                                app.graph.searchRepository.search(query).collect { r ->
                                    val ms = android.os.SystemClock.elapsedRealtime() - started
                                    out.appendLine(
                                        "phase=${r.phase} hits=${r.hits.size} " +
                                            "partial=${r.partial} unavailable=${r.unavailableReason} ms=$ms"
                                    )
                                    for (h in r.hits.take(40)) {
                                        out.appendLine(
                                            "  hit=${h.mediaId.value},${h.score},${h.evidence}"
                                        )
                                    }
                                    Log.i(
                                        "LumaSearchProbe",
                                        "image phase=${r.phase} hits=${r.hits.size} " +
                                            "unavailable=${r.unavailableReason} ms=$ms",
                                    )
                                }
                            }
                        if (completed == null) out.appendLine("timeout after 20s")
                        out.appendLine(
                            "totalMs=${android.os.SystemClock.elapsedRealtime() - started}"
                        )
                        val dir = File(context.filesDir, "search-probe").apply { mkdirs() }
                        val file = File(dir, "ui-image-${System.currentTimeMillis()}.txt")
                        file.writeText(out.toString())
                        Log.i("LumaSearchProbe", "written ${file.absolutePath}")
                    } catch (t: Throwable) {
                        Log.e("LumaSearchProbe", "image search probe failed", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_CALIBRATE_FACES -> {
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val report =
                            app.graph.faceCalibration.report(AnalysisVersions.FacesYuNetArcFaceR50)
                        for (line in report.format().lineSequence()) Log.i("LumaFaceCal", line)
                        // Pull with: adb exec-out run-as <pkg> cat files/face-calibration.txt
                        File(context.filesDir, "face-calibration.txt").writeText(report.format())
                        Log.i("LumaFaceCal", "written files/face-calibration.txt")
                    } catch (t: Throwable) {
                        Log.e("LumaFaceCal", "calibration failed", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_RESET_PACK -> {
                val packId = intent.getStringExtra("pack") ?: return
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val pack = ModelCatalog.packs.firstOrNull { it.id == packId }
                        if (pack == null) {
                            Log.w("LumaIndex", "debug reset pack unknown=$packId")
                            return@launch
                        }
                        val deleted =
                            ModelPackManager(File(context.filesDir, "models")).delete(pack)
                        val client = MlClient(context.applicationContext, AssetRefResolver.None)
                        client.connect()
                        try {
                            client.refreshModels()
                        } finally {
                            client.disconnect()
                        }
                        Log.i("LumaIndex", "debug reset pack=$packId deleted=$deleted refreshed")
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_SPACE_STATE -> {
                // What the catalog believes about the vector space; the `:ml` side logs the
                // authoritative record under the same tag via app.luma.debug.SPACE_STATE.
                val space = app.graph.mlGateway.semanticSpace()
                Log.i(
                    "LumaSpace",
                    "catalog state=${space.state} store=${space.storeId} token=${space.token}",
                )
            }
            ACTION_SPACE_DROP_OLD -> {
                // The explicit, one-way rollback cleanup: delete vectors of every space that is not
                // the active one. Never a side effect of publishing.
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val dropped = app.graph.searchIndex.deleteInactive()
                        Log.i("LumaSpace", "debug dropped $dropped inactive vector rows")
                    } catch (t: Throwable) {
                        Log.e("LumaSpace", "debug drop failed", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        val n = minOf(a.size, b.size)
        var acc = 0f
        for (i in 0 until n) acc += a[i] * b[i]
        return acc
    }

    companion object {
        const val ACTION_EMBED_TEXT = "app.luma.debug.EMBED_TEXT"
        const val ACTION_FINISH_NOW = "app.luma.debug.FINISH_NOW"
        const val ACTION_STATE = "app.luma.debug.INDEX_STATE"
        const val ACTION_WORKER = "app.luma.debug.INDEX_WORKER"
        const val ACTION_BACKGROUND = "app.luma.debug.INDEX_BACKGROUND"

        /** The name the qualification notes use; same action, so the documented command works. */
        const val ACTION_BACKGROUND_ARMED = "app.luma.debug.BACKGROUND"
        const val ACTION_DOWNLOAD = "app.luma.debug.DOWNLOAD_PACK"
        const val ACTION_SET_AI = "app.luma.debug.SET_AI"
        const val ACTION_PLAN = "app.luma.debug.INDEX_PLAN"
        const val ACTION_RESET_PACK = "app.luma.debug.RESET_PACK"
        const val ACTION_SEARCH_PROBE = "app.luma.debug.SEARCH_PROBE"
        const val ACTION_CALIBRATE_FACES = "app.luma.debug.CALIBRATE_FACES"
        const val ACTION_SPACE_STATE = "app.luma.debug.SPACE_STATE"
        const val ACTION_SPACE_DROP_OLD = "app.luma.debug.SPACE_DROP_OLD"
    }
}
