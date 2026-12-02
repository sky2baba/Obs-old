package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.example.model.LinkExtractionMethod
import com.example.model.LinkSourceRuntimeStatus
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Streams HTTP MJPEG / multipart IP-camera feeds directly into a hardware-backed Surface
 * (SurfaceTexture owned by GlStreamCompositor or TextureView) with automatic infinite reconnect
 * and a 5-second frozen-frame watchdog.
 */
class MjpegStreamDecoder(
    private val sourceId: String,
    private val url: String,
    private val headers: Map<String, String> = emptyMap(),
    private val onStatusUpdate: (LinkSourceRuntimeStatus) -> Unit
) {
    companion object {
        private const val TAG = "MjpegStreamDecoder"
        private const val FROZEN_TIMEOUT_MS = 5000L
        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }

    private val running = AtomicBoolean(false)
    private val targetSurface = AtomicReference<Surface?>(null)
    private var workerThread: Thread? = null

    @Volatile private var lastFrameAtMs = 0L
    @Volatile private var lastWidth = 0
    @Volatile private var lastHeight = 0
    @Volatile private var currentFps = 0

    fun setSurface(surface: Surface?) {
        targetSurface.set(surface)
    }

    fun start() {
        if (running.getAndSet(true)) return
        lastFrameAtMs = SystemClock.elapsedRealtime()
        workerThread = Thread({ runLoop() }, "MjpegDecoder-$sourceId").apply {
            isDaemon = true
            start()
        }
    }

    fun checkWatchdog(nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        if (!running.get()) return
        if (lastFrameAtMs > 0L && nowElapsedMs - lastFrameAtMs > FROZEN_TIMEOUT_MS) {
            onStatusUpdate(
                LinkSourceRuntimeStatus(
                    sourceId = sourceId,
                    extractionMethod = LinkExtractionMethod.DIRECT,
                    effectiveUrl = url,
                    width = lastWidth,
                    height = lastHeight,
                    fps = 0,
                    isReady = false,
                    isReconnecting = true,
                    isFrozen = true,
                    statusMessage = "Please wait"
                )
            )
        }
    }

    fun stop() {
        running.set(false)
        workerThread?.interrupt()
        runCatching { workerThread?.join(300) }
        workerThread = null
    }

    private fun runLoop() {
        var attempt = 0
        var reusableBitmap: Bitmap? = null
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)

        while (running.get() && !Thread.currentThread().isInterrupted) {
            try {
                onStatusUpdate(
                    LinkSourceRuntimeStatus(
                        sourceId = sourceId,
                        extractionMethod = LinkExtractionMethod.DIRECT,
                        effectiveUrl = url,
                        width = lastWidth,
                        height = lastHeight,
                        fps = currentFps,
                        isBuffering = attempt == 0,
                        isReconnecting = attempt > 0,
                        statusMessage = if (attempt > 0) "Please wait" else "Connecting..."
                    )
                )

                val reqBuilder = Request.Builder().url(url)
                headers.forEach { (k, v) -> reqBuilder.header(k, v) }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw IllegalStateException("Empty MJPEG body")
                    val contentType = resp.header("Content-Type").orEmpty()
                    val isSingleJpeg = contentType.contains("image/jpeg", ignoreCase = true) &&
                        !contentType.contains("multipart", ignoreCase = true)

                    if (isSingleJpeg) {
                        val bytes = body.bytes()
                        reusableBitmap = decodeAndRender(bytes, reusableBitmap, paint)
                        attempt = 0
                        Thread.sleep(250L) // Poll snapshot camera at ~4fps cleanly
                    } else {
                        streamMultipartJpegs(body.byteStream()) { jpegBytes ->
                            reusableBitmap = decodeAndRender(jpegBytes, reusableBitmap, paint)
                            attempt = 0
                        }
                    }
                }
            } catch (_: InterruptedException) {
                break
            } catch (e: Exception) {
                Log.w(TAG, "MJPEG stream error ($url): ${e.message}")
                attempt = (attempt + 1).coerceAtMost(8)
                onStatusUpdate(
                    LinkSourceRuntimeStatus(
                        sourceId = sourceId,
                        extractionMethod = LinkExtractionMethod.DIRECT,
                        effectiveUrl = url,
                        width = lastWidth,
                        height = lastHeight,
                        fps = 0,
                        isReady = false,
                        isReconnecting = true,
                        statusMessage = "Please wait",
                        errorMessage = e.message
                    )
                )
                val delayMs = minOf(8000L, 1000L * attempt)
                runCatching { Thread.sleep(delayMs) }
            }
        }
        reusableBitmap?.recycle()
    }

    private fun streamMultipartJpegs(input: InputStream, onFrame: (ByteArray) -> Unit) {
        val frameBuffer = ByteArrayOutputStream(65536)
        val chunk = ByteArray(8192)
        var inJpeg = false
        var prevByte = -1

        while (running.get() && !Thread.currentThread().isInterrupted) {
            val read = input.read(chunk)
            if (read <= 0) break
            for (i in 0 until read) {
                val b = chunk[i].toInt() and 0xFF
                if (!inJpeg) {
                    if (prevByte == 0xFF && b == 0xD8) {
                        frameBuffer.reset()
                        frameBuffer.write(0xFF)
                        frameBuffer.write(0xD8)
                        inJpeg = true
                    }
                } else {
                    frameBuffer.write(b)
                    if (prevByte == 0xFF && b == 0xD9) {
                        inJpeg = false
                        val jpeg = frameBuffer.toByteArray()
                        if (jpeg.size > 128) {
                            onFrame(jpeg)
                        }
                    } else if (frameBuffer.size() > 4 * 1024 * 1024) {
                        inJpeg = false
                        frameBuffer.reset()
                    }
                }
                prevByte = b
            }
        }
    }

    private var frameCounter = 0
    private var fpsWindowStartMs = SystemClock.elapsedRealtime()

    private fun decodeAndRender(
        jpegBytes: ByteArray,
        previousBitmap: Bitmap?,
        paint: Paint
    ): Bitmap? {
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            if (previousBitmap != null && !previousBitmap.isRecycled) {
                inBitmap = previousBitmap
            }
        }
        val bmp = runCatching {
            BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size, opts)
        }.getOrElse {
            previousBitmap?.recycle()
            runCatching { BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) }.getOrNull()
        } ?: return previousBitmap

        lastWidth = bmp.width
        lastHeight = bmp.height
        val now = SystemClock.elapsedRealtime()
        lastFrameAtMs = now
        frameCounter++
        val elapsed = now - fpsWindowStartMs
        if (elapsed >= 1000L) {
            currentFps = ((frameCounter * 1000L) / elapsed).toInt().coerceAtLeast(1)
            frameCounter = 0
            fpsWindowStartMs = now
        }

        val surf = targetSurface.get()
        if (surf != null && surf.isValid) {
            runCatching {
                val canvas: Canvas = surf.lockHardwareCanvas()
                try {
                    canvas.drawColor(Color.BLACK)
                    canvas.drawBitmap(
                        bmp,
                        null,
                        Rect(0, 0, canvas.width, canvas.height),
                        paint
                    )
                } finally {
                    surf.unlockCanvasAndPost(canvas)
                }
            }
        }

        onStatusUpdate(
            LinkSourceRuntimeStatus(
                sourceId = sourceId,
                extractionMethod = LinkExtractionMethod.DIRECT,
                effectiveUrl = url,
                width = bmp.width,
                height = bmp.height,
                fps = currentFps.coerceAtLeast(1),
                isReady = true,
                isBuffering = false,
                isReconnecting = false,
                isFrozen = false
            )
        )
        return bmp
    }
}
