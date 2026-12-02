package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.AdaptiveStreamController
import com.example.data.CommonMasterClock
import com.example.data.MediaPacket
import com.example.data.RealMediaPipeline
import com.example.data.RtmpAvInterleaverQueue
import com.example.data.RtmpMultiStreamer
import com.example.data.RtmpStreamerEngine
import com.example.model.StreamDestination
import com.example.model.StreamPlatform
import com.example.viewmodel.ObsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveStreamPipelineSyncTest {

    @Test
    fun `common master clock normalizes both absolute and zero-rebased HAL timestamps and measures drift`() {
        var fakeNowNs = 1_000_000_000_000L // 1,000,000 ms
        val clock = CommonMasterClock(nanoTimeProvider = { fakeNowNs })
        clock.start(fakeNowNs)

        val (vRel0, eglPts0) = clock.nextVideoFrameTimestamps(fakeNowNs)
        assertEquals(0L, vRel0)
        assertEquals(fakeNowNs, eglPts0)

        // Video HAL preserves absolute nanoTime/1000 PTS, whereas Audio HAL rebases first buffer to 0 us
        val vOut0 = clock.normalizeVideoOutputPtsMs(driverPtsUs = (fakeNowNs / 1000L), submittedRelUs = vRel0)
        val aOut0 = clock.normalizeAudioOutputPtsMs(driverPtsUs = 0L, submittedRelUs = 0L)
        assertEquals(0L, vOut0)
        assertEquals(0L, aOut0)
        assertEquals(0L, clock.currentAvSyncDriftMs())

        // Advance 333 ms for video, 300 ms for audio -> +33 ms drift
        fakeNowNs += 333_000_000L
        val (vRel1, _) = clock.nextVideoFrameTimestamps(fakeNowNs)
        val vOut1 = clock.normalizeVideoOutputPtsMs(driverPtsUs = (fakeNowNs / 1000L), submittedRelUs = vRel1)
        val aOut1 = clock.normalizeAudioOutputPtsMs(driverPtsUs = 300_000L, submittedRelUs = 300_000L)

        assertEquals(333L, vOut1)
        assertEquals(300L, aOut1)
        assertEquals(33L, clock.currentAvSyncDriftMs())
    }

    @Test
    fun `interleaver gates pre-keyframe p-frames, aligns reconnect audio, and orders packets monotonically`() {
        val queue = RtmpAvInterleaverQueue(maxVideoPackets = 60, maxAudioPackets = 120, maxInterleaveHoldMs = 35L)

        // Before first keyframe: P-frames must be dropped & requestKeyframe signaled
        val staleP = queue.enqueueVideo(byteArrayOf(0x00, 0x00, 0x00, 0x02, 0x41, 0x9A.toByte()), isKeyFrame = false, ptsMs = 950L)
        assertEquals(1, staleP.droppedCount)
        assertTrue(staleP.requestKeyframe)
        assertTrue(queue.isAwaitingKeyframe())

        // Old audio from before keyframe - 40ms should be trimmed once IDR arrives
        queue.enqueueAudio(byteArrayOf(0x21, 0x01), ptsMs = 800L)
        queue.enqueueAudio(byteArrayOf(0x21, 0x02), ptsMs = 980L)

        // IDR arrives at 1000ms -> releases gate, trims 800ms audio, anchors base at min(1000, 980) = 980ms
        val idr = queue.enqueueVideo(byteArrayOf(0x00, 0x00, 0x00, 0x02, 0x65, 0x88.toByte()), isKeyFrame = true, ptsMs = 1000L)
        assertEquals(0, idr.droppedCount)
        assertFalse(queue.isAwaitingKeyframe())

        // More interleaved packets
        queue.enqueueAudio(byteArrayOf(0x21, 0x03), ptsMs = 1001L)
        queue.enqueueVideo(byteArrayOf(0x00, 0x00, 0x00, 0x02, 0x41, 0x01), isKeyFrame = false, ptsMs = 1033L)
        queue.enqueueAudio(byteArrayOf(0x21, 0x04), ptsMs = 1022L)

        val emitted = mutableListOf<Pair<String, Int>>()
        while (true) {
            val next = queue.pollNextMuxed(nowWallMs = 5000L, videoActive = true) ?: break
            val tag = when (next.first) {
                is MediaPacket.Video -> "V"
                is MediaPacket.Audio -> "A"
            }
            emitted.add(tag to next.second)
        }

        // 800ms audio was trimmed -> expect A(980->0), V(1000->20), A(1001->21), A(1022->42), V(1033->53)
        assertEquals(listOf("A" to 0, "V" to 20, "A" to 21, "A" to 42, "V" to 53), emitted)
        for (i in 1 until emitted.size) {
            assertTrue("Timestamps must be strictly non-decreasing", emitted[i].second >= emitted[i - 1].second)
        }

        // Reconnect reset rebases cleanly to 0 again and re-arms keyframe gate
        queue.resetForNewSession()
        assertTrue(queue.isAwaitingKeyframe())
        val postReconnectP = queue.enqueueVideo(byteArrayOf(0x41), isKeyFrame = false, ptsMs = 5000L)
        assertTrue(postReconnectP.requestKeyframe)
        queue.enqueueVideo(byteArrayOf(0x65), isKeyFrame = true, ptsMs = 5033L)
        val firstPost = queue.pollNextMuxed(nowWallMs = 6000L, videoActive = true)!!
        assertEquals(0, firstPost.second)
    }

    @Test
    fun `interleaver overflow drops complete oldest GOP and preserves audio stream`() {
        val queue = RtmpAvInterleaverQueue(maxVideoPackets = 6, maxAudioPackets = 50)

        // GOP 1: keyframe + 3 P-frames (4 packets)
        queue.enqueueVideo(byteArrayOf(0x65, 1), isKeyFrame = true, ptsMs = 0L)
        queue.enqueueVideo(byteArrayOf(0x41, 2), isKeyFrame = false, ptsMs = 33L)
        queue.enqueueVideo(byteArrayOf(0x41, 3), isKeyFrame = false, ptsMs = 66L)
        queue.enqueueVideo(byteArrayOf(0x41, 4), isKeyFrame = false, ptsMs = 100L)
        // GOP 2 starts at idx 4: keyframe + P-frame (queue size reaches 6)
        queue.enqueueVideo(byteArrayOf(0x65, 5), isKeyFrame = true, ptsMs = 133L)
        queue.enqueueVideo(byteArrayOf(0x41, 6), isKeyFrame = false, ptsMs = 166L)
        // Continuous audio
        queue.enqueueAudio(byteArrayOf(0x10), ptsMs = 10L)
        queue.enqueueAudio(byteArrayOf(0x11), ptsMs = 140L)

        // 7th video packet overflows maxVideoPackets=6 -> should drop complete GOP 1 (4 packets)
        val overflowOutcome = queue.enqueueVideo(byteArrayOf(0x41, 7), isKeyFrame = false, ptsMs = 200L)
        assertEquals(4, overflowOutcome.droppedCount)
        assertEquals(3, queue.videoQueueSize())
        assertEquals(2, queue.audioQueueSize()) // Audio completely preserved!

        // Head of remaining video queue must be GOP 2's IDR keyframe (pts=133)
        val firstAfterOverflow = generateSequence { queue.pollNextMuxed(nowWallMs = 5000L, videoActive = true) }
            .map { it.first }
            .first { it is MediaPacket.Video } as MediaPacket.Video
        assertTrue(firstAfterOverflow.isKeyFrame)
        assertEquals(133L, firstAfterOverflow.ptsMs)
    }

    @Test
    fun `adaptive stream controller throttles bitrate and fps under congestion and recovers cleanly`() {
        val abr = AdaptiveStreamController(configuredBitrateKbps = 2000, configuredFps = 30)

        val d1 = abr.evaluate(maxVideoQueueDepth = 50, maxWriteLatencyMs = 500L, recentDrops = 10)
        assertTrue(d1.changed)
        assertTrue(d1.bitrateKbps < 2000)
        assertTrue(d1.fps < 30)

        // Recovery requires 5 consecutive healthy ticks
        var recoveredFps = false
        var recoveredBitrate = false
        repeat(18) {
            val d = abr.evaluate(maxVideoQueueDepth = 0, maxWriteLatencyMs = 10L, recentDrops = 0)
            if (d.fps == 30) recoveredFps = true
            if (d.bitrateKbps > d1.bitrateKbps) recoveredBitrate = true
        }
        assertTrue("FPS should recover under healthy network", recoveredFps)
        assertTrue("Bitrate should ramp back up under healthy network", recoveredBitrate)
    }

    @Test
    fun `negative audio-before-video delta clamps safely without wall-clock timestamp jump`() {
        val engine = RtmpStreamerEngine()
        engine.rebaseTimelineForSession()
        val lastTs = AtomicInteger(0)

        assertEquals(0, engine.computeMonotonicTimestampMs(10_000L, lastTs))
        // Small audio packet earlier than video origin (-15ms) stays at 0 instead of jumping
        val audioBefore = engine.computeMonotonicTimestampMs(9_985L, lastTs)
        assertEquals(0, audioBefore)
    }

    @Test
    fun `rtmp multi-streamer interleaves a-v monotonically and recovers from mid-stream disconnect cleanly`() {
        val server = ServerSocket(0)
        val port = server.localPort

        data class RxMediaTag(val session: Int, val isVideo: Boolean, val isSeqHeader: Boolean, val isKeyframe: Boolean, val tsMs: Int)

        val receivedTags = Collections.synchronizedList(mutableListOf<RxMediaTag>())
        val session0MediaReady = CountDownLatch(12)
        val session1Recovered = CountDownLatch(8)
        val dropSession0Now = AtomicBoolean(false)

        val serverThread = thread(start = true) {
            for (sessionIdx in 0..1) {
                runCatching {
                    server.accept().use { client ->
                        client.soTimeout = 8000
                        val input = client.getInputStream()
                        val output = client.getOutputStream()

                        assertEquals(3, input.read())
                        val c1 = ByteArray(1536)
                        readFully(input, c1)
                        output.write(3)
                        output.write(ByteArray(1536) { 0x33 })
                        output.write(c1)
                        output.flush()
                        readFully(input, ByteArray(1536))

                        var chunkSize = 128
                        val payloads = HashMap<Int, ByteArrayOutputStream>()
                        val meta = HashMap<Int, IntArray>() // [len, type, sid, ts]

                        while (true) {
                            val b0 = input.read()
                            if (b0 == -1) break
                            val fmt = (b0 ushr 6) and 0x03
                            val csid = b0 and 0x3F
                            val m = meta.getOrPut(csid) { IntArray(4) }
                            when (fmt) {
                                0 -> {
                                    val h = ByteArray(11)
                                    readFully(input, h)
                                    m[3] = ((h[0].toInt() and 0xFF) shl 16) or ((h[1].toInt() and 0xFF) shl 8) or (h[2].toInt() and 0xFF)
                                    m[0] = ((h[3].toInt() and 0xFF) shl 16) or ((h[4].toInt() and 0xFF) shl 8) or (h[5].toInt() and 0xFF)
                                    m[1] = h[6].toInt() and 0xFF
                                    m[2] = (h[7].toInt() and 0xFF) or ((h[8].toInt() and 0xFF) shl 8)
                                    if (m[3] == 0xFFFFFF) {
                                        val ext = ByteArray(4)
                                        readFully(input, ext)
                                        m[3] = ByteBuffer.wrap(ext).order(ByteOrder.BIG_ENDIAN).int
                                    }
                                    payloads.getOrPut(csid) { ByteArrayOutputStream() }.reset()
                                }
                                1 -> {
                                    val h = ByteArray(7)
                                    readFully(input, h)
                                    val delta = ((h[0].toInt() and 0xFF) shl 16) or ((h[1].toInt() and 0xFF) shl 8) or (h[2].toInt() and 0xFF)
                                    m[3] += delta
                                    m[0] = ((h[3].toInt() and 0xFF) shl 16) or ((h[4].toInt() and 0xFF) shl 8) or (h[5].toInt() and 0xFF)
                                    m[1] = h[6].toInt() and 0xFF
                                    payloads.getOrPut(csid) { ByteArrayOutputStream() }.reset()
                                }
                                2 -> {
                                    val h = ByteArray(3)
                                    readFully(input, h)
                                    m[3] += ((h[0].toInt() and 0xFF) shl 16) or ((h[1].toInt() and 0xFF) shl 8) or (h[2].toInt() and 0xFF)
                                }
                            }
                            val buf = payloads.getOrPut(csid) { ByteArrayOutputStream() }
                            val toRead = minOf(chunkSize, m[0] - buf.size())
                            if (toRead > 0) {
                                val chunk = ByteArray(toRead)
                                readFully(input, chunk)
                                buf.write(chunk)
                            }
                            if (buf.size() >= m[0]) {
                                val full = buf.toByteArray()
                                buf.reset()
                                when (m[1]) {
                                    0x01 -> chunkSize = ByteBuffer.wrap(full).order(ByteOrder.BIG_ENDIAN).int
                                    0x14 -> {
                                        val cmd = parseAmfCmdName(full)
                                        val txId = parseAmfTxId(full)
                                        when (cmd) {
                                            "connect" -> {
                                                sendServerChunk(output, 2, 0x01, 0, ByteBuffer.allocate(4).putInt(4096).array())
                                                sendServerChunk(output, 3, 0x14, 0, buildAmfResult(1.0, null))
                                                output.flush()
                                            }
                                            "createStream" -> {
                                                sendServerChunk(output, 3, 0x14, 0, buildAmfResult(txId, 5.0))
                                                output.flush()
                                            }
                                            "publish" -> {
                                                sendServerChunk(output, 4, 0x14, 5, buildPublishStartOnStatus())
                                                output.flush()
                                            }
                                        }
                                    }
                                    0x09 -> {
                                        val isSeq = full.size >= 2 && full[1].toInt() == 0x00
                                        val isKey = full.isNotEmpty() && ((full[0].toInt() and 0xF0) == 0x10)
                                        receivedTags.add(RxMediaTag(sessionIdx, true, isSeq, isKey, m[3]))
                                        if (!isSeq) {
                                            if (sessionIdx == 0) session0MediaReady.countDown() else session1Recovered.countDown()
                                        }
                                    }
                                    0x08 -> {
                                        val isSeq = full.size >= 2 && full[1].toInt() == 0x00
                                        receivedTags.add(RxMediaTag(sessionIdx, false, isSeq, false, m[3]))
                                        if (!isSeq) {
                                            if (sessionIdx == 0) session0MediaReady.countDown() else session1Recovered.countDown()
                                        }
                                    }
                                }
                            }
                            if (sessionIdx == 0 && dropSession0Now.get()) {
                                // Simulate sudden TCP drop mid-broadcast!
                                break
                            }
                        }
                    }
                }
            }
        }

        val app = ApplicationProvider.getApplicationContext<Application>()
        val streamer = RtmpMultiStreamer(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val keyframeRequests = AtomicInteger(0)

        val dest = StreamDestination(
            id = "custom_1",
            platform = StreamPlatform.CUSTOM,
            slotNumber = 1,
            displayName = "Loopback RTMP",
            enabled = true,
            rtmpUrl = "rtmp://127.0.0.1:$port/live",
            streamKey = "sync-test-key"
        )

        streamer.start(
            scope = scope,
            destinations = listOf(dest),
            width = 1280,
            height = 720,
            fps = 30,
            bitrateKbps = 1500,
            allowInRobolectric = true,
            automaticRecovery = true,
            networkReconnect = true,
            requestKeyframe = { keyframeRequests.incrementAndGet() }
        )

        // Wait until worker is live
        val deadline = System.currentTimeMillis() + 5000L
        while (!streamer.overallPhase.value.name.equals("LIVE") && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L)
        }

        val sps = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1F)
        val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        val asc = byteArrayOf(0x11, 0x90.toByte())
        streamer.onVideoConfig(sps, pps)
        streamer.onAudioConfig(asc)

        // Send a stale P-frame first (must be dropped until IDR arrives!), then IDR + interleaved P & AAC
        streamer.onVideoPacket(byteArrayOf(0x00, 0x00, 0x00, 0x02, 0x41, 0x01), isKeyFrame = false, ptsMs = 990L)
        streamer.onVideoPacket(byteArrayOf(0x00, 0x00, 0x00, 0x02, 0x65, 0x88.toByte()), isKeyFrame = true, ptsMs = 1000L)
        for (i in 1..20) {
            val pts = 1000L + i * 33L
            streamer.onAudioPacket(byteArrayOf(0x21, 0x10, i.toByte()), ptsMs = pts - 10L)
            streamer.onVideoPacket(byteArrayOf(0x00, 0x00, 0x00, 0x02, 0x41, i.toByte()), isKeyFrame = false, ptsMs = pts)
        }

        assertTrue("Session 0 should receive interleaved A/V packets", session0MediaReady.await(6, TimeUnit.SECONDS))

        // Simulate abrupt mid-stream network/server drop!
        keyframeRequests.set(0)
        dropSession0Now.set(true)
        // Keep feeding frames during drop & reconnect; emit IDR when streamer requests keyframe or on 20-frame GOP cadence
        val reconDeadline = System.currentTimeMillis() + 8000L
        var tick = 0
        while (session1Recovered.count > 0 && System.currentTimeMillis() < reconDeadline) {
            val pts = 2000L + tick * 33L
            streamer.onAudioPacket(byteArrayOf(0x21, 0x10, (tick and 0x7F).toByte()), ptsMs = pts)
            val emitIdr = keyframeRequests.getAndSet(0) > 0 || (tick > 0 && tick % 20 == 0)
            streamer.onVideoPacket(
                byteArrayOf(0x00, 0x00, 0x00, 0x02, if (emitIdr) 0x65 else 0x41, (tick and 0x7F).toByte()),
                isKeyFrame = emitIdr,
                ptsMs = pts
            )
            tick++
            Thread.sleep(25L)
        }

        assertTrue("Session 1 should reconnect and resume A/V delivery", session1Recovered.await(6, TimeUnit.SECONDS))

        val s0Tags = receivedTags.filter { it.session == 0 }
        val s1Tags = receivedTags.filter { it.session == 1 }

        // Session 0 assertions: sequence headers arrived, first video media frame is IDR, timestamps monotonic
        assertTrue(s0Tags.any { it.isVideo && it.isSeqHeader })
        assertTrue(s0Tags.any { !it.isVideo && it.isSeqHeader })
        val s0VideoMedia = s0Tags.filter { it.isVideo && !it.isSeqHeader }
        assertTrue("First video frame in session 0 must be IDR keyframe", s0VideoMedia.first().isKeyframe)
        val s0Media = s0Tags.filter { !it.isSeqHeader }
        for (i in 1 until s0Media.size) {
            assertTrue("Session 0 muxed A/V timestamps must never go backwards", s0Media[i].tsMs >= s0Media[i - 1].tsMs)
        }

        // Session 1 assertions (post-reconnect): fresh headers, first video is IDR, rebased near 0 (no 2000ms+ jump!)
        assertTrue(s1Tags.any { it.isVideo && it.isSeqHeader })
        assertTrue(s1Tags.any { !it.isVideo && it.isSeqHeader })
        val s1VideoMedia = s1Tags.filter { it.isVideo && !it.isSeqHeader }
        assertTrue("First video frame after reconnect must be IDR keyframe", s1VideoMedia.first().isKeyframe)
        val s1Media = s1Tags.filter { !it.isSeqHeader }
        assertTrue("Post-reconnect timeline must rebase near 0 (was ${s1Media.first().tsMs})", s1Media.first().tsMs <= 100)
        for (i in 1 until s1Media.size) {
            assertTrue("Session 1 muxed A/V timestamps must never go backwards", s1Media[i].tsMs >= s1Media[i - 1].tsMs)
        }

        val netDiag = streamer.getNetworkDiagnostics()
        assertTrue("Reconnect count should track >= 1 reconnect", netDiag.reconnectCount >= 1)
        assertTrue("Sync drift metric must remain bounded", abs(netDiag.avSyncDriftMs) < 500L)

        streamer.stopAll()
        scope.cancel()
        server.close()
        serverThread.join(2000)
    }

    @Test
    fun `pipeline diagnostics and viewmodel stats reflect real adaptive targets cleanly`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pipeline = RealMediaPipeline(app)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        assertTrue(pipeline.start(scope = scope, width = 1280, height = 720, fps = 30, bitrateKbps = 1500))
        pipeline.updateAdaptiveEncoding(newBitrateKbps = 1100, newFps = 25)
        val diag = pipeline.getDiagnostics()
        assertEquals(1100, diag.activeBitrateKbps)
        assertEquals(1500, diag.targetBitrateKbps)
        assertEquals(25, diag.targetFps)
        pipeline.stop()
        scope.cancel()

        val vm = ObsViewModel(app)
        val stats = vm.uiState.value.stats
        assertEquals(1500, stats.targetBitrateKbps)
        assertEquals(30, stats.targetFps)
        assertEquals(0, stats.reconnectCount)
        assertEquals(0, stats.audioBufferUnderruns)
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n == -1) throw IllegalStateException("Unexpected EOF")
            off += n
        }
    }

    private fun parseAmfCmdName(data: ByteArray): String {
        val len = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
        return String(data, 3, len, Charsets.UTF_8)
    }

    private fun parseAmfTxId(data: ByteArray): Double {
        val len = ((data[1].toInt() and 0xFF) shl 8) or (data[2].toInt() and 0xFF)
        val numOffset = 3 + len + 1
        return ByteBuffer.wrap(data, numOffset, 8).order(ByteOrder.BIG_ENDIAN).double
    }

    private fun sendServerChunk(out: OutputStream, csid: Int, typeId: Int, streamId: Int, data: ByteArray) {
        val header = ByteArray(12)
        header[0] = (csid and 0x3F).toByte()
        header[4] = ((data.size ushr 16) and 0xFF).toByte()
        header[5] = ((data.size ushr 8) and 0xFF).toByte()
        header[6] = (data.size and 0xFF).toByte()
        header[7] = typeId.toByte()
        header[8] = (streamId and 0xFF).toByte()
        header[9] = ((streamId ushr 8) and 0xFF).toByte()
        header[10] = ((streamId ushr 16) and 0xFF).toByte()
        header[11] = ((streamId ushr 24) and 0xFF).toByte()
        out.write(header)
        out.write(data)
    }

    private fun buildAmfResult(txId: Double, arg3Number: Double?): ByteArray {
        val baos = ByteArrayOutputStream()
        writeAmfString(baos, "_result")
        writeAmfNumber(baos, txId)
        baos.write(0x05)
        if (arg3Number != null) writeAmfNumber(baos, arg3Number) else baos.write(0x05)
        return baos.toByteArray()
    }

    private fun buildPublishStartOnStatus(): ByteArray {
        val baos = ByteArrayOutputStream()
        writeAmfString(baos, "onStatus")
        writeAmfNumber(baos, 0.0)
        baos.write(0x05)
        baos.write(0x03)
        writeProp(baos, "code", "NetStream.Publish.Start")
        writeProp(baos, "description", "Publishing started")
        baos.write(byteArrayOf(0x00, 0x00, 0x09))
        return baos.toByteArray()
    }

    private fun writeAmfString(out: OutputStream, s: String) {
        out.write(0x02)
        val b = s.toByteArray(Charsets.UTF_8)
        out.write((b.size ushr 8) and 0xFF)
        out.write(b.size and 0xFF)
        out.write(b)
    }

    private fun writeAmfNumber(out: OutputStream, d: Double) {
        out.write(0x00)
        out.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putDouble(d).array())
    }

    private fun writeProp(out: OutputStream, k: String, v: String) {
        val kb = k.toByteArray(Charsets.UTF_8)
        out.write((kb.size ushr 8) and 0xFF)
        out.write(kb.size and 0xFF)
        out.write(kb)
        writeAmfString(out, v)
    }
}
