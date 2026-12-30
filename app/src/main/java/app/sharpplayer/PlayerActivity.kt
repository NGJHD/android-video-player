@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package app.sharpplayer

import android.content.ContentValues
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.PixelCopy
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.*
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** SENSOR follows the phone's tilt even when the phone's own auto-rotate is off. */
enum class Rotation(val request: Int) {
    AUTO(ActivityInfo.SCREEN_ORIENTATION_SENSOR),
    LANDSCAPE(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE),
    PORTRAIT(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);

    companion object {
        /** Kept for all videos until the app is closed: a fresh MainActivity resets it. */
        var current by mutableStateOf(AUTO)
    }
}

class PlayerActivity : ComponentActivity() {
    val prefs by lazy { Prefs(this) }
    val sharpen = SharpenParams()
    lateinit var layout: VideoLayout
    private lateinit var player: ExoPlayer
    private var effectsOn = false
    private var effectFailures = 0
    private var ffmpegReader = false // for this file only, after the normal reader failed
    private var redrawWhenReady = false
    private var subtitleUri: Uri? = null
    private var currentUri: Uri? = null
    private var queue = listOf<Video>()
    private var index = -1
    private var loading: Job? = null
    val audio by lazy { getSystemService(AudioManager::class.java)!! }

    // UI state
    var title by mutableStateOf("")
    var playing by mutableStateOf(false)
    var position by mutableLongStateOf(0)
    var duration by mutableLongStateOf(0)
    var speed by mutableFloatStateOf(1f)
    var cues by mutableStateOf<List<Cue>>(emptyList())
    var subtitles by mutableStateOf<List<Pair<String, Tracks.Group>>>(emptyList())
    var subtitlesOn by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var unsharp by mutableFloatStateOf(0f)
    var cas by mutableFloatStateOf(0f)
    var sharpenOn by mutableStateOf(true)
    var radius by mutableFloatStateOf(0.07f)
    var strength by mutableFloatStateOf(0.5f)
    private var videoWidth by mutableIntStateOf(0)
    /** How much the video is enlarged to fit the screen, as in [SharpenParams.scale]. */
    val scale get() = if (videoWidth > 0 && layout.height > 0 && aspect != Aspect.ORIGINAL) {
        frameSize(layout.videoRatio, layout.width, layout.height, sharpen.crop).first / videoWidth.toFloat()
    } else 1f
    val sharpening get() = sharpenOn && (unsharp > 0 || cas > 0)
    var looping by mutableStateOf(false)
    var aspect by mutableStateOf(Aspect.FIT)
    var muted by mutableStateOf(false)
    var software by mutableStateOf(false)
    var decoder by mutableStateOf("")
    val ffmpegVideo get() = decoder.contains("ffmpeg", ignoreCase = true) // cannot be sharpened
    var autoCrop by mutableStateOf(true)
    private var bars: Crop? = null // of this video, null until known
    var comparing by mutableStateOf(false)
    var shots by mutableIntStateOf(0)
    var subtitleSize by mutableFloatStateOf(1f)
    var subtitleMargin by mutableFloatStateOf(0f) // from the bottom, as a fraction of the screen height
    var subtitleDelay by mutableLongStateOf(0)
    @Volatile private var delayMs = 0L // read by the playback thread
    var scrubbing by mutableStateOf(false)
        private set
    private var shownScrub = -1L // the last position asked for while dragging
    val hasPrevious get() = index > 0
    val hasNext get() = index in 0 until queue.size - 1

    private val pickSrt = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) lifecycleScope.launch {
            val copy = withContext(Dispatchers.IO) {
                runCatching { contentResolver.openInputStream(uri)!!.use { toUtf8Srt(this@PlayerActivity, it.readBytes()) } }.getOrNull()
            }
            if (copy == null) toast("Could not read that subtitle file") else {
                subtitleUri = copy
                subtitlesOn = true
                reload()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) // white icons
        super.onCreate(savedInstanceState)
        requestedOrientation = Rotation.current.request
        unsharp = prefs.unsharp
        cas = prefs.cas
        sharpenOn = prefs.sharpenOn
        sharpen.unsharp = unsharp
        sharpen.cas = cas
        sharpen.enabled = sharpenOn
        changeAuto(prefs.strength, prefs.radius)
        autoCrop = prefs.autoCrop
        prefs.brightness.takeIf { it >= 0 }?.let(::changeBrightness)
        software = prefs.software
        looping = prefs.looping
        aspect = prefs.aspect
        sharpen.original = aspect == Aspect.ORIGINAL
        subtitleSize = prefs.subtitleSize
        subtitleMargin = prefs.subtitleMargin
        layout = VideoLayout(this)
        layout.onSize = { w, h ->
            sharpen.boxWidth = w
            sharpen.boxHeight = h
            sizeSurface()
            layout.removeCallbacks(resized)
            layout.postDelayed(resized, 150) // folding sends many sizes
        }
        createPlayer()
        setContent { PlayerScreen(this) }
        open(intent)
        lifecycleScope.launch {
            var tick = 0
            while (true) {
                // The length is unknown while a player restarts (HW/SW, sharpening): keep showing the old values.
                if (player.duration > 0) {
                    if (!scrubbing) position = player.currentPosition
                    duration = player.duration
                }
                if (++tick % 20 == 0 && player.isPlaying) savePosition()
                delay(250)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        savePosition()
        setIntent(intent)
        open(intent)
    }

    private fun open(intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        val external = intent.data
        lifecycleScope.launch {
            if (id >= 0) {
                val all = withContext(Dispatchers.IO) { loadVideos(this@PlayerActivity) }
                val v = all.find { it.id == id }
                if (v == null) { error = "This video no longer exists"; return@launch }
                queue = all.filter { it.folderId == v.folderId }.sorted(prefs)
                play(queue.indexOf(v))
            } else if (external != null) {
                queue = emptyList()
                index = -1
                title = displayName(external)
                start(external, null, 0)
            } else finish()
        }
    }

    fun play(i: Int) {
        if (i !in queue.indices) return
        savePosition()
        index = i
        val v = queue[i]
        prefs.lastId = v.id
        title = v.title
        loading?.cancel()
        loading = lifecycleScope.launch {
            val srt = withContext(Dispatchers.IO) {
                runCatching { findSrt(v.path)?.let { toUtf8Srt(this@PlayerActivity, it.readBytes()) } }.getOrNull()
            }
            start(v.uri, srt, prefs.position(v.id))
        }
    }

    fun previous() = play(index - 1)
    fun next() = play(index + 1)

    private fun start(uri: Uri, srt: Uri?, at: Long) {
        error = null
        effectFailures = 0
        ffmpegReader = false
        position = at
        duration = queue.getOrNull(index)?.durationMs ?: 0
        if (sharpen.active != effectsOn) { releasePlayer(); createPlayer() }
        cues = emptyList()
        currentUri = uri
        subtitleUri = srt
        subtitlesOn = true
        subtitleDelay = queue.getOrNull(index)?.let { prefs.subtitleDelay(it.id) } ?: 0
        delayMs = subtitleDelay
        bars = queue.getOrNull(index)?.let { prefs.crop(it) }
        useCrop()
        if (bars == null && autoCrop) lookForBars()
        setItem(at)
        applySubtitles()
        player.prepare()
        player.play()
    }

    private fun mediaItem(): MediaItem {
        val b = MediaItem.Builder().setUri(currentUri)
        subtitleUri?.let {
            b.setSubtitleConfigurations(listOf(
                MediaItem.SubtitleConfiguration.Builder(it).setMimeType(MimeTypes.APPLICATION_SUBRIP)
                    .setLabel("Subtitle file").setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build(),
            ))
        }
        return b.build()
    }

    private fun setItem(at: Long) =
        if (ffmpegReader) player.setMediaSource(ffmpegSource(this, mediaItem()), at) else player.setMediaItem(mediaItem(), at)

    /** Re-prepares the same video in place. */
    private fun reload() {
        setItem(player.currentPosition)
        applySubtitles()
        player.prepare()
    }

    /** Stops listening first, so the play button does not flicker while a player is replaced. */
    private fun releasePlayer() {
        player.removeListener(listener)
        player.release()
    }

    private fun createPlayer() {
        effectsOn = sharpen.active && effectFailures < 2
        player = ExoPlayer.Builder(this, Renderers(this, software) { delayMs })
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        if (effectsOn) player.setVideoEffects(effects())
        sizeSurface()
        player.setVideoSurfaceView(layout.surface)
        player.setPlaybackSpeed(speed)
        player.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.volume = if (muted) 0f else 1f
        player.addListener(listener)
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) { decoder = decoderName }
        })
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!scrubbing) playing = isPlaying
            if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY && redrawWhenReady) { redrawWhenReady = false; redraw() }
            if (state != Player.STATE_ENDED) return
            if (index >= 0) prefs.setPosition(queue[index].id, 0)
            if (hasNext) { index++; val i = index; index = -1; play(i) } else finish()
        }

        override fun onCues(group: CueGroup) {
            // Styled subtitles without a position of their own arrive pinned at 95%: let the margin setting place them.
            cues = group.cues.map {
                val pinned = it.lineType == Cue.LINE_TYPE_FRACTION && it.lineAnchor == Cue.ANCHOR_TYPE_END && it.line == 0.95f
                if (pinned) it.buildUpon().setLine(Cue.DIMEN_UNSET, Cue.TYPE_UNSET).setLineAnchor(Cue.TYPE_UNSET).build() else it
            }
        }

        override fun onPlayerError(e: PlaybackException) {
            // A sharpening failure must never stop the video: retry once, then play without it.
            val fromEffects = generateSequence<Throwable>(e) { it.cause }.any { it is VideoFrameProcessingException }
            if (effectsOn && fromEffects) {
                if (++effectFailures > 1) toast("Sharpening failed, playing without it")
                layout.post { if (!isDestroyed) rebuild() } // not inside the failing player's callback
            } else if (!ffmpegReader && e.isFileProblem()) {
                ffmpegReader = true
                layout.post { if (!isDestroyed) rebuild() }
            } else {
                error = (if (e.isFileProblem()) "This file is damaged, or not a supported video" else "Cannot play this video") +
                    "\n(${e.errorCodeName})"
                playing = false
            }
        }

        override fun onTracksChanged(tracks: Tracks) {
            subtitles = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT && it.isSupported }.mapIndexed { i, g ->
                val f = g.getTrackFormat(0)
                val language = f.language?.let { java.util.Locale.forLanguageTag(it).displayLanguage } // "" for "und"
                (listOf(f.label, language).firstOrNull { !it.isNullOrBlank() } ?: "Subtitle ${i + 1}") to g
            }
            // Not onVideoSizeChanged: with effects on, that reports the size after scaling.
            tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }?.getTrackFormat(0)?.let { f ->
                if (f.width <= 0 || f.height <= 0) return
                val turned = f.rotationDegrees % 180 != 0
                val ratio = f.width * f.pixelWidthHeightRatio / f.height
                videoWidth = if (turned) f.height else f.width
                // Pixels that are not square are only ever made larger, as Media3 does.
                val w = (f.width * maxOf(f.pixelWidthHeightRatio, 1f)).roundToInt()
                val h = (f.height / minOf(f.pixelWidthHeightRatio, 1f)).roundToInt()
                layout.videoSize = if (turned) h to w else w to h
                layout.videoRatio = if (turned) 1 / ratio else ratio
                sizeSurface()
            }
        }
    }

    // --- Sharpening ---

    private fun effects(): List<Effect> {
        return sharpenEffects(sharpen)
    }

    fun setSharpen(newUnsharp: Float, newCas: Float, on: Boolean = sharpenOn) {
        sharpenOn = on
        sharpen.enabled = on
        unsharp = newUnsharp
        cas = newCas
        sharpen.unsharp = newUnsharp
        sharpen.cas = newCas
        // Media3 only builds the GL pipeline if effects were set before prepare().
        if (sharpen.active && !effectsOn && effectFailures < 2) rebuild() else redraw()
    }

    /** How strongly the automatic strength and radius react to the enlargement. */
    fun changeAuto(newStrength: Float, newRadius: Float) {
        strength = newStrength
        radius = newRadius
        sharpen.strength = newStrength
        sharpen.radius = newRadius
        redraw()
    }

    fun compare(showOriginal: Boolean) {
        comparing = showOriginal
        sharpen.bypass = showOriginal
        redraw()
    }

    /** Saves, and drops the GL pipeline entirely when sharpening is off. */
    fun finishSharpen() {
        prefs.unsharp = unsharp
        prefs.cas = cas
        prefs.sharpenOn = sharpenOn
        prefs.radius = radius
        prefs.strength = strength
        if (!sharpen.active && effectsOn) rebuild()
    }

    // Changing effects mid-stream leaves a paused picture clipped or black, so start afresh.
    private val resized = Runnable { if (effectsOn && currentUri != null && !isDestroyed) rebuild() }

    /**
     * Sharpened frames are rendered at the "Fit" size for Fit, Crop and Stretch; the display scales the
     * surface to the view. So changing between those never touches the pipeline, even when paused.
     * At 100% they are rendered at the video's own size.
     */
    private fun renderSize(): Pair<Int, Int>? = when {
        layout.videoRatio <= 0 || sharpen.boxWidth <= 0 -> null
        sharpen.original -> layout.videoSize
        else -> frameSize(layout.videoRatio, sharpen.boxWidth, sharpen.boxHeight, sharpen.crop)
    }

    private fun sizeSurface() {
        val holder = layout.surface.holder
        val size = renderSize()
        if (effectsOn && size != null) holder.setFixedSize(size.first, size.second) else holder.setSizeFromLayout()
    }

    /** For changes to what [renderSize] depends on: a new size needs a new pipeline. */
    private fun resizing(change: () -> Unit) {
        val before = renderSize()
        change()
        sizeSurface()
        if (effectsOn && before != renderSize() && player.playbackState != Player.STATE_IDLE) rebuild()
    }

    private fun redraw() {
        // Only when really paused: redrawing flushes the pipeline, which must not happen while buffering.
        if (!effectsOn || player.playWhenReady) return
        if (player.playbackState == Player.STATE_READY) player.setVideoEffects(VideoFrameProcessor.REDRAW)
        else redrawWhenReady = true // e.g. still dragging the slider that switched sharpening on
    }

    private fun rebuild() {
        val at = player.currentPosition
        val play = player.playWhenReady
        val params = player.trackSelectionParameters
        releasePlayer()
        createPlayer()
        player.trackSelectionParameters = params
        setItem(at)
        player.playWhenReady = play
        player.prepare()
    }

    // --- Black bars ---

    private fun lookForBars() {
        val uri = currentUri ?: return
        val video = queue.getOrNull(index)
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { findBars(this@PlayerActivity, uri) }.getOrNull() } ?: Crop.NONE
            if (uri != currentUri) return@launch
            bars = found
            if (video != null) prefs.setCrop(video, found)
            useCrop()
        }
    }

    private fun useCrop() {
        val crop = if (autoCrop) bars ?: Crop.NONE else Crop.NONE
        if (crop == sharpen.crop) return
        resizing {
            sharpen.crop = crop
            layout.crop = crop
        }
    }

    fun toggleAutoCrop() {
        autoCrop = !autoCrop
        prefs.autoCrop = autoCrop
        toast("Auto crop is now ${if (autoCrop) "enabled" else "disabled"}")
        if (autoCrop && bars == null) lookForBars() else useCrop()
    }

    // --- Brightness ---

    /** What the screen is showing: the level set here, or the phone's own if none was ever set. */
    val brightness get() = window.attributes.screenBrightness.takeIf { it >= 0 }
        ?: (Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f).coerceIn(0.01f, 1f)

    fun changeBrightness(value: Float) {
        window.attributes = window.attributes.apply { screenBrightness = value }
    }

    /** Used for every video from now on, whatever the phone's brightness. */
    fun saveBrightness() { prefs.brightness = brightness }

    // --- Controls ---

    fun togglePlay() { if (player.isPlaying) player.pause() else player.play() }
    fun seekTo(ms: Long) {
        val end = player.duration.takeIf { it > 0 } ?: return
        player.seekTo(ms.coerceIn(0, end))
        position = ms.coerceIn(0, end)
        savePosition()
    }
    fun seekBy(ms: Long) = seekTo(player.currentPosition + ms)

    /** While a finger is dragging, the seek bar and the picture follow it, showing the exact frame. */
    fun startScrub() {
        if (scrubbing || player.duration <= 0) return
        scrubbing = true
        shownScrub = -1
        player.isScrubbingModeEnabled = true // silent, and much faster at exact seeks
        lifecycleScope.launch {
            while (scrubbing) {
                // Only after the last frame has appeared, or none would.
                if (position != shownScrub && player.playbackState == Player.STATE_READY) {
                    shownScrub = position
                    player.seekTo(shownScrub)
                }
                delay(16)
            }
        }
    }

    fun scrubTo(ms: Long) {
        // Short of the very end, which would skip to the next video.
        if (scrubbing) position = ms.coerceIn(0, (duration - 1000).coerceAtLeast(0))
    }

    fun endScrub() {
        if (!scrubbing) return
        scrubbing = false
        player.isScrubbingModeEnabled = false
        // Normally this frame is already showing. Seeking again would make the picture move after the finger lifts.
        if (shownScrub != position) player.seekTo(position)
        playing = player.playWhenReady
        savePosition()
    }

    fun nextAspect() {
        aspect = aspect.next
        prefs.aspect = aspect
        resizing { sharpen.original = aspect == Aspect.ORIGINAL }
    }

    fun toggleLoop() {
        looping = !looping
        prefs.looping = looping
        toast(if (looping) "Video is now on repeat mode" else "Video is no longer on repeat mode")
        player.repeatMode = if (looping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }

    fun toggleMute() {
        muted = !muted
        toast("Video is now ${if (muted) "muted" else "unmuted"}")
        player.volume = if (muted) 0f else 1f
    }

    fun toggleDecoder() {
        software = !software
        prefs.software = software
        rebuild()
    }

    fun changeSubtitleSize(size: Float) {
        subtitleSize = size.coerceIn(0.5f, 3f)
        prefs.subtitleSize = subtitleSize
    }

    fun changeSubtitleMargin(margin: Float) {
        subtitleMargin = margin.coerceIn(0f, 0.6f)
        prefs.subtitleMargin = subtitleMargin
    }

    fun changeSubtitleDelay(ms: Long) {
        subtitleDelay = ms.coerceIn(-600_000, 600_000)
        delayMs = subtitleDelay
        queue.getOrNull(index)?.let { prefs.setSubtitleDelay(it.id, subtitleDelay) }
    }

    fun changeSpeed(s: Float) { speed = s; player.setPlaybackSpeed(s) }
    fun boost(on: Boolean) = player.setPlaybackSpeed(if (on) 2f else speed)

    fun loadSubtitle() = pickSrt.launch(arrayOf("*/*")) // .srt has no reliable MIME type

    fun chooseSubtitle(group: Tracks.Group?) {
        subtitlesOn = group != null
        val b = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, group == null).clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (group != null) b.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
        player.trackSelectionParameters = b.build()
    }

    /** Shows any embedded subtitle, even ones not flagged as default. */
    private fun applySubtitles() {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesOn)
            .setSelectUndeterminedTextLanguage(true).setPreferredTextLanguages("en").build()
    }

    fun rotate() {
        Rotation.current = Rotation.entries[(Rotation.current.ordinal + 1) % Rotation.entries.size]
        requestedOrientation = Rotation.current.request
    }

    fun showBars(show: Boolean) {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (show) c.show(WindowInsetsCompat.Type.systemBars()) else c.hide(WindowInsetsCompat.Type.systemBars())
    }

    fun screenshot() {
        val s = layout.surface
        if (s.width == 0 || !s.holder.surface.isValid) return
        val whole = Bitmap.createBitmap(s.width, s.height, Bitmap.Config.ARGB_8888)
        val c = sharpen.crop
        PixelCopy.request(s, whole, { result ->
            if (result != PixelCopy.SUCCESS) { toast("Screenshot failed"); return@request }
            shots++
            val bmp = Bitmap.createBitmap( // without the bars
                whole, (whole.width * c.left).toInt(), (whole.height * c.top).toInt(),
                (whole.width * c.width).toInt(), (whole.height * c.height).toInt(),
            )
            val name = "$title ${time(position).replace(':', '.')}.png"
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { savePng(bmp, name) }.isSuccess }
                toast(if (ok) "Saved to Pictures/Sharp Player" else "Screenshot failed")
            }
        }, Handler(Looper.getMainLooper()))
    }

    private fun savePng(bmp: Bitmap, name: String) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Sharp Player")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
        try {
            contentResolver.openOutputStream(uri)!!.use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            contentResolver.update(uri, values, null, null)
        } catch (e: Exception) {
            contentResolver.delete(uri, null, null)
            throw e
        }
    }

    suspend fun measureFrameRate(): Float? = player.videoFormat?.frameRate?.takeIf { it > 0 }
        ?: currentUri?.let { withContext(Dispatchers.IO) { runCatching { frameRate(this@PlayerActivity, it) }.getOrNull() } }

    fun info(fps: String): String = buildString {
        queue.getOrNull(index)?.let { appendLine(it.path).appendLine(fileSize(it.size)) }
        appendLine("Length ${time(duration)}")
        player.videoFormat?.let {
            appendLine("Video: ${it.width}x${it.height} ${it.sampleMimeType?.substringAfter('/')}")
            appendLine("Frame rate: $fps")
        }
        player.audioFormat?.let {
            appendLine("Audio: ${it.sampleMimeType?.substringAfter('/')} ${it.channelCount} ch ${it.sampleRate} Hz")
        }
        player.videoDecoderCounters?.let { appendLine("Dropped frames: ${it.droppedBufferCount}") }
        appendLine("Decoder: $decoder")
        if (ffmpegReader) appendLine("Opened with FFmpeg: this file is damaged or unusual")
        append("Sharpening: ${if (effectsOn && !ffmpegVideo) "on" else "off"}")
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "Video"

    private fun savePosition() {
        val v = queue.getOrNull(index) ?: return
        if (currentUri != v.uri || player.duration <= 0) return // not loaded yet: keep the saved position
        val p = player.currentPosition
        prefs.setPosition(v.id, if (p > player.duration - 5000) 0 else p)
    }

    private var lastToast: Toast? = null

    private fun toast(s: String) {
        lastToast?.cancel() // or quick taps would queue up
        lastToast = Toast.makeText(this, s, Toast.LENGTH_SHORT).also { it.show() }
    }

    override fun onPause() {
        super.onPause()
        savePosition() // onStop can come seconds later, or never if the app is killed
    }

    override fun onStop() {
        super.onStop()
        endScrub()
        player.pause()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }
}
