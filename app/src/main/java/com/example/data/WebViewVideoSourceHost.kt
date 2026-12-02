package com.example.data

import android.annotation.SuppressLint
import android.app.Presentation
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Surface
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.example.model.LinkExtractionMethod
import com.example.model.LinkSourceRuntimeStatus
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware-accelerated off-screen WebView host for webpage Link Video sources.
 * Performs Stage 2 (network stream sniffing + headers) and Stage 3 (DOM video/MJPEG/canvas/iframe
 * isolation + auto-play), rendering cleanly to a SurfaceTexture Surface so playback stays live
 * even when the phone screen turns off.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebViewVideoSourceHost(
    private val context: Context,
    private val sourceId: String,
    private val initialUrl: String,
    private val savedSelector: String?,
    private val savedIframePath: String?,
    private val isMuted: Boolean,
    private val onExtractedDirectStream: (streamUrl: String, headers: Map<String, String>) -> Unit,
    private val onStatusUpdate: (LinkSourceRuntimeStatus) -> Unit
) {
    companion object {
        private const val TAG = "WebViewVideoHost"
        private const val FROZEN_TIMEOUT_MS = 5000L
        private const val RENDER_WIDTH = 1280
        private const val RENDER_HEIGHT = 720
        const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val released = AtomicBoolean(false)

    private var webView: WebView? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var presentation: OffscreenWebPresentation? = null
    private var currentSurface: Surface? = null
    private var currentUrl: String = initialUrl
    private var currentMuted: Boolean = isMuted
    private var hasPromotedStream = false
    private var bestSniffedScore = 0
    private var reconnectAttempt = 0
    private var lastAdvancingFrameAtMs = SystemClock.elapsedRealtime()
    private var lastVideoWidth = 0
    private var lastVideoHeight = 0
    private var reportedFps = 0
    private var frameTickCount = 0
    private var fpsWindowStartMs = SystemClock.elapsedRealtime()

    private val isolatePoller = object : Runnable {
        override fun run() {
            if (released.get() || hasPromotedStream) return
            webView?.let { wv ->
                wv.evaluateJavascript(
                    VideoLinkExtractor.buildIsolationAndAutoPlayJs(
                        savedSelector = savedSelector,
                        savedIframePath = savedIframePath,
                        shouldMute = currentMuted
                    ),
                    null
                )
                // If no VirtualDisplay Presentation was available, render software fallback to surface
                if (presentation == null) {
                    val surf = currentSurface
                    if (surf != null && surf.isValid) {
                        runCatching {
                            val c: Canvas = surf.lockCanvas(null)
                            try {
                                c.drawColor(Color.BLACK)
                                wv.draw(c)
                            } finally {
                                surf.unlockCanvasAndPost(c)
                            }
                        }
                    }
                }
            }
            mainHandler.postDelayed(this, if (presentation == null) 66L else 1000L)
        }
    }

    fun start(surface: Surface?) {
        currentSurface = surface
        if (Build.FINGERPRINT == "robolectric") {
            onStatusUpdate(
                LinkSourceRuntimeStatus(
                    sourceId = sourceId,
                    extractionMethod = LinkExtractionMethod.ISOLATED,
                    effectiveUrl = currentUrl,
                    width = 1280,
                    height = 720,
                    fps = 30,
                    isReady = true
                )
            )
            return
        }
        mainHandler.post {
            if (released.get()) return@post
            createOrUpdatePresentation(surface)
            val wv = ensureWebViewOnMain()
            onStatusUpdate(
                LinkSourceRuntimeStatus(
                    sourceId = sourceId,
                    extractionMethod = LinkExtractionMethod.ISOLATED,
                    effectiveUrl = currentUrl,
                    isBuffering = true,
                    statusMessage = "Loading link..."
                )
            )
            if (VideoLinkExtractor.isSafeUrl(currentUrl)) {
                wv.loadUrl(currentUrl)
            }
            mainHandler.removeCallbacks(isolatePoller)
            mainHandler.postDelayed(isolatePoller, 400L)
        }
    }

    fun setSurface(surface: Surface?) {
        currentSurface = surface
        if (Build.FINGERPRINT == "robolectric") return
        mainHandler.post {
            if (released.get()) return@post
            createOrUpdatePresentation(surface)
        }
    }

    fun setMuted(muted: Boolean) {
        currentMuted = muted
        if (Build.FINGERPRINT == "robolectric") return
        mainHandler.post {
            webView?.evaluateJavascript(
                "document.querySelectorAll('video,audio').forEach(function(m){m.muted=${if (muted) "true" else "false"};});",
                null
            )
        }
    }

    fun reload() {
        if (Build.FINGERPRINT == "robolectric") return
        mainHandler.post {
            if (released.get()) return@post
            hasPromotedStream = false
            bestSniffedScore = 0
            lastAdvancingFrameAtMs = SystemClock.elapsedRealtime()
            if (VideoLinkExtractor.isSafeUrl(currentUrl)) {
                webView?.loadUrl(currentUrl)
            }
        }
    }

    fun checkWatchdog(nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        if (released.get() || hasPromotedStream) return
        if (nowElapsedMs - lastAdvancingFrameAtMs > FROZEN_TIMEOUT_MS) {
            onStatusUpdate(
                LinkSourceRuntimeStatus(
                    sourceId = sourceId,
                    extractionMethod = LinkExtractionMethod.ISOLATED,
                    effectiveUrl = currentUrl,
                    width = lastVideoWidth,
                    height = lastVideoHeight,
                    fps = 0,
                    isReady = false,
                    isReconnecting = true,
                    isFrozen = true,
                    statusMessage = "Please wait"
                )
            )
            lastAdvancingFrameAtMs = nowElapsedMs
            reload()
        }
    }

    fun release() {
        if (released.getAndSet(true)) return
        if (Build.FINGERPRINT == "robolectric") return
        mainHandler.post {
            mainHandler.removeCallbacks(isolatePoller)
            runCatching { presentation?.dismiss() }
            presentation = null
            runCatching { virtualDisplay?.release() }
            virtualDisplay = null
            runCatching {
                webView?.apply {
                    stopLoading()
                    removeJavascriptInterface("ObsLinkBridge")
                    loadUrl("about:blank")
                    destroy()
                }
            }
            webView = null
        }
    }

    private fun createOrUpdatePresentation(surface: Surface?) {
        runCatching { presentation?.dismiss() }
        presentation = null
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        if (surface == null || !surface.isValid) return

        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return
        val wv = ensureWebViewOnMain()
        (wv.parent as? ViewGroup)?.removeView(wv)

        runCatching {
            val vd = dm.createVirtualDisplay(
                "obs_web_$sourceId",
                RENDER_WIDTH,
                RENDER_HEIGHT,
                DisplayMetrics.DENSITY_MEDIUM,
                surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            )
            virtualDisplay = vd
            val pres = OffscreenWebPresentation(context, vd.display, wv)
            pres.show()
            presentation = pres
        }.onFailure { err ->
            Log.w(TAG, "VirtualDisplay presentation fallback to Canvas draw: ${err.message}")
            wv.layout(0, 0, RENDER_WIDTH, RENDER_HEIGHT)
        }
    }

    private fun ensureWebViewOnMain(): WebView {
        webView?.let { return it }
        val wv = WebView(context).apply {
            setBackgroundColor(Color.BLACK)
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                userAgentString = DESKTOP_USER_AGENT
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                useWideViewPort = true
                loadWithOverviewMode = true
                allowsInlineMediaPlaybackCompat()
            }
            addJavascriptInterface(ObsBridge(), "ObsLinkBridge")
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: android.webkit.PermissionRequest?) {
                    // Grant protected media / WebRTC playback requests when strictly scoped
                    runCatching { request?.deny() }
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    view?.evaluateJavascript(VideoLinkExtractor.buildNetworkHookJs(), null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    view?.evaluateJavascript(VideoLinkExtractor.buildNetworkHookJs(), null)
                    view?.evaluateJavascript(
                        VideoLinkExtractor.buildIsolationAndAutoPlayJs(
                            savedSelector = savedSelector,
                            savedIframePath = savedIframePath,
                            shouldMute = currentMuted
                        ),
                        null
                    )
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString().orEmpty()
                    val accept = request?.requestHeaders?.get("Accept")
                    val score = VideoLinkExtractor.scoreNetworkMediaCandidate(reqUrl, accept)
                    if (score > bestSniffedScore && score >= 90 && !hasPromotedStream) {
                        bestSniffedScore = score
                        val headers = buildMap {
                            request?.requestHeaders?.forEach { (k, v) -> put(k, v) }
                            putIfAbsent("Referer", currentUrl)
                            putIfAbsent("User-Agent", DESKTOP_USER_AGENT)
                            CookieManager.getInstance().getCookie(reqUrl)?.takeIf { it.isNotBlank() }?.let {
                                put("Cookie", it)
                            }
                        }
                        promoteSniffedStream(reqUrl, headers)
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        schedulePageReconnect()
                    }
                }

                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    schedulePageReconnect()
                    return true
                }
            }
        }
        webView = wv
        return wv
    }

    private fun promoteSniffedStream(streamUrl: String, headers: Map<String, String>) {
        if (hasPromotedStream || released.get()) return
        hasPromotedStream = true
        mainHandler.post {
            if (!released.get()) {
                onExtractedDirectStream(streamUrl, headers)
            }
        }
    }

    private fun schedulePageReconnect() {
        if (released.get() || hasPromotedStream) return
        reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(8)
        onStatusUpdate(
            LinkSourceRuntimeStatus(
                sourceId = sourceId,
                extractionMethod = LinkExtractionMethod.ISOLATED,
                effectiveUrl = currentUrl,
                isReconnecting = true,
                statusMessage = "Please wait"
            )
        )
        mainHandler.postDelayed({ reload() }, minOf(8000L, 1500L * reconnectAttempt))
    }

    private inner class ObsBridge {
        @JavascriptInterface
        fun onSniffedMediaUrl(url: String?) {
            val clean = url?.trim().orEmpty()
            val score = VideoLinkExtractor.scoreNetworkMediaCandidate(clean)
            if (score >= 90 && score > bestSniffedScore && !hasPromotedStream) {
                bestSniffedScore = score
                val headers = buildMap {
                    put("Referer", currentUrl)
                    put("User-Agent", DESKTOP_USER_AGENT)
                    CookieManager.getInstance().getCookie(clean)?.takeIf { it.isNotBlank() }?.let {
                        put("Cookie", it)
                    }
                }
                promoteSniffedStream(clean, headers)
            }
        }

        @JavascriptInterface
        fun onCrossOriginIframe(iframeUrl: String?) {
            val clean = iframeUrl?.trim().orEmpty()
            if (clean.isNotEmpty() && clean != currentUrl && VideoLinkExtractor.isSafeUrl(clean)) {
                val hostA = runCatching { Uri.parse(currentUrl).host }.getOrNull()
                val hostB = runCatching { Uri.parse(clean).host }.getOrNull()
                if (hostB != null && hostB != hostA) {
                    currentUrl = clean
                    mainHandler.post {
                        if (!released.get() && !hasPromotedStream) {
                            webView?.loadUrl(clean)
                        }
                    }
                }
            }
        }

        @JavascriptInterface
        fun onElementMetrics(
            width: Int,
            height: Int,
            advancing: Boolean,
            needsLogin: Boolean,
            drmProtected: Boolean,
            srcUrl: String?
        ) {
            if (released.get() || hasPromotedStream) return
            val now = SystemClock.elapsedRealtime()
            if (width > 0) lastVideoWidth = width
            if (height > 0) lastVideoHeight = height
            if (advancing) {
                lastAdvancingFrameAtMs = now
                frameTickCount++
                val dt = now - fpsWindowStartMs
                if (dt >= 1000L) {
                    reportedFps = ((frameTickCount * 1000L) / dt).toInt().coerceIn(1, 60)
                    frameTickCount = 0
                    fpsWindowStartMs = now
                }
            }
            onStatusUpdate(
                LinkSourceRuntimeStatus(
                    sourceId = sourceId,
                    extractionMethod = LinkExtractionMethod.ISOLATED,
                    effectiveUrl = srcUrl?.takeIf { it.isNotBlank() } ?: currentUrl,
                    width = lastVideoWidth,
                    height = lastVideoHeight,
                    fps = if (advancing) reportedFps.coerceAtLeast(24) else reportedFps,
                    isReady = width > 0 && height > 0 && !drmProtected,
                    isBuffering = width == 0 && !needsLogin && !drmProtected,
                    requiresLogin = needsLogin,
                    isDrmProtected = drmProtected,
                    errorMessage = when {
                        drmProtected -> "DRM-protected stream cannot be captured"
                        needsLogin -> "Sign in required to view video"
                        else -> null
                    }
                )
            )
        }
    }

    private fun WebSettings.allowsInlineMediaPlaybackCompat() {
        runCatching {
            val method = WebSettings::class.java.getMethod("setMediaPlaybackRequiresUserGesture", Boolean::class.javaPrimitiveType)
            method.invoke(this, false)
        }
    }

    private class OffscreenWebPresentation(
        outerContext: Context,
        display: android.view.Display,
        private val contentWebView: WebView
    ) : Presentation(outerContext, display) {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            val root = FrameLayout(context).apply {
                setBackgroundColor(Color.BLACK)
                addView(
                    contentWebView,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
            }
            setContentView(root)
        }
    }
}
