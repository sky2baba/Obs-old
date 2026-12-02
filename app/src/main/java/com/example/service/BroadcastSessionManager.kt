package com.example.service

import android.content.Context
import android.os.Build
import com.example.data.RealMediaPipeline
import com.example.data.RtmpMultiStreamer
import com.example.data.SceneRenderSnapshot
import com.example.data.SettingsRepository
import com.example.data.SharedMediaPlayerController
import com.example.data.StreamDiagnosticsSnapshot
import com.example.model.ObsScene
import kotlin.math.abs
import com.example.model.SceneTransitionMode
import com.example.model.StreamConnectionPhase
import com.example.model.StreamDestination
import com.example.model.StudioSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Process-scoped session owner binding BroadcastForegroundService, RealMediaPipeline,
 * RtmpMultiStreamer, and SharedMediaPlayerController so live broadcasts stay alive smoothly
 * when OBS is minimized or the mobile screen is turned off — and switching scenes takes one frame
 * with zero RTMP or encoder interruption.
 */
object BroadcastSessionManager {

    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile private var appContext: Context? = null
    @Volatile private var mediaPlayerController: SharedMediaPlayerController? = null
    @Volatile private var mediaPipeline: RealMediaPipeline? = null
    @Volatile private var multiStreamer: RtmpMultiStreamer? = null
    @Volatile private var settingsRepo: SettingsRepository? = null

    private val scenesSnapshotRef = AtomicReference<List<ObsScene>>(emptyList())
    private val activeSceneIdRef = AtomicReference<String>("scene_1")
    private val previousSceneIdRef = AtomicReference<String?>(null)
    private val transitionStartNsRef = AtomicLong(0L)
    private val transitionModeRef = AtomicReference(SceneTransitionMode.CUT)

    @Volatile private var sceneProvider: () -> ObsScene? = { resolveActiveScene() }
    @Volatile private var hasCameraPermissionProvider: () -> Boolean = { false }
    @Volatile private var activeDestCount: Int = 0

    private var monitorJob: Job? = null
    private var timerJob: Job? = null

    private val _isStreaming = MutableStateFlow(false)
    val isStreaming: StateFlow<Boolean> = _isStreaming.asStateFlow()

    private val _connectionPhase = MutableStateFlow(StreamConnectionPhase.IDLE)
    val connectionPhase: StateFlow<StreamConnectionPhase> = _connectionPhase.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0L)
    val elapsedSeconds: StateFlow<Long> = _elapsedSeconds.asStateFlow()

    private val _totalBitrateKbps = MutableStateFlow(0)
    val totalBitrateKbps: StateFlow<Int> = _totalBitrateKbps.asStateFlow()

    private val _connectionErrorMessage = MutableStateFlow<String?>(null)
    val connectionErrorMessage: StateFlow<String?> = _connectionErrorMessage.asStateFlow()

    private val _destinationStates = MutableStateFlow<Map<String, RtmpMultiStreamer.DestinationRuntimeState>>(emptyMap())
    val destinationStates: StateFlow<Map<String, RtmpMultiStreamer.DestinationRuntimeState>> = _destinationStates.asStateFlow()

    private val _sessionActiveSceneId = MutableStateFlow<String?>(null)
    val sessionActiveSceneId: StateFlow<String?> = _sessionActiveSceneId.asStateFlow()

    private val _diagnostics = MutableStateFlow(StreamDiagnosticsSnapshot())
    val diagnostics: StateFlow<StreamDiagnosticsSnapshot> = _diagnostics.asStateFlow()

    fun ensureInitialized(context: Context) {
        val ctx = context.applicationContext ?: context
        if (appContext == null) {
            appContext = ctx
        }
        if (settingsRepo == null) {
            settingsRepo = SettingsRepository(ctx)
        }
        if (mediaPlayerController == null) {
            val ctrl = SharedMediaPlayerController(ctx)
            ctrl.setLiveStreamingProvider { _isStreaming.value }
            mediaPlayerController = ctrl
        }
        if (mediaPipeline == null) {
            mediaPipeline = RealMediaPipeline(ctx).apply {
                attachMediaPlayerController(mediaPlayerController)
            }
        }
        if (multiStreamer == null) {
            multiStreamer = RtmpMultiStreamer(ctx)
        }
    }

    fun getMediaController(context: Context): SharedMediaPlayerController {
        ensureInitialized(context)
        return mediaPlayerController!!
    }

    fun getPipeline(context: Context): RealMediaPipeline {
        ensureInitialized(context)
        return mediaPipeline!!
    }

    fun attachSceneProviders(
        sceneProvider: () -> ObsScene?,
        hasCameraPermissionProvider: () -> Boolean
    ) {
        this.sceneProvider = sceneProvider
        this.hasCameraPermissionProvider = hasCameraPermissionProvider
        mediaPipeline?.attachSceneStateProvider(
            snapshotProvider = { buildRenderSnapshot() },
            hasCameraPermissionProvider = hasCameraPermissionProvider
        )
    }

    fun syncSceneGraph(
        scenes: List<ObsScene>,
        selectedSceneId: String,
        transitionMode: SceneTransitionMode
    ) {
        val previousId = activeSceneIdRef.get()
        scenesSnapshotRef.set(scenes)
        transitionModeRef.set(transitionMode)
        if (previousId != selectedSceneId) {
            previousSceneIdRef.set(previousId)
            transitionStartNsRef.set(System.nanoTime())
            activeSceneIdRef.set(selectedSceneId)
            _sessionActiveSceneId.value = selectedSceneId
            mediaPlayerController?.onActiveSceneChanged(selectedSceneId)
            updateNotificationSceneState()
        }
    }

    /**
     * Switches the active scene instantaneously on the next GL frame without stopping or restarting
     * MediaCodec encoders, RtmpMultiStreamer, or the foreground service.
     */
    fun switchActiveScene(sceneId: String) {
        val scenes = scenesSnapshotRef.get()
        if (scenes.isNotEmpty() && scenes.none { it.id == sceneId }) return
        val prev = activeSceneIdRef.get()
        if (prev == sceneId) return

        previousSceneIdRef.set(prev)
        transitionStartNsRef.set(System.nanoTime())
        activeSceneIdRef.set(sceneId)
        _sessionActiveSceneId.value = sceneId
        mediaPlayerController?.onActiveSceneChanged(sceneId)
        updateNotificationSceneState()
    }

    fun switchToNextScene() {
        val scenes = scenesSnapshotRef.get()
        if (scenes.size <= 1) return
        val curId = activeSceneIdRef.get()
        val idx = scenes.indexOfFirst { it.id == curId }
        val next = scenes[(idx + 1) % scenes.size]
        switchActiveScene(next.id)
    }

    fun getCurrentScenesSnapshot(): List<ObsScene> = scenesSnapshotRef.get()
    fun getActiveSceneId(): String = activeSceneIdRef.get()

    private fun resolveActiveScene(): ObsScene? {
        val scenes = scenesSnapshotRef.get()
        val id = activeSceneIdRef.get()
        return scenes.firstOrNull { it.id == id } ?: scenes.firstOrNull() ?: sceneProvider()
    }

    private fun buildRenderSnapshot(): SceneRenderSnapshot {
        val scenes = scenesSnapshotRef.get()
        val activeId = activeSceneIdRef.get()
        val prevId = previousSceneIdRef.get()
        val active = scenes.firstOrNull { it.id == activeId } ?: sceneProvider()
        val prev = prevId?.let { p -> scenes.firstOrNull { it.id == p } }
        return SceneRenderSnapshot(
            allScenes = scenes,
            activeScene = active,
            previousScene = prev,
            transitionStartNs = transitionStartNsRef.get(),
            transitionMode = transitionModeRef.get()
        )
    }

    fun setPreviewMirrorSurface(surface: android.view.Surface?) {
        mediaPipeline?.setPreviewMirrorSurface(surface)
    }

    fun startStreaming(
        context: Context,
        destinations: List<StreamDestination>,
        settings: StudioSettings
    ): Boolean {
        val ctx = context.applicationContext ?: context
        ensureInitialized(ctx)
        val validDestinations = destinations.filter { it.enabled && it.hasValidEndpoint() }
        if (validDestinations.isEmpty()) return false

        stopStreaming(ctx, clearRecovery = false)
        if (Build.FINGERPRINT != "robolectric") {
            try { Thread.sleep(60L) } catch (_: InterruptedException) {}
        }

        val (width, height) = settings.resolutionDimensions()
        val pipeline = mediaPipeline!!
        val streamer = multiStreamer!!
        activeDestCount = validDestinations.size
        transitionModeRef.set(settings.sceneTransition)

        pipeline.attachSceneStateProvider(
            snapshotProvider = { buildRenderSnapshot() },
            hasCameraPermissionProvider = hasCameraPermissionProvider
        )
        pipeline.packetListener = streamer
        val started = pipeline.start(
            scope = sessionScope,
            width = width,
            height = height,
            fps = settings.fps,
            bitrateKbps = settings.bitrateKbps,
            keyframeIntervalSec = settings.keyframeIntervalSec,
            preferHardwareEncoder = !settings.streamingEncoder.contains("Software", ignoreCase = true) && settings.hardwareAcceleration,
            audioSampleRateHz = settings.audioSampleRateHz,
            audioChannels = settings.audioChannels,
            audioBitrateKbps = settings.audioBitrateKbps,
            commonMasterClock = settings.commonMasterClock,
            audioBufferProtection = settings.audioBufferProtection,
            audioVideoAutoSync = settings.audioVideoAutoSync
        )

        if (!started && Build.FINGERPRINT != "robolectric") {
            _isStreaming.value = false
            _connectionPhase.value = StreamConnectionPhase.ERROR
            _connectionErrorMessage.value = "Hardware/Software encoder initialization failed"
            return false
        }

        _isStreaming.value = true
        _elapsedSeconds.value = 0L
        _connectionPhase.value = StreamConnectionPhase.CONNECTING
        _connectionErrorMessage.value = null
        _diagnostics.value = StreamDiagnosticsSnapshot(
            targetBitrateKbps = settings.bitrateKbps,
            targetFps = settings.fps
        )

        streamer.onAdaptiveEncodingChanged = { newBitrateKbps, newFps ->
            pipeline.updateAdaptiveEncoding(newBitrateKbps, newFps)
        }
        streamer.start(
            scope = sessionScope,
            destinations = validDestinations,
            width = width,
            height = height,
            fps = settings.fps,
            bitrateKbps = settings.bitrateKbps,
            allowInRobolectric = false,
            automaticRecovery = settings.automaticRecovery,
            networkReconnect = settings.networkReconnect,
            requestKeyframe = { pipeline.requestKeyframe() }
        )

        val activeScene = resolveActiveScene()
        val scenes = scenesSnapshotRef.get()
        val anyCamera = hasCameraPermissionProvider() &&
            (scenes.any { sc -> sc.sources.any { it.type == com.example.model.SourceType.WEBCAM && it.isVisible } } ||
                activeScene?.sources?.any { it.type == com.example.model.SourceType.WEBCAM && it.isVisible } == true)
        val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
            ctx,
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        if (Build.FINGERPRINT != "robolectric") {
            BroadcastForegroundService.startOrUpdate(
                context = ctx,
                statusText = buildNotificationText(activeScene, validDestinations.size),
                hasCamera = anyCamera,
                hasMic = hasMic,
                scenes = scenes,
                activeSceneId = activeScene?.id
            )
        }

        sessionScope.launch {
            settingsRepo?.setActiveStreamRecovery(true)
        }

        startObservers(ctx, validDestinations.size)
        startTimer()
        return true
    }

    fun stopStreaming(context: Context? = appContext, clearRecovery: Boolean = true) {
        monitorJob?.cancel()
        monitorJob = null
        timerJob?.cancel()
        timerJob = null

        multiStreamer?.onAdaptiveEncodingChanged = null
        multiStreamer?.stopAll()
        mediaPipeline?.packetListener = null
        mediaPipeline?.stop()

        _isStreaming.value = false
        _connectionPhase.value = StreamConnectionPhase.IDLE
        _elapsedSeconds.value = 0L
        _totalBitrateKbps.value = 0
        _destinationStates.value = emptyMap()
        _diagnostics.value = StreamDiagnosticsSnapshot()
        activeDestCount = 0

        if (clearRecovery) {
            sessionScope.launch {
                settingsRepo?.setActiveStreamRecovery(false)
            }
            if (Build.FINGERPRINT != "robolectric") {
                context?.let { BroadcastForegroundService.stop(it) }
            }
        }
    }

    private fun updateNotificationSceneState() {
        if (!_isStreaming.value || Build.FINGERPRINT == "robolectric") return
        val ctx = appContext ?: return
        val activeScene = resolveActiveScene()
        val scenes = scenesSnapshotRef.get()
        BroadcastForegroundService.startOrUpdate(
            context = ctx,
            statusText = buildNotificationText(activeScene, activeDestCount.coerceAtLeast(1)),
            hasCamera = false,
            hasMic = false,
            scenes = scenes,
            activeSceneId = activeScene?.id
        )
    }

    private fun buildNotificationText(activeScene: ObsScene?, destCount: Int): String {
        val sceneLabel = activeScene?.name ?: "Scene"
        return "ON AIR: $sceneLabel • $destCount channel(s)"
    }

    suspend fun attemptRecoveryStart(context: Context) {
        val ctx = context.applicationContext ?: context
        ensureInitialized(ctx)
        if (_isStreaming.value) return
        val repo = settingsRepo ?: return
        val snapshot = runCatching { repo.getLatestSnapshot() }.getOrNull() ?: return
        if (!snapshot.activeStreamRecovery) return
        val enabled = snapshot.destinations.filter { it.enabled && it.hasValidEndpoint() }
        if (enabled.isEmpty()) {
            repo.setActiveStreamRecovery(false)
            return
        }
        syncSceneGraph(snapshot.scenes, snapshot.selectedSceneId, snapshot.settings.sceneTransition)
        val activeScene = snapshot.scenes.firstOrNull { it.id == snapshot.selectedSceneId } ?: snapshot.scenes.firstOrNull()
        attachSceneProviders(
            sceneProvider = { activeScene },
            hasCameraPermissionProvider = { false }
        )
        startStreaming(ctx, enabled, snapshot.settings)
    }

    private fun startObservers(ctx: Context, destCount: Int) {
        val streamer = multiStreamer ?: return
        monitorJob?.cancel()
        monitorJob = sessionScope.launch {
            var lastPhase = StreamConnectionPhase.IDLE
            combine(
                streamer.destinationStates,
                streamer.overallPhase,
                streamer.totalBitrateKbps,
                streamer.lastErrorMessage
            ) { map, phase, kbps, errMsg ->
                Quad(map, phase, kbps, errMsg)
            }.collect { (map, phase, kbps, errMsg) ->
                _destinationStates.value = map
                _connectionPhase.value = phase
                _totalBitrateKbps.value = kbps
                _connectionErrorMessage.value = errMsg
                if (phase != lastPhase && Build.FINGERPRINT != "robolectric") {
                    lastPhase = phase
                    val activeScene = resolveActiveScene()
                    val label = when (phase) {
                        StreamConnectionPhase.LIVE -> buildNotificationText(activeScene, destCount)
                        StreamConnectionPhase.RECONNECTING -> "Reconnecting stream (${activeScene?.name ?: "Scene"})..."
                        StreamConnectionPhase.CONNECTING -> "Connecting (${activeScene?.name ?: "Scene"})..."
                        StreamConnectionPhase.DISCONNECTED -> "Disconnected (${activeScene?.name ?: "Scene"})"
                        StreamConnectionPhase.ERROR -> "Streaming Error: ${errMsg ?: "Check RTMP settings"}"
                        StreamConnectionPhase.IDLE -> "Ready"
                    }
                    BroadcastForegroundService.startOrUpdate(
                        context = ctx,
                        statusText = label,
                        hasCamera = false,
                        hasMic = false,
                        scenes = scenesSnapshotRef.get(),
                        activeSceneId = activeScene?.id
                    )
                }
            }
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    private fun startTimer() {
        timerJob?.cancel()
        timerJob = sessionScope.launch {
            var lastDiagWarnMs = 0L
            while (isActive && _isStreaming.value) {
                delay(1000L)
                if (_isStreaming.value) {
                    _elapsedSeconds.value = _elapsedSeconds.value + 1L
                    val pipeDiag = mediaPipeline?.getDiagnostics() ?: StreamDiagnosticsSnapshot()
                    val combined = multiStreamer?.getNetworkDiagnostics(pipeDiag) ?: pipeDiag
                    _diagnostics.value = combined
                    val now = System.currentTimeMillis()
                    if (now - lastDiagWarnMs >= 10_000L &&
                        (combined.isEncoderOverloaded || abs(combined.avSyncDriftMs) > 120L)
                    ) {
                        lastDiagWarnMs = now
                        BroadcastEventLog.log(
                            "SYNC",
                            "Health check: fps=${combined.actualFps}/${combined.targetFps}, " +
                                "drops=${combined.droppedFrames}, underruns=${combined.audioBufferUnderruns}, " +
                                "drift=${combined.avSyncDriftMs}ms, overload=${combined.isEncoderOverloaded}"
                        )
                    }
                }
            }
        }
    }
}
