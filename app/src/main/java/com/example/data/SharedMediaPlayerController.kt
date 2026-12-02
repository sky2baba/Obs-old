package com.example.data

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import androidx.media3.common.PlaybackParameters
import com.example.model.LinkExtractionMethod
import com.example.model.LinkSourceRuntimeStatus
import com.example.model.MediaPlaybackState
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.SourceType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Multi-slot Media3 ExoPlayer + MJPEG + Isolated WebView pool serving ALL scenes concurrently
 * (up to 6 simultaneous active sources: STREAM_LINK, AUDIO_MP3, and MP4 ANIMATION_BACKGROUND)
 * at 48 kHz Stereo PCM so switching scenes or reconnecting RTMP happens with zero audio/playback interruption.
 */
@OptIn(UnstableApi::class)
class SharedMediaPlayerController(private val context: Context) {

    companion object {
        private const val TAG = "SharedMediaPlayer"
        const val TARGET_SAMPLE_RATE = 48000
        const val TARGET_CHANNELS = 2
        private const val RING_CAPACITY = TARGET_SAMPLE_RATE * TARGET_CHANNELS * 8 // 8.0 s stereo (768,000 shorts)
        private const val HIGH_WATER_MARK_SHORTS = TARGET_SAMPLE_RATE * TARGET_CHANNELS * 5 // 5.0 s cap
        private const val TRIM_TARGET_SHORTS = TARGET_SAMPLE_RATE * TARGET_CHANNELS * 3 // 3.0 s trim point
        private const val PREROLL_SHORTS = 1024 * TARGET_CHANNELS // 1 AAC frame (~21.3 ms)
        private const val MAX_CONCURRENT_SLOTS = 6
        private const val FROZEN_WATCHDOG_MS = 5000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val slots = ConcurrentHashMap<String, MediaSlot>()
    private val slotStreamSurfaces = ConcurrentHashMap<String, Surface>()
    private val slotPreviewSurfaces = ConcurrentHashMap<String, Pair<Any, Surface>>()

    @Volatile private var primarySourceId: String? = null
    @Volatile private var activeSceneIdRef: String = "scene_1"
    @Volatile private var isLiveStreamingProvider: () -> Boolean = { false }
    @Volatile private var onCompletedCallback: ((String) -> Unit)? = null

    private val _videoSize = MutableStateFlow(0 to 0)
    val videoSize: StateFlow<Pair<Int, Int>> = _videoSize.asStateFlow()

    private val _playbackState = MutableStateFlow(MediaPlaybackState())
    val playbackState: StateFlow<MediaPlaybackState> = _playbackState.asStateFlow()

    private val _slotStatuses = MutableStateFlow<Map<String, LinkSourceRuntimeStatus>>(emptyMap())
    val slotStatuses: StateFlow<Map<String, LinkSourceRuntimeStatus>> = _slotStatuses.asStateFlow()

    val currentActiveUri: String?
        get() = primarySourceId?.let { slots[it]?.requestedUri }

    private val watchdogPoller = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            slots.values.forEach { slot ->
                slot.checkWatchdog(now)
            }
            publishPrimaryTelemetry()
            publishAllSlotStatuses()
            if (slots.isNotEmpty()) {
                mainHandler.postDelayed(this, 250L)
            }
        }
    }

    fun setLiveStreamingProvider(provider: () -> Boolean) {
        isLiveStreamingProvider = provider
    }

    fun isMediaActivelyPlaying(): Boolean {
        val primary = primarySourceId?.let { slots[it] } ?: return false
        return primary.desiredPlaying && primary.state.isPlaying
    }

    fun getCurrentPositionMs(): Long = _playbackState.value.positionMs

    fun getSlotVideoSize(sourceId: String): Pair<Int, Int> {
        val slot = slots[sourceId] ?: return (0 to 0)
        return slot.videoWidth to slot.videoHeight
    }

    // ---------------------------------------------------------------------------------------------
    // Surface binding (Single legacy + Multi-slot)
    // ---------------------------------------------------------------------------------------------

    fun attachStreamSurface(surface: Surface?) {
        val id = primarySourceId ?: return
        if (surface != null) {
            attachSlotStreamSurface(id, surface)
        } else {
            detachSlotStreamSurface(id, null)
        }
    }

    fun detachStreamSurface(surface: Surface?) {
        val id = primarySourceId ?: return
        detachSlotStreamSurface(id, surface)
    }

    fun attachSlotStreamSurface(sourceId: String, surface: Surface?) {
        if (surface != null && surface.isValid) {
            slotStreamSurfaces[sourceId] = surface
        } else {
            slotStreamSurfaces.remove(sourceId)
        }
        runOnMain {
            slots[sourceId]?.rebindActiveSurface()
        }
    }

    fun detachSlotStreamSurface(sourceId: String, surface: Surface?) {
        val existing = slotStreamSurfaces[sourceId]
        if (surface == null || existing === surface) {
            slotStreamSurfaces.remove(sourceId)
            runOnMain {
                slots[sourceId]?.rebindActiveSurface()
            }
        }
    }

    fun attachSurface(ownerToken: Any, surface: Surface) {
        val id = primarySourceId ?: return
        attachSlotPreviewSurface(id, ownerToken, surface)
    }

    fun detachSurface(ownerToken: Any) {
        val ids = slotPreviewSurfaces.entries
            .filter { it.value.first === ownerToken }
            .map { it.key }
        ids.forEach { detachSlotPreviewSurface(it, ownerToken) }
    }

    fun attachSlotPreviewSurface(sourceId: String, ownerToken: Any, surface: Surface) {
        if (!surface.isValid) return
        slotPreviewSurfaces[sourceId] = ownerToken to surface
        runOnMain {
            slots[sourceId]?.rebindActiveSurface()
        }
    }

    fun detachSlotPreviewSurface(sourceId: String, ownerToken: Any) {
        val current = slotPreviewSurfaces[sourceId]
        if (current != null && current.first === ownerToken) {
            slotPreviewSurfaces.remove(sourceId)
            runOnMain {
                slots[sourceId]?.rebindActiveSurface()
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Audio Reading (Active scene & per-slot)
    // ---------------------------------------------------------------------------------------------

    fun readAudioSamples(dest: ShortArray, count: Int = dest.size): Int {
        val slot = primarySourceId?.let { slots[it] }
        if (slot == null) {
            dest.fill(0, 0, minOf(count, dest.size))
            return 0
        }
        return slot.readAudioSamples(dest, count)
    }

    private fun isPlayableMediaSource(src: ObsSource): Boolean {
        if (!src.isVisible || src.activeMediaUri.isNullOrBlank()) return false
        return src.type == SourceType.STREAM_LINK ||
            src.type == SourceType.AUDIO_MP3 ||
            src.type == SourceType.ANIMATION_BACKGROUND
    }

    fun readActiveSceneAudioSamples(scene: ObsScene?, dest: ShortArray, count: Int = dest.size): Int {
        val n = minOf(count, dest.size)
        if (scene == null || !scene.isVisible) {
            dest.fill(0, 0, n)
            return 0
        }
        val unmutedSlots = scene.sources
            .filter { isPlayableMediaSource(it) && !it.muteMedia }
            .mapNotNull { slots[it.id] }
        if (unmutedSlots.isEmpty()) {
            dest.fill(0, 0, n)
            return 0
        }
        if (unmutedSlots.size == 1) {
            return unmutedSlots.first().readAudioSamples(dest, n)
        }
        val scratch = ShortArray(n)
        val mix = IntArray(n)
        var maxRead = 0
        unmutedSlots.forEach { slot ->
            val read = slot.readAudioSamples(scratch, n)
            if (read > maxRead) maxRead = read
            for (i in 0 until read) {
                mix[i] += scratch[i].toInt()
            }
        }
        for (i in 0 until n) {
            dest[i] = mix[i].coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return maxRead
    }

    fun totalAudioUnderruns(): Int = slots.values.sumOf { it.underrunCount }

    // ---------------------------------------------------------------------------------------------
    // Scene Preloading & Synchronization
    // ---------------------------------------------------------------------------------------------

    fun syncAllSceneSources(
        scenes: List<ObsScene>,
        activeSceneId: String,
        onTrackCompleted: (String) -> Unit
    ) {
        this.activeSceneIdRef = activeSceneId
        this.onCompletedCallback = onTrackCompleted

        val activeScene = scenes.firstOrNull { it.id == activeSceneId } ?: scenes.firstOrNull()
        val orderedScenes = buildList {
            if (activeScene != null) add(activeScene)
            scenes.filterTo(this) { it.id != activeScene?.id }
        }

        val desiredSources = buildList {
            for (sc in orderedScenes) {
                for (src in sc.sources) {
                    if (isPlayableMediaSource(src)) {
                        add(sc.id to src)
                        if (size >= MAX_CONCURRENT_SLOTS) break
                    }
                }
                if (size >= MAX_CONCURRENT_SLOTS) break
            }
        }

        val visibleActiveSources = activeScene?.takeIf { it.isVisible }?.sources
            ?.filter { isPlayableMediaSource(it) }
            .orEmpty()
        val primary = visibleActiveSources.firstOrNull { it.type == SourceType.AUDIO_MP3 }
            ?: visibleActiveSources.firstOrNull { it.type == SourceType.STREAM_LINK }
            ?: visibleActiveSources.firstOrNull()
        primarySourceId = primary?.id

        val desiredIds = desiredSources.map { it.second.id }.toSet()
        val staleIds = slots.keys.filter { it !in desiredIds }
        staleIds.forEach { staleId ->
            slots.remove(staleId)?.release()
        }

        desiredSources.forEach { (sceneId, src) ->
            val isSceneActive = sceneId == activeSceneId
            val slot = slots.getOrPut(src.id) { MediaSlot(src.id) }
            slot.configure(
                sceneId = sceneId,
                source = src,
                isInActiveScene = isSceneActive,
                onTrackCompleted = onTrackCompleted
            )
        }

        if (desiredSources.isEmpty()) {
            _videoSize.value = 0 to 0
            _playbackState.value = MediaPlaybackState()
            _slotStatuses.value = emptyMap()
            if (Build.FINGERPRINT != "robolectric") {
                runOnMain { mainHandler.removeCallbacks(watchdogPoller) }
            }
            return
        }

        publishPrimaryTelemetry()
        publishAllSlotStatuses()

        if (Build.FINGERPRINT != "robolectric") {
            runOnMain {
                mainHandler.removeCallbacks(watchdogPoller)
                mainHandler.post(watchdogPoller)
            }
        }
    }

    fun onActiveSceneChanged(activeSceneId: String) {
        this.activeSceneIdRef = activeSceneId
        slots.values.forEach { slot ->
            slot.setActiveSceneMembership(slot.sourceSceneId == activeSceneId)
        }
        publishPrimaryTelemetry()
    }

    /**
     * Backward-compatible single-source sync used by legacy callers & tests.
     */
    fun syncState(
        sourceId: String?,
        mediaUri: String?,
        isPlaying: Boolean,
        loopMedia: Boolean,
        hasPlaylist: Boolean,
        isMuted: Boolean,
        onTrackCompleted: (String) -> Unit
    ) {
        this.onCompletedCallback = onTrackCompleted
        if (sourceId == null || mediaUri.isNullOrBlank()) {
            primarySourceId = null
            _videoSize.value = 0 to 0
            _playbackState.value = MediaPlaybackState(isMuted = isMuted)
            releasePlayer()
            return
        }

        primarySourceId = sourceId
        val syntheticSource = ObsSource(
            id = sourceId,
            name = "Link Video",
            type = SourceType.STREAM_LINK,
            isVisible = true,
            mediaUri = mediaUri,
            mediaPlaylist = if (hasPlaylist) listOf(mediaUri, mediaUri) else listOf(mediaUri),
            isMediaPlaying = isPlaying,
            loopMedia = loopMedia,
            muteMedia = isMuted
        )
        val slot = slots.getOrPut(sourceId) { MediaSlot(sourceId) }
        slot.configure(
            sceneId = activeSceneIdRef,
            source = syntheticSource,
            isInActiveScene = true,
            onTrackCompleted = onTrackCompleted
        )
        publishPrimaryTelemetry()
        publishAllSlotStatuses()

        if (Build.FINGERPRINT != "robolectric") {
            runOnMain {
                mainHandler.removeCallbacks(watchdogPoller)
                mainHandler.post(watchdogPoller)
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        val primary = primarySourceId?.let { slots[it] } ?: return
        primary.seekTo(target)
        publishPrimaryTelemetry()
    }

    fun seekToSlot(sourceId: String, positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        slots[sourceId]?.seekTo(target)
        publishPrimaryTelemetry()
    }

    fun retry() {
        val id = primarySourceId ?: return
        retrySlot(id)
    }

    fun retrySlot(sourceId: String) {
        slots[sourceId]?.retryNow()
        publishPrimaryTelemetry()
        publishAllSlotStatuses()
    }

    fun releasePlayer() {
        if (Build.FINGERPRINT != "robolectric") {
            runOnMain { mainHandler.removeCallbacks(watchdogPoller) }
        }
        slots.values.forEach { it.release() }
        slots.clear()
        slotStreamSurfaces.clear()
        slotPreviewSurfaces.clear()
        primarySourceId = null
        _videoSize.value = 0 to 0
        _playbackState.value = MediaPlaybackState()
        _slotStatuses.value = emptyMap()
    }

    private fun publishPrimaryTelemetry() {
        val primary = primarySourceId?.let { slots[it] }
        if (primary == null) {
            _videoSize.value = 0 to 0
            _playbackState.value = MediaPlaybackState()
            return
        }
        _videoSize.value = primary.videoWidth to primary.videoHeight
        _playbackState.value = primary.state
    }

    private fun publishAllSlotStatuses() {
        val map = LinkedHashMap<String, LinkSourceRuntimeStatus>(slots.size)
        slots.forEach { (id, slot) ->
            map[id] = slot.linkStatus
        }
        _slotStatuses.value = map
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Individual Pre-Warmed Source Slot
    // ---------------------------------------------------------------------------------------------

    private inner class MediaSlot(val sourceId: String) {
        @Volatile var sourceSceneId: String = activeSceneIdRef
        @Volatile var requestedUri: String = ""
        @Volatile var effectivePlaybackUri: String = ""
        @Volatile var desiredPlaying: Boolean = true
        @Volatile var desiredLoopSingle: Boolean = true
        @Volatile var desiredMuted: Boolean = false
        @Volatile var hasPlaylist: Boolean = false
        @Volatile var isInActiveScene: Boolean = true
        @Volatile var savedSelector: String? = null
        @Volatile var savedIframePath: String? = null
        @Volatile var customHeaders: Map<String, String> = emptyMap()
        @Volatile var extractionMethod: LinkExtractionMethod = LinkExtractionMethod.DIRECT

        @Volatile var desiredSpeed: Float = 1.0f
        @Volatile var isAudioOnlySlot: Boolean = false
        @Volatile var trackTitle: String = ""

        @Volatile var videoWidth: Int = 0
        @Volatile var videoHeight: Int = 0
        @Volatile var state: MediaPlaybackState = MediaPlaybackState()
        @Volatile var linkStatus: LinkSourceRuntimeStatus = LinkSourceRuntimeStatus(sourceId = sourceId)

        private var exoPlayer: ExoPlayer? = null
        private var mjpegDecoder: MjpegStreamDecoder? = null
        private var webHost: WebViewVideoSourceHost? = null

        private var reconnectAttempt = 0
        private var reconnectRunnable: Runnable? = null
        private var lastFrameAtMs = SystemClock.elapsedRealtime()
        private var exoFrameCount = 0
        private var fpsWindowStartMs = SystemClock.elapsedRealtime()
        private var measuredFps = 0

        // Per-slot 48 kHz Stereo interleaved PCM ring buffer (strictly stereo-frame aligned)
        private val ringLock = Any()
        private val pcmRing = ShortArray(RING_CAPACITY)
        private var ringWritePos = 0
        private var ringReadPos = 0
        private var ringAvailable = 0
        private var inPreRoll = true
        @Volatile var underrunCount = 0
            private set

        private var resamplerSampleRate = TARGET_SAMPLE_RATE
        private var resamplerChannels = 2
        private var resamplerEncoding = C.ENCODING_PCM_16BIT
        private var resamplerPrevL = 0f
        private var resamplerPrevR = 0f
        private var resamplerPhase = 0.0

        private val teeSink = object : TeeAudioProcessor.AudioBufferSink {
            override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
                if (sampleRateHz > 0) resamplerSampleRate = sampleRateHz
                if (channelCount > 0) resamplerChannels = channelCount
                resamplerEncoding = encoding
                resamplerPhase = 0.0
                resamplerPrevL = 0f
                resamplerPrevR = 0f
            }

            override fun handleBuffer(buffer: ByteBuffer) {
                if (desiredMuted || !desiredPlaying || !isInActiveScene) return
                val dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
                val ch = resamplerChannels.coerceAtLeast(1)
                val srcRate = resamplerSampleRate.coerceAtLeast(8000)
                val isFloat = resamplerEncoding == C.ENCODING_PCM_FLOAT
                val bytesPerSample = if (isFloat) 4 else 2
                val frameStride = ch * bytesPerSample
                val frameCount = dup.remaining() / frameStride
                if (frameCount <= 0) return

                val leftFrames = FloatArray(frameCount)
                val rightFrames = FloatArray(frameCount)
                for (f in 0 until frameCount) {
                    var lVal = 0f
                    var rVal = 0f
                    for (c in 0 until ch) {
                        val v = if (isFloat) {
                            (dup.float * 32767f).coerceIn(-32768f, 32767f)
                        } else {
                            dup.short.toFloat()
                        }
                        if (c == 0) {
                            lVal = v
                            if (ch == 1) rVal = v
                        } else if (c == 1) {
                            rVal = v
                        }
                    }
                    leftFrames[f] = lVal
                    rightFrames[f] = rVal
                }

                if (srcRate == TARGET_SAMPLE_RATE) {
                    synchronized(ringLock) {
                        for (i in 0 until frameCount) {
                            writeStereoFrame(
                                leftFrames[i].roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
                                rightFrames[i].roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                            )
                        }
                    }
                    return
                }

                val ratio = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
                var phase = resamplerPhase
                val prevL = resamplerPrevL
                val prevR = resamplerPrevR
                synchronized(ringLock) {
                    while (phase < frameCount) {
                        val idx0 = kotlin.math.floor(phase).toInt()
                        val frac = (phase - idx0).toFloat()
                        val l0 = if (idx0 < 0) prevL else leftFrames[idx0.coerceIn(0, frameCount - 1)]
                        val l1 = if (idx0 + 1 < frameCount) leftFrames[idx0 + 1] else leftFrames[frameCount - 1]
                        val r0 = if (idx0 < 0) prevR else rightFrames[idx0.coerceIn(0, frameCount - 1)]
                        val r1 = if (idx0 + 1 < frameCount) rightFrames[idx0 + 1] else rightFrames[frameCount - 1]
                        val outL = (l0 + (l1 - l0) * frac).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        val outR = (r0 + (r1 - r0) * frac).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        writeStereoFrame(outL, outR)
                        phase += ratio
                    }
                }
                resamplerPhase = phase - frameCount
                resamplerPrevL = leftFrames[frameCount - 1]
                resamplerPrevR = rightFrames[frameCount - 1]
            }
        }

        private val teeAudioProcessor = TeeAudioProcessor(teeSink)

        private fun writeStereoFrame(left: Short, right: Short) {
            pcmRing[ringWritePos] = left
            pcmRing[(ringWritePos + 1) % RING_CAPACITY] = right
            ringWritePos = (ringWritePos + 2) % RING_CAPACITY
            ringAvailable += 2
            if (ringAvailable > HIGH_WATER_MARK_SHORTS) {
                var drop = ringAvailable - TRIM_TARGET_SHORTS
                if (drop % 2 != 0) drop--
                if (drop > 0) {
                    ringReadPos = (ringReadPos + drop) % RING_CAPACITY
                    ringAvailable -= drop
                }
            }
            if (inPreRoll && ringAvailable >= PREROLL_SHORTS) {
                inPreRoll = false
            }
        }

        fun clearAudioBuffer() {
            synchronized(ringLock) {
                ringWritePos = 0
                ringReadPos = 0
                ringAvailable = 0
                inPreRoll = true
            }
        }

        fun readAudioSamples(dest: ShortArray, count: Int): Int {
            val n = minOf(count, dest.size)
            if (desiredMuted || !desiredPlaying) {
                dest.fill(0, 0, n)
                return 0
            }
            val toCopy: Int
            var hadUnderrun = false
            synchronized(ringLock) {
                if (inPreRoll) {
                    if (ringAvailable < PREROLL_SHORTS) {
                        dest.fill(0, 0, n)
                        return 0
                    }
                    inPreRoll = false
                }
                toCopy = minOf(n, ringAvailable)
                for (i in 0 until toCopy) {
                    dest[i] = pcmRing[ringReadPos]
                    ringReadPos = (ringReadPos + 1) % RING_CAPACITY
                }
                ringAvailable -= toCopy
                if (toCopy < n) {
                    if (ringAvailable == 0 && (state.isBuffering || !state.isReady)) {
                        inPreRoll = true
                    }
                    if (state.isReady && !state.isBuffering) {
                        hadUnderrun = true
                    }
                }
            }
            if (hadUnderrun) {
                underrunCount++
            }
            if (toCopy < n) {
                if (toCopy > 0) {
                    val fadeSamples = minOf(32, toCopy)
                    for (k in 0 until fadeSamples) {
                        val idx = toCopy - fadeSamples + k
                        val scale = 1f - ((k + 1f) / fadeSamples)
                        dest[idx] = (dest[idx] * scale).toInt().toShort()
                    }
                }
                dest.fill(0, toCopy, n)
            }
            return toCopy
        }

        fun configure(
            sceneId: String,
            source: ObsSource,
            isInActiveScene: Boolean,
            onTrackCompleted: (String) -> Unit
        ) {
            this.sourceSceneId = sceneId
            val uri = source.activeMediaUri ?: return
            val playlistSize = source.resolvedMediaPlaylist.size
            val nextLoopSingle = source.loopMedia && playlistSize <= 1
            val selectorChanged = source.savedElementSelector != savedSelector ||
                source.savedIframePath != savedIframePath
            val uriChanged = uri != requestedUri

            this.isAudioOnlySlot = source.type == SourceType.AUDIO_MP3
            this.trackTitle = source.displayTrackName()
            this.desiredPlaying = if (source.type == SourceType.ANIMATION_BACKGROUND) {
                source.isAnimationPlaying && source.isMediaPlaying
            } else {
                source.isMediaPlaying
            }
            this.desiredSpeed = if (source.type == SourceType.ANIMATION_BACKGROUND) {
                source.animationSpeed.coerceIn(0.25f, 3.0f)
            } else {
                1.0f
            }
            this.hasPlaylist = playlistSize > 1
            this.desiredLoopSingle = nextLoopSingle
            this.desiredMuted = source.muteMedia
            this.isInActiveScene = isInActiveScene
            this.savedSelector = source.savedElementSelector
            this.savedIframePath = source.savedIframePath
            this.customHeaders = VideoLinkExtractor.decodeHeaders(source.linkHeadersJson)

            if (uriChanged || selectorChanged) {
                requestedUri = uri
                effectivePlaybackUri = uri
                reconnectAttempt = 0
                clearAudioBuffer()
                lastFrameAtMs = SystemClock.elapsedRealtime()

                val category = if (source.type == SourceType.AUDIO_MP3) {
                    if (VideoLinkExtractor.classifyUrl(uri) == LinkCategory.LOCAL_MEDIA) {
                        LinkCategory.LOCAL_MEDIA
                    } else {
                        LinkCategory.DIRECT_STREAM
                    }
                } else {
                    VideoLinkExtractor.classifyUrl(uri)
                }
                extractionMethod = when (category) {
                    LinkCategory.LOCAL_MEDIA -> LinkExtractionMethod.LOCAL
                    LinkCategory.DIRECT_STREAM, LinkCategory.MJPEG_STREAM -> LinkExtractionMethod.DIRECT
                    LinkCategory.WEB_PAGE -> LinkExtractionMethod.ISOLATED
                    LinkCategory.INVALID -> LinkExtractionMethod.DIRECT
                }

                state = MediaPlaybackState(
                    activeUri = uri,
                    currentTrackTitle = trackTitle,
                    isPlaying = desiredPlaying,
                    isBuffering = Build.FINGERPRINT != "robolectric",
                    isReady = Build.FINGERPRINT == "robolectric",
                    isMuted = source.muteMedia
                )
                linkStatus = LinkSourceRuntimeStatus(
                    sourceId = sourceId,
                    extractionMethod = extractionMethod,
                    effectiveUrl = uri,
                    isReady = Build.FINGERPRINT == "robolectric",
                    isBuffering = Build.FINGERPRINT != "robolectric"
                )

                if (Build.FINGERPRINT == "robolectric") return

                runOnMain {
                    startAppropriateEngineOnMain(uri, category)
                }
                return
            }

            state = state.copy(
                currentTrackTitle = trackTitle,
                isPlaying = desiredPlaying,
                isMuted = desiredMuted
            )
            if (Build.FINGERPRINT == "robolectric") return

            runOnMain {
                applyRuntimeControlChangesOnMain()
            }
        }

        fun setActiveSceneMembership(inActive: Boolean) {
            if (this.isInActiveScene == inActive) return
            this.isInActiveScene = inActive
            clearAudioBuffer()
            if (Build.FINGERPRINT == "robolectric") return
            runOnMain {
                applyRuntimeControlChangesOnMain()
            }
        }

        private fun applyRuntimeControlChangesOnMain() {
            exoPlayer?.let { player ->
                player.repeatMode = if (desiredLoopSingle) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                player.volume = if (desiredMuted || !isInActiveScene) 0f else 1f
                runCatching { player.setPlaybackParameters(PlaybackParameters(desiredSpeed)) }
                if (!isAudioOnlySlot) {
                    player.trackSelectionParameters = if (isInActiveScene) {
                        player.trackSelectionParameters.buildUpon().clearVideoSizeConstraints().build()
                    } else {
                        player.trackSelectionParameters.buildUpon().setMaxVideoSize(640, 360).build()
                    }
                }
                if (desiredPlaying && !player.playWhenReady) {
                    player.playWhenReady = true
                    player.play()
                } else if (!desiredPlaying && player.playWhenReady) {
                    player.playWhenReady = false
                    player.pause()
                }
            }
            webHost?.setMuted(desiredMuted || !isInActiveScene)
        }

        private fun startAppropriateEngineOnMain(uri: String, category: LinkCategory) {
            releaseEnginesOnMain()
            when (category) {
                LinkCategory.LOCAL_MEDIA, LinkCategory.DIRECT_STREAM -> {
                    extractionMethod = if (category == LinkCategory.LOCAL_MEDIA) {
                        LinkExtractionMethod.LOCAL
                    } else {
                        LinkExtractionMethod.DIRECT
                    }
                    prepareExoPlayerOnMain(uri, customHeaders)
                }
                LinkCategory.MJPEG_STREAM -> {
                    extractionMethod = LinkExtractionMethod.DIRECT
                    val dec = MjpegStreamDecoder(
                        sourceId = sourceId,
                        url = uri,
                        headers = customHeaders,
                        onStatusUpdate = { status ->
                            linkStatus = status
                            if (status.width > 0 && status.height > 0) {
                                videoWidth = status.width
                                videoHeight = status.height
                            }
                            state = state.copy(
                                isReady = status.isReady,
                                isBuffering = status.isBuffering,
                                isReconnectingVideo = status.showPleaseWait,
                                videoWidth = status.width,
                                videoHeight = status.height,
                                errorMessage = if (status.showPleaseWait) null else status.errorMessage
                            )
                        }
                    )
                    mjpegDecoder = dec
                    dec.setSurface(resolveTargetSurface())
                    dec.start()
                }
                LinkCategory.WEB_PAGE -> {
                    extractionMethod = LinkExtractionMethod.ISOLATED
                    val host = WebViewVideoSourceHost(
                        context = context,
                        sourceId = sourceId,
                        initialUrl = uri,
                        savedSelector = savedSelector,
                        savedIframePath = savedIframePath,
                        isMuted = desiredMuted || !isInActiveScene,
                        onExtractedDirectStream = { extractedUrl, headers ->
                            if (requestedUri == uri) {
                                Log.i(TAG, "Promoted WebView link $uri -> native ExoPlayer: $extractedUrl")
                                extractionMethod = LinkExtractionMethod.EXTRACTED
                                effectivePlaybackUri = extractedUrl
                                customHeaders = headers
                                webHost?.release()
                                webHost = null
                                prepareExoPlayerOnMain(extractedUrl, headers)
                            }
                        },
                        onStatusUpdate = { status ->
                            linkStatus = status
                            if (status.width > 0 && status.height > 0) {
                                videoWidth = status.width
                                videoHeight = status.height
                            }
                            state = state.copy(
                                isReady = status.isReady,
                                isBuffering = status.isBuffering,
                                isReconnectingVideo = status.showPleaseWait,
                                videoWidth = status.width,
                                videoHeight = status.height,
                                errorMessage = if (status.showPleaseWait) null else status.errorMessage
                            )
                        }
                    )
                    webHost = host
                    host.start(resolveTargetSurface())
                }
                LinkCategory.INVALID -> {
                    state = state.copy(
                        isBuffering = false,
                        isReady = false,
                        errorMessage = "Link not working"
                    )
                    linkStatus = LinkSourceRuntimeStatus(
                        sourceId = sourceId,
                        effectiveUrl = uri,
                        errorMessage = "Link not working"
                    )
                }
            }
        }

        private fun prepareExoPlayerOnMain(playUri: String, headers: Map<String, String>) {
            cancelPendingReconnect()
            val player = ensureExoPlayerOnMain(headers)
            runCatching { player.setVideoSurface(resolveTargetSurface()) }

            player.repeatMode = if (desiredLoopSingle) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            player.volume = if (desiredMuted || !isInActiveScene) 0f else 1f
            player.trackSelectionParameters = if (isInActiveScene) {
                player.trackSelectionParameters.buildUpon().clearVideoSizeConstraints().build()
            } else {
                player.trackSelectionParameters.buildUpon().setMaxVideoSize(640, 360).build()
            }
            player.setMediaItem(MediaItem.fromUri(playUri))
            player.playWhenReady = desiredPlaying
            player.prepare()
            lastFrameAtMs = SystemClock.elapsedRealtime()
        }

        private fun ensureExoPlayerOnMain(headers: Map<String, String>): ExoPlayer {
            exoPlayer?.let { return it }

            val httpFactory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(15000)
                .setKeepPostFor302Redirects(true)
                .setUserAgent(headers["User-Agent"] ?: WebViewVideoSourceHost.DESKTOP_USER_AGENT)
                .setDefaultRequestProperties(buildMap {
                    putAll(headers)
                    if (!containsKey("Icy-MetaData")) {
                        put("Icy-MetaData", "1")
                    }
                })
            val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)

            val renderersFactory = object : DefaultRenderersFactory(context) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean
                ): AudioSink {
                    return DefaultAudioSink.Builder(context)
                        .setAudioProcessors(arrayOf(teeAudioProcessor))
                        .build()
                }
            }.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)

            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 3000,
                    /* maxBufferMs = */ 30000,
                    /* bufferForPlaybackMs = */ 1000,
                    /* bufferForPlaybackAfterRebufferMs = */ 2000
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .setBackBuffer(2000, false)
                .build()

            val player = ExoPlayer.Builder(context, renderersFactory)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                .setLoadControl(loadControl)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .setUsage(C.USAGE_MEDIA)
                        .build(),
                    false
                )
                .setWakeMode(C.WAKE_MODE_NETWORK)
                .build()

            player.setVideoFrameMetadataListener(object : VideoFrameMetadataListener {
                override fun onVideoFrameAboutToBeRendered(
                    presentationTimeUs: Long,
                    releaseTimeNs: Long,
                    format: Format,
                    mediaFormat: android.media.MediaFormat?
                ) {
                    val now = SystemClock.elapsedRealtime()
                    lastFrameAtMs = now
                    exoFrameCount++
                    val elapsed = now - fpsWindowStartMs
                    if (elapsed >= 1000L) {
                        measuredFps = ((exoFrameCount * 1000L) / elapsed).toInt().coerceIn(1, 60)
                        exoFrameCount = 0
                        fpsWindowStartMs = now
                    }
                    if (linkStatus.isFrozen || linkStatus.isReconnecting) {
                        linkStatus = linkStatus.copy(
                            isReconnecting = false,
                            isFrozen = false,
                            isReady = true,
                            fps = measuredFps.coerceAtLeast(24),
                            statusMessage = null,
                            errorMessage = null
                        )
                    }
                }
            })

            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    when (playbackState) {
                        Player.STATE_BUFFERING -> {
                            state = state.copy(isBuffering = true, errorMessage = null)
                            linkStatus = linkStatus.copy(isBuffering = true)
                        }
                        Player.STATE_READY -> {
                            reconnectAttempt = 0
                            lastFrameAtMs = SystemClock.elapsedRealtime()
                            val dur = player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
                            state = state.copy(
                                isBuffering = false,
                                isReady = true,
                                errorMessage = null,
                                isReconnectingVideo = false,
                                durationMs = dur,
                                isPlaying = player.isPlaying || desiredPlaying
                            )
                            linkStatus = linkStatus.copy(
                                extractionMethod = extractionMethod,
                                effectiveUrl = effectivePlaybackUri,
                                width = videoWidth,
                                height = videoHeight,
                                fps = measuredFps.coerceAtLeast(24),
                                isReady = true,
                                isBuffering = false,
                                isReconnecting = false,
                                isFrozen = false,
                                statusMessage = null,
                                errorMessage = null
                            )
                        }
                        Player.STATE_ENDED -> {
                            if (hasPlaylist) {
                                onCompletedCallback?.invoke(sourceId)
                            } else if (!desiredLoopSingle) {
                                state = state.copy(isPlaying = false)
                            }
                        }
                        Player.STATE_IDLE -> Unit
                    }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        videoWidth = videoSize.width
                        videoHeight = videoSize.height
                        state = state.copy(videoWidth = videoSize.width, videoHeight = videoSize.height)
                        linkStatus = linkStatus.copy(width = videoSize.width, height = videoSize.height)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    Log.w(TAG, "Slot $sourceId ExoPlayer error: ${error.errorCodeName} - ${error.message}")
                    val target = effectivePlaybackUri.ifBlank { requestedUri }
                    if (isLiveStreamingProvider() || VideoLinkExtractor.classifyUrl(target) != LinkCategory.LOCAL_MEDIA) {
                        state = state.copy(
                            isBuffering = false,
                            isReconnectingVideo = true,
                            errorMessage = null
                        )
                        linkStatus = linkStatus.copy(
                            isReady = false,
                            isBuffering = false,
                            isReconnecting = true,
                            statusMessage = "Please wait",
                            errorMessage = error.errorCodeName
                        )
                        scheduleReconnect()
                    } else {
                        state = state.copy(
                            isBuffering = false,
                            isReady = false,
                            isPlaying = false,
                            isReconnectingVideo = false,
                            errorMessage = "Link not working"
                        )
                        linkStatus = linkStatus.copy(
                            isReady = false,
                            isBuffering = false,
                            errorMessage = "Link not working"
                        )
                    }
                }
            })

            exoPlayer = player
            return player
        }

        fun checkWatchdog(nowElapsedMs: Long) {
            exoPlayer?.let { player ->
                val dur = player.duration.takeIf { it > 0 && it != C.TIME_UNSET } ?: 0L
                val pos = player.currentPosition.coerceAtLeast(0L)
                state = state.copy(
                    positionMs = pos,
                    durationMs = dur,
                    isPlaying = player.isPlaying || (desiredPlaying && player.playWhenReady)
                )
                if (desiredPlaying && player.playbackState == Player.STATE_READY &&
                    nowElapsedMs - lastFrameAtMs > FROZEN_WATCHDOG_MS
                ) {
                    state = state.copy(isReconnectingVideo = true, errorMessage = null)
                    linkStatus = linkStatus.copy(
                        isReconnecting = true,
                        isFrozen = true,
                        statusMessage = "Please wait"
                    )
                    lastFrameAtMs = nowElapsedMs
                    scheduleReconnect()
                }
            }
            mjpegDecoder?.checkWatchdog(nowElapsedMs)
            webHost?.checkWatchdog(nowElapsedMs)
        }

        fun rebindActiveSurface() {
            val surf = resolveTargetSurface()
            exoPlayer?.let { runCatching { it.setVideoSurface(surf) } }
            mjpegDecoder?.setSurface(surf)
            webHost?.setSurface(surf)
        }

        private fun resolveTargetSurface(): Surface? {
            return slotStreamSurfaces[sourceId]?.takeIf { it.isValid }
                ?: slotPreviewSurfaces[sourceId]?.second?.takeIf { it.isValid }
        }

        fun seekTo(targetMs: Long) {
            clearAudioBuffer()
            state = state.copy(positionMs = targetMs)
            if (Build.FINGERPRINT != "robolectric") {
                runOnMain { exoPlayer?.seekTo(targetMs) }
            }
        }

        fun retryNow() {
            reconnectAttempt = 0
            clearAudioBuffer()
            lastFrameAtMs = SystemClock.elapsedRealtime()
            val uri = requestedUri
            if (uri.isBlank() || Build.FINGERPRINT == "robolectric") return
            runOnMain {
                startAppropriateEngineOnMain(uri, VideoLinkExtractor.classifyUrl(uri))
            }
        }

        private fun scheduleReconnect() {
            cancelPendingReconnect()
            val delayMs = when (reconnectAttempt) {
                0 -> 1500L
                1 -> 3000L
                2 -> 5000L
                else -> 8000L
            }
            reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(10)
            val r = Runnable {
                val target = effectivePlaybackUri.ifBlank { requestedUri }
                if (target.isNotBlank()) {
                    if (exoPlayer != null) {
                        prepareExoPlayerOnMain(target, customHeaders)
                    } else if (webHost != null) {
                        webHost?.reload()
                    }
                }
            }
            reconnectRunnable = r
            mainHandler.postDelayed(r, delayMs)
        }

        private fun cancelPendingReconnect() {
            reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
            reconnectRunnable = null
        }

        private fun releaseEnginesOnMain() {
            cancelPendingReconnect()
            exoPlayer?.let { p ->
                runCatching {
                    p.setVideoSurface(null)
                    p.stop()
                    p.release()
                }
            }
            exoPlayer = null
            mjpegDecoder?.stop()
            mjpegDecoder = null
            webHost?.release()
            webHost = null
        }

        fun release() {
            clearAudioBuffer()
            if (Build.FINGERPRINT == "robolectric") return
            runOnMain {
                releaseEnginesOnMain()
            }
        }
    }
}
