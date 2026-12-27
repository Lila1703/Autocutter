package de.linus.autocutter

import android.app.Application
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import de.linus.autocutter.analysis.AnalysisStore
import de.linus.autocutter.analysis.AnalysisWorker
import de.linus.autocutter.analysis.DetectionSettings
import de.linus.autocutter.analysis.MotionCurve
import de.linus.autocutter.analysis.Segment
import de.linus.autocutter.analysis.SegmentBuilder
import de.linus.autocutter.export.ExportMode
import de.linus.autocutter.export.ExportWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

data class VideoRef(val uri: Uri, val name: String, val cacheKey: String)

sealed interface Screen {
    data class Pick(val error: String? = null) : Screen
    data class Analyzing(val video: VideoRef, val progress: Float) : Screen
    data class Review(
        val video: VideoRef,
        val curve: MotionCurve,
        val settings: DetectionSettings,
        /** Werte, mit denen jedes neue Video startet. */
        val defaults: DetectionSettings,
        val segments: List<Segment>,
        /** Von Hand geändert; neue Einstellungen würden das verwerfen. */
        val edited: Boolean = false,
        val selectedId: Int? = null,
        /** Einstellungen, die auf Bestätigung warten, weil sie Handkorrekturen verwerfen. */
        val pendingSettings: DetectionSettings? = null,
        val export: ExportState? = null,
    ) : Screen
}

sealed interface ExportState {
    data class Running(val progress: Float) : ExportState
    data class Done(val outputs: List<Uri>) : ExportState
    data class Failed(val message: String) : ExportState
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val resolver = app.contentResolver
    private val work = WorkManager.getInstance(app)
    private val store = AnalysisStore(app)
    private val prefs = app.getSharedPreferences("session", 0)
    private val defaultPrefs = app.getSharedPreferences("defaults", 0)
    private var watcher: Job? = null

    private val _screen = MutableStateFlow<Screen>(Screen.Pick())
    val screen = _screen.asStateFlow()

    init {
        restore()
    }

    fun open(uri: Uri) {
        viewModelScope.launch {
            val video = withContext(Dispatchers.IO) {
                runCatching {
                    // Manche Anbieter vergeben keine dauerhaften Rechte; dann gilt der Zugriff bis zum Beenden.
                    runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    describe(uri)
                }.getOrNull()
            }
            if (video == null) {
                _screen.value = Screen.Pick("Die Datei konnte nicht geöffnet werden.")
                return@launch
            }
            saveSession(video)
            val curve = withContext(Dispatchers.IO) { store.load(video.cacheKey) }
            if (curve != null) {
                showReview(video, curve)
            } else {
                val request = AnalysisWorker.request(uri, video.cacheKey)
                work.enqueueUniqueWork(AnalysisWorker.NAME, ExistingWorkPolicy.REPLACE, request)
                _screen.value = Screen.Analyzing(video, 0f)
                watchAnalysis(video, request.id)
            }
        }
    }

    fun cancelAnalysis() {
        work.cancelUniqueWork(AnalysisWorker.NAME)
        close()
    }

    fun close() {
        watcher?.cancel()
        prefs.edit { clear() }
        _screen.value = Screen.Pick()
    }

    // --- Szenen bearbeiten ---

    fun applySettings(settings: DetectionSettings) {
        review { if (it.edited) it.copy(pendingSettings = settings) else it.rebuilt(settings) }
        persistEdits()
    }

    fun confirmSettings(accept: Boolean) {
        review { if (accept && it.pendingSettings != null) it.rebuilt(it.pendingSettings) else it.copy(pendingSettings = null) }
        persistEdits()
    }

    /** Gilt für künftige Videos; die Szenen des offenen Videos bleiben, wie sie sind. */
    fun saveDefaults(settings: DetectionSettings) {
        defaultPrefs.edit { putSettings(settings) }
        review { it.copy(defaults = settings) }
    }

    fun select(id: Int?) = review { it.copy(selectedId = id) }

    fun setEnabled(id: Int, enabled: Boolean) = editSegments { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }

    /** Verschiebt Anfang und Ende, höchstens bis zu den Nachbarszenen. */
    fun resize(id: Int, startUs: Long, endUs: Long) = review { state ->
        val i = state.segments.indexOfFirst { it.id == id }
        if (i < 0) return@review state
        val old = state.segments[i]
        val min = state.segments.getOrNull(i - 1)?.endUs ?: 0L
        val max = state.segments.getOrNull(i + 1)?.startUs ?: state.curve.durationUs
        val start = if (startUs != old.startUs) startUs.coerceIn(min, maxOf(min, old.endUs - MIN_SCENE_US)) else old.startUs
        val end = if (endUs != old.endUs) endUs.coerceIn(minOf(max, start + MIN_SCENE_US), max) else old.endUs
        state.copy(edited = true, segments = state.segments.toMutableList().also { it[i] = old.copy(startUs = start, endUs = end) })
    }

    /** Legt rund um [positionUs] eine neue Szene an, sofern dort noch keine ist. */
    fun addSegment(positionUs: Long) = review { state ->
        if (state.segments.any { positionUs in it.startUs..it.endUs }) return@review state
        val min = state.segments.lastOrNull { it.endUs < positionUs }?.endUs ?: 0L
        val max = state.segments.firstOrNull { it.startUs > positionUs }?.startUs ?: state.curve.durationUs
        val id = (state.segments.maxOfOrNull { it.id } ?: -1) + 1
        val segment = Segment(id, maxOf(min, positionUs - NEW_SCENE_HALF_US), minOf(max, positionUs + NEW_SCENE_HALF_US))
        state.copy(edited = true, selectedId = id, segments = (state.segments + segment).sortedBy { it.startUs })
    }

    /** Sichert die Bearbeitung, z. B. nach dem Loslassen eines Griffs. */
    fun persistEdits() {
        val state = _screen.value as? Screen.Review ?: return
        prefs.edit {
            putSettings(state.settings)
            if (state.edited) {
                putString("segments", state.segments.joinToString(";") { "${it.id},${it.startUs},${it.endUs},${it.enabled}" })
            } else {
                remove("segments")
            }
        }
    }

    // --- Export ---

    fun export(mode: ExportMode) {
        val state = _screen.value as? Screen.Review ?: return
        val selected = state.segments.filter { it.enabled }
        if (selected.isEmpty()) return
        if (selected.size > ExportWorker.MAX_SEGMENTS) {
            review { it.copy(export = ExportState.Failed("Mehr als ${ExportWorker.MAX_SEGMENTS} Szenen auf einmal gehen nicht. Überbrücke längere Pausen.")) }
            return
        }
        val request = ExportWorker.request(state.video.uri, state.video.name.substringBeforeLast('.'), state.curve.durationUs, selected, mode)
        work.enqueueUniqueWork(ExportWorker.NAME, ExistingWorkPolicy.REPLACE, request)
        review { it.copy(export = ExportState.Running(0f)) }
        viewModelScope.launch {
            work.getWorkInfoByIdFlow(request.id).collect { info ->
                val next = when (info?.state) {
                    null -> return@collect
                    WorkInfo.State.SUCCEEDED -> ExportState.Done(ExportWorker.outputUris(info.outputData))
                    WorkInfo.State.FAILED ->
                        ExportState.Failed(info.outputData.getString(ExportWorker.KEY_ERROR) ?: "Der Export ist fehlgeschlagen.")
                    WorkInfo.State.CANCELLED -> null
                    else -> ExportState.Running(info.progress.getFloat(ExportWorker.KEY_PROGRESS, 0f))
                }
                review { if (it.video == state.video) it.copy(export = next) else it }
            }
        }
    }

    fun cancelExport() {
        work.cancelUniqueWork(ExportWorker.NAME)
    }

    fun dismissExport() = review { it.copy(export = null) }

    // --- intern ---

    private fun review(change: (Screen.Review) -> Screen.Review) = _screen.update { if (it is Screen.Review) change(it) else it }

    private fun editSegments(change: (List<Segment>) -> List<Segment>) {
        review { it.copy(edited = true, segments = change(it.segments)) }
        persistEdits()
    }

    private fun Screen.Review.rebuilt(settings: DetectionSettings) =
        copy(settings = settings, segments = SegmentBuilder.build(curve, settings), edited = false, selectedId = null, pendingSettings = null)

    private fun showReview(video: VideoRef, curve: MotionCurve) {
        val defaults = defaultPrefs.getSettings(DetectionSettings())
        val settings = prefs.getSettings(defaults)
        val saved = prefs.getString("segments", null)?.let { text ->
            runCatching {
                text.split(";").filter { it.isNotEmpty() }.map {
                    val (id, start, end, enabled) = it.split(",")
                    Segment(id.toInt(), start.toLong(), end.toLong(), enabled.toBoolean())
                }
            }.getOrNull()
        }
        _screen.value = Screen.Review(video, curve, settings, defaults, saved ?: SegmentBuilder.build(curve, settings), edited = saved != null)
        persistEdits()
    }

    private fun SharedPreferences.Editor.putSettings(settings: DetectionSettings) {
        putFloat("sensitivity", settings.sensitivity)
        putLong("padding", settings.paddingUs)
        putLong("gap", settings.mergeGapUs)
    }

    private fun SharedPreferences.getSettings(fallback: DetectionSettings) = DetectionSettings(
        getFloat("sensitivity", fallback.sensitivity),
        getLong("padding", fallback.paddingUs),
        getLong("gap", fallback.mergeGapUs),
    )

    private fun watchAnalysis(video: VideoRef, id: java.util.UUID) {
        watcher?.cancel()
        watcher = viewModelScope.launch {
            work.getWorkInfoByIdFlow(id).collect { info ->
                when (info?.state) {
                    null -> Unit
                    WorkInfo.State.SUCCEEDED -> {
                        val curve = withContext(Dispatchers.IO) { store.load(video.cacheKey) }
                        if (curve != null) showReview(video, curve) else fail("Das Analyseergebnis fehlt. Bitte erneut versuchen.")
                        watcher?.cancel()
                    }
                    WorkInfo.State.FAILED -> fail(info.outputData.getString(AnalysisWorker.KEY_ERROR) ?: "Die Analyse ist fehlgeschlagen.")
                    WorkInfo.State.CANCELLED -> close()
                    else -> _screen.value = Screen.Analyzing(video, info.progress.getFloat(AnalysisWorker.KEY_PROGRESS, 0f))
                }
            }
        }
    }

    private fun fail(message: String) {
        close()
        _screen.value = Screen.Pick(message)
    }

    private fun restore() {
        val uri = prefs.getString("uri", null)?.let(Uri::parse) ?: return
        val video = VideoRef(uri, prefs.getString("name", null) ?: return, prefs.getString("key", null) ?: return)
        viewModelScope.launch {
            val (readable, curve) = withContext(Dispatchers.IO) {
                val ok = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.close() }.isSuccess
                ok to store.load(video.cacheKey)
            }
            if (_screen.value !is Screen.Pick) return@launch
            val running = work.getWorkInfosForUniqueWork(AnalysisWorker.NAME).let { future ->
                withContext(Dispatchers.IO) { future.get() }.firstOrNull { !it.state.isFinished }
            }
            when {
                !readable -> prefs.edit { clear() }
                curve != null -> showReview(video, curve)
                running != null -> watchAnalysis(video, running.id)
                else -> prefs.edit { clear() }
            }
        }
    }

    private fun saveSession(video: VideoRef) = prefs.edit {
        clear()
        putString("uri", video.uri.toString())
        putString("name", video.name)
        putString("key", video.cacheKey)
    }

    private fun describe(uri: Uri): VideoRef {
        var name = "Video"
        var fingerprint = uri.toString()
        resolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
                for (column in listOf(OpenableColumns.SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)) {
                    c.getColumnIndex(column).takeIf { it >= 0 }?.let { fingerprint += "|" + c.getString(it) }
                }
            }
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(fingerprint.toByteArray())
        return VideoRef(uri, name, hash.take(12).joinToString("") { "%02x".format(it) })
    }

    private companion object {
        const val MIN_SCENE_US = 1_000_000L
        const val NEW_SCENE_HALF_US = 5_000_000L
    }
}
