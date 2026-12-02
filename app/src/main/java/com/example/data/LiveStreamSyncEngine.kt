package com.example.data

import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Real-time live streaming health and A/V synchronization diagnostics snapshot.
 */
data class StreamDiagnosticsSnapshot(
    val droppedFrames: Int = 0,
    val encoderOverloadCount: Int = 0,
    val isEncoderOverloaded: Boolean = false,
    val audioBufferUnderruns: Int = 0,
    val activeBitrateKbps: Int = 0,
    val targetBitrateKbps: Int = 1500,
    val actualFps: Int = 0,
    val targetFps: Int = 30,
    val avSyncDriftMs: Long = 0L,
    val reconnectCount: Int = 0,
    val interleaveHoldDrops: Int = 0
)

/**
 * Single Common Master Clock shared between live GL/H.264 video capture and 48 kHz Stereo AAC
 * audio encoding. Guarantees unified monotonic PTS/DTS progression, HAL driver offset
 * normalization, and continuous A/V drift tracking.
 */
class CommonMasterClock(
    private val nanoTimeProvider: () -> Long = { System.nanoTime() }
) {
    private val lock = Any()

    @Volatile
    var originNs: Long = 0L
        private set

    private var lastVideoInputUs = -1L
    private var lastVideoOutputUs = -1L
    private var lastAudioOutputUs = -1L

    private var videoOffsetResolved = false
    private var videoDriverOffsetUs = 0L

    private var audioOffsetResolved = false
    private var audioDriverOffsetUs = 0L

    @Volatile
    var latestVideoPtsMs: Long = -1L
        private set

    @Volatile
    var latestAudioPtsMs: Long = -1L
        private set

    fun start(nowNs: Long = nanoTimeProvider()) {
        synchronized(lock) {
            originNs = nowNs
            lastVideoInputUs = -1L
            lastVideoOutputUs = -1L
            lastAudioOutputUs = -1L
            videoOffsetResolved = false
            videoDriverOffsetUs = 0L
            audioOffsetResolved = false
            audioDriverOffsetUs = 0L
            latestVideoPtsMs = -1L
            latestAudioPtsMs = -1L
        }
    }

    fun elapsedNs(nowNs: Long = nanoTimeProvider()): Long {
        val o = originNs
        if (o == 0L) return 0L
        return (nowNs - o).coerceAtLeast(0L)
    }

    fun elapsedUs(nowNs: Long = nanoTimeProvider()): Long = elapsedNs(nowNs) / 1000L

    fun elapsedMs(nowNs: Long = nanoTimeProvider()): Long = elapsedNs(nowNs) / 1_000_000L

    /**
     * Captures a monotonic presentation timestamp (in nanoseconds based on `originNs`) for the GL
     * encoder surface, returning both the relative microseconds `[0..∞)` and absolute EGL `ptsNs`.
     */
    fun nextVideoFrameTimestamps(nowNs: Long = nanoTimeProvider()): Pair<Long, Long> {
        synchronized(lock) {
            if (originNs == 0L) originNs = nowNs
            var relUs = ((nowNs - originNs).coerceAtLeast(0L)) / 1000L
            if (relUs <= lastVideoInputUs) {
                relUs = lastVideoInputUs + 1000L
            }
            lastVideoInputUs = relUs
            val eglPtsNs = originNs + relUs * 1000L
            return relUs to eglPtsNs
        }
    }

    /**
     * Converts an audio sample clock microsecond offset `[0..∞)` into the MediaCodec input PTS.
     */
    fun toAudioCodecInputPtsUs(sampleElapsedUs: Long): Long {
        val o = originNs
        return if (o > 0L) (o / 1000L) + sampleElapsedUs.coerceAtLeast(0L) else sampleElapsedUs.coerceAtLeast(0L)
    }

    /**
     * Normalizes an encoded H.264 output buffer's `presentationTimeUs` onto the unified
     * master-clock `[0..∞)` millisecond timeline, compensating for HALs that preserve
     * `System.nanoTime()/1000` vs HALs that rebase frame 0 to `0`.
     */
    fun normalizeVideoOutputPtsMs(driverPtsUs: Long, submittedRelUs: Long? = null): Long {
        synchronized(lock) {
            val originUs = originNs / 1000L
            if (!videoOffsetResolved) {
                videoOffsetResolved = true
                val expectedAbsUs = originUs + (submittedRelUs ?: elapsedUs())
                videoDriverOffsetUs = when {
                    originUs > 0L && abs(driverPtsUs - expectedAbsUs) < 2_000_000L -> -originUs
                    submittedRelUs != null -> submittedRelUs - driverPtsUs
                    else -> elapsedUs() - driverPtsUs
                }
            }
            var normUs = (driverPtsUs + videoDriverOffsetUs).coerceAtLeast(0L)
            if (normUs <= lastVideoOutputUs) {
                normUs = lastVideoOutputUs + 1000L
            }
            lastVideoOutputUs = normUs
            val ms = normUs / 1000L
            latestVideoPtsMs = ms
            return ms
        }
    }

    /**
     * Normalizes an encoded AAC output buffer's `presentationTimeUs` onto the unified
     * master-clock `[0..∞)` millisecond timeline.
     */
    fun normalizeAudioOutputPtsMs(driverPtsUs: Long, submittedRelUs: Long? = null): Long {
        synchronized(lock) {
            val originUs = originNs / 1000L
            if (!audioOffsetResolved) {
                audioOffsetResolved = true
                val expectedAbsUs = originUs + (submittedRelUs ?: elapsedUs())
                audioDriverOffsetUs = when {
                    originUs > 0L && abs(driverPtsUs - expectedAbsUs) < 2_000_000L -> -originUs
                    submittedRelUs != null -> submittedRelUs - driverPtsUs
                    else -> elapsedUs() - driverPtsUs
                }
            }
            var normUs = (driverPtsUs + audioDriverOffsetUs).coerceAtLeast(0L)
            if (normUs <= lastAudioOutputUs) {
                normUs = lastAudioOutputUs + 1000L
            }
            lastAudioOutputUs = normUs
            val ms = normUs / 1000L
            latestAudioPtsMs = ms
            return ms
        }
    }

    /**
     * Signed live A/V sync drift in milliseconds (`videoPtsMs - audioPtsMs`).
     * Positive = video ahead of audio; negative = audio ahead of video.
     */
    fun currentAvSyncDriftMs(): Long {
        val v = latestVideoPtsMs
        val a = latestAudioPtsMs
        if (v < 0L || a < 0L) return 0L
        return v - a
    }
}

/**
 * Timestamp-ordered A/V muxer & GOP-aware queue controller per RTMP/RTMPS destination:
 * - Maintains separate bounded Video and Audio queues so video congestion never starves audio.
 * - Aligns initial connect & every reconnect strictly on an IDR Keyframe + synced audio base (`ts = 0`).
 * - Interleaves Audio and Video tags in strictly non-decreasing PTS/DTS order within a 35ms window.
 * - Drops stale video GOPs cleanly (whole GOP before newer keyframe, or tail until next keyframe)
 *   so viewers never experience macroblock corruption or permanent freezes on slow uplinks.
 */
class RtmpAvInterleaverQueue(
    private val maxVideoPackets: Int = 90,
    private val maxAudioPackets: Int = 200,
    private val maxInterleaveHoldMs: Long = 35L
) {
    data class EnqueueOutcome(
        val droppedCount: Int = 0,
        val requestKeyframe: Boolean = false
    )

    private val lock = Any()
    private val videoQueue = ArrayDeque<MediaPacket.Video>()
    private val audioQueue = ArrayDeque<MediaPacket.Audio>()

    private var awaitingKeyframe = true
    private var dropUntilNextKeyframe = false
    private var sessionBasePtsMs: Long = Long.MIN_VALUE
    private var lastEmittedVideoPtsMs: Long = -1L
    private var lastEmittedAudioPtsMs: Long = -1L
    private var lastGlobalMuxTsMs: Int = 0
    private var pendingHoldStartedAtMs: Long = 0L

    private val _droppedVideoFrames = AtomicInteger(0)
    private val _droppedAudioFrames = AtomicInteger(0)
    private val _lastQueueDriftMs = AtomicLong(0L)

    val droppedVideoFrames: Int get() = _droppedVideoFrames.get()
    val droppedAudioFrames: Int get() = _droppedAudioFrames.get()
    val lastQueueDriftMs: Long get() = _lastQueueDriftMs.get()

    fun videoQueueSize(): Int = synchronized(lock) { videoQueue.size }
    fun audioQueueSize(): Int = synchronized(lock) { audioQueue.size }
    fun isAwaitingKeyframe(): Boolean = synchronized(lock) { awaitingKeyframe }

    fun resetForNewSession() {
        synchronized(lock) {
            videoQueue.clear()
            audioQueue.clear()
            awaitingKeyframe = true
            dropUntilNextKeyframe = false
            sessionBasePtsMs = Long.MIN_VALUE
            lastEmittedVideoPtsMs = -1L
            lastEmittedAudioPtsMs = -1L
            lastGlobalMuxTsMs = 0
            pendingHoldStartedAtMs = 0L
        }
    }

    fun enqueueVideo(avcc: ByteArray, isKeyFrame: Boolean, ptsMs: Long): EnqueueOutcome {
        var dropped = 0
        var needKeyframe = false
        synchronized(lock) {
            if (awaitingKeyframe) {
                if (!isKeyFrame) {
                    _droppedVideoFrames.incrementAndGet()
                    return EnqueueOutcome(droppedCount = 1, requestKeyframe = true)
                }
                awaitingKeyframe = false
                dropUntilNextKeyframe = false
                // Discard audio strictly older than keyframe - 40ms so post-reconnect A/V starts aligned at ~0ms
                while (audioQueue.isNotEmpty() && audioQueue.peekFirst()!!.ptsMs < ptsMs - 40L) {
                    audioQueue.pollFirst()
                }
                val firstAudioPts = audioQueue.peekFirst()?.ptsMs
                sessionBasePtsMs = if (firstAudioPts != null) minOf(ptsMs, firstAudioPts) else ptsMs
            }

            if (dropUntilNextKeyframe) {
                if (!isKeyFrame) {
                    _droppedVideoFrames.incrementAndGet()
                    return EnqueueOutcome(droppedCount = 1, requestKeyframe = true)
                }
                dropUntilNextKeyframe = false
            }

            if (videoQueue.size >= maxVideoPackets) {
                val items = videoQueue.toList()
                val latestKeyframeIdx = items.indexOfLast { it.isKeyFrame }
                if (latestKeyframeIdx > 0) {
                    // Drop complete oldest GOP(s) strictly before latestKeyframeIdx
                    repeat(latestKeyframeIdx) {
                        videoQueue.pollFirst()
                        dropped++
                    }
                } else {
                    // Only one GOP in queue -> clear non-keyframes and drop incoming P-frames until next IDR
                    val keepHeadIfKey = videoQueue.peekFirst()?.isKeyFrame == true
                    val prevSize = videoQueue.size
                    if (keepHeadIfKey && !isKeyFrame) {
                        // Drop tail P-frames of congested GOP cleanly
                        while (videoQueue.size > 1) {
                            videoQueue.pollLast()
                            dropped++
                        }
                        dropUntilNextKeyframe = true
                        needKeyframe = true
                        _droppedVideoFrames.addAndGet(dropped + 1)
                        return EnqueueOutcome(droppedCount = dropped + 1, requestKeyframe = true)
                    } else {
                        videoQueue.clear()
                        dropped += prevSize
                        needKeyframe = !isKeyFrame
                        if (!isKeyFrame) {
                            dropUntilNextKeyframe = true
                            _droppedVideoFrames.addAndGet(dropped + 1)
                            return EnqueueOutcome(droppedCount = dropped + 1, requestKeyframe = true)
                        }
                    }
                }
            }

            videoQueue.addLast(MediaPacket.Video(avcc, isKeyFrame, ptsMs))
            if (dropped > 0) _droppedVideoFrames.addAndGet(dropped)
        }
        return EnqueueOutcome(droppedCount = dropped, requestKeyframe = needKeyframe)
    }

    fun enqueueAudio(rawAac: ByteArray, ptsMs: Long) {
        synchronized(lock) {
            audioQueue.addLast(MediaPacket.Audio(rawAac, ptsMs))
            val cap = if (awaitingKeyframe) 10 else maxAudioPackets
            while (audioQueue.size > cap) {
                audioQueue.pollFirst()
                if (!awaitingKeyframe) {
                    _droppedAudioFrames.incrementAndGet()
                }
            }
        }
    }

    /**
     * Pops the next packet in timestamp-interleaved order and returns `(packet, sessionRelativeTsMs)`.
     * `sessionRelativeTsMs` is guaranteed strictly non-decreasing (`>= 0`) across both Video and Audio!
     */
    fun pollNextMuxed(nowWallMs: Long, videoActive: Boolean = true): Pair<MediaPacket, Int>? {
        synchronized(lock) {
            if (awaitingKeyframe) return null

            val v = videoQueue.peekFirst()
            val a = audioQueue.peekFirst()

            val chosen: MediaPacket? = when {
                v != null && a != null -> {
                    pendingHoldStartedAtMs = 0L
                    if (v.ptsMs <= a.ptsMs) videoQueue.pollFirst() else audioQueue.pollFirst()
                }
                v != null -> {
                    pendingHoldStartedAtMs = 0L
                    videoQueue.pollFirst()
                }
                a != null -> {
                    if (!videoActive || lastEmittedVideoPtsMs < 0L || a.ptsMs <= lastEmittedVideoPtsMs + maxInterleaveHoldMs) {
                        pendingHoldStartedAtMs = 0L
                        audioQueue.pollFirst()
                    } else {
                        if (pendingHoldStartedAtMs == 0L) {
                            pendingHoldStartedAtMs = nowWallMs
                            null
                        } else if (nowWallMs - pendingHoldStartedAtMs >= maxInterleaveHoldMs) {
                            pendingHoldStartedAtMs = 0L
                            audioQueue.pollFirst()
                        } else {
                            null
                        }
                    }
                }
                else -> null
            }

            chosen ?: return null

            val pktPtsMs = when (chosen) {
                is MediaPacket.Video -> {
                    lastEmittedVideoPtsMs = chosen.ptsMs
                    chosen.ptsMs
                }
                is MediaPacket.Audio -> {
                    lastEmittedAudioPtsMs = chosen.ptsMs
                    chosen.ptsMs
                }
            }

            if (lastEmittedVideoPtsMs >= 0L && lastEmittedAudioPtsMs >= 0L) {
                _lastQueueDriftMs.set(lastEmittedVideoPtsMs - lastEmittedAudioPtsMs)
            }

            if (sessionBasePtsMs == Long.MIN_VALUE) {
                sessionBasePtsMs = pktPtsMs
            }
            val relMs = (pktPtsMs - sessionBasePtsMs).coerceAtLeast(0L).toInt()
            val monoTs = if (relMs >= lastGlobalMuxTsMs) relMs else lastGlobalMuxTsMs
            lastGlobalMuxTsMs = monoTs
            return chosen to monoTs
        }
    }
}

/**
 * Dynamic Adaptive Bitrate (ABR) and FPS governor for unstable uplinks.
 */
class AdaptiveStreamController(
    configuredBitrateKbps: Int,
    configuredFps: Int
) {
    private val minBitrateKbps = maxOf(300, configuredBitrateKbps / 3)
    private val maxBitrateKbps = configuredBitrateKbps.coerceAtLeast(300)
    private val minFps = maxOf(15, (configuredFps * 2) / 3)
    private val maxFps = configuredFps.coerceIn(15, 60)

    var currentBitrateKbps: Int = maxBitrateKbps
        private set
    var currentFps: Int = maxFps
        private set

    private var healthySecondsStreak = 0

    data class Decision(
        val bitrateKbps: Int,
        val fps: Int,
        val changed: Boolean,
        val reason: String? = null
    )

    fun evaluate(
        maxVideoQueueDepth: Int,
        maxWriteLatencyMs: Long,
        recentDrops: Int
    ): Decision {
        val prevBitrate = currentBitrateKbps
        val prevFps = currentFps

        val severeCongestion = maxVideoQueueDepth >= 48 || recentDrops >= 8 || maxWriteLatencyMs >= 450L
        val mildCongestion = maxVideoQueueDepth >= 24 || recentDrops > 0 || maxWriteLatencyMs >= 160L

        if (severeCongestion) {
            healthySecondsStreak = 0
            currentBitrateKbps = ((currentBitrateKbps * 75) / 100).coerceIn(minBitrateKbps, maxBitrateKbps)
            if (currentFps > minFps) {
                currentFps = (currentFps - 5).coerceAtLeast(minFps)
            }
            val changed = currentBitrateKbps != prevBitrate || currentFps != prevFps
            return Decision(
                currentBitrateKbps,
                currentFps,
                changed,
                if (changed) "Severe congestion (q=$maxVideoQueueDepth, write=${maxWriteLatencyMs}ms, drops=$recentDrops)" else null
            )
        }

        if (mildCongestion) {
            healthySecondsStreak = 0
            currentBitrateKbps = ((currentBitrateKbps * 85) / 100).coerceIn(minBitrateKbps, maxBitrateKbps)
            val changed = currentBitrateKbps != prevBitrate
            return Decision(
                currentBitrateKbps,
                currentFps,
                changed,
                if (changed) "Uplink pressure (q=$maxVideoQueueDepth, write=${maxWriteLatencyMs}ms)" else null
            )
        }

        // Healthy network: recover FPS first, then gradually restore bitrate
        healthySecondsStreak++
        if (healthySecondsStreak >= 5 && (currentFps < maxFps || currentBitrateKbps < maxBitrateKbps)) {
            if (currentFps < maxFps) {
                currentFps = (currentFps + 5).coerceAtMost(maxFps)
            } else {
                val step = maxOf(50, maxBitrateKbps / 10)
                currentBitrateKbps = (currentBitrateKbps + step).coerceAtMost(maxBitrateKbps)
            }
            healthySecondsStreak = 2
            val changed = currentBitrateKbps != prevBitrate || currentFps != prevFps
            return Decision(
                currentBitrateKbps,
                currentFps,
                changed,
                if (changed) "Network recovered -> ramping up" else null
            )
        }

        return Decision(currentBitrateKbps, currentFps, changed = false)
    }
}
