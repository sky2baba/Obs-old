package com.example.data

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.example.model.AnimationPreset
import com.example.model.MediaScaleMode
import com.example.model.ObsSource
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Maintains continuous, stream-independent animation playback clocks per source ID so
 * pausing freezes phase cleanly, stopping resets to 0, and RTMP reconnects never reset motion.
 */
object AnimationClockRegistry {
    private data class ClockState(
        var accumulatedSec: Double = 0.0,
        var lastFrameNs: Long = 0L,
        var playing: Boolean = true
    )

    private val clocks = ConcurrentHashMap<String, ClockState>()

    fun advanceAndGetSeconds(
        sourceId: String,
        nowNs: Long,
        speed: Float,
        isPlaying: Boolean,
        loop: Boolean
    ): Float {
        val state = clocks.getOrPut(sourceId) {
            ClockState(accumulatedSec = 0.0, lastFrameNs = nowNs, playing = isPlaying)
        }
        synchronized(state) {
            if (state.lastFrameNs == 0L) {
                state.lastFrameNs = nowNs
            }
            val dtNs = (nowNs - state.lastFrameNs).coerceIn(0L, 120_000_000L)
            state.lastFrameNs = nowNs
            state.playing = isPlaying
            if (isPlaying) {
                val next = state.accumulatedSec + (dtNs / 1_000_000_000.0) * speed.coerceIn(0.1f, 4.0f)
                state.accumulatedSec = if (loop) next else next.coerceAtMost(30.0)
            }
            return state.accumulatedSec.toFloat()
        }
    }

    fun getCurrentSeconds(sourceId: String): Float {
        val state = clocks[sourceId] ?: return 0f
        synchronized(state) {
            return state.accumulatedSec.toFloat()
        }
    }

    fun reset(sourceId: String) {
        clocks[sourceId]?.let { state ->
            synchronized(state) {
                state.accumulatedSec = 0.0
                state.lastFrameNs = 0L
            }
        }
    }
}

/**
 * Native hardware-friendly Android Canvas procedural renderer for all 30 Animation Background presets
 * across 6 categories. Shared identically between the Compose Preview viewport and the GL/MediaCodec
 * live encoder so RTMP output matches the preview frame-for-frame.
 */
object AnimatedBackgroundRenderer {

    private class RenderScratch {
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        val path = Path()
        val rect = RectF()
        val colorMatrix = ColorMatrix()
    }

    private val threadScratch = ThreadLocal.withInitial { RenderScratch() }

    fun renderSource(
        canvas: Canvas,
        source: ObsSource,
        containerWidth: Float,
        containerHeight: Float,
        nowNs: Long
    ) {
        if (containerWidth <= 1f || containerHeight <= 1f) return
        val t = AnimationClockRegistry.advanceAndGetSeconds(
            sourceId = source.id,
            nowNs = nowNs,
            speed = source.animationSpeed,
            isPlaying = source.isAnimationPlaying && source.isMediaPlaying,
            loop = source.loopMedia
        )

        val dstRect = computeTargetRect(source, containerWidth, containerHeight)
        renderPreset(
            canvas = canvas,
            preset = source.animationPreset,
            dstRect = dstRect,
            timeSec = t,
            opacity = source.opacity.coerceIn(0.05f, 1f),
            brightness = source.animationBrightness.coerceIn(0.2f, 1.8f),
            rotationDegrees = source.rotationDegrees,
            isMirrored = source.isMirrored,
            scaleMode = source.mediaScaleMode
        )
    }

    fun renderPreset(
        canvas: Canvas,
        preset: AnimationPreset,
        dstRect: RectF,
        timeSec: Float,
        opacity: Float = 1f,
        brightness: Float = 1f,
        rotationDegrees: Float = 0f,
        isMirrored: Boolean = false,
        scaleMode: MediaScaleMode = MediaScaleMode.FILL
    ) {
        val w = dstRect.width()
        val h = dstRect.height()
        if (w <= 1f || h <= 1f) return

        val s = threadScratch.get()!!
        val needsLayer = opacity < 0.99f || kotlin.math.abs(brightness - 1f) > 0.02f
        val saveCount = canvas.save()
        canvas.clipRect(dstRect)

        if (needsLayer) {
            val layerPaint = Paint()
            layerPaint.alpha = (opacity * 255).toInt().coerceIn(0, 255)
            if (kotlin.math.abs(brightness - 1f) > 0.02f) {
                s.colorMatrix.setScale(brightness, brightness, brightness, 1f)
                layerPaint.colorFilter = ColorMatrixColorFilter(s.colorMatrix)
            }
            canvas.saveLayer(dstRect, layerPaint)
        }

        val cx = dstRect.centerX()
        val cy = dstRect.centerY()
        if (rotationDegrees != 0f || isMirrored) {
            canvas.translate(cx, cy)
            if (rotationDegrees != 0f) canvas.rotate(rotationDegrees)
            if (isMirrored) canvas.scale(-1f, 1f)
            canvas.translate(-cx, -cy)
        }

        canvas.translate(dstRect.left, dstRect.top)
        when (scaleMode) {
            MediaScaleMode.FIT -> {
                val targetRatio = 16f / 9f
                val boxRatio = w / h
                if (kotlin.math.abs(targetRatio - boxRatio) > 0.05f) {
                    val fitW = if (boxRatio > targetRatio) h * targetRatio else w
                    val fitH = if (boxRatio > targetRatio) h else w / targetRatio
                    val ox = (w - fitW) / 2f
                    val oy = (h - fitH) / 2f
                    canvas.translate(ox, oy)
                    drawPresetInternal(canvas, s, preset, fitW, fitH, timeSec)
                } else {
                    drawPresetInternal(canvas, s, preset, w, h, timeSec)
                }
            }
            MediaScaleMode.FILL, MediaScaleMode.STRETCH -> {
                drawPresetInternal(canvas, s, preset, w, h, timeSec)
            }
        }

        canvas.restoreToCount(saveCount)
    }

    private fun computeTargetRect(src: ObsSource, containerW: Float, containerH: Float): RectF {
        if (src.animationFullScreen) {
            return RectF(0f, 0f, containerW, containerH)
        }
        val wf = src.widthFraction.coerceIn(0.2f, 1f)
        val hf = src.heightFraction.coerceIn(0.2f, 1f)
        val px = src.posX.coerceIn(0f, (1f - wf).coerceAtLeast(0f))
        val py = src.posY.coerceIn(0f, (1f - hf).coerceAtLeast(0f))
        return RectF(
            px * containerW,
            py * containerH,
            (px + wf) * containerW,
            (py + hf) * containerH
        )
    }

    private fun drawPresetInternal(
        c: Canvas,
        s: RenderScratch,
        preset: AnimationPreset,
        w: Float,
        h: Float,
        t: Float
    ) {
        when (preset) {
            // 1. WATER AND LAKE
            AnimationPreset.MOVING_WATER -> drawMovingWater(c, s, w, h, t)
            AnimationPreset.WATERFALLS -> drawWaterfall(c, s, w, h, t)
            AnimationPreset.RIVER_FLOW -> drawRiverFlow(c, s, w, h, t)
            AnimationPreset.LAKE_WAVES -> drawLakeWaves(c, s, w, h, t)
            AnimationPreset.RAIN -> drawRain(c, s, w, h, t)

            // 2. MOUNTAINS AND NATURE
            AnimationPreset.MOVING_CLOUDS_MOUNTAIN -> drawMovingCloudsMountain(c, s, w, h, t)
            AnimationPreset.MOUNTAINS -> drawMountains(c, s, w, h, t)
            AnimationPreset.FOG_AND_MIST -> drawFogAndMist(c, s, w, h, t)
            AnimationPreset.FORESTS -> drawForests(c, s, w, h, t)
            AnimationPreset.SUNRISE_SUNSET -> drawSunriseSunset(c, s, w, h, t)

            // 3. FLOWERS AND NATURE
            AnimationPreset.FALLING_PETALS -> drawFallingPetals(c, s, w, h, t)
            AnimationPreset.FALLING_LEAVES -> drawFallingLeaves(c, s, w, h, t)
            AnimationPreset.FLOATING_FLOWERS -> drawFloatingFlowers(c, s, w, h, t)
            AnimationPreset.SNOW -> drawSnow(c, s, w, h, t)
            AnimationPreset.FIREFLIES -> drawFireflies(c, s, w, h, t)

            // 4. OCEAN AND SKY
            AnimationPreset.OCEAN_WAVES -> drawOceanWaves(c, s, w, h, t)
            AnimationPreset.BEACH_SUNSET -> drawBeachSunset(c, s, w, h, t)
            AnimationPreset.MOVING_CLOUDS_SKY -> drawMovingCloudsSky(c, s, w, h, t)
            AnimationPreset.STARRY_SKY -> drawStarrySky(c, s, w, h, t)
            AnimationPreset.AURORA -> drawAurora(c, s, w, h, t)

            // 5. SPACE AND ABSTRACT
            AnimationPreset.GALAXY -> drawGalaxy(c, s, w, h, t)
            AnimationPreset.STARS -> drawStarsWarp(c, s, w, h, t)
            AnimationPreset.SPACE_PARTICLES -> drawSpaceParticles(c, s, w, h, t)
            AnimationPreset.COLORFUL_MOVING_BG -> drawColorfulMovingBg(c, s, w, h, t)
            AnimationPreset.PARTICLE_ANIMATIONS -> drawParticleConstellations(c, s, w, h, t)

            // 6. VISUAL EFFECTS
            AnimationPreset.LIGHT_EFFECTS -> drawLightEffects(c, s, w, h, t)
            AnimationPreset.SMOKE -> drawSmoke(c, s, w, h, t)
            AnimationPreset.BUBBLES -> drawBubbles(c, s, w, h, t)
            AnimationPreset.FLOATING_PARTICLES -> drawFloatingParticles(c, s, w, h, t)
            AnimationPreset.GLOWING_EFFECTS -> drawGlowingEffects(c, s, w, h, t)
        }
    }

    private fun drawBackdrop(c: Canvas, s: RenderScratch, w: Float, h: Float, top: Int, mid: Int, bot: Int) {
        s.fillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(top, mid, bot),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, s.fillPaint)
        s.fillPaint.shader = null
    }

    private fun pseudoHash(index: Int, salt: Int): Float {
        var x = index * 374761393 + salt * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        return ((x ushr 1) and 0xFFFFFF) / 16777215f
    }

    private fun drawSineWaveLayer(
        c: Canvas,
        s: RenderScratch,
        w: Float,
        h: Float,
        baseY: Float,
        amplitude: Float,
        wavelength: Float,
        phase: Float,
        color: Int
    ) {
        s.path.reset()
        s.path.moveTo(0f, h)
        val steps = 28
        for (i in 0..steps) {
            val x = (i / steps.toFloat()) * w
            val angle = (x / wavelength) * (2f * PI.toFloat()) + phase
            val y = baseY + sin(angle) * amplitude
            if (i == 0) s.path.lineTo(x, y) else s.path.lineTo(x, y)
        }
        s.path.lineTo(w, h)
        s.path.close()
        s.fillPaint.color = color
        c.drawPath(s.path, s.fillPaint)
    }

    // =============================================================================================
    // Category 1: Water and Lake
    // =============================================================================================

    private fun drawMovingWater(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF042A48.toInt(), 0xFF084B78.toInt(), 0xFF0A6C94.toInt())
        for (layer in 0 until 5) {
            val baseY = h * (0.18f + layer * 0.16f)
            val amp = h * (0.025f + layer * 0.005f)
            val phase = t * (1.2f + layer * 0.35f) * if (layer % 2 == 0) 1f else -1f
            val alpha = 38 + layer * 14
            drawSineWaveLayer(
                c, s, w, h, baseY, amp, w * (0.55f - layer * 0.04f), phase,
                Color.argb(alpha, 90, 210, 255)
            )
        }
        // Moving specular caustic highlights
        s.strokePaint.strokeWidth = (h * 0.008f).coerceAtLeast(1.5f)
        for (i in 0 until 18) {
            val fx = ((pseudoHash(i, 11) + t * (0.08f + pseudoHash(i, 12) * 0.08f)) % 1.2f) - 0.1f
            val fy = 0.12f + pseudoHash(i, 13) * 0.80f + sin(t * 1.8f + i) * 0.02f
            val len = w * (0.05f + pseudoHash(i, 14) * 0.07f)
            s.strokePaint.color = Color.argb(95, 195, 245, 255)
            c.drawLine(fx * w, fy * h, fx * w + len, fy * h, s.strokePaint)
        }
    }

    private fun drawWaterfall(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF081B2C.toInt(), 0xFF0E3A5A.toInt(), 0xFF14597E.toInt())
        // Side cliff silhouettes
        s.fillPaint.color = 0xFF07131D.toInt()
        c.drawRect(0f, 0f, w * 0.16f, h, s.fillPaint)
        c.drawRect(w * 0.84f, 0f, w, h, s.fillPaint)

        // Rapid falling water ribbons
        s.strokePaint.strokeWidth = (w * 0.018f).coerceAtLeast(2f)
        for (i in 0 until 26) {
            val colX = w * (0.18f + pseudoHash(i, 21) * 0.64f)
            val speed = 0.7f + pseudoHash(i, 22) * 0.8f
            val yStart = ((pseudoHash(i, 23) + t * speed) % 1.3f) - 0.3f
            val segLen = h * (0.18f + pseudoHash(i, 24) * 0.22f)
            val alpha = (70 + pseudoHash(i, 25) * 140).toInt()
            s.strokePaint.color = Color.argb(alpha, 190, 242, 255)
            c.drawLine(colX, yStart * h, colX, (yStart * h) + segLen, s.strokePaint)
        }
        // Plunging mist plume at bottom
        for (i in 0 until 12) {
            val cx = w * (0.15f + (i / 11f) * 0.7f + sin(t * 2.2f + i) * 0.03f)
            val cy = h * (0.88f + cos(t * 2.5f + i * 0.7f) * 0.04f)
            val r = h * (0.09f + 0.03f * sin(t * 3f + i))
            s.fillPaint.color = Color.argb(68, 225, 248, 255)
            c.drawCircle(cx, cy, r, s.fillPaint)
        }
    }

    private fun drawRiverFlow(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF0B2F3A.toInt(), 0xFF10586E.toInt(), 0xFF14768E.toInt())
        s.strokePaint.strokeWidth = (h * 0.025f).coerceAtLeast(3f)
        for (band in 0 until 14) {
            s.path.reset()
            val yBase = h * (0.08f + band * 0.068f)
            for (step in 0..20) {
                val x = (step / 20f) * w
                val y = yBase + sin((x / (w * 0.35f)) * 2f * PI.toFloat() - t * (1.8f + (band % 3) * 0.4f) + band) * h * 0.024f
                if (step == 0) s.path.moveTo(x, y) else s.path.lineTo(x, y)
            }
            s.strokePaint.color = Color.argb(75 + (band % 4) * 20, 140, 232, 255)
            c.drawPath(s.path, s.strokePaint)
        }
        for (i in 0 until 20) {
            val sx = ((pseudoHash(i, 31) + t * 0.25f) % 1.05f) * w
            val sy = (0.1f + pseudoHash(i, 32) * 0.8f) * h
            s.fillPaint.color = Color.argb(150, 230, 252, 255)
            c.drawCircle(sx, sy, (h * 0.009f).coerceAtLeast(2f), s.fillPaint)
        }
    }

    private fun drawLakeWaves(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF12233B.toInt(), 0xFF1D3E5E.toInt(), 0xFF0D4E6E.toInt())
        // Soft moon glow reflection
        s.fillPaint.color = Color.argb(42, 200, 230, 255)
        c.drawCircle(w * 0.72f, h * 0.22f, h * 0.12f, s.fillPaint)
        s.fillPaint.color = Color.argb(190, 240, 248, 255)
        c.drawCircle(w * 0.72f, h * 0.22f, h * 0.055f, s.fillPaint)
        for (layer in 0 until 6) {
            val baseY = h * (0.42f + layer * 0.095f)
            drawSineWaveLayer(
                c, s, w, h, baseY, h * 0.018f, w * 0.48f,
                t * (0.9f + layer * 0.18f) + layer,
                Color.argb(55 + layer * 18, 60, 165, 225)
            )
        }
    }

    private fun drawRain(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF0D1422.toInt(), 0xFF18243A.toInt(), 0xFF102030.toInt())
        // Drifting storm clouds
        for (i in 0 until 5) {
            val speed = 0.035f + (i % 3) * 0.015f
            val cx = (((pseudoHash(i, 48) + t * speed) % 1.3f) - 0.15f) * w
            val cy = h * (0.09f + (i % 2) * 0.06f)
            drawCloudBlob(c, s, cx, cy, h * (0.12f + (i % 3) * 0.03f), Color.argb(120, 48, 68, 96))
        }
        // Angled falling rain streaks
        s.strokePaint.strokeWidth = (w * 0.006f).coerceAtLeast(2.0f)
        for (i in 0 until 55) {
            val speed = 1.1f + pseudoHash(i, 41) * 0.9f
            val rx = ((pseudoHash(i, 42) - t * speed * 0.15f) % 1f + 1f) % 1f
            val ry = ((pseudoHash(i, 43) + t * speed) % 1.2f) - 0.2f
            val len = h * (0.07f + pseudoHash(i, 44) * 0.07f)
            s.strokePaint.color = Color.argb(180, 175, 225, 255)
            c.drawLine(rx * w, ry * h, rx * w - len * 0.25f, ry * h + len, s.strokePaint)
        }
        // Surface puddle ripples and impact splashes
        s.strokePaint.strokeWidth = (h * 0.01f).coerceAtLeast(2.0f)
        for (i in 0 until 10) {
            val phase = (t * 0.9f + pseudoHash(i, 45)) % 1f
            val cx = pseudoHash(i, 46) * w
            val cy = h * (0.76f + pseudoHash(i, 47) * 0.20f)
            val rx = w * 0.055f * phase
            val ry = h * 0.018f * phase
            s.strokePaint.color = Color.argb(((1f - phase) * 185).toInt(), 185, 232, 255)
            s.rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
            c.drawOval(s.rect, s.strokePaint)
            if (phase < 0.45f) {
                s.fillPaint.color = Color.argb(((1f - phase * 2f) * 200).toInt().coerceIn(0, 255), 210, 242, 255)
                c.drawCircle(cx, cy - h * 0.025f * phase, (h * 0.012f).coerceAtLeast(1.8f), s.fillPaint)
            }
        }
    }

    // =============================================================================================
    // Category 2: Mountains and Nature
    // =============================================================================================

    private fun drawCloudBlob(c: Canvas, s: RenderScratch, cx: Float, cy: Float, scale: Float, color: Int) {
        s.fillPaint.color = color
        c.drawCircle(cx, cy, scale * 0.52f, s.fillPaint)
        c.drawCircle(cx - scale * 0.45f, cy + scale * 0.10f, scale * 0.38f, s.fillPaint)
        c.drawCircle(cx + scale * 0.45f, cy + scale * 0.12f, scale * 0.36f, s.fillPaint)
    }

    private fun drawMountainRidge(
        c: Canvas,
        s: RenderScratch,
        w: Float,
        h: Float,
        baseY: Float,
        peakHeight: Float,
        peaks: Int,
        shiftX: Float,
        color: Int
    ) {
        s.path.reset()
        s.path.moveTo(0f, h)
        for (i in 0..peaks * 2) {
            val x = (i / (peaks * 2f)) * w
            val isPeak = i % 2 == 1
            val jitter = sin(i * 1.9f + shiftX) * peakHeight * 0.18f
            val y = if (isPeak) baseY - peakHeight + jitter else baseY + jitter * 0.4f
            s.path.lineTo(x, y)
        }
        s.path.lineTo(w, h)
        s.path.close()
        s.fillPaint.color = color
        c.drawPath(s.path, s.fillPaint)
    }

    private fun drawMovingCloudsMountain(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF1A4B84.toInt(), 0xFF4284B8.toInt(), 0xFF9AC5E6.toInt())
        drawMountainRidge(c, s, w, h, h * 0.82f, h * 0.30f, 3, 0.2f, 0xFF1C3554.toInt())
        drawMountainRidge(c, s, w, h, h * 0.90f, h * 0.22f, 4, 1.4f, 0xFF122338.toInt())
        for (i in 0 until 7) {
            val speed = 0.04f + (i % 3) * 0.025f
            val x = (((pseudoHash(i, 51) + t * speed) % 1.3f) - 0.15f) * w
            val y = h * (0.14f + (i % 4) * 0.11f)
            drawCloudBlob(c, s, x, y, h * (0.09f + (i % 3) * 0.03f), Color.argb(205, 248, 252, 255))
        }
    }

    private fun drawMountains(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF19284C.toInt(), 0xFF3E5E8C.toInt(), 0xFFD08C70.toInt())
        // Slow sky drift & distant sun
        s.fillPaint.color = Color.argb(120, 255, 200, 130)
        c.drawCircle(w * 0.28f, h * 0.28f, h * 0.09f, s.fillPaint)
        for (i in 0 until 4) {
            val cx = (((i * 0.28f + t * 0.03f) % 1.3f) - 0.15f) * w
            drawCloudBlob(c, s, cx, h * (0.18f + i * 0.05f), h * 0.08f, Color.argb(110, 255, 235, 220))
        }
        val parallax = sin(t * 0.25f) * 0.18f
        drawMountainRidge(c, s, w, h, h * 0.72f, h * 0.34f, 3, 0.4f + parallax * 0.3f, 0xFF314468.toInt())
        drawMountainRidge(c, s, w, h, h * 0.82f, h * 0.28f, 4, 1.5f + parallax * 0.6f, 0xFF21314E.toInt())
        drawMountainRidge(c, s, w, h, h * 0.92f, h * 0.20f, 5, 2.7f + parallax, 0xFF131D30.toInt())
    }

    private fun drawFogAndMist(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF243440.toInt(), 0xFF3A4F5E.toInt(), 0xFF566E7E.toInt())
        drawMountainRidge(c, s, w, h, h * 0.78f, h * 0.32f, 4, 0.8f, 0xFF1D2A33.toInt())
        for (i in 0 until 10) {
            val speed = 0.045f + (i % 3) * 0.02f
            val dir = if (i % 2 == 0) 1f else -1f
            val raw = (pseudoHash(i, 61) + t * speed * dir)
            val x = (((raw % 1.4f) + 1.4f) % 1.4f - 0.2f) * w
            val y = h * (0.35f + (i / 10f) * 0.55f + sin(t * 0.8f + i) * 0.025f)
            val rx = w * (0.28f + (i % 3) * 0.08f)
            val ry = h * (0.09f + (i % 2) * 0.04f)
            s.fillPaint.color = Color.argb(65, 225, 238, 245)
            s.rect.set(x - rx, y - ry, x + rx, y + ry)
            c.drawOval(s.rect, s.fillPaint)
        }
    }

    private fun drawForests(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF0A2418.toInt(), 0xFF15472E.toInt(), 0xFF206842.toInt())
        // Animated sunbeams piercing canopy
        for (beam in 0 until 4) {
            val shift = sin(t * 0.6f + beam) * w * 0.04f
            s.path.reset()
            val topX = w * (0.18f + beam * 0.22f) + shift
            s.path.moveTo(topX, 0f)
            s.path.lineTo(topX + w * 0.08f, 0f)
            s.path.lineTo(topX + w * 0.24f, h)
            s.path.lineTo(topX + w * 0.06f, h)
            s.path.close()
            s.fillPaint.color = Color.argb(32, 220, 255, 190)
            c.drawPath(s.path, s.fillPaint)
        }
        // Swaying pine silhouettes
        for (i in 0 until 11) {
            val x = (i / 10f) * w
            val sway = sin(t * 1.4f + i * 0.9f) * w * 0.012f
            val treeH = h * (0.42f + (i % 3) * 0.12f)
            s.path.reset()
            s.path.moveTo(x + sway, h - treeH)
            s.path.lineTo(x - w * 0.08f, h)
            s.path.lineTo(x + w * 0.08f, h)
            s.path.close()
            s.fillPaint.color = if (i % 2 == 0) 0xFF082216.toInt() else 0xFF0D3321.toInt()
            c.drawPath(s.path, s.fillPaint)
        }
        // Drifting forest motes
        for (i in 0 until 18) {
            val mx = ((pseudoHash(i, 71) + t * 0.04f + sin(t + i) * 0.02f) % 1f) * w
            val my = ((pseudoHash(i, 72) - t * 0.03f + 10f) % 1f) * h
            s.fillPaint.color = Color.argb(140, 210, 255, 170)
            c.drawCircle(mx, my, (h * 0.006f).coerceAtLeast(2f), s.fillPaint)
        }
    }

    private fun drawSunriseSunset(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        val pulse = 0.5f + 0.5f * sin(t * 0.55f)
        drawBackdrop(
            c, s, w, h,
            Color.rgb((32 + pulse * 45).toInt(), (24 + pulse * 30).toInt(), (78 + pulse * 30).toInt()),
            Color.rgb((185 + pulse * 55).toInt(), (65 + pulse * 60).toInt(), (92 + pulse * 20).toInt()),
            Color.rgb(250, (145 + pulse * 65).toInt(), (65 + pulse * 40).toInt())
        )
        val sunY = h * (0.58f - pulse * 0.16f)
        s.fillPaint.color = Color.argb(75, 255, 220, 120)
        c.drawCircle(w * 0.5f, sunY, h * 0.24f, s.fillPaint)
        s.fillPaint.color = Color.argb(240, 255, 232, 160)
        c.drawCircle(w * 0.5f, sunY, h * 0.12f, s.fillPaint)
        for (i in 0 until 5) {
            val cx = (((pseudoHash(i, 81) + t * 0.05f) % 1.3f) - 0.15f) * w
            drawCloudBlob(c, s, cx, h * (0.20f + i * 0.07f), h * 0.075f, Color.argb(95, 255, 195, 150))
        }
        drawMountainRidge(c, s, w, h, h * 0.88f, h * 0.22f, 4, 0.5f, 0xFF1B1022.toInt())
    }

    // =============================================================================================
    // Category 3: Flowers and Nature
    // =============================================================================================

    private fun drawFallingPetals(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF281230.toInt(), 0xFF562354.toInt(), 0xFF843B74.toInt())
        for (i in 0 until 28) {
            val speed = 0.18f + pseudoHash(i, 91) * 0.16f
            val yNorm = (pseudoHash(i, 92) + t * speed) % 1.15f - 0.08f
            val xNorm = (pseudoHash(i, 93) + t * 0.06f + sin(t * 2.2f + i) * 0.045f) % 1.1f
            val px = xNorm * w
            val py = yNorm * h
            val r = h * (0.018f + pseudoHash(i, 94) * 0.015f)
            c.save()
            c.translate(px, py)
            c.rotate((t * 95f + i * 45f) % 360f)
            s.fillPaint.color = if (i % 2 == 0) Color.argb(220, 255, 175, 210) else Color.argb(210, 255, 215, 232)
            s.rect.set(-r, -r * 0.55f, r, r * 0.55f)
            c.drawOval(s.rect, s.fillPaint)
            c.restore()
        }
    }

    private fun drawFallingLeaves(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF2D190C.toInt(), 0xFF5E3316.toInt(), 0xFF8C4E22.toInt())
        val leafColors = intArrayOf(0xFFE86A24.toInt(), 0xFFF4A226.toInt(), 0xFFD9431E.toInt(), 0xFF7FA832.toInt())
        for (i in 0 until 24) {
            val speed = 0.16f + pseudoHash(i, 101) * 0.14f
            val yNorm = (pseudoHash(i, 102) + t * speed) % 1.15f - 0.08f
            val xNorm = (pseudoHash(i, 103) + t * 0.08f + sin(t * 2.5f + i) * 0.055f) % 1.1f
            val px = xNorm * w
            val py = yNorm * h
            val r = h * (0.022f + pseudoHash(i, 104) * 0.016f)
            c.save()
            c.translate(px, py)
            c.rotate((t * 110f + i * 60f) % 360f)
            s.fillPaint.color = leafColors[i % leafColors.size]
            s.rect.set(-r, -r * 0.45f, r, r * 0.45f)
            c.drawOval(s.rect, s.fillPaint)
            c.restore()
        }
    }

    private fun drawFloatingFlowers(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF0E2C34.toInt(), 0xFF174A54.toInt(), 0xFF1F6668.toInt())
        for (i in 0 until 12) {
            val cx = ((pseudoHash(i, 111) + t * 0.05f) % 1.15f - 0.07f) * w
            val cy = (0.14f + pseudoHash(i, 112) * 0.72f + sin(t * 1.4f + i) * 0.03f) * h
            val r = h * (0.024f + (i % 3) * 0.008f)
            c.save()
            c.translate(cx, cy)
            c.rotate((t * 25f + i * 35f) % 360f)
            s.fillPaint.color = if (i % 2 == 0) 0xFFFFB7D5.toInt() else 0xFFFFE0EE.toInt()
            for (p in 0 until 5) {
                c.rotate(72f)
                c.drawCircle(0f, -r * 0.68f, r * 0.46f, s.fillPaint)
            }
            s.fillPaint.color = 0xFFFFD54F.toInt()
            c.drawCircle(0f, 0f, r * 0.35f, s.fillPaint)
            c.restore()
        }
    }

    private fun drawSnow(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF0B1528.toInt(), 0xFF172C4C.toInt(), 0xFF28486E.toInt())
        for (i in 0 until 48) {
            val depth = 0.5f + (i % 3) * 0.4f
            val y = ((pseudoHash(i, 121) + t * 0.16f * depth) % 1.1f - 0.05f) * h
            val x = ((pseudoHash(i, 122) + sin(t * 1.5f + i) * 0.03f + t * 0.02f) % 1f) * w
            val radius = (h * 0.005f * depth).coerceAtLeast(1.8f)
            s.fillPaint.color = Color.argb((130 + (i % 3) * 40).coerceAtMost(245), 240, 248, 255)
            c.drawCircle(x, y, radius, s.fillPaint)
        }
    }

    private fun drawFireflies(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF060E12.toInt(), 0xFF0B1F1E.toInt(), 0xFF102E24.toInt())
        for (i in 0 until 26) {
            val fx = ((pseudoHash(i, 131) + sin(t * 0.6f + i * 1.7f) * 0.09f + t * 0.02f) % 1f) * w
            val fy = ((pseudoHash(i, 132) + cos(t * 0.7f + i * 1.3f) * 0.09f) % 1f) * h
            val glow = (0.35f + 0.65f * (0.5f + 0.5f * sin(t * 2.6f + i * 2.1f)))
            val r = h * (0.010f + 0.008f * glow)
            s.fillPaint.color = Color.argb((glow * 70).toInt(), 210, 255, 80)
            c.drawCircle(fx, fy, r * 3.2f, s.fillPaint)
            s.fillPaint.color = Color.argb((glow * 245).toInt(), 240, 255, 145)
            c.drawCircle(fx, fy, r, s.fillPaint)
        }
    }

    // =============================================================================================
    // Category 4: Ocean and Sky
    // =============================================================================================

    private fun drawOceanWaves(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF0C3866.toInt(), 0xFF155E98.toInt(), 0xFF073A5C.toInt())
        for (layer in 0 until 5) {
            val baseY = h * (0.38f + layer * 0.12f)
            val amp = h * (0.032f + layer * 0.006f)
            val color = when (layer) {
                0 -> 0xFF1E78B4.toInt()
                1 -> 0xFF16649E.toInt()
                2 -> 0xFF105288.toInt()
                3 -> 0xFF0B4272.toInt()
                else -> 0xFF073158.toInt()
            }
            drawSineWaveLayer(c, s, w, h, baseY, amp, w * (0.5f - layer * 0.03f), t * (1.5f + layer * 0.3f), color)
        }
    }

    private fun drawBeachSunset(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF281948.toInt(), 0xFFD9534F.toInt(), 0xFFF2A950.toInt())
        val sunY = h * (0.46f + sin(t * 0.4f) * 0.02f)
        s.fillPaint.color = Color.argb(235, 255, 224, 130)
        c.drawCircle(w * 0.5f, sunY, h * 0.12f, s.fillPaint)
        // Ocean horizon & wave shimmer
        drawSineWaveLayer(c, s, w, h, h * 0.58f, h * 0.016f, w * 0.4f, t * 1.3f, 0xFF163D63.toInt())
        drawSineWaveLayer(c, s, w, h, h * 0.72f, h * 0.022f, w * 0.35f, t * 1.9f, 0xFF102E4D.toInt())
        s.strokePaint.strokeWidth = 3f
        for (i in 0 until 9) {
            val ry = h * (0.60f + i * 0.038f)
            val halfW = w * (0.14f - i * 0.01f + sin(t * 3f + i) * 0.025f).coerceAtLeast(0.03f)
            s.strokePaint.color = Color.argb(165, 255, 218, 128)
            c.drawLine(w * 0.5f - halfW, ry, w * 0.5f + halfW, ry, s.strokePaint)
        }
    }

    private fun drawMovingCloudsSky(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF1968C4.toInt(), 0xFF42A1F5.toInt(), 0xFF9AD4FF.toInt())
        for (i in 0 until 9) {
            val speed = 0.055f + (i % 3) * 0.03f
            val cx = (((pseudoHash(i, 141) + t * speed) % 1.35f) - 0.18f) * w
            val cy = h * (0.16f + (i % 4) * 0.19f)
            val size = h * (0.11f + (i % 3) * 0.035f)
            drawCloudBlob(c, s, cx, cy, size, Color.argb(220, 255, 255, 255))
        }
    }

    private fun drawStarrySky(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF02040E.toInt(), 0xFF070F28.toInt(), 0xFF101D44.toInt())
        for (i in 0 until 65) {
            val sx = ((pseudoHash(i, 151) + t * 0.008f) % 1f) * w
            val sy = pseudoHash(i, 152) * h
            val twinkle = 0.3f + 0.7f * (0.5f + 0.5f * sin(t * 2.8f + i * 1.7f))
            val r = (h * (0.003f + pseudoHash(i, 153) * 0.005f)).coerceAtLeast(1.3f)
            s.fillPaint.color = Color.argb((twinkle * 255).toInt(), 230, 240, 255)
            c.drawCircle(sx, sy, r, s.fillPaint)
        }
        // Periodic shooting star
        val shootPhase = (t * 0.45f) % 1f
        if (shootPhase < 0.35f) {
            val p = shootPhase / 0.35f
            val x0 = w * (0.15f + p * 0.65f)
            val y0 = h * (0.12f + p * 0.38f)
            s.strokePaint.strokeWidth = 2.5f
            s.strokePaint.color = Color.argb(((1f - p) * 230).toInt(), 255, 255, 255)
            c.drawLine(x0, y0, x0 - w * 0.09f, y0 - h * 0.05f, s.strokePaint)
        }
    }

    private fun drawAurora(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF030714.toInt(), 0xFF071A2E.toInt(), 0xFF0A2438.toInt())
        val colors = intArrayOf(
            Color.argb(95, 45, 255, 175),
            Color.argb(85, 40, 220, 255),
            Color.argb(75, 165, 90, 255)
        )
        for (curtain in 0 until 3) {
            s.path.reset()
            val topY = h * (0.15f + curtain * 0.12f)
            s.path.moveTo(0f, topY + h * 0.38f)
            for (step in 0..24) {
                val x = (step / 24f) * w
                val y = topY + sin((x / w) * 5f + t * (0.9f + curtain * 0.3f) + curtain) * h * 0.08f
                s.path.lineTo(x, y)
            }
            s.path.lineTo(w, topY + h * 0.45f)
            s.path.close()
            s.fillPaint.color = colors[curtain]
            c.drawPath(s.path, s.fillPaint)
        }
    }

    // =============================================================================================
    // Category 5: Space and Abstract
    // =============================================================================================

    private fun drawGalaxy(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF050212.toInt(), 0xFF140933.toInt(), 0xFF07051A.toInt())
        val cx = w * 0.5f
        val cy = h * 0.5f
        s.fillPaint.color = Color.argb(120, 175, 110, 255)
        c.drawCircle(cx, cy, h * 0.16f, s.fillPaint)
        s.fillPaint.color = Color.argb(230, 255, 235, 210)
        c.drawCircle(cx, cy, h * 0.05f, s.fillPaint)

        for (i in 0 until 90) {
            val arm = i % 2
            val distNorm = (i / 90f)
            val baseAngle = distNorm * 8.5f + arm * PI.toFloat() + t * 0.45f
            val radius = distNorm * (minOf(w, h) * 0.48f)
            val px = cx + cos(baseAngle) * radius
            val py = cy + sin(baseAngle) * radius * 0.65f
            s.fillPaint.color = if (arm == 0) {
                Color.argb(200, 130, 210, 255)
            } else {
                Color.argb(200, 240, 145, 255)
            }
            c.drawCircle(px, py, (h * 0.008f * (1.2f - distNorm * 0.5f)).coerceAtLeast(1.8f), s.fillPaint)
        }
    }

    private fun drawStarsWarp(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF02040A.toInt(), 0xFF050A18.toInt(), 0xFF03060E.toInt())
        val cx = w * 0.5f
        val cy = h * 0.5f
        // Subtle warp core pulse
        val coreR = minOf(w, h) * (0.06f + 0.02f * sin(t * 2.4f))
        s.fillPaint.color = Color.argb(45, 110, 175, 255)
        c.drawCircle(cx, cy, coreR, s.fillPaint)

        s.strokePaint.strokeWidth = 2f
        for (i in 0 until 60) {
            val angle = pseudoHash(i, 161) * 2f * PI.toFloat()
            val progress = (pseudoHash(i, 162) + t * 0.55f) % 1f
            val r0 = progress * progress * (w * 0.65f)
            val r1 = (progress + 0.06f) * (progress + 0.06f) * (w * 0.65f)
            val x0 = cx + cos(angle) * r0
            val y0 = cy + sin(angle) * r0
            val x1 = cx + cos(angle) * r1
            val y1 = cy + sin(angle) * r1
            val alpha = (progress * 245).toInt().coerceIn(30, 255)
            s.strokePaint.color = Color.argb(alpha, 210, 235, 255)
            c.drawLine(x0, y0, x1, y1, s.strokePaint)
            s.fillPaint.color = Color.argb(alpha, 235, 248, 255)
            val starRadius = (h * (0.005f + progress * 0.012f)).coerceAtLeast(1.4f)
            c.drawCircle(x1, y1, starRadius, s.fillPaint)
        }
    }

    private fun drawSpaceParticles(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF060318.toInt(), 0xFF190C3D.toInt(), 0xFF0A1432.toInt())
        val palette = intArrayOf(0xFF00E5FF.toInt(), 0xFFAA44FF.toInt(), 0xFFFF4D9E.toInt(), 0xFF44FFA8.toInt())
        for (i in 0 until 40) {
            val px = ((pseudoHash(i, 171) + t * (0.04f + (i % 4) * 0.015f)) % 1f) * w
            val py = ((pseudoHash(i, 172) + sin(t * 1.1f + i) * 0.05f + 1f) % 1f) * h
            val r = h * (0.008f + pseudoHash(i, 173) * 0.016f)
            val col = palette[i % palette.size]
            s.fillPaint.color = Color.argb(65, Color.red(col), Color.green(col), Color.blue(col))
            c.drawCircle(px, py, r * 2.4f, s.fillPaint)
            s.fillPaint.color = col
            c.drawCircle(px, py, r, s.fillPaint)
        }
    }

    private fun drawColorfulMovingBg(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        val hue1 = (t * 36f) % 360f
        val hue2 = (hue1 + 85f) % 360f
        val hue3 = (hue1 + 175f) % 360f
        val c1 = Color.HSVToColor(floatArrayOf(hue1, 0.78f, 0.45f))
        val c2 = Color.HSVToColor(floatArrayOf(hue2, 0.85f, 0.55f))
        val c3 = Color.HSVToColor(floatArrayOf(hue3, 0.80f, 0.42f))
        s.fillPaint.shader = LinearGradient(
            w * (0.5f + 0.5f * cos(t * 0.5f)), 0f,
            w * (0.5f - 0.5f * cos(t * 0.5f)), h,
            intArrayOf(c1, c2, c3),
            null,
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, w, h, s.fillPaint)
        s.fillPaint.shader = null
        // Moving translucent neon waves
        for (i in 0 until 4) {
            val bx = w * (0.5f + 0.35f * sin(t * 0.8f + i * 1.6f))
            val by = h * (0.5f + 0.30f * cos(t * 0.7f + i * 1.3f))
            val orbColor = Color.HSVToColor(72, floatArrayOf((hue2 + i * 45f) % 360f, 0.9f, 0.95f))
            s.fillPaint.color = orbColor
            c.drawCircle(bx, by, minOf(w, h) * 0.32f, s.fillPaint)
        }
    }

    private fun drawParticleConstellations(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF040A18.toInt(), 0xFF0A1832.toInt(), 0xFF050D1E.toInt())
        val count = 22
        val ptsX = FloatArray(count)
        val ptsY = FloatArray(count)
        for (i in 0 until count) {
            ptsX[i] = ((pseudoHash(i, 181) + sin(t * 0.6f + i) * 0.12f + 1f) % 1f) * w
            ptsY[i] = ((pseudoHash(i, 182) + cos(t * 0.55f + i * 1.2f) * 0.12f + 1f) % 1f) * h
        }
        val maxDist = minOf(w, h) * 0.32f
        s.strokePaint.strokeWidth = 1.6f
        for (i in 0 until count) {
            for (j in i + 1 until count) {
                val dx = ptsX[i] - ptsX[j]
                val dy = ptsY[i] - ptsY[j]
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                if (dist < maxDist) {
                    val alpha = ((1f - dist / maxDist) * 140).toInt()
                    s.strokePaint.color = Color.argb(alpha, 55, 215, 255)
                    c.drawLine(ptsX[i], ptsY[i], ptsX[j], ptsY[j], s.strokePaint)
                }
            }
            s.fillPaint.color = 0xFF7BE8FF.toInt()
            c.drawCircle(ptsX[i], ptsY[i], (h * 0.011f).coerceAtLeast(2.5f), s.fillPaint)
        }
    }

    // =============================================================================================
    // Category 6: Visual Effects
    // =============================================================================================

    private fun drawLightEffects(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF080A18.toInt(), 0xFF141B38.toInt(), 0xFF0A0D20.toInt())
        for (beam in 0 until 4) {
            val pivotX = w * (0.15f + beam * 0.23f)
            val sweep = sin(t * (0.9f + beam * 0.2f) + beam) * w * 0.26f
            s.path.reset()
            s.path.moveTo(pivotX, 0f)
            s.path.lineTo(pivotX + sweep - w * 0.12f, h)
            s.path.lineTo(pivotX + sweep + w * 0.12f, h)
            s.path.close()
            s.fillPaint.color = if (beam % 2 == 0) Color.argb(48, 80, 220, 255) else Color.argb(45, 255, 165, 90)
            c.drawPath(s.path, s.fillPaint)
        }
        // Moving lens flare bokeh
        for (i in 0 until 8) {
            val fx = w * (0.5f + 0.36f * sin(t * 0.7f + i * 0.8f))
            val fy = h * (0.5f + 0.28f * cos(t * 0.5f + i * 1.1f))
            s.fillPaint.color = Color.argb(55, 255, 230, 175)
            c.drawCircle(fx, fy, h * (0.045f + (i % 3) * 0.02f), s.fillPaint)
        }
    }

    private fun drawSmoke(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF0C0E14.toInt(), 0xFF1A202C.toInt(), 0xFF10141C.toInt())
        for (i in 0 until 18) {
            val life = (pseudoHash(i, 191) + t * 0.22f) % 1f
            val cx = w * (0.5f + sin(t * 1.3f + i * 1.4f) * (0.08f + life * 0.25f))
            val cy = h * (1.05f - life * 1.20f)
            val radius = h * (0.05f + life * 0.16f)
            val alpha = ((1f - life) * 70).toInt().coerceIn(0, 80)
            s.fillPaint.color = Color.argb(alpha, 210, 222, 235)
            c.drawCircle(cx, cy, radius, s.fillPaint)
        }
    }

    private fun drawBubbles(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF042238.toInt(), 0xFF084266.toInt(), 0xFF0A6088.toInt())
        for (i in 0 until 24) {
            val speed = 0.14f + pseudoHash(i, 201) * 0.18f
            val y = (1.12f - ((pseudoHash(i, 202) + t * speed) % 1.24f)) * h
            val x = ((pseudoHash(i, 203) + sin(t * 1.8f + i) * 0.03f) % 1f) * w
            val r = h * (0.018f + pseudoHash(i, 204) * 0.032f)
            s.fillPaint.color = Color.argb(42, 160, 235, 255)
            c.drawCircle(x, y, r, s.fillPaint)
            s.strokePaint.strokeWidth = 2f
            s.strokePaint.color = Color.argb(175, 215, 248, 255)
            c.drawCircle(x, y, r, s.strokePaint)
            s.fillPaint.color = Color.argb(190, 255, 255, 255)
            c.drawCircle(x - r * 0.35f, y - r * 0.35f, r * 0.22f, s.fillPaint)
        }
    }

    private fun drawFloatingParticles(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF080A14.toInt(), 0xFF10182E.toInt(), 0xFF090D1A.toInt())
        for (i in 0 until 36) {
            val y = (1.1f - ((pseudoHash(i, 211) + t * (0.06f + (i % 3) * 0.03f)) % 1.2f)) * h
            val x = ((pseudoHash(i, 212) + sin(t * 1.1f + i) * 0.04f) % 1f) * w
            val r = h * (0.008f + pseudoHash(i, 213) * 0.015f)
            val tint = if (i % 2 == 0) Color.argb(165, 70, 225, 255) else Color.argb(150, 255, 205, 110)
            s.fillPaint.color = tint
            c.drawCircle(x, y, r, s.fillPaint)
        }
    }

    private fun drawGlowingEffects(c: Canvas, s: RenderScratch, w: Float, h: Float, t: Float) {
        drawBackdrop(c, s, w, h, 0xFF050214.toInt(), 0xFF12062B.toInt(), 0xFF08041A.toInt())
        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = minOf(w, h) * 0.52f
        s.strokePaint.strokeWidth = (h * 0.012f).coerceAtLeast(2.5f)
        for (ring in 0 until 5) {
            val phase = (t * 0.45f + ring * 0.2f) % 1f
            val r = phase * maxR
            val alpha = ((1f - phase) * 210).toInt().coerceIn(0, 220)
            s.fillPaint.color = if (ring % 2 == 0) {
                Color.argb((alpha * 0.14f).toInt(), 0, 225, 255)
            } else {
                Color.argb((alpha * 0.14f).toInt(), 255, 65, 195)
            }
            c.drawCircle(cx, cy, r, s.fillPaint)
            s.strokePaint.color = if (ring % 2 == 0) {
                Color.argb(alpha, 0, 225, 255)
            } else {
                Color.argb(alpha, 255, 65, 195)
            }
            c.drawCircle(cx, cy, r, s.strokePaint)
        }
        // Orbiting glowing energy orbs
        for (i in 0 until 8) {
            val angle = t * (0.85f + (i % 3) * 0.25f) + i * (2f * PI.toFloat() / 8f)
            val orbitR = maxR * (0.42f + 0.28f * sin(t * 1.4f + i))
            val ox = cx + cos(angle) * orbitR * 1.25f
            val oy = cy + sin(angle) * orbitR * 0.8f
            val orbR = maxR * (0.09f + 0.03f * cos(t * 3f + i))
            s.fillPaint.color = if (i % 2 == 0) Color.argb(75, 0, 229, 255) else Color.argb(75, 255, 70, 200)
            c.drawCircle(ox, oy, orbR * 1.9f, s.fillPaint)
            s.fillPaint.color = if (i % 2 == 0) Color.argb(210, 165, 248, 255) else Color.argb(210, 255, 190, 235)
            c.drawCircle(ox, oy, orbR * 0.65f, s.fillPaint)
        }
        // Center core pulse
        val corePulse = 0.85f + 0.2f * sin(t * 4f)
        s.fillPaint.shader = RadialGradient(
            cx, cy, maxR * 0.25f * corePulse,
            intArrayOf(0xCC80FFFF.toInt(), 0x44AA44FF, 0x00000000),
            null, Shader.TileMode.CLAMP
        )
        c.drawCircle(cx, cy, maxR * 0.25f * corePulse, s.fillPaint)
        s.fillPaint.shader = null
    }
}
