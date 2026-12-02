package com.example.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import com.example.model.DestinationLiveStatus
import com.example.model.StreamConnectionPhase
import com.example.model.StreamDestination
import com.example.service.BroadcastEventLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

sealed class MediaPacket {
    data class Video(val avcc: ByteArray, val isKeyFrame: Boolean, val ptsMs: Long) : MediaPacket()
    data class Audio(val rawAac: ByteArray, val ptsMs: Long) : MediaPacket()
}

/**
 * Multi-destination RTMP fan-out coordinator with:
 * - Single MediaCodec encode -> N independent timestamp-ordered A/V interleaver queues
 * - Reconnect-safe IDR keyframe + aligned-audio gating (`ts = 0` on every connect/reconnect)
 * - GOP-safe overflow dropping (preserves audio and drops whole stale GOPs / tail P-frames)
 * - 1-second Adaptive Bitrate (ABR) & FPS governor for congested or unstable links
 * - Exponential backoff reconnect forever (1s..15s) + OS ConnectivityManager instant wakeup
 */
class RtmpMultiStreamer(private val context: Context) : RealMediaPipeline.PacketListener {

    companion object {
        private const val TAG = "RtmpMultiStreamer"
        private val BACKOFF_SECONDS = longArrayOf(1L, 2L, 4L, 8L, 15L)
        private const val KEYFRAME_REQUEST_COOLDOWN_MS = 400L
    }

    data class DestinationRuntimeState(
        val status: DestinationLiveStatus = DestinationLiveStatus.IDLE,
        val detail: String = "",
        val bitrateKbps: Int = 0
    )

    private val isActiveSession = AtomicBoolean(false)
    private val workers = ConcurrentHashMap<String, DestinationWorker>()
    private val totalReconnectCount = AtomicInteger(0)
    private val lastKeyframeRequestMs = AtomicLong(0L)

    @Volatile private var cachedSps: ByteArray? = null
    @Volatile private var cachedPps: ByteArray? = null
    @Volatile private var cachedAsc: ByteArray? = null
    @Volatile private var onKeyframeRequested: (() -> Unit)? = null
    @Volatile var onAdaptiveEncodingChanged: ((bitrateKbps: Int, fps: Int) -> Unit)? = null

    private var adaptiveController: AdaptiveStreamController? = null
    private var monitorJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var parentScope: CoroutineScope? = null

    private val _destinationStates = MutableStateFlow<Map<String, DestinationRuntimeState>>(emptyMap())
    val destinationStates: StateFlow<Map<String, DestinationRuntimeState>> = _destinationStates.asStateFlow()

    private val _overallPhase = MutableStateFlow(StreamConnectionPhase.IDLE)
    val overallPhase: StateFlow<StreamConnectionPhase> = _overallPhase.asStateFlow()

    private val _totalBitrateKbps = MutableStateFlow(0)
    val totalBitrateKbps: StateFlow<Int> = _totalBitrateKbps.asStateFlow()

    private val _lastErrorMessage = MutableStateFlow<String?>(null)
    val lastErrorMessage: StateFlow<String?> = _lastErrorMessage.asStateFlow()

    @Volatile private var automaticRecoveryEnabled: Boolean = true
    @Volatile private var networkReconnectEnabled: Boolean = true
    @Volatile private var configuredTargetBitrateKbps: Int = 1500
    @Volatile private var configuredTargetFps: Int = 30

    fun isRunning(): Boolean = isActiveSession.get()

    fun start(
        scope: CoroutineScope,
        destinations: List<StreamDestination>,
        width: Int,
        height: Int,
        fps: Int,
        bitrateKbps: Int,
        allowInRobolectric: Boolean = false,
        automaticRecovery: Boolean = true,
        networkReconnect: Boolean = true,
        requestKeyframe: () -> Unit
    ) {
        if (!isActiveSession.compareAndSet(false, true)) {
            Log.w(TAG, "Resetting previous active session before starting fresh stream")
            stopAll()
            isActiveSession.set(true)
        }
        parentScope = scope
        onKeyframeRequested = requestKeyframe
        automaticRecoveryEnabled = automaticRecovery
        networkReconnectEnabled = networkReconnect
        configuredTargetBitrateKbps = bitrateKbps
        configuredTargetFps = fps
        totalReconnectCount.set(0)
        lastKeyframeRequestMs.set(0L)
        adaptiveController = AdaptiveStreamController(
            configuredBitrateKbps = bitrateKbps,
            configuredFps = fps
        )
        _lastErrorMessage.value = null
        registerNetworkCallback()

        val initialMap = mutableMapOf<String, DestinationRuntimeState>()
        destinations.forEach { dest ->
            initialMap[dest.id] = DestinationRuntimeState(DestinationLiveStatus.CONNECTING, "Connecting...")
            val worker = DestinationWorker(dest, width, height, fps, bitrateKbps, allowInRobolectric)
            workers[dest.id] = worker
            worker.start(scope)
        }
        _destinationStates.value = initialMap
        recomputeAggregates()
        startAdaptiveMonitor(scope)
    }

    fun stopAll() {
        isActiveSession.set(false)
        monitorJob?.cancel()
        monitorJob = null
        unregisterNetworkCallback()
        val currentWorkers = workers.values.toList()
        workers.clear()
        currentWorkers.forEach { it.stop() }
        adaptiveController = null
        cachedSps = null
        cachedPps = null
        cachedAsc = null
        _destinationStates.value = emptyMap()
        _overallPhase.value = StreamConnectionPhase.DISCONNECTED
        _totalBitrateKbps.value = 0
        _lastErrorMessage.value = null
    }

    override fun onVideoConfig(sps: ByteArray, pps: ByteArray) {
        cachedSps = sps
        cachedPps = pps
        workers.values.forEach { it.sendVideoHeaderIfReady(sps, pps) }
    }

    override fun onAudioConfig(asc: ByteArray) {
        cachedAsc = asc
        workers.values.forEach { it.sendAudioHeaderIfReady(asc) }
    }

    override fun onVideoPacket(avccData: ByteArray, isKeyFrame: Boolean, ptsMs: Long) {
        if (!isActiveSession.get()) return
        val pkt = MediaPacket.Video(avccData, isKeyFrame, ptsMs)
        var anyNeedKeyframe = false
        workers.values.forEach { worker ->
            if (worker.enqueueVideo(pkt)) {
                anyNeedKeyframe = true
            }
        }
        if (anyNeedKeyframe) {
            requestKeyframeRateLimited()
        }
    }

    override fun onAudioPacket(rawAacData: ByteArray, ptsMs: Long) {
        if (!isActiveSession.get()) return
        val pkt = MediaPacket.Audio(rawAacData, ptsMs)
        workers.values.forEach { it.enqueueAudio(pkt) }
    }

    fun getNetworkDiagnostics(pipelineDiag: StreamDiagnosticsSnapshot = StreamDiagnosticsSnapshot()): StreamDiagnosticsSnapshot {
        val activeWorkers = workers.values.toList()
        val wireVideoDrops = activeWorkers.sumOf { it.interleaver.droppedVideoFrames }
        val wireAudioDrops = activeWorkers.sumOf { it.interleaver.droppedAudioFrames }
        val worstWireDrift = activeWorkers
            .map { it.interleaver.lastQueueDriftMs }
            .maxByOrNull { abs(it) } ?: 0L
        val combinedDrift = if (abs(worstWireDrift) > abs(pipelineDiag.avSyncDriftMs)) {
            worstWireDrift
        } else {
            pipelineDiag.avSyncDriftMs
        }
        val abr = adaptiveController
        return pipelineDiag.copy(
            droppedFrames = pipelineDiag.droppedFrames + wireVideoDrops,
            audioBufferUnderruns = pipelineDiag.audioBufferUnderruns + wireAudioDrops,
            activeBitrateKbps = if (_totalBitrateKbps.value > 0) _totalBitrateKbps.value else pipelineDiag.activeBitrateKbps,
            targetBitrateKbps = abr?.currentBitrateKbps ?: pipelineDiag.targetBitrateKbps,
            targetFps = abr?.currentFps ?: pipelineDiag.targetFps,
            avSyncDriftMs = combinedDrift,
            reconnectCount = totalReconnectCount.get(),
            interleaveHoldDrops = wireVideoDrops + wireAudioDrops
        )
    }

    private fun requestKeyframeRateLimited() {
        val now = System.currentTimeMillis()
        val prev = lastKeyframeRequestMs.get()
        if (now - prev >= KEYFRAME_REQUEST_COOLDOWN_MS && lastKeyframeRequestMs.compareAndSet(prev, now)) {
            onKeyframeRequested?.invoke()
        }
    }

    private fun startAdaptiveMonitor(scope: CoroutineScope) {
        monitorJob?.cancel()
        monitorJob = scope.launch(Dispatchers.Default) {
            var prevTotalDrops = 0
            while (isActive && isActiveSession.get()) {
                delay(1000L)
                if (!isActiveSession.get()) break
                val controller = adaptiveController ?: continue
                val liveWorkers = workers.values.filter { it.isWorkerLive() }
                if (liveWorkers.isEmpty()) continue

                val maxQueueDepth = liveWorkers.maxOfOrNull { it.interleaver.videoQueueSize() } ?: 0
                val maxLatencyMs = liveWorkers.maxOfOrNull { it.consumeMaxWriteLatencyMs() } ?: 0L
                val totalDrops = workers.values.sumOf { it.interleaver.droppedVideoFrames }
                val recentDrops = (totalDrops - prevTotalDrops).coerceAtLeast(0)
                prevTotalDrops = totalDrops

                val decision = controller.evaluate(
                    maxVideoQueueDepth = maxQueueDepth,
                    maxWriteLatencyMs = maxLatencyMs,
                    recentDrops = recentDrops
                )
                if (decision.changed) {
                    onAdaptiveEncodingChanged?.invoke(decision.bitrateKbps, decision.fps)
                    decision.reason?.let { reason ->
                        BroadcastEventLog.log(
                            "ABR",
                            "$reason -> adapted to ${decision.bitrateKbps} kbps @ ${decision.fps} FPS"
                        )
                    }
                }
            }
        }
    }

    private fun updateWorkerState(id: String, state: DestinationRuntimeState) {
        _destinationStates.value = _destinationStates.value + (id to state)
        if (state.status == DestinationLiveStatus.ERROR || state.status == DestinationLiveStatus.RECONNECTING) {
            _lastErrorMessage.value = state.detail
        } else if (state.status == DestinationLiveStatus.LIVE) {
            _lastErrorMessage.value = null
        }
        recomputeAggregates()
    }

    private fun recomputeAggregates() {
        if (!isActiveSession.get()) {
            _overallPhase.value = StreamConnectionPhase.IDLE
            _totalBitrateKbps.value = 0
            return
        }
        val states = _destinationStates.value.values
        val anyLive = states.any { it.status == DestinationLiveStatus.LIVE }
        val anyReconnecting = states.any { it.status == DestinationLiveStatus.RECONNECTING }
        val anyError = states.any { it.status == DestinationLiveStatus.ERROR }
        val anyConnecting = states.any { it.status == DestinationLiveStatus.CONNECTING }

        _overallPhase.value = when {
            anyLive -> StreamConnectionPhase.LIVE
            anyReconnecting -> StreamConnectionPhase.RECONNECTING
            anyConnecting -> StreamConnectionPhase.CONNECTING
            anyError -> StreamConnectionPhase.ERROR
            else -> StreamConnectionPhase.DISCONNECTED
        }
        _totalBitrateKbps.value = states.filter { it.status == DestinationLiveStatus.LIVE }
            .sumOf { it.bitrateKbps }
    }

    private fun registerNetworkCallback() {
        if (Build.FINGERPRINT == "robolectric") return
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    Log.i(TAG, "Network available; nudging reconnecting RTMP workers")
                    workers.values.forEach { it.nudgeReconnect() }
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                        workers.values.forEach { it.nudgeReconnect() }
                    }
                }
            }
            networkCallback = cb
            cm.registerDefaultNetworkCallback(cb)
        }
    }

    private fun unregisterNetworkCallback() {
        if (Build.FINGERPRINT == "robolectric") return
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            cm?.unregisterNetworkCallback(cb)
        }
    }

    private inner class DestinationWorker(
        private val dest: StreamDestination,
        private val width: Int,
        private val height: Int,
        private val fps: Int,
        private val targetBitrateKbps: Int,
        private val allowInRobolectric: Boolean
    ) {
        private val engine = RtmpStreamerEngine()
        val interleaver = RtmpAvInterleaverQueue()
        private val running = AtomicBoolean(false)
        private val headersSent = AtomicBoolean(false)
        private val headerLock = Any()
        private val bitrateKbps = AtomicInteger(0)
        private val lastVideoEnqueueWallMs = AtomicLong(0L)
        private val maxWriteLatencyWindowMs = AtomicLong(0L)

        private var supervisorJob: Job? = null
        private var senderJob: Job? = null
        private var wakeSignal: CompletableDeferred<Unit>? = null
        private var retryAttempt = 0

        fun isWorkerLive(): Boolean = running.get() && engine.isLive()

        fun consumeMaxWriteLatencyMs(): Long = maxWriteLatencyWindowMs.getAndSet(0L)

        fun start(scope: CoroutineScope) {
            if (!running.compareAndSet(false, true)) return

            if (Build.FINGERPRINT == "robolectric" && !allowInRobolectric) {
                updateWorkerState(dest.id, DestinationRuntimeState(DestinationLiveStatus.LIVE, "Live (Test)", targetBitrateKbps))
                return
            }

            engine.onWriteCompleted = { latencyMs ->
                var prev = maxWriteLatencyWindowMs.get()
                while (latencyMs > prev && !maxWriteLatencyWindowMs.compareAndSet(prev, latencyMs)) {
                    prev = maxWriteLatencyWindowMs.get()
                }
            }

            supervisorJob = scope.launch(Dispatchers.IO) {
                while (isActive && running.get() && isActiveSession.get()) {
                    headersSent.set(false)
                    interleaver.resetForNewSession()
                    lastVideoEnqueueWallMs.set(0L)
                    maxWriteLatencyWindowMs.set(0L)

                    val endSignal = CompletableDeferred<String>()
                    engine.onBitrateUpdated = { kbps ->
                        bitrateKbps.set(kbps)
                        if (engine.isLive()) {
                            updateWorkerState(dest.id, DestinationRuntimeState(DestinationLiveStatus.LIVE, "Live", kbps))
                        }
                    }
                    engine.onStateChanged = { st ->
                        when (st) {
                            is RtmpStreamerEngine.StreamState.Connecting -> {
                                val nextStatus = if (retryAttempt == 0) DestinationLiveStatus.CONNECTING else DestinationLiveStatus.RECONNECTING
                                updateWorkerState(dest.id, DestinationRuntimeState(nextStatus, st.step))
                            }
                            is RtmpStreamerEngine.StreamState.Live -> {
                                retryAttempt = 0
                                ensureHeadersAndKeyframe()
                                updateWorkerState(dest.id, DestinationRuntimeState(DestinationLiveStatus.LIVE, "Live", bitrateKbps.get()))
                            }
                            is RtmpStreamerEngine.StreamState.Error -> {
                                endSignal.complete(st.message)
                            }
                            is RtmpStreamerEngine.StreamState.Disconnected -> {
                                endSignal.complete("Disconnected")
                            }
                            is RtmpStreamerEngine.StreamState.Idle -> Unit
                        }
                    }

                    engine.startStreaming(
                        scope = this,
                        rtmpUrl = dest.rtmpUrl,
                        streamKey = dest.streamKey,
                        platform = dest.displayName,
                        width = width,
                        height = height,
                        fps = fps,
                        targetBitrateKbps = targetBitrateKbps,
                        allowInRobolectric = allowInRobolectric
                    )

                    senderJob = launch(Dispatchers.IO) {
                        drainPacketsLoop()
                    }

                    val reason = endSignal.await()
                    senderJob?.cancel()
                    senderJob = null
                    engine.stopStreaming()
                    engine.rebaseTimelineForSession()
                    interleaver.resetForNewSession()
                    headersSent.set(false)
                    bitrateKbps.set(0)

                    if (!running.get() || !isActiveSession.get()) break

                    if (!automaticRecoveryEnabled || !networkReconnectEnabled) {
                        updateWorkerState(
                            dest.id,
                            DestinationRuntimeState(
                                DestinationLiveStatus.ERROR,
                                reason.ifBlank { "Disconnected" }
                            )
                        )
                        break
                    }

                    val count = totalReconnectCount.incrementAndGet()
                    val delaySec = BACKOFF_SECONDS[retryAttempt.coerceAtMost(BACKOFF_SECONDS.lastIndex)]
                    retryAttempt++
                    BroadcastEventLog.log(
                        "RTMP",
                        "${dest.displayName} reconnecting (#$count) in ${delaySec}s: $reason"
                    )
                    updateWorkerState(
                        dest.id,
                        DestinationRuntimeState(
                            DestinationLiveStatus.RECONNECTING,
                            "Retrying in ${delaySec}s ($reason)"
                        )
                    )
                    val sleeper = CompletableDeferred<Unit>()
                    wakeSignal = sleeper
                    withTimeoutOrNull(delaySec * 1000L) { sleeper.await() }
                    wakeSignal = null
                }
            }
        }

        fun nudgeReconnect() {
            wakeSignal?.complete(Unit)
        }

        fun sendVideoHeaderIfReady(sps: ByteArray, pps: ByteArray) {
            if (!engine.isLive()) return
            synchronized(headerLock) {
                engine.sendAvcSequenceHeader(sps, pps)
            }
        }

        fun sendAudioHeaderIfReady(asc: ByteArray) {
            if (!engine.isLive()) return
            synchronized(headerLock) {
                engine.sendAacSequenceHeader(asc)
            }
        }

        private fun ensureHeadersAndKeyframe() {
            if (!engine.isLive()) return
            synchronized(headerLock) {
                if (!engine.isLive()) return
                if (headersSent.compareAndSet(false, true)) {
                    val sps = cachedSps
                    val pps = cachedPps
                    if (sps != null && pps != null) {
                        engine.sendAvcSequenceHeader(sps, pps)
                    }
                    val asc = cachedAsc ?: RealMediaPipeline.FALLBACK_ASC_48K_STEREO
                    engine.sendAacSequenceHeader(asc)
                    lastKeyframeRequestMs.set(System.currentTimeMillis())
                    onKeyframeRequested?.invoke()
                }
            }
        }

        fun enqueueVideo(packet: MediaPacket.Video): Boolean {
            if (!running.get() || !engine.isLive()) return false
            lastVideoEnqueueWallMs.set(System.currentTimeMillis())
            val outcome = interleaver.enqueueVideo(packet.avcc, packet.isKeyFrame, packet.ptsMs)
            return outcome.requestKeyframe
        }

        fun enqueueAudio(packet: MediaPacket.Audio) {
            if (!running.get() || !engine.isLive()) return
            interleaver.enqueueAudio(packet.rawAac, packet.ptsMs)
        }

        private suspend fun drainPacketsLoop() {
            while (running.get() && isActiveSession.get()) {
                if (!engine.isLive()) {
                    delay(20)
                    continue
                }
                ensureHeadersAndKeyframe()
                val now = System.currentTimeMillis()
                val lastVid = lastVideoEnqueueWallMs.get()
                val videoActive = lastVid > 0L && (now - lastVid) < 500L
                val next = interleaver.pollNextMuxed(nowWallMs = now, videoActive = videoActive)
                if (next == null) {
                    delay(5)
                    continue
                }
                val (pkt, muxTsMs) = next
                when (pkt) {
                    is MediaPacket.Video -> engine.sendAvccFrameWithTimestamp(pkt.avcc, pkt.isKeyFrame, muxTsMs)
                    is MediaPacket.Audio -> engine.sendAudioFrameWithTimestamp(pkt.rawAac, muxTsMs)
                }
            }
        }

        fun stop() {
            if (!running.compareAndSet(true, false)) return
            wakeSignal?.complete(Unit)
            senderJob?.cancel()
            supervisorJob?.cancel()
            engine.stopStreaming()
            interleaver.resetForNewSession()
        }
    }
}
