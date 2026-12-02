package com.example.data

import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import kotlin.random.Random

/**
 * Real RTMP/RTMPS streaming publisher supporting YouTube, Facebook Live, Twitch, and custom ingest servers.
 * Implements:
 * - Proper C0/C1/S0/S1/S2/C2 Handshake
 * - TLS with SNI for rtmps:// (Facebook / YouTube / Twitch)
 * - AMF0 connect -> wait for _result
 * - Set Chunk Size (4096)
 * - releaseStream, FCPublish, createStream -> wait for _result & read streamId
 * - publish -> wait for onStatus NetStream.Publish.Start
 * - onMetaData publication
 * - AVC Sequence Header (AVCDecoderConfigurationRecord) & NALU streaming (AVCC format)
 * - AAC Sequence Header (AudioSpecificConfig) & AAC streaming
 * - Extended timestamp support
 * - Background reader thread with Window Acknowledgements and disconnect detection
 * - Real sent-byte bitrate monitoring
 */
class RtmpStreamerEngine {

    companion object {
        private const val TAG = "RtmpStreamerEngine"
        private const val RTMP_VERSION: Byte = 0x03
        private const val HANDSHAKE_SIZE = 1536
        private const val OUT_CHUNK_SIZE = 4096

        // Message types
        private const val TYPE_SET_CHUNK_SIZE = 0x01
        private const val TYPE_ABORT = 0x02
        private const val TYPE_ACK = 0x03
        private const val TYPE_USER_CONTROL = 0x04
        private const val TYPE_WINDOW_ACK_SIZE = 0x05
        private const val TYPE_SET_PEER_BANDWIDTH = 0x06
        private const val TYPE_AUDIO = 0x08
        private const val TYPE_VIDEO = 0x09
        private const val TYPE_DATA_AMF0 = 0x12
        private const val TYPE_COMMAND_AMF0 = 0x14
    }

    sealed class StreamState {
        object Idle : StreamState()
        data class Connecting(val step: String) : StreamState()
        data class Live(val platform: String, val rtmpUrl: String) : StreamState()
        data class Error(val message: String, val lastStep: String = "") : StreamState()
        object Disconnected : StreamState()
    }

    private var socket: Socket? = null
    private var inStream: InputStream? = null
    private var outStream: OutputStream? = null

    private var streamJob: Job? = null
    private var readerJob: Job? = null
    private val isRunning = AtomicBoolean(false)
    private val isPublished = AtomicBoolean(false)
    private val sessionCounter = AtomicLong(0L)
    private val currentSessionId = AtomicLong(0L)
    private val sessionLock = Any()
    private val totalBytesSent = AtomicLong(0L)
    private val inBytesCount = AtomicLong(0L)
    private var lastAckSentBytes = 0L
    private var windowAckSize = 2500000L

    private var assignedStreamId = 1
    private var streamStartTimeMs = 0L
    private val sessionBasePtsMs = AtomicLong(Long.MIN_VALUE)
    private val lastVideoTsMs = AtomicInteger(0)
    private val lastAudioTsMs = AtomicInteger(0)
    @Volatile private var outChunkSize = 128

    // Pending AMF responses
    private val connectResultDeferred = AtomicReference<CompletableDeferred<Pair<Boolean, String>>?>(null)
    private val createStreamResultDeferred = AtomicReference<CompletableDeferred<Int>?>(null)
    private val publishStatusDeferred = AtomicReference<CompletableDeferred<Pair<Boolean, String>>?>(null)

    private val writeLock = Any()
    private val lastOutboundWriteSuccessMs = AtomicLong(0L)
    private val lastWriteLatencyMs = AtomicLong(0L)
    private val lastDirectMuxTsMs = AtomicInteger(0)

    var onStateChanged: ((StreamState) -> Unit)? = null
    var onBitrateUpdated: ((Int) -> Unit)? = null
    var onWriteCompleted: ((latencyMs: Long) -> Unit)? = null

    fun getLastWriteLatencyMs(): Long = lastWriteLatencyMs.get()

    fun isLive(): Boolean = isRunning.get() && isPublished.get()

    fun isConnecting(): Boolean = isRunning.get() && !isPublished.get()

    fun startStreaming(
        scope: CoroutineScope,
        rtmpUrl: String,
        streamKey: String,
        platform: String,
        width: Int = 1280,
        height: Int = 720,
        fps: Int = 30,
        targetBitrateKbps: Int = 2500,
        allowInRobolectric: Boolean = false
    ) {
        val mySessionId: Long
        synchronized(sessionLock) {
            if (!isRunning.compareAndSet(false, true)) {
                closeConnection()
                isRunning.set(true)
            }
            mySessionId = sessionCounter.incrementAndGet()
            currentSessionId.set(mySessionId)
            isPublished.set(false)
            totalBytesSent.set(0L)
            inBytesCount.set(0L)
            lastAckSentBytes = 0L
            windowAckSize = 2500000L
            outChunkSize = 128
            sessionBasePtsMs.set(Long.MIN_VALUE)
            lastVideoTsMs.set(0)
            lastAudioTsMs.set(0)
            lastDirectMuxTsMs.set(0)
            lastOutboundWriteSuccessMs.set(System.currentTimeMillis())
            lastWriteLatencyMs.set(0L)
        }

        val cleanStreamKey = streamKey.trim().replace("\n", "").replace("\r", "")

        if (!allowInRobolectric && Build.FINGERPRINT == "robolectric") {
            return
        }

        streamJob = scope.launch(Dispatchers.IO) {
            var lastStep = "Initializing"
            try {
                lastStep = "Connecting socket"
                onStateChanged?.invoke(StreamState.Connecting(lastStep))
                Log.i(TAG, "Starting live connection to $platform ($rtmpUrl)...")

                val parsed = parseRtmpUri(rtmpUrl)
                val isSecure = parsed.scheme.equals("rtmps", ignoreCase = true)
                val defaultPort = if (isSecure) 443 else 1935
                val port = if (parsed.port > 0) parsed.port else defaultPort

                // 1. Establish TCP / TLS Socket with SNI
                val plainSocket = Socket()
                plainSocket.tcpNoDelay = true
                plainSocket.keepAlive = true
                runCatching { plainSocket.sendBufferSize = 262144 }
                plainSocket.soTimeout = 20000
                plainSocket.connect(InetSocketAddress(parsed.host, port), 15000)

                val activeSocket: Socket = if (isSecure) {
                    val sslContext = SSLContext.getInstance("TLS")
                    sslContext.init(null, null, null)
                    val sslSocket = sslContext.socketFactory.createSocket(
                        plainSocket,
                        parsed.host,
                        port,
                        true
                    ) as SSLSocket
                    sslSocket.useClientMode = true
                    val sslParams = sslSocket.sslParameters
                    sslParams.serverNames = listOf(SNIHostName(parsed.host))
                    sslSocket.sslParameters = sslParams
                    sslSocket.startHandshake()
                    sslSocket
                } else {
                    plainSocket
                }

                socket = activeSocket
                val rawIn = BufferedInputStream(activeSocket.getInputStream(), 32768)
                val rawOut = BufferedOutputStream(activeSocket.getOutputStream(), 32768)
                inStream = rawIn
                outStream = rawOut

                // 2. Perform RTMP Handshake (C0+C1 -> S0+S1+S2 -> C2)
                lastStep = "RTMP Handshake"
                onStateChanged?.invoke(StreamState.Connecting(lastStep))
                performHandshake(rawIn, rawOut)
                Log.i(TAG, "RTMP Handshake successful")

                // Start background reader loop now that handshake has completed
                startReaderLoop(scope, rawIn, mySessionId)

                // 3. Send 'connect' using RTMP default 128-byte chunks, then raise chunk size after _result
                lastStep = "Connecting to application (${parsed.app})"
                onStateChanged?.invoke(StreamState.Connecting(lastStep))

                val connectDeferred = CompletableDeferred<Pair<Boolean, String>>()
                connectResultDeferred.set(connectDeferred)

                val portPart = if (parsed.port > 0) ":${parsed.port}" else ""
                val tcUrl = "${parsed.scheme}://${parsed.host}$portPart/${parsed.app}"
                sendConnectCommand(rawOut, parsed.app, tcUrl)

                val connectOutcome = withTimeoutOrNull(20000L) { connectDeferred.await() }
                if (connectOutcome == null) {
                    throw IllegalStateException("Server did not respond to 'connect' within 20s (timeout)")
                }
                if (!connectOutcome.first) {
                    throw IllegalStateException(connectOutcome.second.ifBlank { "Server rejected 'connect' command" })
                }
                Log.i(TAG, "AMF0 Connect accepted by server")

                // 4. Negotiate larger chunk size + WindowAckSize, then releaseStream & FCPublish
                lastStep = "Negotiating stream"
                onStateChanged?.invoke(StreamState.Connecting(lastStep))
                sendSetChunkSize(rawOut, OUT_CHUNK_SIZE)
                outChunkSize = OUT_CHUNK_SIZE
                sendWindowAckSize(rawOut, 2500000)
                sendReleaseStream(rawOut, cleanStreamKey)
                sendFCPublish(rawOut, cleanStreamKey)

                // 5. Send 'createStream' command and wait for streamId
                lastStep = "Creating NetStream"
                val createStreamDeferred = CompletableDeferred<Int>()
                createStreamResultDeferred.set(createStreamDeferred)
                sendCreateStream(rawOut)

                val streamIdResult = withTimeoutOrNull(20000L) { createStreamDeferred.await() }
                assignedStreamId = streamIdResult ?: 1
                Log.i(TAG, "NetStream created with streamId=$assignedStreamId")

                // 6. Send 'publish' command and wait for onStatus NetStream.Publish.Start
                lastStep = "Publishing to stream key"
                onStateChanged?.invoke(StreamState.Connecting(lastStep))
                val publishDeferred = CompletableDeferred<Pair<Boolean, String>>()
                publishStatusDeferred.set(publishDeferred)
                sendPublish(rawOut, cleanStreamKey, assignedStreamId)

                val publishResult = withTimeoutOrNull(20000L) { publishDeferred.await() }
                if (publishResult == null) {
                    throw IllegalStateException("Timeout waiting for publish approval from $platform")
                }
                if (!publishResult.first) {
                    throw IllegalStateException(publishResult.second)
                }

                // 7. Send onMetaData
                lastStep = "Sending metadata"
                sendMetadata(rawOut, assignedStreamId, width, height, fps, targetBitrateKbps)

                streamStartTimeMs = System.currentTimeMillis()
                lastOutboundWriteSuccessMs.set(streamStartTimeMs)
                runCatching { activeSocket.soTimeout = 15_000 }
                isPublished.set(true)
                Log.i(TAG, "Successfully published live broadcast to $platform!")
                onStateChanged?.invoke(StreamState.Live(platform, rtmpUrl))

                // 8. Bitrate monitoring loop
                var lastCheckMs = System.currentTimeMillis()
                var bytesInWindow = 0L
                var lastTotal = 0L

                while (isActive && isRunning.get()) {
                    delay(1000L)
                    val now = System.currentTimeMillis()
                    val curTotal = totalBytesSent.get()
                    val diff = curTotal - lastTotal
                    lastTotal = curTotal

                    val durationSec = (now - lastCheckMs) / 1000f
                    if (durationSec > 0.5f) {
                        val currentKbps = ((diff * 8f) / (durationSec * 1024f)).toInt()
                        onBitrateUpdated?.invoke(currentKbps)
                        lastCheckMs = now
                    }
                }

            } catch (ce: CancellationException) {
                Log.i(TAG, "Stream cancelled cleanly")
            } catch (e: Exception) {
                Log.e(TAG, "RTMP Streaming error at step [$lastStep]: ${e.message}", e)
                val friendlyMessage = when {
                    e.message?.contains("BadName", ignoreCase = true) == true ->
                        "Stream key rejected by $platform (BadName). Please check your Stream Key."
                    e.message?.contains("handshake", ignoreCase = true) == true ->
                        "Live server rejected handshake. Check server address and network."
                    e.message?.contains("timeout", ignoreCase = true) == true ||
                        e.message?.contains("timed out", ignoreCase = true) == true ->
                        "Connection timed out. Check internet connection or server URL."
                    e.message?.contains("refused", ignoreCase = true) == true ->
                        "Server refused connection. Check RTMP URL."
                    else ->
                        e.message ?: "Connection error"
                }
                onStateChanged?.invoke(StreamState.Error(friendlyMessage, lastStep))
            } finally {
                stopStreaming(mySessionId)
            }
        }
    }

    fun stopStreaming(expectedSessionId: Long? = null) {
        synchronized(sessionLock) {
            if (expectedSessionId != null && currentSessionId.get() != expectedSessionId) return
            if (!isRunning.getAndSet(false)) return
            isPublished.set(false)
            sessionBasePtsMs.set(Long.MIN_VALUE)
            lastVideoTsMs.set(0)
            lastAudioTsMs.set(0)
            connectResultDeferred.get()?.cancel()
            createStreamResultDeferred.get()?.cancel()
            publishStatusDeferred.get()?.cancel()
            streamJob?.cancel()
            readerJob?.cancel()
            streamJob = null
            readerJob = null
            closeConnection()
        }
        onStateChanged?.invoke(StreamState.Disconnected)
    }

    private fun stripStartCode(nal: ByteArray): ByteArray {
        var start = 0
        if (nal.size >= 4 && nal[0] == 0.toByte() && nal[1] == 0.toByte() && nal[2] == 0.toByte() && nal[3] == 1.toByte()) {
            start = 4
        } else if (nal.size >= 3 && nal[0] == 0.toByte() && nal[1] == 0.toByte() && nal[2] == 1.toByte()) {
            start = 3
        }
        return if (start > 0) nal.copyOfRange(start, nal.size) else nal
    }

    /**
     * Sends an AVC sequence header (AVCDecoderConfigurationRecord) to initialize the video decoder on the ingest server.
     */
    fun sendAvcSequenceHeader(sps: ByteArray, pps: ByteArray) {
        if (!isPublished.get()) return
        val out = outStream ?: return
        val cleanSps = stripStartCode(sps)
        val cleanPps = stripStartCode(pps)
        val payload = ByteArrayOutputStream()

        // 1 byte: FrameType (1 = keyframe) | CodecID (7 = AVC)
        payload.write(0x17)
        // 1 byte: AVCPacketType (0 = AVC sequence header)
        payload.write(0x00)
        // 3 bytes: CompositionTime (0)
        payload.write(0x00)
        payload.write(0x00)
        payload.write(0x00)

        // AVCDecoderConfigurationRecord
        payload.write(0x01) // configurationVersion = 1
        payload.write(if (cleanSps.size > 1) cleanSps[1].toInt() else 0x42) // AVCProfileIndication
        payload.write(if (cleanSps.size > 2) cleanSps[2].toInt() else 0x00) // profile_compatibility
        payload.write(if (cleanSps.size > 3) cleanSps[3].toInt() else 0x1F) // AVCLevelIndication
        payload.write(0xFF) // lengthSizeMinusOne = 3 (4 bytes length prefix)
        payload.write(0xE1) // numOfSequenceParameterSets = 1
        payload.write((cleanSps.size ushr 8) and 0xFF)
        payload.write(cleanSps.size and 0xFF)
        payload.write(cleanSps)
        payload.write(0x01) // numOfPictureParameterSets = 1
        payload.write((cleanPps.size ushr 8) and 0xFF)
        payload.write(cleanPps.size and 0xFF)
        payload.write(cleanPps)

        val data = payload.toByteArray()
        writeMediaPacket(csid = 6, messageTypeId = TYPE_VIDEO, timestamp = 0, data = data)
    }

    /**
     * Sends an AAC sequence header (AudioSpecificConfig) to initialize the audio decoder on the ingest server.
     */
    fun sendAacSequenceHeader(ascData: ByteArray) {
        if (!isPublished.get()) return
        val out = outStream ?: return
        val payload = ByteArrayOutputStream()

        // 1 byte: SoundFormat (10 = AAC), SoundRate (3 = 44kHz), SoundSize (1 = 16-bit), SoundType (1 = Stereo / 0 = Mono)
        // 0xAF = 1010 1111 (AAC 44kHz 16-bit stereo)
        payload.write(0xAF)
        // 1 byte: AACPacketType (0 = AAC sequence header)
        payload.write(0x00)
        payload.write(ascData)

        val data = payload.toByteArray()
        writeMediaPacket(csid = 5, messageTypeId = TYPE_AUDIO, timestamp = 0, data = data)
    }

    internal fun rebaseTimelineForSession() {
        sessionBasePtsMs.set(Long.MIN_VALUE)
        lastVideoTsMs.set(0)
        lastAudioTsMs.set(0)
        lastDirectMuxTsMs.set(0)
    }

    internal fun computeMonotonicTimestampMs(
        ptsMs: Long,
        lastTs: AtomicInteger
    ): Int {
        val rawMs = if (ptsMs >= 0L) {
            sessionBasePtsMs.compareAndSet(Long.MIN_VALUE, ptsMs)
            val delta = ptsMs - sessionBasePtsMs.get()
            if (delta in 0L..86_400_000L) {
                delta.toInt()
            } else if (delta in -2_000L until 0L) {
                0
            } else if (streamStartTimeMs > 0L) {
                (System.currentTimeMillis() - streamStartTimeMs).coerceAtLeast(0L).toInt()
            } else {
                lastTs.get()
            }
        } else if (streamStartTimeMs > 0L) {
            (System.currentTimeMillis() - streamStartTimeMs).coerceAtLeast(0L).toInt()
        } else {
            lastTs.get()
        }
        val prev = lastTs.get()
        val monotonic = if (rawMs >= prev) rawMs else prev
        lastTs.set(monotonic)
        return monotonic
    }

    private fun writeMediaPacket(csid: Int, messageTypeId: Int, timestamp: Int, data: ByteArray) {
        val out = outStream ?: return
        var writeFailed = false
        var latencyMs = 0L
        synchronized(writeLock) {
            val t0 = System.nanoTime()
            runCatching {
                writeChunk(out, csid = csid, messageTypeId = messageTypeId, streamId = assignedStreamId, timestamp = timestamp, data = data)
                out.flush()
                val now = System.currentTimeMillis()
                latencyMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L)
                lastWriteLatencyMs.set(latencyMs)
                lastOutboundWriteSuccessMs.set(now)
                totalBytesSent.addAndGet(data.size.toLong())
            }.onFailure { writeFailed = true }
        }
        if (writeFailed) {
            stopStreaming()
        } else {
            onWriteCompleted?.invoke(latencyMs)
        }
    }

    /**
     * Sends a pre-muxed AVCC video frame using an exact globally monotonic session timestamp (`muxedTsMs >= 0`).
     */
    fun sendAvccFrameWithTimestamp(avccData: ByteArray, isKeyFrame: Boolean, muxedTsMs: Int) {
        if (!isPublished.get()) return
        val safeTs = maxOf(0, muxedTsMs).let { cand ->
            val prev = lastDirectMuxTsMs.get()
            val mono = if (cand >= prev) cand else prev
            lastDirectMuxTsMs.set(mono)
            mono
        }
        val payload = ByteArrayOutputStream(avccData.size + 9)
        payload.write(if (isKeyFrame) 0x17 else 0x27)
        payload.write(0x01)
        payload.write(0x00)
        payload.write(0x00)
        payload.write(0x00)
        payload.write(avccData)
        writeMediaPacket(csid = 6, messageTypeId = TYPE_VIDEO, timestamp = safeTs, data = payload.toByteArray())
    }

    /**
     * Sends an encoded H.264 video frame formatted in AVCC (4-byte length prefix per NALU).
     */
    fun sendAvccFrame(avccData: ByteArray, isKeyFrame: Boolean, ptsMs: Long) {
        if (!isPublished.get()) return
        val timestamp = computeMonotonicTimestampMs(ptsMs, lastVideoTsMs)

        val payload = ByteArrayOutputStream(avccData.size + 9)
        // 1 byte: FrameType (1 = keyframe, 2 = interframe) | CodecID (7 = AVC)
        payload.write(if (isKeyFrame) 0x17 else 0x27)
        // 1 byte: AVCPacketType (1 = AVC NALU)
        payload.write(0x01)
        // 3 bytes: CompositionTime (0)
        payload.write(0x00)
        payload.write(0x00)
        payload.write(0x00)

        // Write AVCC data (each NALU is already 4-byte length prefixed)
        payload.write(avccData)

        writeMediaPacket(csid = 6, messageTypeId = TYPE_VIDEO, timestamp = timestamp, data = payload.toByteArray())
    }

    /**
     * Sends an encoded H.264 video NALU packet (converted from Annex-B to AVCC).
     */
    fun sendVideoFrame(naluData: ByteArray, isKeyFrame: Boolean, ptsMs: Long) {
        if (!isPublished.get()) return
        val timestamp = computeMonotonicTimestampMs(ptsMs, lastVideoTsMs)

        val payload = ByteArrayOutputStream(naluData.size + 9)
        // 1 byte: FrameType (1 = keyframe, 2 = interframe) | CodecID (7 = AVC)
        payload.write(if (isKeyFrame) 0x17 else 0x27)
        // 1 byte: AVCPacketType (1 = AVC NALU)
        payload.write(0x01)
        // 3 bytes: CompositionTime (0)
        payload.write(0x00)
        payload.write(0x00)
        payload.write(0x00)

        // Write AVCC format: 4-byte big endian length prefix followed by NALU bytes
        payload.write((naluData.size ushr 24) and 0xFF)
        payload.write((naluData.size ushr 16) and 0xFF)
        payload.write((naluData.size ushr 8) and 0xFF)
        payload.write(naluData.size and 0xFF)
        payload.write(naluData)

        writeMediaPacket(csid = 6, messageTypeId = TYPE_VIDEO, timestamp = timestamp, data = payload.toByteArray())
    }

    /**
     * Sends a pre-muxed raw AAC audio packet using an exact globally monotonic session timestamp (`muxedTsMs >= 0`).
     */
    fun sendAudioFrameWithTimestamp(rawAacData: ByteArray, muxedTsMs: Int) {
        if (!isPublished.get()) return
        val safeTs = maxOf(0, muxedTsMs).let { cand ->
            val prev = lastDirectMuxTsMs.get()
            val mono = if (cand >= prev) cand else prev
            lastDirectMuxTsMs.set(mono)
            mono
        }
        val payload = ByteArrayOutputStream(rawAacData.size + 2)
        payload.write(0xAF)
        payload.write(0x01)
        payload.write(rawAacData)
        writeMediaPacket(csid = 5, messageTypeId = TYPE_AUDIO, timestamp = safeTs, data = payload.toByteArray())
    }

    /**
     * Sends an encoded AAC raw audio packet.
     */
    fun sendAudioFrame(rawAacData: ByteArray, ptsMs: Long) {
        if (!isPublished.get()) return
        val timestamp = computeMonotonicTimestampMs(ptsMs, lastAudioTsMs)

        val payload = ByteArrayOutputStream(rawAacData.size + 2)
        // 1 byte: SoundFormat (10 = AAC) -> 0xAF
        payload.write(0xAF)
        // 1 byte: AACPacketType (1 = raw AAC data)
        payload.write(0x01)
        payload.write(rawAacData)

        writeMediaPacket(csid = 5, messageTypeId = TYPE_AUDIO, timestamp = timestamp, data = payload.toByteArray())
    }

    private fun closeConnection() {
        runCatching { inStream?.close() }
        runCatching { outStream?.close() }
        runCatching { socket?.close() }
        inStream = null
        outStream = null
        socket = null
    }

    // ---------------------------------------------------------------------------------------------
    // RTMP Handshake Implementation
    // ---------------------------------------------------------------------------------------------

    private fun performHandshake(input: InputStream, output: OutputStream) {
        // C0: RTMP version (1 byte = 0x03)
        output.write(RTMP_VERSION.toInt())

        // C1: 1536 bytes
        val c1 = ByteArray(HANDSHAKE_SIZE)
        val time = (System.currentTimeMillis() and 0xFFFFFFFFL).toInt()
        c1[0] = (time ushr 24).toByte()
        c1[1] = (time ushr 16).toByte()
        c1[2] = (time ushr 8).toByte()
        c1[3] = time.toByte()
        // 4 zero bytes
        c1[4] = 0; c1[5] = 0; c1[6] = 0; c1[7] = 0
        Random.nextBytes(c1, 8, HANDSHAKE_SIZE)
        output.write(c1)
        output.flush()

        // Read S0 (1 byte)
        val s0 = input.read()
        if (s0 == -1) throw IllegalStateException("Server closed connection during S0 handshake")
        if (s0.toByte() != RTMP_VERSION) {
            Log.w(TAG, "Server returned RTMP version $s0 instead of 3")
        }

        // Read S1 (1536 bytes)
        val s1 = ByteArray(HANDSHAKE_SIZE)
        readFully(input, s1)

        // Read S2 (1536 bytes)
        val s2 = ByteArray(HANDSHAKE_SIZE)
        readFully(input, s2)

        // Send C2 (echo of S1)
        output.write(s1)
        output.flush()
    }

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val bytesRead = input.read(buffer, offset, buffer.size - offset)
            if (bytesRead == -1) throw IllegalStateException("Premature EOF during RTMP handshake read")
            offset += bytesRead
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Outgoing AMF0 Commands & Protocol Messages
    // ---------------------------------------------------------------------------------------------

    private fun sendSetChunkSize(output: OutputStream, chunkSize: Int) {
        val payload = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(chunkSize).array()
        synchronized(writeLock) {
            writeChunk(output, csid = 2, messageTypeId = TYPE_SET_CHUNK_SIZE, streamId = 0, timestamp = 0, data = payload)
            output.flush()
        }
    }

    private fun sendWindowAckSize(output: OutputStream, windowSize: Int) {
        val payload = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(windowSize).array()
        synchronized(writeLock) {
            writeChunk(output, csid = 2, messageTypeId = TYPE_WINDOW_ACK_SIZE, streamId = 0, timestamp = 0, data = payload)
            output.flush()
        }
    }

    private fun sendConnectCommand(output: OutputStream, appName: String, tcUrl: String) {
        val amfPayload = ByteArrayOutputStream()
        writeAmfString(amfPayload, "connect")
        writeAmfNumber(amfPayload, 1.0) // Transaction ID 1

        // Command Object
        amfPayload.write(0x03) // AMF0 Object start
        writeAmfProperty(amfPayload, "app", appName)
        writeAmfProperty(amfPayload, "type", "nonprivate")
        writeAmfProperty(amfPayload, "flashVer", "FMLE/3.0 (compatible; FMSc/1.0)")
        writeAmfProperty(amfPayload, "tcUrl", tcUrl)
        writeAmfProperty(amfPayload, "fpad", false)
        writeAmfProperty(amfPayload, "capabilities", 15.0)
        writeAmfProperty(amfPayload, "audioCodecs", 3191.0)
        writeAmfProperty(amfPayload, "videoCodecs", 252.0)
        writeAmfProperty(amfPayload, "videoFunction", 1.0)
        writeAmfProperty(amfPayload, "objectEncoding", 0.0)
        amfPayload.write(byteArrayOf(0x00, 0x00, 0x09)) // AMF0 Object end

        synchronized(writeLock) {
            writeChunk(output, csid = 3, messageTypeId = TYPE_COMMAND_AMF0, streamId = 0, timestamp = 0, data = amfPayload.toByteArray())
            output.flush()
        }
    }

    private fun sendReleaseStream(output: OutputStream, streamKey: String) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "releaseStream")
        writeAmfNumber(amf, 2.0)
        amf.write(0x05) // Null object
        writeAmfString(amf, streamKey)
        synchronized(writeLock) {
            writeChunk(output, csid = 3, messageTypeId = TYPE_COMMAND_AMF0, streamId = 0, timestamp = 0, data = amf.toByteArray())
            output.flush()
        }
    }

    private fun sendFCPublish(output: OutputStream, streamKey: String) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "FCPublish")
        writeAmfNumber(amf, 3.0)
        amf.write(0x05) // Null object
        writeAmfString(amf, streamKey)
        synchronized(writeLock) {
            writeChunk(output, csid = 3, messageTypeId = TYPE_COMMAND_AMF0, streamId = 0, timestamp = 0, data = amf.toByteArray())
            output.flush()
        }
    }

    private fun sendCreateStream(output: OutputStream) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "createStream")
        writeAmfNumber(amf, 4.0)
        amf.write(0x05) // Null object
        synchronized(writeLock) {
            writeChunk(output, csid = 3, messageTypeId = TYPE_COMMAND_AMF0, streamId = 0, timestamp = 0, data = amf.toByteArray())
            output.flush()
        }
    }

    private fun sendPublish(output: OutputStream, streamKey: String, streamId: Int) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "publish")
        writeAmfNumber(amf, 5.0)
        amf.write(0x05) // Null object
        writeAmfString(amf, streamKey)
        writeAmfString(amf, "live")
        synchronized(writeLock) {
            writeChunk(output, csid = 4, messageTypeId = TYPE_COMMAND_AMF0, streamId = streamId, timestamp = 0, data = amf.toByteArray())
            output.flush()
        }
    }

    private fun sendMetadata(output: OutputStream, streamId: Int, width: Int, height: Int, fps: Int, bitrateKbps: Int) {
        val amf = ByteArrayOutputStream()
        writeAmfString(amf, "@setDataFrame")
        writeAmfString(amf, "onMetaData")

        // ECMA array (0x08)
        amf.write(0x08)
        val dataOut = DataOutputStream(amf)
        dataOut.writeInt(9) // 9 properties
        writeAmfProperty(amf, "width", width.toDouble())
        writeAmfProperty(amf, "height", height.toDouble())
        writeAmfProperty(amf, "framerate", fps.toDouble())
        writeAmfProperty(amf, "videodatarate", bitrateKbps.toDouble())
        writeAmfProperty(amf, "videocodecid", 7.0) // AVC / H.264
        writeAmfProperty(amf, "audiodatarate", 128.0)
        writeAmfProperty(amf, "audiosamplerate", 48000.0)
        writeAmfProperty(amf, "stereo", true)
        writeAmfProperty(amf, "audiocodecid", 10.0) // AAC
        amf.write(byteArrayOf(0x00, 0x00, 0x09)) // End

        val data = amf.toByteArray()
        synchronized(writeLock) {
            writeChunk(output, csid = 4, messageTypeId = TYPE_DATA_AMF0, streamId = streamId, timestamp = 0, data = data)
            output.flush()
        }
    }

    private fun sendAcknowledgement(output: OutputStream, sequence: Long) {
        val payload = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt((sequence and 0xFFFFFFFFL).toInt()).array()
        synchronized(writeLock) {
            runCatching {
                writeChunk(output, csid = 2, messageTypeId = TYPE_ACK, streamId = 0, timestamp = 0, data = payload)
                output.flush()
            }
        }
    }

    private fun sendPingResponse(output: OutputStream, pingTimestamp: ByteArray) {
        if (pingTimestamp.size < 4) return
        val payload = ByteArray(6)
        payload[0] = 0x00
        payload[1] = 0x07 // EventType 7 = PingResponse
        System.arraycopy(pingTimestamp, 0, payload, 2, 4)
        synchronized(writeLock) {
            runCatching {
                writeChunk(output, csid = 2, messageTypeId = TYPE_USER_CONTROL, streamId = 0, timestamp = 0, data = payload)
                output.flush()
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Chunk Serialization
    // ---------------------------------------------------------------------------------------------

    private fun writeChunk(
        output: OutputStream,
        csid: Int,
        messageTypeId: Int,
        streamId: Int,
        timestamp: Int,
        data: ByteArray
    ) {
        val isExtended = timestamp >= 0xFFFFFF
        val tsHeader = if (isExtended) 0xFFFFFF else timestamp

        // Chunk Type 0 (11 bytes header)
        val header = ByteArray(12)
        header[0] = ((0 shl 6) or (csid and 0x3F)).toByte()

        // 3 bytes timestamp
        header[1] = ((tsHeader ushr 16) and 0xFF).toByte()
        header[2] = ((tsHeader ushr 8) and 0xFF).toByte()
        header[3] = (tsHeader and 0xFF).toByte()

        // 3 bytes message length
        val len = data.size
        header[4] = ((len ushr 16) and 0xFF).toByte()
        header[5] = ((len ushr 8) and 0xFF).toByte()
        header[6] = (len and 0xFF).toByte()

        // 1 byte message type ID
        header[7] = messageTypeId.toByte()

        // 4 bytes message stream ID (little-endian)
        header[8] = (streamId and 0xFF).toByte()
        header[9] = ((streamId ushr 8) and 0xFF).toByte()
        header[10] = ((streamId ushr 16) and 0xFF).toByte()
        header[11] = ((streamId ushr 24) and 0xFF).toByte()

        output.write(header)
        if (isExtended) {
            val extTs = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(timestamp).array()
            output.write(extTs)
        }

        // Write first chunk up to outChunkSize
        val chunkLimit = outChunkSize.coerceAtLeast(128)
        var offset = 0
        val firstChunkLen = minOf(chunkLimit, data.size)
        output.write(data, 0, firstChunkLen)
        offset += firstChunkLen

        // Continuation chunks (Type 3)
        while (offset < data.size) {
            val nextLen = minOf(chunkLimit, data.size - offset)
            output.write((3 shl 6) or (csid and 0x3F))
            if (isExtended) {
                val extTs = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(timestamp).array()
                output.write(extTs)
            }
            output.write(data, offset, nextLen)
            offset += nextLen
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Incoming Protocol & Reader Loop
    // ---------------------------------------------------------------------------------------------

    private class InboundMessage(
        var csid: Int = 0,
        var fmt: Int = 0,
        var timestamp: Long = 0L,
        var hasExtendedTimestamp: Boolean = false,
        var messageLength: Int = 0,
        var messageTypeId: Int = 0,
        var streamId: Int = 0,
        val payload: ByteArrayOutputStream = ByteArrayOutputStream()
    )

    private fun startReaderLoop(scope: CoroutineScope, input: InputStream, sessionId: Long) {
        readerJob = scope.launch(Dispatchers.IO) {
            val activeChannels = HashMap<Int, InboundMessage>()
            var inChunkSize = 128

            try {
                while (isActive && isRunning.get() && currentSessionId.get() == sessionId) {
                    val b0 = try {
                        input.read()
                    } catch (ste: SocketTimeoutException) {
                        val lastWriteAgeMs = System.currentTimeMillis() - lastOutboundWriteSuccessMs.get()
                        if (isPublished.get() && lastWriteAgeMs <= 20_000L) {
                            continue
                        }
                        throw ste
                    }
                    if (b0 == -1) break
                    inBytesCount.incrementAndGet()

                    val fmt = (b0 ushr 6) and 0x03
                    var csid = b0 and 0x3F
                    if (csid == 0) {
                        val b1 = input.read()
                        if (b1 == -1) break
                        inBytesCount.incrementAndGet()
                        csid = 64 + b1
                    } else if (csid == 1) {
                        val b1 = input.read()
                        val b2 = input.read()
                        if (b1 == -1 || b2 == -1) break
                        inBytesCount.addAndGet(2)
                        csid = 64 + b1 + (b2 shl 8)
                    }

                    var msg = activeChannels[csid]
                    if (msg == null) {
                        msg = InboundMessage(csid = csid)
                        activeChannels[csid] = msg
                    }
                    msg.fmt = fmt

                    when (fmt) {
                        0 -> {
                            val header = ByteArray(11)
                            readFullyTracked(input, header)
                            val ts = ((header[0].toInt() and 0xFF) shl 16) or
                                    ((header[1].toInt() and 0xFF) shl 8) or
                                    (header[2].toInt() and 0xFF)
                            val len = ((header[3].toInt() and 0xFF) shl 16) or
                                    ((header[4].toInt() and 0xFF) shl 8) or
                                    (header[5].toInt() and 0xFF)
                            val type = header[6].toInt() and 0xFF
                            val sid = (header[7].toInt() and 0xFF) or
                                    ((header[8].toInt() and 0xFF) shl 8) or
                                    ((header[9].toInt() and 0xFF) shl 16) or
                                    ((header[10].toInt() and 0xFF) shl 24)

                            var finalTs = ts.toLong()
                            msg.hasExtendedTimestamp = (ts == 0xFFFFFF)
                            if (msg.hasExtendedTimestamp) {
                                val ext = ByteArray(4)
                                readFullyTracked(input, ext)
                                finalTs = ((ext[0].toLong() and 0xFF) shl 24) or
                                        ((ext[1].toLong() and 0xFF) shl 16) or
                                        ((ext[2].toLong() and 0xFF) shl 8) or
                                        (ext[3].toLong() and 0xFF)
                            }

                            msg.timestamp = finalTs
                            msg.messageLength = len
                            msg.messageTypeId = type
                            msg.streamId = sid
                            msg.payload.reset()
                        }
                        1 -> {
                            val header = ByteArray(7)
                            readFullyTracked(input, header)
                            val delta = ((header[0].toInt() and 0xFF) shl 16) or
                                    ((header[1].toInt() and 0xFF) shl 8) or
                                    (header[2].toInt() and 0xFF)
                            val len = ((header[3].toInt() and 0xFF) shl 16) or
                                    ((header[4].toInt() and 0xFF) shl 8) or
                                    (header[5].toInt() and 0xFF)
                            val type = header[6].toInt() and 0xFF
                            var finalDelta = delta.toLong()
                            msg.hasExtendedTimestamp = (delta == 0xFFFFFF)
                            if (msg.hasExtendedTimestamp) {
                                val ext = ByteArray(4)
                                readFullyTracked(input, ext)
                                finalDelta = ((ext[0].toLong() and 0xFF) shl 24) or
                                        ((ext[1].toLong() and 0xFF) shl 16) or
                                        ((ext[2].toLong() and 0xFF) shl 8) or
                                        (ext[3].toLong() and 0xFF)
                            }
                            msg.timestamp += finalDelta
                            msg.messageLength = len
                            msg.messageTypeId = type
                            msg.payload.reset()
                        }
                        2 -> {
                            val header = ByteArray(3)
                            readFullyTracked(input, header)
                            val delta = ((header[0].toInt() and 0xFF) shl 16) or
                                    ((header[1].toInt() and 0xFF) shl 8) or
                                    (header[2].toInt() and 0xFF)
                            var finalDelta = delta.toLong()
                            msg.hasExtendedTimestamp = (delta == 0xFFFFFF)
                            if (msg.hasExtendedTimestamp) {
                                val ext = ByteArray(4)
                                readFullyTracked(input, ext)
                                finalDelta = ((ext[0].toLong() and 0xFF) shl 24) or
                                        ((ext[1].toLong() and 0xFF) shl 16) or
                                        ((ext[2].toLong() and 0xFF) shl 8) or
                                        (ext[3].toLong() and 0xFF)
                            }
                            msg.timestamp += finalDelta
                        }
                        3 -> {
                            if (msg.hasExtendedTimestamp) {
                                val ext = ByteArray(4)
                                readFullyTracked(input, ext)
                            }
                        }
                    }

                    val remaining = msg.messageLength - msg.payload.size()
                    val toRead = minOf(inChunkSize, remaining)
                    if (toRead > 0) {
                        val chunkBuf = ByteArray(toRead)
                        readFullyTracked(input, chunkBuf)
                        msg.payload.write(chunkBuf)
                    }

                    // Complete message received
                    if (msg.payload.size() >= msg.messageLength) {
                        val fullData = msg.payload.toByteArray()
                        handleInboundMessage(
                            typeId = msg.messageTypeId,
                            data = fullData,
                            onChunkSizeChange = { newChunkSize -> inChunkSize = newChunkSize },
                            onAbort = { abortCsid -> activeChannels[abortCsid]?.payload?.reset() }
                        )
                        msg.payload.reset()
                    }

                    // Send ACK if window ack threshold reached
                    val totalRead = inBytesCount.get()
                    if (totalRead - lastAckSentBytes >= windowAckSize / 2) {
                        lastAckSentBytes = totalRead
                        outStream?.let { sendAcknowledgement(it, totalRead) }
                    }
                }
                if (isRunning.get() && currentSessionId.get() == sessionId) {
                    failPendingNegotiation("Server closed RTMP connection")
                    if (isPublished.get()) {
                        stopStreaming(sessionId)
                    }
                }
            } catch (e: Exception) {
                if (isRunning.get() && currentSessionId.get() == sessionId) {
                    Log.w(TAG, "Reader loop terminated: ${e.message}")
                    failPendingNegotiation(e.message ?: "RTMP connection closed")
                    if (isPublished.get()) {
                        stopStreaming(sessionId)
                    }
                }
            }
        }
    }

    private fun failPendingNegotiation(reason: String) {
        connectResultDeferred.get()?.complete(false to reason)
        createStreamResultDeferred.get()?.complete(1)
        publishStatusDeferred.get()?.complete(false to reason)
    }

    private fun readFullyTracked(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val count = input.read(buffer, offset, buffer.size - offset)
            if (count == -1) throw IllegalStateException("EOF in RTMP reader")
            offset += count
            inBytesCount.addAndGet(count.toLong())
        }
    }

    private fun handleInboundMessage(
        typeId: Int,
        data: ByteArray,
        onChunkSizeChange: (Int) -> Unit,
        onAbort: (Int) -> Unit
    ) {
        when (typeId) {
            TYPE_SET_CHUNK_SIZE -> {
                if (data.size >= 4) {
                    val rawSize = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN).int and 0x7FFFFFFF
                    if (rawSize > 0) {
                        onChunkSizeChange(rawSize)
                        Log.d(TAG, "Server changed inChunkSize to $rawSize")
                    }
                }
            }
            TYPE_ABORT -> {
                if (data.size >= 4) {
                    val abortCsid = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN).int
                    onAbort(abortCsid)
                }
            }
            TYPE_USER_CONTROL -> {
                if (data.size >= 6) {
                    val eventType = ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                    if (eventType == 6) {
                        val pingTs = data.copyOfRange(2, 6)
                        outStream?.let { sendPingResponse(it, pingTs) }
                    }
                }
            }
            TYPE_WINDOW_ACK_SIZE -> {
                if (data.size >= 4) {
                    val ackSize = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN).int.toLong()
                    if (ackSize > 0L) {
                        windowAckSize = ackSize
                        Log.d(TAG, "Server set windowAckSize=$windowAckSize")
                    }
                }
            }
            TYPE_COMMAND_AMF0 -> {
                parseAmf0Command(data)
            }
        }
    }

    private fun parseAmf0Command(data: ByteArray) {
        try {
            val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
            val cmdName = readAmfValue(buf) as? String ?: return
            val txId = (readAmfValue(buf) as? Number)?.toDouble() ?: 0.0

            Log.i(TAG, "Received AMF0 command: '$cmdName', txId=$txId")

            when (cmdName) {
                "_result" -> {
                    when (txId.toInt()) {
                        1 -> {
                            connectResultDeferred.get()?.complete(true to "OK")
                        }
                        4 -> {
                            // createStream response: arg3 is streamId
                            readAmfValue(buf) // command object (usually null)
                            val streamIdNum = (readAmfValue(buf) as? Number)?.toInt() ?: 1
                            createStreamResultDeferred.get()?.complete(streamIdNum)
                        }
                    }
                }
                "_error" -> {
                    readAmfValue(buf) // command object
                    val info = readAmfValue(buf) as? Map<*, *>
                    val desc = info?.get("description")?.toString()
                        ?: info?.get("code")?.toString()
                        ?: "Command failed"
                    Log.e(TAG, "Server returned _error for txId=$txId: $desc")
                    when (txId.toInt()) {
                        1 -> connectResultDeferred.get()?.complete(false to desc)
                        4 -> createStreamResultDeferred.get()?.complete(1)
                        5 -> publishStatusDeferred.get()?.complete(false to desc)
                    }
                }
                "onStatus" -> {
                    readAmfValue(buf) // null or command object
                    val info = readAmfValue(buf) as? Map<*, *>
                    val code = info?.get("code")?.toString() ?: ""
                    val description = info?.get("description")?.toString() ?: ""
                    Log.i(TAG, "AMF0 onStatus received: code='$code', desc='$description'")

                    if (code == "NetStream.Publish.Start") {
                        publishStatusDeferred.get()?.complete(true to description)
                    } else if (code.startsWith("NetConnection.Connect.", ignoreCase = true) &&
                        !code.contains("Success", ignoreCase = true)
                    ) {
                        connectResultDeferred.get()?.complete(false to "$code: $description")
                    } else if (code.contains("BadName", ignoreCase = true) ||
                        code.contains("Failed", ignoreCase = true) ||
                        code.contains("Rejected", ignoreCase = true) ||
                        code.contains("error", ignoreCase = true)
                    ) {
                        publishStatusDeferred.get()?.complete(false to "$code: $description")
                    }
                }
                "close" -> {
                    failPendingNegotiation("Server closed RTMP session")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing AMF0 command: ${e.message}")
        }
    }

    private fun readAmfValue(buf: ByteBuffer): Any? {
        if (!buf.hasRemaining()) return null
        val type = buf.get().toInt() and 0xFF
        return when (type) {
            0x00 -> if (buf.remaining() >= 8) buf.double else null // Number
            0x01 -> if (buf.hasRemaining()) buf.get().toInt() != 0 else null // Boolean
            0x02 -> { // String
                if (buf.remaining() < 2) return null
                val len = buf.short.toInt() and 0xFFFF
                if (buf.remaining() < len) return null
                val bytes = ByteArray(len)
                buf.get(bytes)
                String(bytes, Charsets.UTF_8)
            }
            0x03 -> { // Object
                val map = HashMap<String, Any?>()
                while (buf.remaining() >= 2) {
                    val keyLen = buf.short.toInt() and 0xFFFF
                    if (keyLen == 0) {
                        if (buf.hasRemaining() && buf.get().toInt() == 0x09) break
                        break
                    }
                    if (buf.remaining() < keyLen) break
                    val keyBytes = ByteArray(keyLen)
                    buf.get(keyBytes)
                    val key = String(keyBytes, Charsets.UTF_8)
                    val value = readAmfValue(buf)
                    map[key] = value
                }
                map
            }
            0x05, 0x06, 0x0D -> null // Null / Undefined / Unsupported
            0x08 -> { // ECMA array
                if (buf.remaining() >= 4) buf.int
                val map = HashMap<String, Any?>()
                while (buf.remaining() >= 2) {
                    val keyLen = buf.short.toInt() and 0xFFFF
                    if (keyLen == 0) {
                        if (buf.hasRemaining() && buf.get().toInt() == 0x09) break
                        break
                    }
                    if (buf.remaining() < keyLen) break
                    val keyBytes = ByteArray(keyLen)
                    buf.get(keyBytes)
                    val key = String(keyBytes, Charsets.UTF_8)
                    val value = readAmfValue(buf)
                    map[key] = value
                }
                map
            }
            0x0A -> { // Strict array
                if (buf.remaining() < 4) return null
                val count = buf.int.coerceIn(0, 1024)
                val list = ArrayList<Any?>(count)
                for (i in 0 until count) {
                    if (!buf.hasRemaining()) break
                    list.add(readAmfValue(buf))
                }
                list
            }
            0x0B -> { // Date (8-byte double + 2-byte timezone)
                if (buf.remaining() >= 10) {
                    val d = buf.double
                    buf.short
                    d
                } else null
            }
            0x0C -> { // Long String
                if (buf.remaining() < 4) return null
                val len = buf.int
                if (len < 0 || buf.remaining() < len) return null
                val bytes = ByteArray(len)
                buf.get(bytes)
                String(bytes, Charsets.UTF_8)
            }
            else -> null
        }
    }

    // ---------------------------------------------------------------------------------------------
    // AMF0 Serialization Helpers
    // ---------------------------------------------------------------------------------------------

    private fun writeAmfString(out: OutputStream, value: String) {
        out.write(0x02)
        val bytes = value.toByteArray(Charsets.UTF_8)
        out.write((bytes.size ushr 8) and 0xFF)
        out.write(bytes.size and 0xFF)
        out.write(bytes)
    }

    private fun writeAmfNumber(out: OutputStream, value: Double) {
        out.write(0x00)
        val buf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN)
        buf.putDouble(value)
        out.write(buf.array())
    }

    private fun writeAmfProperty(out: OutputStream, key: String, value: Any) {
        val keyBytes = key.toByteArray(Charsets.UTF_8)
        out.write((keyBytes.size ushr 8) and 0xFF)
        out.write(keyBytes.size and 0xFF)
        out.write(keyBytes)

        when (value) {
            is String -> writeAmfString(out, value)
            is Number -> writeAmfNumber(out, value.toDouble())
            is Boolean -> {
                out.write(0x01)
                out.write(if (value) 1 else 0)
            }
        }
    }

    private data class ParsedUri(val scheme: String, val host: String, val port: Int, val app: String)

    private fun parseRtmpUri(uriStr: String): ParsedUri {
        val clean = uriStr.trim().replace("\n", "").replace("\r", "").removeSuffix("/")
        val scheme = if (clean.startsWith("rtmps://", ignoreCase = true)) "rtmps" else "rtmp"
        val withoutScheme = clean.substringAfter("://")
        val hostPort = withoutScheme.substringBefore("/")
        val app = withoutScheme.substringAfter("/", "live").ifEmpty { "live" }
        val host = hostPort.substringBefore(":")
        val port = hostPort.substringAfter(":", "-1").toIntOrNull() ?: -1
        return ParsedUri(scheme, host, port, app)
    }
}
