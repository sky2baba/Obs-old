package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import com.example.model.LinkSourceRuntimeStatus
import com.example.model.MediaScaleMode
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.SceneTransitionMode
import com.example.model.SourceType
import com.example.model.TextAlignmentMode
import com.example.model.TextFontFamily
import com.example.model.TextScrollDirection
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Multi-scene OpenGL ES 2.0 compositor.
 * - Maintains persistent per-source OES SurfaceTextures across ALL scenes so switching scenes during
 *   live broadcast happens on the very next frame with zero delay, zero black frames, and zero
 *   decoder/encoder restarts.
 * - Respects strict per-scene source layer order, per-source position/size/rotation/opacity/mirror/crop/zoom,
 *   Cut (instant) and Fade (200 ms) transitions via dual offscreen FBOs, and per-source "Please wait"
 *   fallback rendering without interrupting other sources or the live broadcast.
 */
class GlStreamCompositor(
    private val context: Context,
    private val width: Int,
    private val height: Int,
    private val encoderInputSurface: Surface,
    private val mediaController: SharedMediaPlayerController?
) {
    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private const val FADE_DURATION_NS = 200_000_000L

        private const val OES_VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            uniform mat4 uStMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uStMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val OES_FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            uniform float uAlpha;
            void main() {
                vec4 c = texture2D(uTexture, vTexCoord);
                gl_FragColor = vec4(c.rgb * uAlpha, c.a * uAlpha);
            }
        """

        private const val RGBA_VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = aTexCoord;
            }
        """

        private const val RGBA_FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vTexCoord;
            uniform sampler2D uTexture;
            uniform float uAlpha;
            void main() {
                vec4 c = texture2D(uTexture, vTexCoord);
                gl_FragColor = vec4(c.rgb * uAlpha, c.a * uAlpha);
            }
        """
    }

    private class OesSourceSlot(
        val sourceId: String,
        val texId: Int,
        val surfaceTexture: SurfaceTexture,
        val surface: Surface
    ) {
        val framePending = AtomicBoolean(false)
        @Volatile var hasReceivedFrame = false
        val stMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    }

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var encoderEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var previewEglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var boundPreviewSurface: Surface? = null
    private val pendingPreviewSurface = AtomicReference<Surface?>(null)
    private val previewSurfaceDirty = AtomicBoolean(false)

    private var oesProgram = 0
    private var oesPosHandle = 0
    private var oesTexHandle = 0
    private var oesMatrixHandle = 0
    private var oesSamplerHandle = 0
    private var oesAlphaHandle = 0

    private var rgbaProgram = 0
    private var rgbaPosHandle = 0
    private var rgbaTexHandle = 0
    private var rgbaSamplerHandle = 0
    private var rgbaAlphaHandle = 0
    private var overlayTexId = 0

    // Dual FBOs for 200 ms Fade scene crossfade
    private var fboA = 0
    private var fboTexA = 0
    private var fboB = 0
    private var fboTexB = 0

    private val oesSlots = HashMap<String, OesSourceSlot>()

    private val fullQuadVertices: FloatBuffer = floatArrayToBuffer(
        floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    )
    private val rgbaTexBuffer: FloatBuffer = floatArrayToBuffer(
        floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
    )
    private val fboTexBuffer: FloatBuffer = floatArrayToBuffer(
        floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
    )
    private val dynamicVertexCoords = FloatArray(8)
    private val dynamicTexCoords = FloatArray(8)
    private val dynamicVertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val dynamicTexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private val overlayBitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val overlayCanvas = Canvas(overlayBitmap)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val bitmapCache = LinkedHashMap<String, Bitmap?>(8, 0.75f, true)
    private var lastCameraBitmap: Bitmap? = null
    private var overlayTextureInitialized = false

    private val imagePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val bgFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    fun setPreviewMirrorSurface(surface: Surface?) {
        pendingPreviewSurface.set(surface)
        previewSurfaceDirty.set(true)
    }

    fun initOnGlThread() {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(eglDisplay != EGL14.EGL_NO_DISPLAY) { "Unable to get EGL14 display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) { "Unable to initialize EGL14" }

        val attribList = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        check(EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, configs.size, numConfigs, 0)) {
            "Unable to find suitable EGLConfig"
        }
        val config = configs[0] ?: error("Null EGLConfig")
        eglConfig = config

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
        check(eglContext != EGL14.EGL_NO_CONTEXT) { "Failed to create EGLContext" }

        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        encoderEglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, encoderInputSurface, surfaceAttribs, 0)
        check(encoderEglSurface != EGL14.EGL_NO_SURFACE) { "Failed to create EGLSurface" }

        check(EGL14.eglMakeCurrent(eglDisplay, encoderEglSurface, encoderEglSurface, eglContext)) {
            "eglMakeCurrent failed"
        }

        oesProgram = createProgram(OES_VERTEX_SHADER, OES_FRAGMENT_SHADER)
        oesPosHandle = GLES20.glGetAttribLocation(oesProgram, "aPosition")
        oesTexHandle = GLES20.glGetAttribLocation(oesProgram, "aTexCoord")
        oesMatrixHandle = GLES20.glGetUniformLocation(oesProgram, "uStMatrix")
        oesSamplerHandle = GLES20.glGetUniformLocation(oesProgram, "uTexture")
        oesAlphaHandle = GLES20.glGetUniformLocation(oesProgram, "uAlpha")

        rgbaProgram = createProgram(RGBA_VERTEX_SHADER, RGBA_FRAGMENT_SHADER)
        rgbaPosHandle = GLES20.glGetAttribLocation(rgbaProgram, "aPosition")
        rgbaTexHandle = GLES20.glGetAttribLocation(rgbaProgram, "aTexCoord")
        rgbaSamplerHandle = GLES20.glGetUniformLocation(rgbaProgram, "uTexture")
        rgbaAlphaHandle = GLES20.glGetUniformLocation(rgbaProgram, "uAlpha")

        val texArr = IntArray(1)
        GLES20.glGenTextures(1, texArr, 0)
        overlayTexId = texArr[0]
        configureRgbaTexture(overlayTexId)

        val fboPairA = createOffscreenFbo(width, height)
        fboA = fboPairA.first
        fboTexA = fboPairA.second

        val fboPairB = createOffscreenFbo(width, height)
        fboB = fboPairB.first
        fboTexB = fboPairB.second
    }

    private fun configureRgbaTexture(texId: Int) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun createOffscreenFbo(w: Int, h: Int): Pair<Int, Int> {
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        configureRgbaTexture(tex[0])
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
        )

        val fbo = IntArray(1)
        GLES20.glGenFramebuffers(1, fbo, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[0])
        GLES20.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, tex[0], 0
        )
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        return fbo[0] to tex[0]
    }

    private fun ensureOesSlot(sourceId: String): OesSourceSlot {
        oesSlots[sourceId]?.let { return it }
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        val texId = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        val st = SurfaceTexture(texId)
        st.setDefaultBufferSize(width, height)
        val surf = Surface(st)
        val slot = OesSourceSlot(sourceId, texId, st, surf)
        st.setOnFrameAvailableListener {
            slot.framePending.set(true)
            slot.hasReceivedFrame = true
        }
        oesSlots[sourceId] = slot
        mediaController?.attachSlotStreamSurface(sourceId, surf)
        return slot
    }

    private fun syncOesSlotsAcrossAllScenes(allScenes: List<ObsScene>) {
        val activeLinkIds = buildSet {
            allScenes.forEach { scene ->
                scene.sources.forEach { src ->
                    val usesVideoSurface = (src.type == SourceType.STREAM_LINK ||
                        src.type == SourceType.ANIMATION_BACKGROUND) &&
                        src.isVisible && !src.activeMediaUri.isNullOrBlank()
                    if (usesVideoSurface) {
                        add(src.id)
                    }
                }
            }
        }
        activeLinkIds.forEach { id -> ensureOesSlot(id) }

        val stale = oesSlots.keys.filter { it !in activeLinkIds }
        stale.forEach { id ->
            oesSlots.remove(id)?.let { slot ->
                mediaController?.detachSlotStreamSurface(id, slot.surface)
                runCatching { slot.surface.release() }
                runCatching { slot.surfaceTexture.release() }
                runCatching { GLES20.glDeleteTextures(1, intArrayOf(slot.texId), 0) }
            }
        }

        // Drain pending frames on all pre-warmed slots so BufferQueues never stall
        oesSlots.values.forEach { slot ->
            if (slot.framePending.compareAndSet(true, false)) {
                runCatching {
                    slot.surfaceTexture.updateTexImage()
                    slot.surfaceTexture.getTransformMatrix(slot.stMatrix)
                }
            }
        }
    }

    private fun syncPreviewEglSurfaceIfNeeded() {
        if (!previewSurfaceDirty.compareAndSet(true, false)) return
        val nextSurface = pendingPreviewSurface.get()
        if (nextSurface === boundPreviewSurface &&
            (nextSurface == null || (nextSurface.isValid && previewEglSurface != EGL14.EGL_NO_SURFACE))
        ) {
            return
        }
        if (previewEglSurface != EGL14.EGL_NO_SURFACE) {
            runCatching { EGL14.eglDestroySurface(eglDisplay, previewEglSurface) }
            previewEglSurface = EGL14.EGL_NO_SURFACE
        }
        boundPreviewSurface = nextSurface
        val cfg = eglConfig
        if (cfg != null && nextSurface != null && nextSurface.isValid) {
            previewEglSurface = runCatching {
                EGL14.eglCreateWindowSurface(
                    eglDisplay,
                    cfg,
                    nextSurface,
                    intArrayOf(EGL14.EGL_NONE),
                    0
                )
            }.getOrDefault(EGL14.EGL_NO_SURFACE)
        }
    }

    /**
     * Legacy single-scene signature kept compatible.
     */
    fun renderFrame(
        scene: ObsScene?,
        hasCameraPermission: Boolean,
        presentationTimeNs: Long = System.nanoTime()
    ) {
        renderMultiSceneFrame(
            allScenes = listOfNotNull(scene),
            activeScene = scene,
            previousScene = null,
            transitionStartNs = 0L,
            transitionMode = SceneTransitionMode.CUT,
            hasCameraPermission = hasCameraPermission,
            presentationTimeNs = presentationTimeNs
        )
    }

    fun renderMultiSceneFrame(
        allScenes: List<ObsScene>,
        activeScene: ObsScene?,
        previousScene: ObsScene?,
        transitionStartNs: Long,
        transitionMode: SceneTransitionMode,
        hasCameraPermission: Boolean,
        presentationTimeNs: Long = System.nanoTime()
    ) {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return

        EGL14.eglMakeCurrent(eglDisplay, encoderEglSurface, encoderEglSurface, eglContext)
        syncPreviewEglSurfaceIfNeeded()
        syncOesSlotsAcrossAllScenes(allScenes)

        // Capture live camera frame once if active or transitioning scene needs Webcam
        val needsCamera = (activeScene?.isVisible == true &&
            activeScene.sources.any { it.type == SourceType.WEBCAM && it.isVisible }) ||
            (previousScene?.isVisible == true &&
                previousScene.sources.any { it.type == SourceType.WEBCAM && it.isVisible })
        var cameraFrame: Bitmap? = null
        if (needsCamera && hasCameraPermission) {
            if (StreamCaptureManager.isAppInForeground()) {
                val freshCam = captureCameraPreviewBitmap()
                if (freshCam != null && !freshCam.isRecycled) {
                    lastCameraBitmap?.recycle()
                    lastCameraBitmap = freshCam
                }
            }
            cameraFrame = lastCameraBitmap?.takeIf { !it.isRecycled }
        }

        val statuses = mediaController?.slotStatuses?.value.orEmpty()
        val nowNs = presentationTimeNs
        val elapsedFadeNs = nowNs - transitionStartNs
        val isFading = transitionMode == SceneTransitionMode.FADE &&
            previousScene != null &&
            previousScene.id != activeScene?.id &&
            transitionStartNs > 0L &&
            elapsedFadeNs in 0L until FADE_DURATION_NS
        val fadeAlpha = if (isFading) (elapsedFadeNs.toFloat() / FADE_DURATION_NS.toFloat()).coerceIn(0f, 1f) else 1f

        if (isFading && fboA != 0 && fboB != 0) {
            // Render previous scene into fboA and active scene into fboB
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboA)
            drawSceneContents(width, height, previousScene, cameraFrame, statuses, nowNs)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboB)
            drawSceneContents(width, height, activeScene, cameraFrame, statuses, nowNs)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        }

        // Draw to encoder output surface with unified Master Clock presentation timestamp
        if (isFading && fboA != 0 && fboB != 0) {
            drawFadeComposite(width, height, fadeAlpha)
        } else {
            drawSceneContents(width, height, activeScene, cameraFrame, statuses, nowNs)
        }
        EGLExt.eglPresentationTimeANDROID(eglDisplay, encoderEglSurface, presentationTimeNs)
        EGL14.eglSwapBuffers(eglDisplay, encoderEglSurface)

        // Mirror exact same composited output to Preview TextureView Surface
        val pSurf = previewEglSurface
        val rawPrev = boundPreviewSurface
        if (pSurf != EGL14.EGL_NO_SURFACE && rawPrev != null && rawPrev.isValid) {
            val switched = runCatching {
                EGL14.eglMakeCurrent(eglDisplay, pSurf, pSurf, eglContext)
            }.getOrDefault(false)
            if (switched) {
                val pDims = IntArray(2)
                EGL14.eglQuerySurface(eglDisplay, pSurf, EGL14.EGL_WIDTH, pDims, 0)
                EGL14.eglQuerySurface(eglDisplay, pSurf, EGL14.EGL_HEIGHT, pDims, 1)
                val pw = pDims[0].coerceAtLeast(1)
                val ph = pDims[1].coerceAtLeast(1)
                if (isFading && fboA != 0 && fboB != 0) {
                    drawFadeComposite(pw, ph, fadeAlpha)
                } else {
                    drawSceneContents(pw, ph, activeScene, cameraFrame, statuses, nowNs)
                }
                val ok = EGL14.eglSwapBuffers(eglDisplay, pSurf)
                if (!ok) {
                    runCatching { EGL14.eglDestroySurface(eglDisplay, pSurf) }
                    previewEglSurface = EGL14.EGL_NO_SURFACE
                    boundPreviewSurface = null
                }
            }
            EGL14.eglMakeCurrent(eglDisplay, encoderEglSurface, encoderEglSurface, eglContext)
        }
    }

    private fun drawFadeComposite(targetW: Int, targetH: Int, alpha: Float) {
        GLES20.glViewport(0, 0, targetW, targetH)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glDisable(GLES20.GL_BLEND)
        drawFullRgbaTexture(fboTexA, 1f - alpha, useFboFlip = true)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE)
        drawFullRgbaTexture(fboTexB, alpha, useFboFlip = true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    /**
     * Renders an entire scene strictly adhering to `scene.sources` list index order (0 -> bottom, last -> top).
     */
    private fun drawSceneContents(
        surfaceW: Int,
        surfaceH: Int,
        scene: ObsScene?,
        cameraFrame: Bitmap?,
        statuses: Map<String, LinkSourceRuntimeStatus>,
        frameNowNs: Long
    ) {
        GLES20.glViewport(0, 0, surfaceW, surfaceH)
        GLES20.glClearColor(0.01f, 0.02f, 0.05f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (scene == null || !scene.isVisible) {
            overlayCanvas.drawColor(Color.parseColor("#020409"))
            uploadAndDrawOverlay(alpha = 1f, blend = false)
            return
        }

        // Strict user-controlled `scene.sources` layer ordering (index 0 = bottom, last = top)
        val visibleSources = scene.sources.filter { it.isVisible }
        val hasWebcam = visibleSources.any { it.type == SourceType.WEBCAM }
        val hasFullscreenOpaqueMedia = visibleSources.any {
            val isMediaVideo = it.type == SourceType.STREAM_LINK || it.type == SourceType.ANIMATION_BACKGROUND
            (isMediaVideo &&
                it.widthFraction >= 0.98f &&
                it.heightFraction >= 0.98f &&
                it.activeMediaUri != null &&
                oesSlots[it.id]?.hasReceivedFrame == true &&
                statuses[it.id]?.showPleaseWait != true) ||
                (it.type == SourceType.ANIMATION_BACKGROUND && it.activeMediaUri == null && it.animationFullScreen && it.opacity >= 0.98f)
        }

        // Layer 0: Base backdrop (when not occluded by fullscreen active video/animation)
        if (!hasFullscreenOpaqueMedia) {
            drawStudioBackdrop(overlayCanvas, scene.visualVariant, hasWebcam)
            uploadAndDrawOverlay(alpha = 1f, blend = false)
        }

        // Draw every visible source strictly in `scene.sources` layer order
        var i = 0
        while (i < visibleSources.size) {
            val src = visibleSources[i]
            val isVideoCapable = src.type == SourceType.STREAM_LINK || src.type == SourceType.ANIMATION_BACKGROUND
            val slot = if (isVideoCapable) oesSlots[src.id] else null
            val status = statuses[src.id]
            if (isVideoCapable &&
                src.activeMediaUri != null &&
                slot != null &&
                slot.hasReceivedFrame &&
                status?.showPleaseWait != true &&
                status?.errorMessage == null
            ) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                drawOesSourceQuad(
                    slot = slot,
                    source = src,
                    targetW = surfaceW,
                    targetH = surfaceH,
                    status = status
                )
                i++
            } else {
                // Batch contiguous Canvas-based layers (Animation / Image / Webcam / Text / Logo / Please wait)
                overlayCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                var drewAnything = false
                while (i < visibleSources.size) {
                    val cur = visibleSources[i]
                    val curIsVideoCapable = cur.type == SourceType.STREAM_LINK || cur.type == SourceType.ANIMATION_BACKGROUND
                    val curSlot = if (curIsVideoCapable) oesSlots[cur.id] else null
                    val curStatus = statuses[cur.id]
                    val curIsOes = curIsVideoCapable &&
                        cur.activeMediaUri != null &&
                        curSlot != null &&
                        curSlot.hasReceivedFrame &&
                        curStatus?.showPleaseWait != true &&
                        curStatus?.errorMessage == null
                    if (curIsOes) break

                    when (cur.type) {
                        SourceType.STREAM_LINK -> {
                            if (curStatus?.showPleaseWait == true || curStatus?.errorMessage != null) {
                                drawPleaseWaitBox(overlayCanvas, cur, curStatus.errorMessage)
                                drewAnything = true
                            }
                        }
                        SourceType.ANIMATION_BACKGROUND -> {
                            AnimatedBackgroundRenderer.renderSource(
                                canvas = overlayCanvas,
                                source = cur,
                                containerWidth = width.toFloat(),
                                containerHeight = height.toFloat(),
                                nowNs = frameNowNs
                            )
                            drewAnything = true
                        }
                        SourceType.AUDIO_MP3 -> Unit
                        SourceType.IMAGE -> {
                            cur.imageUri?.let { uri ->
                                loadCachedBitmap(uri)?.let { bmp ->
                                    val dest = computeCanvasRect(cur)
                                    val save = overlayCanvas.save()
                                    if (cur.rotationDegrees != 0f) {
                                        overlayCanvas.rotate(cur.rotationDegrees, dest.centerX(), dest.centerY())
                                    }
                                    if (cur.isMirrored) {
                                        overlayCanvas.scale(-1f, 1f, dest.centerX(), dest.centerY())
                                    }
                                    imagePaint.alpha = (cur.opacity.coerceIn(0f, 1f) * 255).toInt()
                                    drawCenterCropBitmap(overlayCanvas, bmp, dest)
                                    imagePaint.alpha = 255
                                    overlayCanvas.restoreToCount(save)
                                    drewAnything = true
                                }
                            }
                        }
                        SourceType.WEBCAM -> {
                            if (cameraFrame != null && !cameraFrame.isRecycled) {
                                drawWebcamCanvas(overlayCanvas, cur, cameraFrame)
                                drewAnything = true
                            }
                        }
                        SourceType.TEXT -> {
                            if (cur.textOverlay.isNotBlank()) {
                                drawTextOverlay(overlayCanvas, cur, frameNowNs)
                                drewAnything = true
                            }
                        }
                        SourceType.LOGO -> {
                            drawLogoOverlay(overlayCanvas, cur)
                            drewAnything = true
                        }
                        SourceType.SCREEN_CAPTURE -> Unit
                    }
                    i++
                }
                if (drewAnything) {
                    uploadAndDrawOverlay(alpha = 1f, blend = true)
                }
            }
        }
    }

    private fun uploadAndDrawOverlay(alpha: Float, blend: Boolean) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, overlayTexId)
        if (!overlayTextureInitialized) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, overlayBitmap, 0)
            overlayTextureInitialized = true
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, overlayBitmap)
        }
        if (blend) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        } else {
            GLES20.glDisable(GLES20.GL_BLEND)
        }
        drawFullRgbaTexture(overlayTexId, alpha, useFboFlip = false)
    }

    private fun drawFullRgbaTexture(texId: Int, alpha: Float, useFboFlip: Boolean) {
        GLES20.glUseProgram(rgbaProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(rgbaSamplerHandle, 0)
        GLES20.glUniform1f(rgbaAlphaHandle, alpha)

        GLES20.glEnableVertexAttribArray(rgbaPosHandle)
        GLES20.glVertexAttribPointer(rgbaPosHandle, 2, GLES20.GL_FLOAT, false, 0, fullQuadVertices)
        GLES20.glEnableVertexAttribArray(rgbaTexHandle)
        GLES20.glVertexAttribPointer(
            rgbaTexHandle, 2, GLES20.GL_FLOAT, false, 0,
            if (useFboFlip) fboTexBuffer else rgbaTexBuffer
        )

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(rgbaPosHandle)
        GLES20.glDisableVertexAttribArray(rgbaTexHandle)
    }

    private fun drawOesSourceQuad(
        slot: OesSourceSlot,
        source: ObsSource,
        targetW: Int,
        targetH: Int,
        status: LinkSourceRuntimeStatus?
    ) {
        val boxLeft = source.posX.coerceIn(0f, 0.95f)
        val boxTop = source.posY.coerceIn(0f, 0.95f)
        val boxW = source.widthFraction.coerceIn(0.1f, 1f - boxLeft)
        val boxH = source.heightFraction.coerceIn(0.1f, 1f - boxTop)

        val dims = mediaController?.getSlotVideoSize(source.id) ?: (0 to 0)
        val vw = if (dims.first > 0) dims.first else (status?.width ?: 0)
        val vh = if (dims.second > 0) dims.second else (status?.height ?: 0)

        var sx = 1f
        var sy = 1f
        val boxPixelW = targetW * boxW
        val boxPixelH = targetH * boxH
        if (vw > 0 && vh > 0 && boxPixelW > 0f && boxPixelH > 0f) {
            val outAspect = boxPixelW / boxPixelH
            val vidAspect = vw.toFloat() / vh.toFloat()
            when (source.mediaScaleMode) {
                MediaScaleMode.FIT -> {
                    if (vidAspect > outAspect) sy = outAspect / vidAspect else sx = vidAspect / outAspect
                }
                MediaScaleMode.FILL -> {
                    if (vidAspect > outAspect) sx = vidAspect / outAspect else sy = outAspect / vidAspect
                }
                MediaScaleMode.STRETCH -> Unit
            }
        }

        // Convert box rect in [0..1] top-left coords to NDC [-1..1] bottom-left coords
        val boxCenterNdcX = (boxLeft + boxW * 0.5f) * 2f - 1f
        val boxCenterNdcY = 1f - (boxTop + boxH * 0.5f) * 2f
        val halfNdcW = boxW * sx
        val halfNdcH = boxH * sy

        val rad = Math.toRadians((-source.rotationDegrees).toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val aspect = targetW.toFloat() / targetH.toFloat()

        val corners = arrayOf(
            -halfNdcW to -halfNdcH,
            halfNdcW to -halfNdcH,
            -halfNdcW to halfNdcH,
            halfNdcW to halfNdcH
        )
        for (idx in 0 until 4) {
            val lx = corners[idx].first
            val ly = corners[idx].second
            val rx = if (source.rotationDegrees != 0f) {
                (lx * aspect * cosA - ly * sinA) / aspect
            } else lx
            val ry = if (source.rotationDegrees != 0f) {
                lx * aspect * sinA + ly * cosA
            } else ly
            dynamicVertexCoords[idx * 2] = boxCenterNdcX + rx
            dynamicVertexCoords[idx * 2 + 1] = boxCenterNdcY + ry
        }
        dynamicVertexBuffer.clear()
        dynamicVertexBuffer.put(dynamicVertexCoords)
        dynamicVertexBuffer.position(0)

        // Apply crop + zoom + mirror onto UV coordinates
        val cL = source.cropLeft.coerceIn(0f, 0.45f)
        val cR = source.cropRight.coerceIn(0f, 0.45f)
        val cT = source.cropTop.coerceIn(0f, 0.45f)
        val cB = source.cropBottom.coerceIn(0f, 0.45f)
        val zoom = source.zoomScale.coerceIn(1f, 3f)
        val centerU = (cL + (1f - cR)) * 0.5f
        val centerV = (cB + (1f - cT)) * 0.5f
        val spanU = ((1f - cR) - cL) / zoom
        val spanV = ((1f - cT) - cB) / zoom
        var u0 = (centerU - spanU * 0.5f).coerceIn(0f, 1f)
        var u1 = (centerU + spanU * 0.5f).coerceIn(0f, 1f)
        val v0 = (centerV - spanV * 0.5f).coerceIn(0f, 1f)
        val v1 = (centerV + spanV * 0.5f).coerceIn(0f, 1f)
        if (source.isMirrored) {
            val tmp = u0
            u0 = u1
            u1 = tmp
        }

        dynamicTexCoords[0] = u0; dynamicTexCoords[1] = v0
        dynamicTexCoords[2] = u1; dynamicTexCoords[3] = v0
        dynamicTexCoords[4] = u0; dynamicTexCoords[5] = v1
        dynamicTexCoords[6] = u1; dynamicTexCoords[7] = v1
        dynamicTexBuffer.clear()
        dynamicTexBuffer.put(dynamicTexCoords)
        dynamicTexBuffer.position(0)

        GLES20.glUseProgram(oesProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, slot.texId)
        GLES20.glUniform1i(oesSamplerHandle, 0)
        GLES20.glUniform1f(oesAlphaHandle, source.opacity.coerceIn(0.1f, 1f))
        GLES20.glUniformMatrix4fv(oesMatrixHandle, 1, false, slot.stMatrix, 0)

        GLES20.glEnableVertexAttribArray(oesPosHandle)
        GLES20.glVertexAttribPointer(oesPosHandle, 2, GLES20.GL_FLOAT, false, 0, dynamicVertexBuffer)
        GLES20.glEnableVertexAttribArray(oesTexHandle)
        GLES20.glVertexAttribPointer(oesTexHandle, 2, GLES20.GL_FLOAT, false, 0, dynamicTexBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(oesPosHandle)
        GLES20.glDisableVertexAttribArray(oesTexHandle)
    }

    private fun computeCanvasRect(src: ObsSource): RectF {
        val left = src.posX.coerceIn(0f, 0.95f) * width
        val top = src.posY.coerceIn(0f, 0.95f) * height
        val w = src.widthFraction.coerceIn(0.1f, 1f) * width
        val h = src.heightFraction.coerceIn(0.1f, 1f) * height
        return RectF(left, top, (left + w).coerceAtMost(width.toFloat()), (top + h).coerceAtMost(height.toFloat()))
    }

    private fun drawPleaseWaitBox(c: Canvas, source: ObsSource, errorDetail: String?) {
        val rect = computeCanvasRect(source)
        bgFillPaint.color = Color.argb(235, 6, 16, 36)
        c.drawRect(rect, bgFillPaint)
        strokePaint.color = Color.parseColor("#FFA000")
        strokePaint.strokeWidth = maxOf(2f, height * 0.004f)
        c.drawRect(rect, strokePaint)

        val scale = height / 240f
        textPaint.color = Color.WHITE
        textPaint.textSize = 14f * scale
        val label = "Please wait"
        val tw = textPaint.measureText(label)
        val cx = rect.centerX()
        val cy = rect.centerY()
        c.drawText(label, cx - tw / 2f, cy, textPaint)

        if (!errorDetail.isNullOrBlank()) {
            textPaint.color = Color.parseColor("#80D8FF")
            textPaint.textSize = 9.5f * scale
            val sub = source.name
            val sw = textPaint.measureText(sub)
            c.drawText(sub, cx - sw / 2f, cy + 16f * scale, textPaint)
        }
    }

    private fun drawWebcamCanvas(c: Canvas, webcamSource: ObsSource, cameraFrame: Bitmap) {
        imagePaint.alpha = (webcamSource.opacity.coerceIn(0f, 1f) * 255).toInt()
        if (webcamSource.isWebcamFullScreen) {
            val dest = RectF(0f, 0f, width.toFloat(), height.toFloat())
            val save = c.save()
            if (webcamSource.isMirrored) c.scale(-1f, 1f, dest.centerX(), dest.centerY())
            drawCenterCropBitmap(c, cameraFrame, dest)
            c.restoreToCount(save)
        } else {
            val pipW = width * webcamSource.webcamWidthPercent.coerceIn(0.2f, 0.85f)
            val pipH = pipW * 0.75f
            val maxX = (width - pipW).coerceAtLeast(0f)
            val maxY = (height - pipH).coerceAtLeast(0f)
            val curX = maxX * webcamSource.webcamPosX.coerceIn(0f, 1f)
            val curY = maxY * webcamSource.webcamPosY.coerceIn(0f, 1f)
            val pipRect = RectF(curX, curY, curX + pipW, curY + pipH)
            val radius = height * 0.02f

            val save = c.save()
            if (webcamSource.rotationDegrees != 0f) {
                c.rotate(webcamSource.rotationDegrees, pipRect.centerX(), pipRect.centerY())
            }
            val clipPath = Path().apply { addRoundRect(pipRect, radius, radius, Path.Direction.CW) }
            c.clipPath(clipPath)
            if (webcamSource.isMirrored) {
                c.scale(-1f, 1f, pipRect.centerX(), pipRect.centerY())
            }
            drawCenterCropBitmap(c, cameraFrame, pipRect)
            c.restoreToCount(save)

            strokePaint.color = Color.parseColor("#00E5FF")
            strokePaint.strokeWidth = maxOf(2.5f, height * 0.004f)
            c.drawRoundRect(pipRect, radius, radius, strokePaint)
        }
        imagePaint.alpha = 255
    }

    private fun drawStudioBackdrop(c: Canvas, variant: Int, hasWebcam: Boolean) {
        val accent = when (variant % 5) {
            1 -> Color.parseColor("#00E5FF")
            2 -> Color.parseColor("#2979FF")
            3 -> Color.parseColor("#00B0FF")
            4 -> Color.parseColor("#536DFE")
            else -> Color.parseColor("#00D4FF")
        }
        val accentDim = Color.argb(105, Color.red(accent), Color.green(accent), Color.blue(accent))
        val cx = width * 0.5f
        val cy = height * 0.48f

        bgFillPaint.shader = RadialGradient(
            cx,
            height * 0.46f,
            maxOf(width, height) * 0.68f,
            intArrayOf(accentDim, Color.parseColor("#061B42"), Color.parseColor("#020714")),
            null,
            Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgFillPaint)
        bgFillPaint.shader = null

        val r = minOf(width, height) * 0.36f
        strokePaint.color = Color.argb(64, Color.red(accent), Color.green(accent), Color.blue(accent))
        strokePaint.strokeWidth = maxOf(2f, height * 0.004f)
        c.drawCircle(cx, cy, r * 1.15f, strokePaint)

        strokePaint.color = Color.argb(115, Color.red(accent), Color.green(accent), Color.blue(accent))
        strokePaint.strokeWidth = maxOf(2.5f, height * 0.005f)
        c.drawCircle(cx, cy, r * 0.88f, strokePaint)

        strokePaint.color = Color.argb(165, Color.red(accent), Color.green(accent), Color.blue(accent))
        val arcRect = RectF(cx - r * 1.02f, cy - r * 1.02f, cx + r * 1.02f, cy + r * 1.02f)
        for (seg in 0 until 6) {
            c.drawArc(arcRect, seg * 60f + 10f, 36f, false, strokePaint)
        }

        if (hasWebcam) {
            val hoodPath = Path().apply {
                moveTo(cx, cy - r * 0.62f)
                quadTo(cx + r * 0.52f, cy - r * 0.2f, cx + r * 0.68f, height.toFloat())
                lineTo(cx - r * 0.68f, height.toFloat())
                quadTo(cx - r * 0.52f, cy - r * 0.2f, cx, cy - r * 0.62f)
                close()
            }
            bgFillPaint.shader = LinearGradient(
                0f, cy - r * 0.62f, 0f, height.toFloat(),
                Color.parseColor("#06152E"), Color.parseColor("#020816"),
                Shader.TileMode.CLAMP
            )
            c.drawPath(hoodPath, bgFillPaint)
            bgFillPaint.shader = null
            strokePaint.color = Color.argb(215, Color.red(accent), Color.green(accent), Color.blue(accent))
            c.drawPath(hoodPath, strokePaint)
        }
    }

    private fun drawTextOverlay(c: Canvas, textSource: ObsSource, frameNowNs: Long) {
        val scale = height / 240f
        val alphaByte = (textSource.opacity.coerceIn(0f, 1f) * 255).toInt()
        val baseColor = textSource.textColorHex.toInt()

        textPaint.typeface = when (textSource.textFontFamily) {
            TextFontFamily.DEFAULT -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            TextFontFamily.SANS_SERIF -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            TextFontFamily.SERIF -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            TextFontFamily.MONOSPACE -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            TextFontFamily.BOLD_CONDENSED -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
        }
        textPaint.color = Color.argb(
            ((Color.alpha(baseColor) * alphaByte) / 255).coerceIn(0, 255),
            Color.red(baseColor),
            Color.green(baseColor),
            Color.blue(baseColor)
        )
        textPaint.textSize = (textSource.textSizeSp.coerceIn(8f, 36f) * scale)
        if (textSource.textHasShadow) {
            textPaint.setShadowLayer(3f * scale, 1.5f * scale, 1.5f * scale, Color.argb((200 * alphaByte) / 255, 0, 0, 0))
        } else {
            textPaint.clearShadowLayer()
        }

        val safeMarginH = 16f * scale
        val safeMarginV = 10f * scale
        val padH = 12f * scale
        val padV = 6f * scale
        val corner = 6f * scale
        val fm = textPaint.fontMetrics
        val textHeight = fm.descent - fm.ascent
        val pillHeight = textHeight + padV * 2f

        val top = (safeMarginV + (height - pillHeight - safeMarginV * 2f) * textSource.textPosY.coerceIn(0.05f, 0.96f))
            .coerceIn(safeMarginV, (height - pillHeight - safeMarginV).coerceAtLeast(safeMarginV))
        val bottom = top + pillHeight
        val baseline = top + padV - fm.ascent

        val bgRaw = textSource.textBgColorHex.toInt()
        val bgAlpha = (textSource.textBgOpacity.coerceIn(0f, 1f) * alphaByte).toInt().coerceIn(0, 255)
        bgFillPaint.color = Color.argb(bgAlpha, Color.red(bgRaw), Color.green(bgRaw), Color.blue(bgRaw))
        strokePaint.color = Color.argb((bgAlpha * 0.8f).toInt().coerceIn(0, 255), 0, 212, 255)
        strokePaint.strokeWidth = maxOf(1.5f, 0.8f * scale)

        val saveRot = c.save()
        if (textSource.rotationDegrees != 0f) {
            c.rotate(textSource.rotationDegrees, width * 0.5f, (top + bottom) * 0.5f)
        }

        if (textSource.isTextScrolling) {
            val pillRect = RectF(safeMarginH, top, width - safeMarginH, bottom)
            if (bgAlpha > 0) {
                c.drawRoundRect(pillRect, corner, corner, bgFillPaint)
                c.drawRoundRect(pillRect, corner, corner, strokePaint)
            }

            val textWidth = textPaint.measureText(textSource.textOverlay)
            val gap = 48f * scale
            val cycleSpan = (textWidth + gap).coerceAtLeast(pillRect.width())
            val speedPxPerSec = (68f * scale) * textSource.scrollSpeed.coerceIn(0.3f, 3.0f)
            val offsetPx = ((frameNowNs / 1_000_000_000.0) * speedPxPerSec) % cycleSpan

            val saveClip = c.save()
            c.clipRect(pillRect)
            if (textSource.textScrollDirection == TextScrollDirection.RIGHT_TO_LEFT) {
                var x = pillRect.left - offsetPx.toFloat()
                while (x < pillRect.right) {
                    c.drawText(textSource.textOverlay, x, baseline, textPaint)
                    x += cycleSpan
                }
            } else {
                var x = pillRect.left + offsetPx.toFloat() - cycleSpan
                while (x < pillRect.right) {
                    c.drawText(textSource.textOverlay, x, baseline, textPaint)
                    x += cycleSpan
                }
            }
            c.restoreToCount(saveClip)
        } else {
            val maxInnerW = (width - safeMarginH * 2f - padH * 2f).coerceAtLeast(40f)
            val measuredW = textPaint.measureText(textSource.textOverlay)
            val textWidth = minOf(measuredW, maxInnerW)
            val pillW = textWidth + padH * 2f
            val minLeft = safeMarginH
            val maxLeft = (width - safeMarginH - pillW).coerceAtLeast(minLeft)
            val left = (minLeft + (maxLeft - minLeft) * textSource.textPosX.coerceIn(0.03f, 0.97f))
                .coerceIn(minLeft, maxLeft)
            val pillRect = RectF(left, top, left + pillW, bottom)
            if (bgAlpha > 0) {
                c.drawRoundRect(pillRect, corner, corner, bgFillPaint)
                c.drawRoundRect(pillRect, corner, corner, strokePaint)
            }

            val drawX = when (textSource.textAlignment) {
                TextAlignmentMode.LEFT -> left + padH
                TextAlignmentMode.CENTER -> left + (pillW - measuredW).coerceAtLeast(padH * 2f) * 0.5f
                TextAlignmentMode.RIGHT -> (left + pillW - padH - measuredW).coerceAtLeast(left + padH)
            }
            val saveClip = c.save()
            c.clipRect(pillRect)
            c.drawText(textSource.textOverlay, drawX, baseline, textPaint)
            c.restoreToCount(saveClip)
        }
        textPaint.clearShadowLayer()
        c.restoreToCount(saveRot)
    }

    private fun drawLogoOverlay(c: Canvas, logoSource: ObsSource) {
        val scale = height / 240f
        val alphaByte = (logoSource.opacity.coerceIn(0f, 1f) * 255).toInt()
        val sizePx = (logoSource.logoSizeDp.coerceIn(20, 120) * scale)
        val maxX = (width - sizePx).coerceAtLeast(0f)
        val maxY = (height - sizePx).coerceAtLeast(0f)
        val curX = maxX * logoSource.logoPosX.coerceIn(0f, 1f)
        val curY = maxY * logoSource.logoPosY.coerceIn(0f, 1f)
        val rect = RectF(curX, curY, curX + sizePx, curY + sizePx)
        val cx = rect.centerX()
        val cy = rect.centerY()
        val radius = sizePx / 2f

        val save = c.save()
        if (logoSource.rotationDegrees != 0f) {
            c.rotate(logoSource.rotationDegrees, cx, cy)
        }
        bgFillPaint.color = Color.argb((187 * alphaByte) / 255, 5, 18, 40)
        c.drawCircle(cx, cy, radius, bgFillPaint)

        val logoBmp = logoSource.logoUri?.let { loadCachedBitmap(it) }
        if (logoBmp != null && !logoBmp.isRecycled) {
            imagePaint.alpha = alphaByte
            val clipSave = c.save()
            val clipPath = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
            c.clipPath(clipPath)
            drawCenterCropBitmap(c, logoBmp, rect)
            c.restoreToCount(clipSave)
            imagePaint.alpha = 255
        } else {
            textPaint.color = Color.argb(alphaByte, 0, 229, 255)
            textPaint.textSize = sizePx * 0.5f
            val star = "★"
            val w = textPaint.measureText(star)
            val fm = textPaint.fontMetrics
            c.drawText(star, cx - w / 2f, cy - (fm.ascent + fm.descent) / 2f, textPaint)
        }

        strokePaint.color = Color.argb((230 * alphaByte) / 255, 0, 229, 255)
        strokePaint.strokeWidth = maxOf(2f, 1.2f * scale)
        c.drawCircle(cx, cy, radius, strokePaint)
        c.restoreToCount(save)
    }

    private fun drawCenterCropBitmap(c: Canvas, src: Bitmap, dest: RectF) {
        if (src.width <= 0 || src.height <= 0 || dest.width() <= 0f || dest.height() <= 0f) return
        val srcAspect = src.width.toFloat() / src.height.toFloat()
        val destAspect = dest.width() / dest.height()
        val srcRect = if (srcAspect > destAspect) {
            val cropW = (src.height * destAspect).roundToInt().coerceIn(1, src.width)
            val left = (src.width - cropW) / 2
            Rect(left, 0, left + cropW, src.height)
        } else {
            val cropH = (src.width / destAspect).roundToInt().coerceIn(1, src.height)
            val top = (src.height - cropH) / 2
            Rect(0, top, src.width, top + cropH)
        }
        c.drawBitmap(src, srcRect, dest, imagePaint)
    }

    private fun loadCachedBitmap(uriString: String): Bitmap? {
        if (bitmapCache.containsKey(uriString)) {
            return bitmapCache[uriString]?.takeIf { !it.isRecycled }
        }
        val decoded = runCatching {
            val uri = Uri.parse(uriString)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val src = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val ratio = minOf(width.toFloat() / w, height.toFloat() / h, 1f)
                    decoder.setTargetSize(
                        (w * ratio).roundToInt().coerceAtLeast(1),
                        (h * ratio).roundToInt().coerceAtLeast(1)
                    )
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } else {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            }
        }.getOrNull()

        if (bitmapCache.size >= 6) {
            val oldestKey = bitmapCache.keys.firstOrNull()
            if (oldestKey != null) {
                bitmapCache.remove(oldestKey)?.recycle()
            }
        }
        bitmapCache[uriString] = decoded
        return decoded
    }

    private fun captureCameraPreviewBitmap(): Bitmap? {
        val previewView = StreamCaptureManager.getCameraPreviewView() ?: return null
        val latch = CountDownLatch(1)
        var captured: Bitmap? = null
        mainHandler.post {
            captured = runCatching {
                if (previewView.isAttachedToWindow && previewView.width > 0 && previewView.height > 0) {
                    previewView.bitmap
                } else null
            }.getOrNull()
            latch.countDown()
        }
        runCatching { latch.await(16, TimeUnit.MILLISECONDS) }
        return captured
    }

    fun releaseOnGlThread() {
        oesSlots.values.forEach { slot ->
            mediaController?.detachSlotStreamSurface(slot.sourceId, slot.surface)
            runCatching { slot.surface.release() }
            runCatching { slot.surfaceTexture.release() }
            runCatching { GLES20.glDeleteTextures(1, intArrayOf(slot.texId), 0) }
        }
        oesSlots.clear()

        runCatching {
            if (overlayTexId != 0) GLES20.glDeleteTextures(1, intArrayOf(overlayTexId), 0)
            if (fboTexA != 0) GLES20.glDeleteTextures(1, intArrayOf(fboTexA), 0)
            if (fboTexB != 0) GLES20.glDeleteTextures(1, intArrayOf(fboTexB), 0)
            if (fboA != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fboA), 0)
            if (fboB != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fboB), 0)
            if (oesProgram != 0) GLES20.glDeleteProgram(oesProgram)
            if (rgbaProgram != 0) GLES20.glDeleteProgram(rgbaProgram)
        }
        overlayTexId = 0
        fboA = 0
        fboB = 0
        fboTexA = 0
        fboTexB = 0
        oesProgram = 0
        rgbaProgram = 0

        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (previewEglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, previewEglSurface)
            if (encoderEglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, encoderEglSurface)
            if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(eglDisplay)
        }
        previewEglSurface = EGL14.EGL_NO_SURFACE
        encoderEglSurface = EGL14.EGL_NO_SURFACE
        boundPreviewSurface = null
        eglContext = EGL14.EGL_NO_CONTEXT
        eglDisplay = EGL14.EGL_NO_DISPLAY

        lastCameraBitmap?.recycle()
        lastCameraBitmap = null
        bitmapCache.values.forEach { it?.recycle() }
        bitmapCache.clear()
        overlayBitmap.recycle()
    }

    private fun createProgram(vertexSource: String, fragmentSource: String): Int {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vShader)
        GLES20.glAttachShader(prog, fShader)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] != GLES20.GL_TRUE) {
            val info = GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            error("GL link error: $info")
        }
        GLES20.glDeleteShader(vShader)
        GLES20.glDeleteShader(fShader)
        return prog
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val info = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("GL shader error: $info")
        }
        return shader
    }

    private fun floatArrayToBuffer(arr: FloatArray): FloatBuffer {
        return ByteBuffer.allocateDirect(arr.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(arr)
                position(0)
            }
    }
}
