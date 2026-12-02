package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.RealMediaPipeline
import com.example.data.RtmpStreamerEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RtmpProtocolTest {

    @Test
    fun `extractSpsAndPpsFromBuffer splits combined csd-0 Annex-B SPS and PPS cleanly`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pipeline = RealMediaPipeline(app)

        val expectedSps = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1F, 0xDA.toByte(), 0x01, 0x40, 0x16, 0xEC.toByte())
        val expectedPps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())

        val combinedCsd0 = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x00, 0x00, 0x00, 0x01))
            write(expectedSps)
            write(byteArrayOf(0x00, 0x00, 0x00, 0x01))
            write(expectedPps)
        }.toByteArray()

        pipeline.extractSpsAndPpsFromBuffer(combinedCsd0)

        assertNotNull(pipeline.cachedSps)
        assertNotNull(pipeline.cachedPps)
        assertArrayEquals(expectedSps, pipeline.cachedSps)
        assertArrayEquals(expectedPps, pipeline.cachedPps)
    }

    @Test
    fun `rtmp engine completes handshake, 128-byte chunked connect, setChunkSize, createStream, publish, and streams media`() {
        val server = ServerSocket(0)
        val port = server.localPort
        val serverErrors = mutableListOf<Throwable>()
        val receivedCommands = mutableListOf<String>()
        val receivedAvcHeader = CountDownLatch(1)
        val receivedAacHeader = CountDownLatch(1)
        val receivedVideoFrame = CountDownLatch(1)
        val receivedAudioFrame = CountDownLatch(1)
        var firstConnectChunkSizeMax = 0

        val serverThread = thread(start = true) {
            try {
                server.accept().use { client ->
                    client.soTimeout = 10000
                    val input = client.getInputStream()
                    val output = client.getOutputStream()

                    // 1. Handshake: read C0 + C1
                    val c0 = input.read()
                    assertEquals(3, c0)
                    val c1 = ByteArray(1536)
                    readFully(input, c1)

                    // Write S0 + S1 + S2
                    output.write(3)
                    val s1 = ByteArray(1536) { 0x11 }
                    output.write(s1)
                    output.write(c1)
                    output.flush()

                    // Read C2
                    val c2 = ByteArray(1536)
                    readFully(input, c2)

                    // 2. Read RTMP chunks from client (must start at 128-byte chunk size!)
                    var clientChunkSize = 128
                    val channelPayloads = HashMap<Int, ByteArrayOutputStream>()
                    val channelMeta = HashMap<Int, IntArray>() // [len, type, sid]

                    while (!Thread.currentThread().isInterrupted) {
                        val b0 = input.read()
                        if (b0 == -1) break
                        val fmt = (b0 ushr 6) and 0x03
                        val csid = b0 and 0x3F
                        val meta = channelMeta.getOrPut(csid) { IntArray(3) }
                        when (fmt) {
                            0 -> {
                                val h = ByteArray(11)
                                readFully(input, h)
                                meta[0] = ((h[3].toInt() and 0xFF) shl 16) or ((h[4].toInt() and 0xFF) shl 8) or (h[5].toInt() and 0xFF)
                                meta[1] = h[6].toInt() and 0xFF
                                meta[2] = (h[7].toInt() and 0xFF) or ((h[8].toInt() and 0xFF) shl 8) or ((h[9].toInt() and 0xFF) shl 16) or ((h[10].toInt() and 0xFF) shl 24)
                                channelPayloads.getOrPut(csid) { ByteArrayOutputStream() }.reset()
                            }
                            1 -> {
                                val h = ByteArray(7)
                                readFully(input, h)
                                meta[0] = ((h[3].toInt() and 0xFF) shl 16) or ((h[4].toInt() and 0xFF) shl 8) or (h[5].toInt() and 0xFF)
                                meta[1] = h[6].toInt() and 0xFF
                                channelPayloads.getOrPut(csid) { ByteArrayOutputStream() }.reset()
                            }
                            2 -> {
                                val h = ByteArray(3)
                                readFully(input, h)
                            }
                            3 -> Unit
                        }

                        val buf = channelPayloads.getOrPut(csid) { ByteArrayOutputStream() }
                        val remaining = meta[0] - buf.size()
                        val toRead = minOf(clientChunkSize, remaining)
                        if (csid == 3 && meta[1] == 0x14 && buf.size() == 0) {
                            firstConnectChunkSizeMax = maxOf(firstConnectChunkSizeMax, toRead)
                        }
                        if (toRead > 0) {
                            val chunk = ByteArray(toRead)
                            readFully(input, chunk)
                            buf.write(chunk)
                        }

                        if (buf.size() >= meta[0]) {
                            val full = buf.toByteArray()
                            buf.reset()
                            when (meta[1]) {
                                0x01 -> {
                                    clientChunkSize = ByteBuffer.wrap(full).order(ByteOrder.BIG_ENDIAN).int
                                }
                                0x14 -> {
                                    val cmd = parseAmfCmdName(full)
                                    val txId = parseAmfTxId(full)
                                    receivedCommands.add("$cmd:$txId")
                                    when (cmd) {
                                        "connect" -> {
                                            // Send WindowAckSize + SetChunkSize(4096) + _result(1)
                                            sendServerChunk(output, 2, 0x05, 0, ByteBuffer.allocate(4).putInt(2500000).array())
                                            sendServerChunk(output, 2, 0x01, 0, ByteBuffer.allocate(4).putInt(4096).array())
                                            sendServerChunk(output, 3, 0x14, 0, buildAmfResult(1.0, null))
                                            output.flush()
                                        }
                                        "createStream" -> {
                                            sendServerChunk(output, 3, 0x14, 0, buildAmfResult(txId, 7.0))
                                            output.flush()
                                        }
                                        "publish" -> {
                                            sendServerChunk(output, 4, 0x14, 7, buildPublishStartOnStatus())
                                            output.flush()
                                        }
                                    }
                                }
                                0x09 -> {
                                    if (full.size >= 2 && full[1].toInt() == 0x00) {
                                        receivedAvcHeader.countDown()
                                    } else {
                                        receivedVideoFrame.countDown()
                                    }
                                }
                                0x08 -> {
                                    if (full.size >= 2 && full[1].toInt() == 0x00) {
                                        receivedAacHeader.countDown()
                                    } else {
                                        receivedAudioFrame.countDown()
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                serverErrors.add(t)
            }
        }

        val engine = RtmpStreamerEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val liveLatch = CountDownLatch(1)
        val errors = mutableListOf<String>()

        engine.onStateChanged = { state ->
            when (state) {
                is RtmpStreamerEngine.StreamState.Live -> liveLatch.countDown()
                is RtmpStreamerEngine.StreamState.Error -> errors.add("${state.lastStep}: ${state.message}")
                else -> Unit
            }
        }

        engine.startStreaming(
            scope = scope,
            rtmpUrl = "rtmp://127.0.0.1:$port/rtmp/",
            streamKey = "FB-test-stream-key",
            platform = "Facebook Live",
            allowInRobolectric = true
        )

        assertTrue("Stream should go live without errors: $errors", liveLatch.await(8, TimeUnit.SECONDS))
        assertTrue(errors.isEmpty())
        assertTrue(
            "Initial connect must respect 128-byte default chunk size, was $firstConnectChunkSizeMax",
            firstConnectChunkSizeMax in 1..128
        )

        // Send AVC/AAC headers and frames
        engine.sendAvcSequenceHeader(
            byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1F, 0xDA.toByte()),
            byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())
        )
        engine.sendAacSequenceHeader(byteArrayOf(0x12, 0x08))
        engine.sendAvccFrame(byteArrayOf(0x00, 0x00, 0x00, 0x02, 0x65, 0x88.toByte()), isKeyFrame = true, ptsMs = 100L)
        engine.sendAudioFrame(byteArrayOf(0x21, 0x10, 0x04), ptsMs = 100L)

        assertTrue(receivedAvcHeader.await(5, TimeUnit.SECONDS))
        assertTrue(receivedAacHeader.await(5, TimeUnit.SECONDS))
        assertTrue(receivedVideoFrame.await(5, TimeUnit.SECONDS))
        assertTrue(receivedAudioFrame.await(5, TimeUnit.SECONDS))

        assertTrue(receivedCommands.any { it.startsWith("connect:1.0") })
        assertTrue(receivedCommands.any { it.startsWith("releaseStream:2.0") })
        assertTrue(receivedCommands.any { it.startsWith("FCPublish:3.0") })
        assertTrue(receivedCommands.any { it.startsWith("createStream:4.0") })
        assertTrue(receivedCommands.any { it.startsWith("publish:5.0") })

        engine.stopStreaming()
        scope.cancel()
        server.close()
        serverThread.join(2000)
    }

    @Test
    fun `rtmp engine can immediately reconnect after server closes an active live session`() {
        val server = ServerSocket(0)
        val port = server.localPort
        val serverThread = thread(start = true) {
            repeat(2) { attempt ->
                runCatching {
                    server.accept().use { client ->
                        client.soTimeout = 10000
                        val input = client.getInputStream()
                        val output = client.getOutputStream()

                        assertEquals(3, input.read())
                        val c1 = ByteArray(1536)
                        readFully(input, c1)
                        output.write(3)
                        output.write(ByteArray(1536) { 0x22 })
                        output.write(c1)
                        output.flush()
                        readFully(input, ByteArray(1536))

                        var chunkSize = 128
                        val payloads = HashMap<Int, ByteArrayOutputStream>()
                        val meta = HashMap<Int, IntArray>()
                        var published = false
                        while (true) {
                            val b0 = input.read()
                            if (b0 == -1) break
                            val fmt = (b0 ushr 6) and 0x03
                            val csid = b0 and 0x3F
                            val m = meta.getOrPut(csid) { IntArray(3) }
                            when (fmt) {
                                0 -> {
                                    val h = ByteArray(11)
                                    readFully(input, h)
                                    m[0] = ((h[3].toInt() and 0xFF) shl 16) or ((h[4].toInt() and 0xFF) shl 8) or (h[5].toInt() and 0xFF)
                                    m[1] = h[6].toInt() and 0xFF
                                    payloads.getOrPut(csid) { ByteArrayOutputStream() }.reset()
                                }
                                1 -> {
                                    val h = ByteArray(7)
                                    readFully(input, h)
                                    m[0] = ((h[3].toInt() and 0xFF) shl 16) or ((h[4].toInt() and 0xFF) shl 8) or (h[5].toInt() and 0xFF)
                                    m[1] = h[6].toInt() and 0xFF
                                    payloads.getOrPut(csid) { ByteArrayOutputStream() }.reset()
                                }
                                2 -> readFully(input, ByteArray(3))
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
                                if (m[1] == 0x01) {
                                    chunkSize = ByteBuffer.wrap(full).order(ByteOrder.BIG_ENDIAN).int
                                } else if (m[1] == 0x14) {
                                    val cmd = parseAmfCmdName(full)
                                    val txId = parseAmfTxId(full)
                                    when (cmd) {
                                        "connect" -> {
                                            sendServerChunk(output, 3, 0x14, 0, buildAmfResult(1.0, null))
                                            output.flush()
                                        }
                                        "createStream" -> {
                                            sendServerChunk(output, 3, 0x14, 0, buildAmfResult(txId, 2.0))
                                            output.flush()
                                        }
                                        "publish" -> {
                                            sendServerChunk(output, 4, 0x14, 2, buildPublishStartOnStatus())
                                            output.flush()
                                            published = true
                                        }
                                    }
                                } else if (published && attempt == 0 && m[1] == 0x12) {
                                    // Simulate server abruptly dropping connection after metadata on 1st attempt
                                    break
                                }
                            }
                        }
                    }
                }
            }
        }

        val engine = RtmpStreamerEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val firstLive = CountDownLatch(1)
        val firstDisconnected = CountDownLatch(1)
        val secondLive = CountDownLatch(1)
        var liveCount = 0

        engine.onStateChanged = { state ->
            when (state) {
                is RtmpStreamerEngine.StreamState.Live -> {
                    liveCount++
                    if (liveCount == 1) firstLive.countDown()
                    if (liveCount == 2) secondLive.countDown()
                }
                is RtmpStreamerEngine.StreamState.Disconnected -> {
                    firstDisconnected.countDown()
                }
                else -> Unit
            }
        }

        engine.startStreaming(
            scope = scope,
            rtmpUrl = "rtmp://127.0.0.1:$port/rtmp/",
            streamKey = "FB-test-key",
            platform = "Facebook Live",
            allowInRobolectric = true
        )
        assertTrue("First connection should go live", firstLive.await(6, TimeUnit.SECONDS))
        assertTrue("Engine should disconnect cleanly when server drops", firstDisconnected.await(6, TimeUnit.SECONDS))

        // Immediately reconnect a 2nd time without creating a new engine
        engine.startStreaming(
            scope = scope,
            rtmpUrl = "rtmp://127.0.0.1:$port/rtmp/",
            streamKey = "FB-test-key",
            platform = "Facebook Live",
            allowInRobolectric = true
        )
        assertTrue("Second connection should immediately succeed and go live", secondLive.await(6, TimeUnit.SECONDS))

        engine.stopStreaming()
        scope.cancel()
        server.close()
        serverThread.join(2000)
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
        baos.write(0x05) // null
        if (arg3Number != null) {
            writeAmfNumber(baos, arg3Number)
        } else {
            baos.write(0x05)
        }
        return baos.toByteArray()
    }

    private fun buildPublishStartOnStatus(): ByteArray {
        val baos = ByteArrayOutputStream()
        writeAmfString(baos, "onStatus")
        writeAmfNumber(baos, 0.0)
        baos.write(0x05) // null
        baos.write(0x03) // object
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
