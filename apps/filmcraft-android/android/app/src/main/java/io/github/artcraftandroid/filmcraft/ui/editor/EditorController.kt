package io.github.artcraftandroid.filmcraft.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import io.github.artcraftandroid.filmcraft.core.CanvasSourceInfo
import io.github.artcraftandroid.filmcraft.core.CaptionInfo
import io.github.artcraftandroid.filmcraft.core.CaptionLook
import io.github.artcraftandroid.filmcraft.core.CaptionStatus
import io.github.artcraftandroid.filmcraft.core.ClipInfo
import io.github.artcraftandroid.filmcraft.core.ClipKind
import io.github.artcraftandroid.filmcraft.core.FormatInfo
import io.github.artcraftandroid.filmcraft.core.FxInstanceInfo
import io.github.artcraftandroid.filmcraft.core.RenderBarInfo
import io.github.artcraftandroid.filmcraft.core.GfxFontInfo
import io.github.artcraftandroid.filmcraft.core.GfxLayerInfo
import io.github.artcraftandroid.filmcraft.core.GfxTemplateInfo
import io.github.artcraftandroid.filmcraft.core.LaneKind
import io.github.artcraftandroid.filmcraft.core.MoveSpec
import io.github.artcraftandroid.filmcraft.core.ProjItemInfo
import io.github.artcraftandroid.filmcraft.core.MobileSession
import io.github.artcraftandroid.filmcraft.core.Renderer
import io.github.artcraftandroid.filmcraft.core.SessionStatus
import io.github.artcraftandroid.filmcraft.core.SpeechAudio
import io.github.artcraftandroid.filmcraft.core.SpeechSettings
import io.github.artcraftandroid.filmcraft.core.TextStyle
import io.github.artcraftandroid.filmcraft.core.TimelineInfo
import io.github.artcraftandroid.filmcraft.core.TransitionInfo
import io.github.artcraftandroid.filmcraft.engine.Engine
import io.github.artcraftandroid.filmcraft.engine.ProjectEntry
import io.github.artcraftandroid.filmcraft.engine.Projects
import io.github.artcraftandroid.filmcraft.engine.intoBitmap
import io.github.artcraftandroid.filmcraft.engine.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A tool's panel. */
sealed interface Panel {
    data object Speed : Panel
    data object Volume : Panel
    data object Fade : Panel
    data object Opacity : Panel
    data object Filters : Panel
    data object Effects : Panel
    /** The transition between [from] and [to] (either empty at the ends). */
    data class Transitions(val from: ULong?, val to: ULong?) : Panel
    /** Typing text: a new clip ([clip] empty), editing one, or a caption's words ([caption]). */
    data class TextInput(val clip: ULong?, val caption: ULong? = null) : Panel
    data object TextStyle : Panel
    data object AspectRatio : Panel
    data object Voiceover : Panel
    /** Captions: make them, and their look. */
    data object Captions : Panel
    /** Text to speech: new speech ([clip] empty) or saying a speech clip again. */
    data class Speech(val clip: ULong?) : Panel
    /** Fine trim, copy/paste, ripple delete, three-point, linked/sync toggles. */
    data object EditTools : Panel
    data object Markers : Panel
    data object History : Panel
    /** Clip gain, normalize, crossfade, track mute/solo, meter. */
    data object Gain : Panel
    /** Effect library, effect controls, keyframes, blend modes, masks, motion. */
    data object Fx : Panel
    /** Graphic clips: text/shape/pen layers, styles, templates. */
    data object Graphics : Panel
    /** Lumetri color: basic/creative/curves/wheels/HSL/vignette + scopes. */
    data object Color : Panel
    /** Script & transcript: text-based editing and the lined script. */
    data object Script : Panel
    /** Professional audio: track/clip mixer, inserts, sends, submixes,
     *  automation, audio effects, Essential Sound, loudness/true peak. */
    data object Mixer : Panel
    /** Project panel + Media Browser: bins, proxies, relink, collect. */
    data object Project : Panel
    /** Environment: workspaces, shortcuts, agent channel, stock/templates. */
    data object Environment : Panel
}

/** The tool bar's submenus. */
enum class Submenu { None, Retime, ClipAudio, AddAudio, Files }

/** Package 13: the one phone preview's two faces (original Source/Program monitors). */
enum class CanvasFace { Program, Source }

/** What a pinch/drag on the canvas moves: the view (zoom/pan) or the selected clip. */
enum class CanvasGestureMode { View, Clip }

/** What the editor needs from the rest of the app. */
interface EditorHost {
    fun tell(message: String)
    /** Ask the user for media: [kind] picks the picker; [onPicked] gets what they chose. */
    fun pick(kind: PickKind, onPicked: (List<Uri>) -> Unit)
    fun close()
    fun export()
    /** Ask for the microphone; [onGranted] runs once it may be used. */
    fun requestMicrophone(onGranted: () -> Unit)
    /** Ask where to save a new document (SAF create-document); null when cancelled. */
    fun createDocument(name: String, mime: String, onCreated: (Uri?) -> Unit)
}

enum class PickKind { PhotosAndVideos, FilesVisual, FilesAudio, ReplaceVisual, ExtractAudioVideo, CaptionFile, LutFile, AnyFile, FolderTree }

/**
 * The open project in the editor: the timeline as the engine last reported it, the playhead,
 * the picture at it, playback, the selection and the open tool. Every edit goes through [edit],
 * which runs it on the engine's command thread, re-reads the timeline and saves the project.
 */
@Stable
class EditorController(
    val engine: Engine,
    project: ProjectEntry,
    private val projects: Projects,
    private val scope: CoroutineScope,
    private val host: EditorHost,
) {
    private val session: MobileSession get() = engine.session

    var project by mutableStateOf(project)
        private set
    var timeline by mutableStateOf<TimelineInfo?>(null)
        private set
    var status by mutableStateOf<SessionStatus?>(null)
        private set
    var picture by mutableStateOf<ImageBitmap?>(null)
        private set
    var playhead by mutableLongStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    /** Live playback level in dBFS (very low when silent/stopped), for the meter. */
    var meterDb by mutableStateOf(-60.0)
        private set
    var panel by mutableStateOf<Panel?>(null)
    var submenu by mutableStateOf(Submenu.None)
    /** Timeline zoom; 0 until the timeline knows its width. */
    var pxPerSecond by mutableFloatStateOf(0f)
    /** The player's height (px) when the user has resized it, else 0 (55 % of the room). */
    var playerHeight by mutableFloatStateOf(0f)
    /** The player's height (px) last laid out without a panel: kept while one is open. */
    var basePlayerPx = 0f
    /** The side-by-side layout's player width fraction. */
    var sideFraction by mutableFloatStateOf(0f)
    /** Busy with something the user waits for (importing media). */
    var busy by mutableStateOf<String?>(null)
        private set
    /** Text being typed for a new text clip (shown on the preview until it is added). */
    var typing by mutableStateOf("")
    /** A clip is being dragged or trimmed: tools wait. */
    var gesture by mutableStateOf(false)

    // ---- package 13: Canvas Android ----
    var canvasFace by mutableStateOf(CanvasFace.Program)
        private set
    var canvasMode by mutableStateOf(CanvasGestureMode.Clip)
    var canvasSettingsOpen by mutableStateOf(false)
    var canvasSourcePickerOpen by mutableStateOf(false)
    var canvasFullscreen by mutableStateOf(false)
    var safeMargins by mutableStateOf(false)
    var rulersGuides by mutableStateOf(false)
    var transparencyGrid by mutableStateOf(false)
    /** Playback resolution choice: 1 = Full, 0.5 = 1/2, 0.25 = 1/4. */
    var canvasQuality by mutableFloatStateOf(1f)
    var loopPlayback by mutableStateOf(false)
    /** View zoom (1 = fit) and pan (px) in Vista mode; never touches the clip. */
    var viewZoom by mutableFloatStateOf(1f)
    var viewPanX by mutableFloatStateOf(0f)
    var viewPanY by mutableFloatStateOf(0f)
    var sourceInfo by mutableStateOf<CanvasSourceInfo?>(null)
        private set
    var sourcePicture by mutableStateOf<ImageBitmap?>(null)
        private set
    var sourcePlayhead by mutableLongStateOf(0L)
        private set
    var canvasItems by mutableStateOf<List<ProjItemInfo>>(emptyList())
        private set
    /** A canvas gesture is running: preview renders at a 540p proxy. */
    var canvasGestureActive by mutableStateOf(false)
        private set
    private var sourceFrameSeq = 0L

    val media = MediaCache(engine, scope)
    private var renderer: Renderer? = null
    private val player = Player()
    private var playJob: Job? = null
    private var saveJob: Job? = null
    private var lastSaved = -1L

    /** The preview's longest side in pixels (set by the preview from its size). */
    var previewSide = 720
        set(v) {
            field = v.coerceIn(160, 1280)
        }

    private data class FrameRequest(val time: Long, val draft: Boolean, val seq: Long)
    private val frameRequests = MutableStateFlow<FrameRequest?>(null)
    private var requestSeq = 0L
    private val bitmaps = arrayOfNulls<Bitmap>(2)
    private var nextBitmap = 0

    init {
        scope.launch { renderFrames() }
    }

    // ---- reading ----

    val rateNum: Long get() = timeline?.rateNum ?: 30L
    val rateDen: Long get() = timeline?.rateDen ?: 1L
    val duration: Long get() = timeline?.duration ?: 0L
    val frameTicks: Long get() = TimelineMath.tickOfFrame(1, rateNum, rateDen)

    val selectedClip: ClipInfo?
        get() {
            val id = timeline?.selected ?: return null
            return timeline?.lanes?.firstNotNullOfOrNull { l -> l.clips.firstOrNull { it.id == id } }
        }

    /** The selected caption (picked here, not in the engine: captions aren't clips). */
    var selectedCaption by mutableStateOf<ULong?>(null)

    val selectedCaptionInfo: CaptionInfo?
        get() {
            val id = selectedCaption ?: return null
            return timeline?.captions?.firstOrNull { it.id == id }
        }

    val selectedTransition: TransitionInfo?
        get() {
            val id = timeline?.selectedTransition ?: return null
            return timeline?.transitions?.firstOrNull { it.id == id }
        }

    fun laneOf(clip: ULong): io.github.artcraftandroid.filmcraft.core.LaneInfo? = timeline?.lanes?.firstOrNull { l -> l.clips.any { it.id == clip } }

    fun isMain(clip: ULong): Boolean = laneOf(clip)?.kind == LaneKind.MAIN

    val mainClips: List<ClipInfo> get() = timeline?.lanes?.firstOrNull { it.kind == LaneKind.MAIN }?.clips.orEmpty()

    // ---- loading and saving ----

    /** Open the project: load or create its engine project, then show it. */
    suspend fun load(fresh: Boolean) {
        val t = engine.command {
            if (fresh || !project.projectFile.isFile) newProject(project.name, project.width.toUInt(), project.height.toUInt(), 30u)
            else openProject(project.projectFile.absolutePath)
        }
        timeline = t
        playhead = t.playhead
        refreshStatus()
        newRenderer()
        if (fresh) save()
        lastSaved = t.revision.toLong()
        requestFrame(playhead, draft = false)
    }

    private suspend fun refreshStatus() {
        status = engine.command { poll() }
    }

    private suspend fun newRenderer() {
        val r = runCatching { engine.command { renderer() } }.getOrNull() ?: return
        renderer = r
        media.renderer = r
    }

    /** Re-read the timeline after an edit; a new revision gets a new renderer and a save. */
    suspend fun refresh() {
        val t = runCatching { engine.command { timeline() } }.getOrNull() ?: return
        val changed = t.revision != timeline?.revision
        timeline = t
        // an edit that shortens the video past the playhead brings it back to the end
        playhead = if (t.playhead > t.duration) engine.command { setPlayhead(t.duration) } else t.playhead
        refreshStatus()
        if (changed) {
            newRenderer()
            scheduleSave()
            refreshRenderBar()
        }
        requestFrame(playhead, draft = false)
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(400)
            save()
        }
    }

    /** Save the project file and its listing now. */
    suspend fun save() {
        val t = timeline ?: return
        if (t.revision.toLong() == lastSaved) return
        val path = project.projectFile.absolutePath
        runCatching { engine.command { saveProject(path) } }.onFailure { host.tell(it.userMessage) }.onSuccess {
            lastSaved = t.revision.toLong()
            val p = project.copy(duration = t.duration, width = t.width.toInt(), height = t.height.toInt(), opened = System.currentTimeMillis())
            project = p
            withContext(Dispatchers.IO) { projects.write(p) }
            val now = System.currentTimeMillis()
            if (now - lastPoster > 20_000 || !p.poster.isFile) {
                lastPoster = now
                savePoster()
            }
        }
    }

    private var lastPoster = 0L

    /** The first frame, small, for the project's card on Home. */
    private suspend fun savePoster() {
        val r = renderer ?: return
        val bmp = withContext(engine.thumbnails) { runCatching { r.frame(0, 360u, false, null).intoBitmap(null) }.getOrNull() } ?: return
        withContext(Dispatchers.IO) { projects.savePoster(project, bmp) }
    }

    /** Save and make the poster for Home (the first frame). */
    suspend fun close() {
        stop()
        captionJob?.let { job -> runCatching { engine.command { cancelCaptions(job) } } }
        saveJob?.cancel()
        save()
        savePoster()
        media.release()
        // the natural voices' model and export buffers aren't needed on Home
        withContext(Dispatchers.IO) { runCatching { io.github.artcraftandroid.filmcraft.core.trimMemory() } }
    }

    // ---- editing ----

    /**
     * Run an edit on the engine's command thread; then show the result. Playback stops first.
     * Errors become a message.
     */
    fun edit(block: MobileSession.() -> Unit) {
        stop()
        scope.launch {
            try {
                engine.command { block() }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
            refresh()
        }
    }

    /** An edit that runs in the background without stopping playback or saving (slider drags). */
    fun quickEdit(block: MobileSession.() -> Unit) {
        scope.launch {
            try {
                engine.command { block() }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
            refresh()
        }
    }

    fun undo() = edit { undo() }
    fun redo() = edit { redo() }

    fun select(clip: ULong?) {
        submenu = Submenu.None
        if (panel !is Panel.TextInput) panel = null
        selectedCaption = null
        quickEdit { select(clip) }
    }

    fun selectCaption(id: ULong) {
        submenu = Submenu.None
        if (panel !is Panel.TextInput && panel != Panel.Captions) panel = null
        selectedCaption = id
        if (timeline?.selected != null || timeline?.selectedTransition != null) quickEdit { select(null) }
    }

    fun selectTransition(t: TransitionInfo) {
        submenu = Submenu.None
        quickEdit { selectTransition(t.id) }
    }

    // ---- playhead and playback ----

    /** Move the playhead (the timeline scrolls under it); [draft] while the finger moves. */
    fun seek(t: Long, draft: Boolean = true) {
        if (playing) stop()
        val c = t.coerceIn(0L, duration.coerceAtLeast(0L))
        playhead = c
        requestFrame(c, draft)
        scope.launch { engine.command { setPlayhead(c) } }
    }

    /** The finger left the timeline: draw the frame at full quality. */
    fun settle() {
        requestFrame(playhead, draft = false)
    }

    fun step(frames: Int) {
        if (canvasFace == CanvasFace.Source) {
            val info = sourceInfo ?: return
            val ticks = TimelineMath.tickOfFrame(1, info.rateNum, info.rateDen)
            sourceSeek(sourcePlayhead + frames * ticks)
            return
        }
        val f = TimelineMath.frames(playhead, rateNum, rateDen) + frames
        seek(TimelineMath.tickOfFrame(f.coerceAtLeast(0), rateNum, rateDen), draft = false)
    }

    fun togglePlay() = if (playing) stop() else play()

    fun play() {
        if (canvasFace == CanvasFace.Source) {
            playSource()
            return
        }
        val end = duration
        if (end <= 0) return
        val t = timeline
        val loopIn = t?.markIn
        val loopOut = t?.markOut
        if (loopPlayback && loopIn != null && loopOut != null && loopOut > loopIn) {
            val from = if (playhead in loopIn until loopOut) playhead else loopIn
            playRange(from, (loopOut + frameTicks).coerceAtMost(end), back = null, loop = true)
            return
        }
        if (playhead >= end - frameTicks) playhead = 0
        playRange(playhead, end, back = null)
    }

    /** Play from [from] to [to], then stop there, or go back to [back] if given. */
    private fun playRange(from: Long, to: Long, back: Long?, loop: Boolean = false) {
        val r = renderer ?: return
        stop()
        val end = to.coerceIn(0L, duration)
        val start = from.coerceIn(0L, end)
        if (end - start < frameTicks) return
        playhead = start
        playing = true
        player.start(r, start, end)
        // the UI thread's dispatcher brings the display's frame clock (the view model's scope has none)
        playJob = scope.launch(androidx.compose.ui.platform.AndroidUiDispatcher.Main) {
            while (isActive && playing) {
                withFrameNanos { }
                val t = player.position().coerceAtMost(end)
                meterDb = player.levelDb
                playhead = t
                requestFrame(t, draft = true)
                if (t >= end) break
            }
            if (playing && isActive) {
                if (loop && loopPlayback) {
                    playRange(start, end, back, loop = true)
                } else {
                    playing = false
                    meterDb = -60.0
                    player.stop()
                    if (back != null) playhead = back.coerceIn(0L, duration)
                    engine.command { setPlayhead(playhead) }
                    requestFrame(playhead, draft = false)
                }
            }
        }
    }

    /** Play the transition between [from] and [to], start to end; the playhead stays at its end. */
    private fun previewTransition(from: ULong?, to: ULong?) {
        val tr = timeline?.transitions?.firstOrNull { it.from == from && it.to == to } ?: return
        playRange(tr.start, tr.start + tr.duration, back = null)
    }

    fun stop() {
        if (!playing) return
        playing = false
        playJob?.cancel()
        playJob = null
        player.stop()
        if (canvasFace == CanvasFace.Source) {
            val t = sourcePlayhead
            scope.launch {
                runCatching { engine.command { canvasSourceSetPlayhead(t) } }
                requestSourceFrame(t, draft = false)
            }
            return
        }
        val t = playhead
        scope.launch {
            engine.command { setPlayhead(t) }
            requestFrame(t, draft = false)
        }
    }

    // ---- package 13: canvas faces, source, loop, export frame ----

    fun switchCanvasFace(face: CanvasFace) {
        if (face == canvasFace) {
            if (face == CanvasFace.Source) openSourcePicker()
            return
        }
        stop()
        if (face == CanvasFace.Program) {
            canvasFace = face
            requestFrame(playhead, draft = false)
            return
        }
        val existing = sourceInfo
        val selectedItem = selectedClip?.item
        when {
            existing != null -> {
                canvasFace = face
                requestSourceFrame(sourcePlayhead, draft = false)
            }
            selectedItem != null -> openSource(selectedItem)
            else -> openSourcePicker()
        }
    }

    fun openSourcePicker() {
        canvasSourcePickerOpen = true
        scope.launch {
            val items = runCatching { engine.command { projectInfo() } }.getOrNull()?.items.orEmpty()
            canvasItems = items.filter { (it.hasVideo || it.hasAudio) && it.kind != "Sequence" && it.kind != "Script" }
        }
    }

    fun openSource(item: ULong) {
        stop()
        scope.launch {
            try {
                val info = engine.command { canvasSourceOpen(item) }
                sourceInfo = info
                sourcePlayhead = info.playhead
                canvasFace = CanvasFace.Source
                canvasSourcePickerOpen = false
                requestSourceFrame(info.playhead, draft = false)
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
        }
    }

    fun sourceSeek(t: Long) {
        val info = sourceInfo ?: return
        if (playing) stop()
        val c = t.coerceIn(info.start, (info.end - 1).coerceAtLeast(info.start))
        sourcePlayhead = c
        requestSourceFrame(c, draft = false)
        scope.launch { runCatching { engine.command { canvasSourceSetPlayhead(c) } } }
    }

    fun sourceMark(isIn: Boolean) {
        stop()
        scope.launch {
            try {
                sourceInfo = engine.command { canvasSourceMark(isIn, false) }
                refresh()
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
        }
    }

    /** Insert pushes later; Overwrite covers. The marked Source range lands at the playhead. */
    fun sourceEdit(insert: Boolean) {
        stop()
        scope.launch {
            try {
                engine.command { canvasSourceEdit(insert) }
                host.tell(if (insert) "Inserted on the timeline." else "Overwritten on the timeline.")
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
            refresh()
            sourceInfo = runCatching { engine.command { canvasSourceInfo() } }.getOrNull() ?: sourceInfo
        }
    }

    fun goEditPoint(next: Boolean) {
        if (canvasFace == CanvasFace.Source) return
        stop()
        scope.launch {
            val t = runCatching { engine.command { canvasGoEdit(next) } }.getOrNull() ?: return@launch
            playhead = t
            requestFrame(t, draft = false)
        }
    }

    fun exportFrame() {
        val source = canvasFace == CanvasFace.Source
        host.createDocument(if (source) "source-frame.png" else "frame.png", "image/png") { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                busy = "Exporting frame…"
                try {
                    val tmp = java.io.File(project.mediaDir.apply { mkdirs() }, "frame-export.png")
                    engine.command { canvasExportFrame(source, tmp.absolutePath) }
                    withContext(Dispatchers.IO) { projects.writeUri(uri, tmp) }
                    host.tell("Frame exported.")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
            }
        }
    }

    /** Gesture proxy: 540p while fingers move, full resolution on release. */
    fun canvasGestureStart() {
        if (canvasGestureActive) return
        canvasGestureActive = true
        if (canvasFace == CanvasFace.Source) requestSourceFrame(sourcePlayhead, draft = true)
        else requestFrame(playhead, draft = true)
    }

    fun canvasGestureEnd() {
        if (!canvasGestureActive) return
        canvasGestureActive = false
        if (canvasFace == CanvasFace.Source) requestSourceFrame(sourcePlayhead, draft = false)
        else requestFrame(playhead, draft = false)
    }

    fun canvasQualityChanged(q: Float) {
        canvasQuality = q
        if (canvasFace == CanvasFace.Source) requestSourceFrame(sourcePlayhead, draft = false)
        else requestFrame(playhead, draft = false)
    }

    fun resetView() {
        viewZoom = 1f
        viewPanX = 0f
        viewPanY = 0f
    }

    private fun playSource() {
        val info = sourceInfo ?: return
        val r = renderer ?: return
        val frameTicks = TimelineMath.tickOfFrame(1, info.rateNum, info.rateDen)
        val loopIn = info.markIn
        val loopOut = info.markOut
        val looping = loopPlayback && loopIn != null && loopOut != null && loopOut > loopIn
        val from = when {
            looping && sourcePlayhead !in loopIn!! until loopOut!! -> loopIn
            sourcePlayhead >= info.end - frameTicks -> info.start
            else -> sourcePlayhead
        }
        val to = if (looping) (loopOut!! + frameTicks).coerceAtMost(info.end) else info.end
        if (to - from < frameTicks) return
        stop()
        sourcePlayhead = from
        playing = true
        player.startSource(r, info.item, from, to)
        playJob = scope.launch(androidx.compose.ui.platform.AndroidUiDispatcher.Main) {
            while (isActive && playing) {
                withFrameNanos { }
                val t = player.position().coerceAtMost(to)
                meterDb = player.levelDb
                sourcePlayhead = t
                requestSourceFrame(t, draft = true)
                if (t >= to) break
            }
            if (playing && isActive) {
                if (looping && loopPlayback) {
                    sourcePlayhead = from
                    playSource()
                } else {
                    playing = false
                    meterDb = -60.0
                    player.stop()
                    runCatching { engine.command { canvasSourceSetPlayhead(sourcePlayhead) } }
                    requestSourceFrame(sourcePlayhead, draft = false)
                }
            }
        }
    }

    private fun requestSourceFrame(t: Long, draft: Boolean) {
        val info = sourceInfo ?: return
        val r = renderer ?: return
        val seq = ++sourceFrameSeq
        scope.launch {
            var side = (previewSide * canvasQuality).toInt().coerceAtLeast(160)
            if (draft && playing) side = (side * 3 / 4).coerceAtLeast(160)
            if (canvasGestureActive) side = side.coerceAtMost(540)
            val frame = withContext(engine.preview) {
                runCatching { r.thumbnail(info.item, t, side.toUInt(), null) }.getOrNull()
            } ?: return@launch
            if (seq != sourceFrameSeq) return@launch
            val bmp = frame.intoBitmap(null) ?: return@launch
            sourcePicture = bmp.asImageBitmap()
        }
    }


    private fun requestFrame(t: Long, draft: Boolean) {
        frameRequests.value = FrameRequest(t, draft, ++requestSeq)
    }

    private suspend fun renderFrames() {
        frameRequests.filterNotNull().collect { req ->
            val r = renderer ?: return@collect
            var side = (previewSide * canvasQuality).toInt().coerceAtLeast(160)
            if (req.draft && playing) side = (side * 3 / 4).coerceAtLeast(160)
            if (canvasGestureActive) side = side.coerceAtMost(540)
            val frame = withContext(engine.preview) { runCatching { r.frame(req.time, side.toUInt(), req.draft, null) }.getOrNull() } ?: return@collect
            val bmp = frame.intoBitmap(bitmaps[nextBitmap]) ?: return@collect
            bitmaps[nextBitmap] = bmp
            nextBitmap = 1 - nextBitmap
            picture = bmp.asImageBitmap()
            // a draft that is still the newest wish is redrawn properly once things settle
            if (req.draft && !playing && frameRequests.value?.seq == req.seq) {
                delay(120)
                if (frameRequests.value?.seq == req.seq && !playing) requestFrame(req.time, draft = false)
            }
        }
    }

    // ---- adding media ----

    /** Add pictures and videos from the phone's gallery, files, or sounds from files. */
    fun addMedia(kind: PickKind) {
        submenu = Submenu.None
        host.pick(kind) { uris -> if (uris.isNotEmpty()) importAndAdd(uris, audio = kind == PickKind.FilesAudio) }
    }

    /** Add picked media; [first] is a new project's starting media, which can't be undone away. */
    fun importAndAdd(uris: List<Uri>, audio: Boolean, first: Boolean = false) {
        stop()
        scope.launch {
            busy = "Adding media…"
            try {
                val paths = withContext(Dispatchers.IO) { uris.mapNotNull { u -> runCatching { projects.importUri(project, u).absolutePath }.getOrNull() } }
                if (paths.isEmpty()) {
                    host.tell("That file can't be added.")
                } else {
                    engine.command {
                        if (audio) addAudio(paths) else addMedia(paths)
                        if (first) forgetHistory()
                    }
                    if (paths.size < uris.size) host.tell("Some files couldn't be added.")
                }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            } finally {
                busy = null
            }
            refresh()
        }
    }

    fun replaceSelected() {
        val c = selectedClip ?: return
        host.pick(PickKind.ReplaceVisual) { uris ->
            val u = uris.firstOrNull() ?: return@pick
            scope.launch {
                busy = "Replacing…"
                try {
                    val path = withContext(Dispatchers.IO) { projects.importUri(project, u).absolutePath }
                    engine.command { replace(c.id, path) }
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                refresh()
            }
        }
    }

    /** Extract the sound of a video the user picks, onto an audio lane at the playhead. */
    fun extractAudioFromFile() {
        submenu = Submenu.None
        host.pick(PickKind.ExtractAudioVideo) { uris -> if (uris.isNotEmpty()) importAndAdd(uris, audio = true) }
    }

    // ---- clip tools ----

    private inline fun withSelected(block: (ClipInfo) -> Unit) {
        selectedClip?.let(block)
    }

    fun split() = withSelected { c -> edit { split(c.id) } }
    fun delete() = withSelected { c -> panel = null; submenu = Submenu.None; edit { deleteClip(c.id) } }
    fun duplicate() = withSelected { c -> edit { duplicate(c.id) } }
    fun freeze() = withSelected { c -> submenu = Submenu.None; edit { freeze(c.id) } }
    fun extractAudio() = withSelected { c -> submenu = Submenu.None; edit { extractAudio(c.id) } }
    fun toggleMirror() = withSelected { c -> edit { setFlip(c.id, true, !c.mirrored) } }
    fun toggleFlip() = withSelected { c -> edit { setFlip(c.id, false, !c.flipped) } }
    fun addBlank() = edit { addBlank() }

    fun setSpeed(speed: Double, done: Boolean) = withSelected { c ->
        if (done) edit { setSpeed(c.id, speed) }
    }

    fun setVolume(v: Double) = withSelected { c -> quickEdit { setVolume(c.id, v, true) } }
    fun setMuted(m: Boolean) = withSelected { c -> edit { setMuted(c.id, m) } }
    fun setFades(fadeIn: Long, fadeOut: Long) = withSelected { c -> edit { setFades(c.id, fadeIn, fadeOut) } }
    fun setOpacity(v: Double, all: Boolean = false) = withSelected { c -> quickEdit { setOpacity(c.id, v, !all, all) } }
    fun setFilter(id: String, amount: Double, merge: Boolean, all: Boolean = false) = withSelected { c -> quickEdit { setFilter(c.id, id, amount, merge, all) } }
    fun setEffect(id: String, amount: Double, merge: Boolean, all: Boolean = false) = withSelected { c -> quickEdit { setEffect(c.id, id, amount, merge, all) } }

    /** Put a transition on a cut (none for a blank [preset]) and play it. */
    fun setTransition(from: ULong?, to: ULong?, preset: String, seconds: Double, all: Boolean = false) {
        stop()
        scope.launch {
            try {
                engine.command { setTransition(from, to, preset, seconds, all) }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
            refresh()
            if (preset.isNotEmpty()) previewTransition(from, to)
        }
    }

    fun setTransitionDuration(id: ULong, seconds: Double) {
        stop()
        scope.launch {
            try {
                engine.command { setTransitionDuration(id, seconds) }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
            refresh()
            val tr = timeline?.transitions?.firstOrNull { it.id == id } ?: return@launch
            previewTransition(tr.from, tr.to)
        }
    }

    suspend fun maxTransition(from: ULong?, to: ULong?): Double = runCatching { engine.command { maxTransition(from, to) } }.getOrDefault(5.0)

    fun trim(clip: ULong, head: Boolean, delta: Long) = edit { trim(clip, head, delta) }
    fun reorder(clip: ULong, index: Int) = edit { reorder(clip, index.toUInt()) }
    fun move(clip: ULong, lane: Int, start: Long) = edit { moveClip(clip, lane, start) }

    // ---- package 12: free professional timeline (ported from the original) ----

    fun trackSwitch(track: ULong, field: String, on: Boolean) = edit { trackSwitch(track, field, on) }
    fun trackRename(track: ULong, name: String) = edit { trackRename(track, name) }
    fun trackAdd(audio: Boolean) = edit { trackAdd(audio) }
    fun trackDelete(track: ULong) = edit { trackDelete(track) }
    fun moveFree(moves: List<MoveSpec>, insert: Boolean) = edit { moveFree(moves, insert) }
    fun selectMany(clips: List<ULong>) = quickEdit { selectMany(clips) }
    fun trackHeight(audio: Boolean, dp: Double) = quickEdit { trackHeight(audio, dp) }
    fun setClipVolume(clip: ULong, v: Double) = quickEdit { setVolume(clip, v, true) }
    fun setClipOpacity(clip: ULong, v: Double) = quickEdit { setOpacity(clip, v, true, false) }

    fun setAspect(num: Int, den: Int) = edit { setAspect(num.toUInt(), den.toUInt()) }


    // ---- packages 1-3 ----

    // ---- package 5: effects, keyframes, blend modes, masks, motion ----

    suspend fun clipEffects(clip: ULong): List<FxInstanceInfo> =
        runCatching { engine.command { clipEffects(clip) } }.getOrDefault(emptyList())

    fun fxApply(effect: String) = withSelected { c -> edit { fxApply(c.id, effect) } }
    fun fxRemove(index: UInt) = withSelected { c -> edit { fxRemove(c.id, index) } }
    fun fxToggleEnabled(index: UInt) = withSelected { c -> quickEdit { fxToggleEnabled(c.id, index) } }
    fun fxReset(index: UInt) = withSelected { c -> edit { fxReset(c.id, index) } }
    fun fxSetParam(index: UInt, param: String, kind: String, value: Double, value2: Double = 0.0, merge: Boolean = false) =
        withSelected { c -> quickEdit { fxSetParam(c.id, index, param, kind, value, value2, merge) } }
    fun fxSetParamPoints(index: UInt, param: String, kind: String, points: List<List<Double>>, merge: Boolean = false) =
        withSelected { c -> quickEdit { fxSetParamPoints(c.id, index, param, kind, points, merge) } }

    // ---- package 4: Lumetri color and scopes ----

    fun lumetriEnsure() = withSelected { c -> edit { lumetriEnsure(c.id) } }
    fun lumetriSection(section: String, on: Boolean) =
        withSelected { c -> quickEdit { lumetriSection(c.id, section, on) } }
    fun lumetriResetSection(group: String) =
        withSelected { c -> edit { lumetriResetSection(c.id, group) } }

    suspend fun scopes(): io.github.artcraftandroid.filmcraft.core.ScopeInfo? =
        runCatching { engine.command { scopes() } }.getOrNull()

    suspend fun lutList(): List<io.github.artcraftandroid.filmcraft.core.LutInfo> =
        runCatching { engine.command { lutList() } }.getOrDefault(emptyList())

    /** Apply a library/builtin LUT to slot "input"/"look"; "" clears it. */
    fun lumetriSetLut(slot: String, reference: String) =
        withSelected { c -> edit { lumetriSetLut(c.id, slot, reference) } }

    /** Import a .cube LUT picked through SAF and apply it to [slot].
     *  The engine embeds the LUT source in the project, so it survives
     *  save/reopen without the original file. */
    fun importLut(slot: String) {
        host.pick(PickKind.LutFile) { uris ->
            val u = uris.firstOrNull() ?: return@pick
            val c = selectedClip ?: return@pick
            stop()
            scope.launch {
                busy = "Importing LUT…"
                try {
                    val path = withContext(Dispatchers.IO) { projects.importUri(project, u).absolutePath }
                    val name = engine.command { lumetriImportLut(c.id, slot, path) }
                    host.tell("LUT applied: $name")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                refresh()
            }
        }
    }

    fun fxToggleAnimation(index: UInt, param: String) = withSelected { c -> edit { fxToggleAnimation(c.id, index, param) } }
    fun fxKeyframeToggle(index: UInt, param: String) = withSelected { c -> edit { fxKeyframeToggle(c.id, index, param) } }
    fun fxKeyframeDelete(index: UInt, param: String, mediaTime: Long) =
        withSelected { c -> edit { fxKeyframeDelete(c.id, index, param, mediaTime) } }
    fun fxKeyframeInterpolation(index: UInt, param: String, mediaTime: Long, interpolation: String) =
        withSelected { c -> edit { fxKeyframeInterpolation(c.id, index, param, mediaTime, interpolation) } }
    fun fxMaskAdd(index: UInt, shape: String, path: List<List<Double>> = emptyList()) =
        withSelected { c -> edit { fxMaskAdd(c.id, index, shape, path) } }
    fun fxMaskRemove(index: UInt, mask: UInt) = withSelected { c -> edit { fxMaskRemove(c.id, index, mask) } }
    fun fxMaskSet(index: UInt, mask: UInt, feather: Double, opacity: Double, expansion: Double, inverted: Boolean, mode: String, merge: Boolean = false) =
        withSelected { c -> quickEdit { fxMaskSet(c.id, index, mask, feather, opacity, expansion, inverted, mode, merge) } }
    fun fxMaskTranslate(index: UInt, mask: UInt, dx: Double, dy: Double) =
        withSelected { c -> quickEdit { fxMaskTranslate(c.id, index, mask, dx, dy) } }

    // ---- package 9: text and graphics ----

    suspend fun gfxLayers(clip: ULong): List<GfxLayerInfo> =
        runCatching { engine.command { gfxLayers(clip) } }.getOrDefault(emptyList())

    suspend fun gfxCanvas(): List<UInt> =
        runCatching { engine.command { gfxCanvas() } }.getOrDefault(listOf(1920u, 1080u))

    suspend fun gfxFonts(): List<GfxFontInfo> =
        runCatching { engine.command { gfxFonts() } }.getOrDefault(emptyList())

    suspend fun gfxTemplates(): List<GfxTemplateInfo> =
        runCatching { engine.command { gfxTemplates() } }.getOrDefault(emptyList())

    fun gfxNewText(clip: ULong?, vertical: Boolean = false) = edit { gfxNewText(clip, "New Text", vertical) }
    fun gfxNewShape(clip: ULong?, shape: String, sides: Double = 6.0) = edit { gfxNewShape(clip, shape, sides) }
    fun gfxNewPath(clip: ULong?, points: List<List<Double>>) = edit { gfxNewPath(clip, points) }
    fun gfxApplyTemplate(template: String) = edit { gfxApplyTemplate(template) }
    fun gfxDeleteLayer(clip: ULong, layer: UInt) = edit { gfxDeleteLayer(clip, layer) }
    fun gfxDuplicateLayer(clip: ULong, layer: UInt) = edit { gfxDuplicateLayer(clip, layer) }
    fun gfxArrangeLayer(clip: ULong, layer: UInt, to: String) = edit { gfxArrangeLayer(clip, layer, to) }
    fun gfxSelectLayer(clip: ULong, layer: UInt) = quickEdit { gfxSelectLayer(clip, layer) }
    fun gfxSetEnabled(clip: ULong, layer: UInt, enabled: Boolean) = quickEdit { gfxSetEnabled(clip, layer, enabled) }
    fun gfxSetText(clip: ULong, layer: UInt, text: String) = edit { gfxSetText(clip, layer, text) }
    fun gfxSetTextType(clip: ULong, layer: UInt, paragraph: Boolean) = edit { gfxSetTextType(clip, layer, paragraph) }
    fun gfxSetParam(clip: ULong, layer: UInt, param: String, kind: String, value: Double = 0.0, value2: Double = 0.0, text: String = "", color: UInt = 0u, merge: Boolean = false) =
        quickEdit { gfxSetParam(clip, layer, param, kind, value, value2, text, color, merge) }
    fun gfxAlignLayer(clip: ULong, layer: UInt, how: String) = edit { gfxAlignLayer(clip, layer, how) }

    // ---- package 11: script and transcript ----

    suspend fun txTranscript(): io.github.artcraftandroid.filmcraft.core.TxInfo? =
        runCatching { engine.command { txTranscript() } }.getOrNull()

    fun txSelect(from: UInt, to: UInt) = quickEdit { txSelect(from, to) }
    fun txExtract(from: UInt, to: UInt) = edit { txExtract(from, to) }
    fun txLift(from: UInt, to: UInt) = edit { txLift(from, to) }
    fun txRemoveFillers() = edit { txRemoveFillers() }
    fun txRemovePauses() = edit { txRemovePauses() }
    fun txRenameSpeaker(old: String, new: String) = edit { txRenameSpeaker(old, new) }
    fun txCreateCaptions() = edit { txCreateCaptions() }
    fun txDelete() = edit { txDelete() }
    fun txEditWord(index: UInt, text: String) = edit { txEditWord(index, text) }

    /** Export the transcript as .txt/.srt to a SAF-created document. */
    fun txExport(ext: String) {
        host.createDocument("transcript.$ext", if (ext == "srt") "application/x-subrip" else "text/plain") { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                busy = "Exporting transcript…"
                try {
                    val text = engine.command { txExport(ext) }
                    val tmp = java.io.File(project.mediaDir.apply { mkdirs() }, "transcript-export.$ext")
                    withContext(Dispatchers.IO) { tmp.writeText(text); projects.writeUri(uri, tmp) }
                    host.tell("Exported transcript.$ext.")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                refresh()
            }
        }
    }

    suspend fun scripts(): List<io.github.artcraftandroid.filmcraft.core.ScriptInfo> =
        runCatching { engine.command { scripts() } }.getOrDefault(emptyList())

    suspend fun scriptSources(): List<io.github.artcraftandroid.filmcraft.core.ScriptSourceInfo> =
        runCatching { engine.command { scriptSources() } }.getOrDefault(emptyList())

    fun scriptCreate(name: String, text: String) = edit { scriptCreate(name, text) }
    fun scriptEditLine(item: ULong, line: ULong, text: String) = edit { scriptEditLine(item, line, text) }
    fun scriptInsertLine(item: ULong, after: ULong, text: String) = edit { scriptInsertLine(item, after, text) }
    fun scriptDeleteLine(item: ULong, line: ULong) = edit { scriptDeleteLine(item, line) }
    fun scriptAddSlate(item: ULong, name: String) = edit { scriptAddSlate(item, name) }
    fun scriptDeleteSlate(item: ULong, slate: ULong) = edit { scriptDeleteSlate(item, slate) }
    fun scriptAddTake(item: ULong, slate: ULong, source: ULong, startLine: ULong, endLine: ULong) =
        edit { scriptAddTake(item, slate, source, startLine, endLine) }
    fun scriptDeleteTake(item: ULong, take: ULong) = edit { scriptDeleteTake(item, take) }
    fun scriptAddMark(item: ULong, take: ULong, line: ULong, sourceTime: Long) =
        edit { scriptAddMark(item, take, line, sourceTime) }
    fun scriptDeleteMark(item: ULong, take: ULong, mark: ULong) = edit { scriptDeleteMark(item, take, mark) }
    fun scriptCueLine(item: ULong, take: ULong, line: ULong) = quickEdit { scriptCueLine(item, take, line) }
    fun scriptCueMark(item: ULong, take: ULong, mark: ULong) = quickEdit { scriptCueMark(item, take, mark) }


    // ---- package 6: professional audio ----

    suspend fun mixerStrips(): List<io.github.artcraftandroid.filmcraft.core.MixStripInfo> =
        runCatching { engine.command { mixerStrips() } }.getOrDefault(emptyList())

    fun mixerSetStrip(strip: String, volumeDb: Double = Double.NaN, pan: Double = Double.NaN, muted: Boolean? = null, solo: Boolean? = null, mode: String = "", output: String = "") =
        edit { mixerSetStrip(strip, volumeDb, pan, muted, solo, mode, output) }

    fun mixerAddSubmix() = edit { mixerAddSubmix() }
    fun mixerDeleteSubmix(strip: String) = edit { mixerDeleteSubmix(strip) }
    fun mixerAddInsert(strip: String, effect: String) = edit { mixerAddInsert(strip, effect) }
    fun mixerRemoveInsert(strip: String, slot: UInt) = edit { mixerRemoveInsert(strip, slot) }
    fun mixerSetInsert(strip: String, slot: UInt, enabled: Boolean? = null, postFader: Boolean? = null, param: String = "", kind: String = "", value: Double = 0.0) =
        quickEdit { mixerSetInsert(strip, slot, enabled, postFader, param, kind, value) }
    fun mixerAddSend(strip: String, target: String) = edit { mixerAddSend(strip, target) }
    fun mixerSetSend(strip: String, send: UInt, levelDb: Double = Double.NaN, pan: Double = Double.NaN, preFader: Boolean? = null, muted: Boolean? = null) =
        quickEdit { mixerSetSend(strip, send, levelDb, pan, preFader, muted) }
    fun mixerRemoveSend(strip: String, send: UInt) = edit { mixerRemoveSend(strip, send) }
    fun mixerLaneKeyframe(strip: String, lane: String, action: String, value: Double) =
        edit { mixerLaneKeyframe(strip, lane, action, value) }

    /** Automation pass: start recording at the playhead (panel then plays). */
    fun mixerAutomationStart() {
        val t = playhead
        scope.launch {
            runCatching { engine.command { mixerAutomation("start", "", "", 0.0, t) } }
                .onFailure { host.tell(it.userMessage) }
        }
    }

    /** A fader/pan gesture point while the pass records; no refresh per point. */
    fun mixerAutomationTouch(strip: String, lane: String, value: Double) {
        val t = playhead
        scope.launch { runCatching { engine.command { mixerAutomation("touch", strip, lane, value, t) } } }
    }

    fun mixerAutomationRelease(strip: String, lane: String) {
        val t = playhead
        scope.launch { runCatching { engine.command { mixerAutomation("release", strip, lane, 0.0, t) } } }
    }

    /** Stop the pass: the gesture becomes keyframes, one undo step. */
    fun mixerAutomationStop() {
        stop()
        val t = playhead
        scope.launch {
            runCatching { engine.command { mixerAutomation("stop", "", "", 0.0, t) } }
                .onFailure { host.tell(it.userMessage) }
            refresh()
        }
    }

    suspend fun clipAudioEffects(clip: ULong): List<FxInstanceInfo> =
        runCatching { engine.command { clipAudioEffects(clip) } }.getOrDefault(emptyList())

    fun audioFxApply(clip: ULong, effect: String) = edit { fxApply(clip, effect) }
    fun audioFxRemove(clip: ULong, index: UInt) = edit { fxRemove(clip, index) }
    fun audioFxToggleEnabled(clip: ULong, index: UInt) = quickEdit { fxToggleEnabled(clip, index) }
    fun audioFxSetParam(clip: ULong, index: UInt, param: String, kind: String, value: Double, merge: Boolean = false) =
        quickEdit { fxSetParam(clip, index, param, kind, value, 0.0, merge) }
    fun audioFxToggleAnimation(clip: ULong, index: UInt, param: String) = edit { fxToggleAnimation(clip, index, param) }
    fun audioFxKeyframeToggle(clip: ULong, index: UInt, param: String) = edit { fxKeyframeToggle(clip, index, param) }

    fun clipMixerSet(clip: ULong, pan: Boolean, value: Double, keyframe: Boolean = false) =
        quickEdit { clipMixerSet(clip, pan, value, keyframe) }
    fun clipMixerMode(strip: String, mode: String) = quickEdit { clipMixerMode(strip, mode) }
    fun essentialSound(clip: ULong, action: String, value: String = "") = edit { essentialSound(clip, action, value) }

    suspend fun loudness(): io.github.artcraftandroid.filmcraft.core.LoudnessInfo? =
        runCatching { engine.command { loudness() } }.onFailure { host.tell(it.userMessage) }.getOrNull()

    fun fineTrim(kind: String, frames: Long) = withSelected { c -> edit { fineTrim(c.id, kind, frames) } }
    fun copySelected() = withSelected { c -> edit { copyClip(c.id) } }
    fun paste(insert: Boolean) = edit { paste(insert) }
    fun rippleDeleteSelected() = withSelected { c -> panel = null; edit { rippleDelete(c.id) } }
    fun closeGaps() = edit { closeGaps() }
    fun threePoint(insert: Boolean) = withSelected { c -> edit { threePoint(c.id, insert) } }
    fun setLinkedSelection(on: Boolean) = quickEdit { setLinkedSelection(on) }
    fun setTrackFlags(track: ULong, muted: Boolean? = null, solo: Boolean? = null, syncLock: Boolean? = null) =
        edit { setTrackFlags(track, muted, solo, syncLock) }

    fun addMarker() = edit { addMarker("") }
    fun editMarker(id: ULong, name: String, comment: String, color: String, durationFrames: Long) =
        edit { editMarker(id, name, comment, color, durationFrames) }
    fun deleteMarker(id: ULong) = edit { deleteMarker(id) }
    fun markerStep(next: Boolean) {
        stop()
        scope.launch {
            runCatching { engine.command { markerStep(next) } }.onSuccess { playhead = it }
            refresh()
        }
    }
    fun markInOut(isIn: Boolean, clear: Boolean = false) = edit { markInOut(isIn, clear) }
    fun liftExtract(extract: Boolean) = edit { liftExtract(extract) }

    fun audioGain(mode: String, db: Double) = withSelected { c -> edit { audioGain(c.id, mode, db) } }
    suspend fun audioPeak(clip: ULong): Double? = runCatching { engine.command { audioPeak(clip) } }.getOrNull()
    fun normalizeMix() = edit { normalizeMix(-1.0) }
    fun crossfade(head: Boolean, frames: Long = 12) = withSelected { c -> edit { crossfade(c.id, head, frames) } }

    /** Import a caption file (.srt/.vtt/.scc) picked through SAF. */
    fun importCaptions() {
        host.pick(PickKind.CaptionFile) { uris ->
            val u = uris.firstOrNull() ?: return@pick
            stop()
            scope.launch {
                busy = "Importing captions…"
                try {
                    val path = withContext(Dispatchers.IO) { projects.importUri(project, u).absolutePath }
                    val n = engine.command { importCaptions(path) }
                    host.tell("Imported $n captions.")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                refresh()
            }
        }
    }

    /** Export captions as .srt/.vtt/.scc to a SAF-created document. */
    fun exportCaptions(ext: String) {
        val mime = when (ext) { "vtt" -> "text/vtt"; "scc" -> "application/octet-stream"; else -> "application/x-subrip" }
        host.createDocument("captions.$ext", mime) { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                busy = "Exporting captions…"
                try {
                    val tmp = java.io.File(project.mediaDir.apply { mkdirs() }, "captions-export.$ext")
                    val n = engine.command { exportCaptions(tmp.absolutePath) }
                    withContext(Dispatchers.IO) { projects.writeUri(uri, tmp) }
                    host.tell("Exported $n captions.")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                refresh()
            }
        }
    }

    // ---- text ----

    fun addText(text: String) = edit { addText(text) }
    fun setText(clip: ULong, text: String) = edit { setText(clip, text) }

    suspend fun textStyle(clip: ULong): TextStyle? = runCatching { engine.command { textStyle(clip) } }.getOrNull()

    fun setTextStyle(clip: ULong, style: TextStyle, merge: Boolean, all: Boolean = false) = quickEdit { setTextStyle(clip, style, merge, all) }

    // ---- speech ----

    /** Speech of [st] to hear before adding it (null when it can't be made; the user is told). */
    suspend fun previewSpeech(st: SpeechSettings): SpeechAudio? =
        runCatching { engine.command { previewSpeech(st) } }.onFailure { host.tell(it.userMessage) }.getOrNull()

    suspend fun speechSettings(clip: ULong): SpeechSettings? = runCatching { engine.command { speechSettings(clip) } }.getOrNull()

    /** Add speech at the playhead, or say speech clip [clip] again. */
    fun saySpeech(clip: ULong?, st: SpeechSettings) {
        stop()
        scope.launch {
            busy = "Making speech…"
            try {
                val dir = project.mediaDir.apply { mkdirs() }.absolutePath
                engine.command { if (clip == null) addSpeech(st, dir) else editSpeech(clip, st, dir) }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            } finally {
                busy = null
            }
            refresh()
        }
    }

    // ---- captions ----

    /** Captions being made: how far along (null when nothing is running). */
    var captionProgress by mutableStateOf<CaptionStatus?>(null)
        private set
    private var captionJob: ULong? = null

    /** Make captions from what is said, with speech model [model] in [language] ("auto" detects it). */
    fun makeCaptions(model: String, language: String) {
        if (captionProgress != null) return
        stop()
        captionProgress = CaptionStatus(0.0, "Getting ready…", false, null, 0u)
        scope.launch {
            try {
                val job = engine.command { startCaptions(model, language) }
                captionJob = job
                while (true) {
                    val st = engine.command { captionStatus(job) }
                    captionProgress = st
                    if (st.finished) {
                        when {
                            st.error == "cancelled" -> {}
                            st.error != null -> host.tell(st.error ?: "")
                            st.captions == 0u -> host.tell("No speech was heard, so there are no captions.")
                        }
                        break
                    }
                    delay(300)
                }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            } finally {
                captionJob = null
                captionProgress = null
            }
            refresh()
        }
    }

    fun cancelCaptions() {
        val job = captionJob ?: return
        scope.launch { runCatching { engine.command { cancelCaptions(job) } } }
    }

    suspend fun captionLook(): CaptionLook? = runCatching { engine.command { captionLook() } }.getOrNull()

    fun setCaptionLook(look: CaptionLook, merge: Boolean) = quickEdit { setCaptionLook(look, merge) }

    fun setCaptionText(id: ULong, text: String) = edit { setCaptionText(id, text) }

    fun deleteCaption(id: ULong) {
        selectedCaption = null
        edit { deleteCaption(id) }
    }

    fun deleteCaptions() {
        selectedCaption = null
        edit { deleteCaptions() }
    }

    // ---- placement on the frame ----

    suspend fun placementOf(clip: ULong): io.github.artcraftandroid.filmcraft.core.Placement? =
        runCatching { engine.command { placement(clip) } }.getOrNull()

    /** Move/scale/turn a clip while a finger does it: one undo step per gesture. */
    fun setPlacement(clip: ULong, p: io.github.artcraftandroid.filmcraft.core.Placement, merge: Boolean) {
        placementJob = scope.launch {
            runCatching { engine.command { setPlacement(clip, p.x, p.y, p.scale, p.rotation, merge) } }
            refreshSoon()
        }
    }

    private var placementJob: Job? = null
    private var refreshJob: Job? = null

    /** Re-read the timeline once things calm down (a gesture sends many edits). */
    private fun refreshSoon() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            delay(60)
            refresh()
        }
    }

    // ---- voice-over ----

    private var voiceStart = 0L

    fun requestMicrophone(onGranted: () -> Unit) = host.requestMicrophone(onGranted)

    fun tellUser(message: String) = host.tell(message)

    /** A recorder for a new take at the playhead, writing "Voiceover N.wav" into the project. */
    fun newVoiceRecorder(): VoiceRecorder? {
        stop()
        voiceStart = playhead
        val dir = project.mediaDir.apply { mkdirs() }
        var n = 1
        while (java.io.File(dir, "Voiceover $n.wav").exists()) n++
        return VoiceRecorder(java.io.File(dir, "Voiceover $n.wav"))
    }

    /** Put a finished take on an audio lane where it started. */
    fun finishVoiceover(r: VoiceRecorder, onAdded: (ULong) -> Unit) {
        val path = r.file.absolutePath
        val at = voiceStart
        scope.launch {
            try {
                if (r.frames < r.rate / 10) {
                    java.io.File(path).delete()
                } else {
                    val ids = engine.command {
                        setPlayhead(at)
                        addAudio(listOf(path))
                    }
                    ids.firstOrNull()?.let(onAdded)
                }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
            refresh()
        }
    }

    fun discardTakes(ids: List<ULong>) = edit { ids.forEach { runCatching { deleteClip(it) } } }


    // ---- package 8: environment / agents (ported from the original) ----

    /** Current workspace id (window.workspace.* of the original). */
    var workspace by mutableStateOf("editing")
    /** Tool tags in bar order for the workspace; empty = default bar. */
    var workspaceTools by mutableStateOf<List<String>>(emptyList())
    /** Saved custom workspace tool order (persisted by the panel). */
    var customTools by mutableStateOf<List<String>>(emptyList())
    /** Agent channel: off by default; token shown on screen when on. */
    var agentOn by mutableStateOf(false)
    var agentToken by mutableStateOf("")
    var agentPort by mutableStateOf(0)
    /** When set, the next physical key press is captured as a shortcut. */
    var captureKeys: ((String) -> Unit)? = null
    /** keys string -> command id, from shortcuts.list. */
    var shortcutMap: Map<String, String> = emptyMap()

    suspend fun execJson(id: String, params: String = "{}"): String? =
        runCatching { engine.command { execute(id, params) } }.getOrNull()

    fun execCommand(id: String, params: String = "{}", onResult: (String?) -> Unit = {}) {
        scope.launch {
            val r = try { engine.command { execute(id, params) } } catch (e: Exception) { host.tell(e.userMessage); null }
            refresh()
            onResult(r)
        }
    }

    /** Apply a workspace: focus its panel and reorder the tool bar. */
    fun applyWorkspace(id: String, panelKey: String, tools: List<String>) {
        workspace = id
        workspaceTools = tools
        panel = when (panelKey) {
            "color" -> if (selectedClip != null) Panel.Color else null
            "fx" -> if (selectedClip != null) Panel.Fx else null
            "mixer" -> Panel.Mixer
            "graphics" -> Panel.Graphics
            "captions" -> Panel.Captions
            "project" -> Panel.Project
            "script" -> Panel.Script
            else -> null
        }
        if ((panelKey == "color" || panelKey == "fx") && selectedClip == null) {
            host.tell("Select a clip first — the ${id} workspace opens its panel on the clip.")
        }
    }

    /** Run a command id from a physical-key shortcut or the console. */
    fun runCommandId(id: String) {
        when {
            id == "playback.toggle" -> togglePlay()
            id == "playback.stop" -> stop()
            id == "playback.forward" -> play()
            id == "edit.undo" -> undo()
            id == "edit.redo" -> redo()
            id == "sequence.addEdit" || id == "sequence.addEditAllTracks" -> split()
            id == "edit.rippleDelete" -> rippleDeleteSelected()
            id == "playhead.stepForward" -> step(1)
            id == "playhead.stepBack" -> step(-1)
            id == "playhead.stepForward5" -> step(5)
            id == "playhead.stepBack5" -> step(-5)
            id == "playhead.start" -> seek(0, draft = false)
            id == "playhead.end" -> seek(duration, draft = false)
            id.startsWith("window.workspace.") -> {
                val wid = id.removePrefix("window.workspace.")
                scope.launch {
                    val ws = runCatching { engine.command { workspaces() } }.getOrNull().orEmpty()
                    val w = ws.firstOrNull { it.id == wid }
                    if (w != null) applyWorkspace(w.id, w.panel, w.tools.split(','))
                    else if (wid == "reset") applyWorkspace("editing", "", emptyList())
                }
            }
            else -> execCommand(id)
        }
    }

    /** A physical key press, as the original's shortcut string (Cmd+K, Space…). */
    fun onPhysicalKeys(keys: String): Boolean {
        captureKeys?.let { captureKeys = null; it(keys); return true }
        if (panel is Panel.TextInput) return false
        val id = shortcutMap[keys] ?: return false
        runCommandId(id)
        return true
    }

    // ---- package 10: file / project / media (ported from the original) ----

    /** Bumped after project-panel edits so the panel re-reads its rows. */
    var projectTick by mutableStateOf(0)
        private set

    private fun projectEdit(block: MobileSession.() -> Unit) {
        stop()
        scope.launch {
            try {
                engine.command { block() }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
            projectTick++
            refresh()
        }
    }

    suspend fun loadProjectInfo(): io.github.artcraftandroid.filmcraft.core.ProjInfo? =
        runCatching { engine.command { projectInfo() } }.getOrNull()

    fun binNew(name: String, parent: ULong) = projectEdit { binNew(name, parent) }
    fun binRename(bin: ULong, name: String) = projectEdit { binRename(bin, name) }
    fun projectDelete(id: ULong) = projectEdit { projectDelete(id) }
    fun projectMoveToBin(id: ULong, bin: ULong) = projectEdit { projectMoveToBin(id, bin) }
    fun projectSort(column: String, descending: Boolean) = projectEdit { projectSort(column, descending) }
    fun insertItem(item: ULong) = projectEdit { insertItem(item) }
    fun proxyDetach(item: ULong) = projectEdit { proxyDetach(item) }
    fun proxiesToggle(on: Boolean) = projectEdit { proxiesToggle(on) }
    fun mediaMakeOffline(item: ULong) = projectEdit { mediaMakeOffline(item) }

    /** Import picked files into [bin] (not onto the timeline). */
    fun importToBin(bin: ULong, kind: PickKind) {
        host.pick(kind) { uris -> if (uris.isNotEmpty()) importUrisToBin(uris, bin) }
    }

    fun importUrisToBin(uris: List<Uri>, bin: ULong) {
        stop()
        scope.launch {
            busy = "Importing…"
            try {
                val paths = withContext(Dispatchers.IO) { uris.mapNotNull { u -> runCatching { projects.importUri(project, u).absolutePath }.getOrNull() } }
                if (paths.isEmpty()) host.tell("That file can't be added.")
                else {
                    val items = engine.command { importToBin(paths, bin) }
                    host.tell("Imported ${items.size} item(s) into the bin.")
                }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            } finally {
                busy = null
            }
            projectTick++
            refresh()
        }
    }

    /** Create a proxy for [item] with a preset, into the project's proxies folder. */
    fun proxyCreate(item: ULong, preset: String) {
        stop()
        scope.launch {
            busy = "Creating proxy…"
            try {
                val dir = java.io.File(project.dir, "proxies").apply { mkdirs() }
                engine.command { proxyCreate(item, preset, dir.absolutePath) }
                host.tell("Proxy created and attached.")
            } catch (e: Exception) {
                host.tell(e.userMessage)
            } finally {
                busy = null
            }
            projectTick++
            refresh()
        }
    }

    /** Attach an existing proxy file picked through SAF. */
    fun proxyAttach(item: ULong) {
        host.pick(PickKind.AnyFile) { uris ->
            val u = uris.firstOrNull() ?: return@pick
            stop()
            scope.launch {
                busy = "Attaching proxy…"
                try {
                    val path = withContext(Dispatchers.IO) { projects.importUri(project, u).absolutePath }
                    engine.command { proxyAttach(item, path) }
                    host.tell("Proxy attached.")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                projectTick++
                refresh()
            }
        }
    }

    /** Link Media for one item: reconnect it to a picked file. */
    fun mediaRelink(item: ULong) {
        host.pick(PickKind.AnyFile) { uris ->
            val u = uris.firstOrNull() ?: return@pick
            stop()
            scope.launch {
                busy = "Linking media…"
                try {
                    val path = withContext(Dispatchers.IO) { projects.importUri(project, u).absolutePath }
                    val n = engine.command { mediaRelink(item, path) }
                    host.tell("Relinked $n item(s).")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                projectTick++
                refresh()
            }
        }
    }

    /** Link Media in bulk: search the project's media folder for missing files. */
    fun mediaAutoRelink() {
        stop()
        scope.launch {
            busy = "Searching for missing media…"
            try {
                val n = engine.command { mediaAutoRelink(project.mediaDir.absolutePath) }
                host.tell(if (n > 0u) "Relinked $n item(s)." else "No matching files in the project media folder.")
            } catch (e: Exception) {
                host.tell(e.userMessage)
            } finally {
                busy = null
            }
            projectTick++
            refresh()
        }
    }

    // Media Browser state: the SAF tree the user chose and where they are in it.
    var browserTree by mutableStateOf<Uri?>(null)
        private set
    var browserTrail by mutableStateOf<List<Pair<String, String?>>>(emptyList())
        private set
    var browserEntries by mutableStateOf<List<io.github.artcraftandroid.filmcraft.engine.TreeEntry>>(emptyList())
        private set

    fun browserChooseFolder() {
        host.pick(PickKind.FolderTree) { uris ->
            val tree = uris.firstOrNull() ?: return@pick
            browserTree = tree
            browserTrail = listOf("Folder" to null)
            browserLoad()
        }
    }

    fun browserOpen(entry: io.github.artcraftandroid.filmcraft.engine.TreeEntry) {
        if (!entry.isDir) return
        browserTrail = browserTrail + (entry.name to entry.docId)
        browserLoad()
    }

    fun browserBack() {
        if (browserTrail.size <= 1) return
        browserTrail = browserTrail.dropLast(1)
        browserLoad()
    }

    private fun browserLoad() {
        val tree = browserTree ?: return
        val docId = browserTrail.lastOrNull()?.second
        scope.launch {
            browserEntries = withContext(Dispatchers.IO) { runCatching { projects.listTree(tree, docId) }.getOrDefault(emptyList()) }
        }
    }

    /** File ▸ Save a Copy… through SAF. */
    fun projectSaveCopy() {
        host.createDocument("${project.name}.fcproj", "application/octet-stream") { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                busy = "Saving a copy…"
                try {
                    val tmp = java.io.File(project.dir, "copy.fcproj")
                    engine.command { projectSaveCopy(tmp.absolutePath) }
                    withContext(Dispatchers.IO) { projects.writeUri(uri, tmp); tmp.delete() }
                    host.tell("Saved a copy of the project.")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                refresh()
            }
        }
    }

    /** Rename the project (Home listing and the engine's project name). */
    fun projectRename(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        project = projects.rename(project, clean)
        projectEdit { projectRename(clean) }
    }

    /** Project Manager ▸ Collect Files: gather media + project, deliver as a zip via SAF. */
    fun projectCollect() {
        stop()
        scope.launch {
            busy = "Collecting files…"
            try {
                val dest = java.io.File(project.dir, "collected")
                withContext(Dispatchers.IO) { dest.deleteRecursively() }
                engine.command { projectCollect(dest.absolutePath) }
                val zip = java.io.File(project.dir, "collected.zip")
                withContext(Dispatchers.IO) { projects.zipDir(dest, zip) }
                busy = null
                host.createDocument("${project.name} collected.zip", "application/zip") { uri ->
                    if (uri == null) return@createDocument
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { projects.writeUri(uri, zip) }
                            host.tell("Collected project saved.")
                        } catch (e: Exception) {
                            host.tell(e.userMessage)
                        }
                    }
                }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            } finally {
                busy = null
            }
            projectTick++
            refresh()
        }
    }

    fun closeEditor() = host.close()

    // ---- package 7: formats / interchange ----

    /** One background render job, shown with the render previews. */
    data class FormatJobUi(
        val job: ULong, val label: String, val progress: Float = 0f,
        val finished: Boolean = false, val error: String? = null,
    )

    var formatJobs by mutableStateOf<List<FormatJobUi>>(emptyList())
        private set
    var renderBarInfo by mutableStateOf<RenderBarInfo?>(null)
        private set

    fun refreshRenderBar() {
        scope.launch { renderBarInfo = runCatching { engine.command { renderBar() } }.getOrNull() }
    }

    private fun updateJob(job: ULong, progress: Float? = null, finished: Boolean? = null, error: String? = null) {
        formatJobs = formatJobs.map {
            if (it.job == job) it.copy(
                progress = progress ?: it.progress,
                finished = finished ?: it.finished,
                error = error ?: it.error,
            ) else it
        }
    }

    /** Poll a background job to the end; [onDone] runs on success. Editing
     *  continues meanwhile: the job renders a snapshot. */
    private suspend fun pollJob(job: ULong, onDone: suspend () -> Unit) {
        while (true) {
            val st = runCatching { engine.command { jobs() } }.getOrNull()?.firstOrNull { it.id == job }
            if (st == null) { updateJob(job, finished = true, error = "job gone"); return }
            updateJob(job, progress = st.progress.toFloat(), finished = st.finished, error = st.error)
            if (st.finished) {
                val err = st.error; if (err == null) onDone() else if (err != "cancelled") host.tell(err)
                return
            }
            delay(300)
        }
    }

    fun cancelFormatJob(job: ULong) {
        scope.launch { runCatching { engine.command { cancelJob(job) } } }
    }

    /** Export FCP7 XML / FCPXML / OTIO / AAF / OMF through SAF. */
    fun interchangeExport(f: FormatInfo) {
        host.createDocument("${project.name}.${f.ext}", f.mime) { uri ->
            if (uri == null) return@createDocument
            scope.launch {
                busy = "Exporting ${f.label}…"
                try {
                    val tmp = java.io.File(project.dir, "interchange.${f.ext}")
                    engine.command { exportInterchange(f.id, tmp.absolutePath) }
                    withContext(Dispatchers.IO) { projects.writeUri(uri, tmp); tmp.delete() }
                    host.tell("${f.label} saved.")
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
            }
        }
    }

    /** Import an interchange document or wide-format media (MXF, TS,
     *  WebM, MKV…) picked through SAF. Invalid file: clear error. */
    fun formatImport() {
        host.pick(PickKind.AnyFile) { uris ->
            val uri = uris.firstOrNull() ?: return@pick
            scope.launch {
                busy = "Importing…"
                try {
                    val file = withContext(Dispatchers.IO) { projects.copyUriRaw(uri, project.mediaDir) }
                    val summary = engine.command { importFormatFile(file.absolutePath, false) }
                    host.tell(summary)
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                refresh()
            }
        }
    }

    /** Import a numbered still sequence from a SAF folder. */
    fun imageSequenceImport() {
        host.pick(PickKind.FolderTree) { uris ->
            val tree = uris.firstOrNull() ?: return@pick
            scope.launch {
                busy = "Importing image sequence…"
                try {
                    val stillExt = setOf("png", "jpg", "jpeg", "tif", "tiff", "bmp", "tga", "dpx", "exr")
                    val entries = withContext(Dispatchers.IO) { projects.listTree(tree, null) }
                        .filter { !it.isDir && it.name.substringAfterLast('.', "").lowercase() in stillExt }
                        .sortedBy { it.name.lowercase() }
                    if (entries.isEmpty()) throw IllegalStateException("No numbered stills in that folder.")
                    val dir = java.io.File(project.mediaDir, "sequence-${System.currentTimeMillis()}")
                    val first = withContext(Dispatchers.IO) {
                        entries.map { projects.copyUriRaw(it.uri, dir) }.minByOrNull { it.name.lowercase() }!!
                    }
                    val summary = engine.command { importFormatFile(first.absolutePath, true) }
                    host.tell(summary)
                } catch (e: Exception) {
                    host.tell(e.userMessage)
                } finally {
                    busy = null
                }
                refresh()
            }
        }
    }

    /** Sequence ▸ Render In to Out, in the background. */
    fun renderPreviews() {
        scope.launch {
            try {
                val job = engine.command { renderPreviews() }
                if (job == 0uL) {
                    host.tell("Nothing to render: previews are up to date.")
                    refreshRenderBar()
                } else {
                    formatJobs = formatJobs + FormatJobUi(job, "Render previews")
                    pollJob(job) { refreshRenderBar() }
                    refreshRenderBar()
                }
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
        }
    }

    fun deleteRenderFiles() {
        scope.launch {
            try {
                val n = engine.command { deleteRenderFiles() }
                host.tell("Deleted $n render file${if (n == 1u) "" else "s"}.")
            } catch (e: Exception) {
                host.tell(e.userMessage)
            }
            refreshRenderBar()
        }
    }

    // ---- export ----

    fun export() {
        stop()
        val d = duration
        if (d < frameTicks * 5) {
            host.tell("Add at least a few frames to the timeline to export.")
            return
        }
        host.export()
    }

    fun clipKindHasPicture(c: ClipInfo) = c.kind != ClipKind.AUDIO && c.kind != ClipKind.TEXT
}
