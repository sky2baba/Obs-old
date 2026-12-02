package com.example.ui.components

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.model.StreamDestination
import com.example.ui.theme.LocalObsPalette
import com.example.ui.theme.ObsFacebookBlue
import java.net.URLDecoder

sealed class ProducerNavigationDecision {
    data object StayInWebView : ProducerNavigationDecision()
    data class RewriteAndLoad(val url: String) : ProducerNavigationDecision()
    data object BlockExternal : ProducerNavigationDecision()
}

enum class ProducerConnectionStatus(val label: String) {
    ONLINE("Online"),
    LOADING("Loading"),
    OFFLINE("Offline"),
    ERROR("Error")
}

object FacebookProducerWebHelper {
    const val FACEBOOK_PRODUCER_URL = "https://www.facebook.com/live/producer/"
    const val FACEBOOK_DESKTOP_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    val DESKTOP_REQUEST_HEADERS: Map<String, String> = mapOf(
        "Sec-CH-UA-Mobile" to "?0",
        "Sec-CH-UA-Platform" to "\"Windows\"",
        "Viewport-Width" to "1280",
        "Upgrade-Insecure-Requests" to "1"
    )

    const val DESKTOP_VIEWPORT_JS = """
        (function() {
            try {
                var head = document.head || document.getElementsByTagName('head')[0];
                if (!head) return;
                var metas = document.querySelectorAll('meta[name="viewport"]');
                for (var i = 0; i < metas.length; i++) {
                    metas[i].parentNode.removeChild(metas[i]);
                }
                var meta = document.createElement('meta');
                meta.name = 'viewport';
                meta.content = 'width=1280, minimum-scale=0.25, maximum-scale=5.0, user-scalable=yes';
                head.appendChild(meta);
                if (document.documentElement) {
                    document.documentElement.style.minWidth = '1024px';
                }
            } catch (e) {}
        })();
    """

    private val MOBILE_FACEBOOK_HOSTS = setOf(
        "m.facebook.com",
        "mbasic.facebook.com",
        "mobile.facebook.com",
        "touch.facebook.com",
        "mtouch.facebook.com",
        "lm.facebook.com",
        "web.facebook.com"
    )

    fun isSafeWebUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase()
        return lower.startsWith("https://") || lower.startsWith("http://")
    }

    fun normalizeFacebookDesktopUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return FACEBOOK_PRODUCER_URL
        val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return trimmed
        val scheme = parsed.scheme?.lowercase() ?: return trimmed
        if (scheme != "http" && scheme != "https") return trimmed

        val host = parsed.host?.lowercase() ?: return trimmed
        val isFacebookHost = host == "facebook.com" || host.endsWith(".facebook.com")
        if (!isFacebookHost) return trimmed

        val targetHost = if (host in MOBILE_FACEBOOK_HOSTS || host == "facebook.com") {
            "www.facebook.com"
        } else {
            host
        }
        if (scheme == "https" && targetHost == host) {
            return trimmed
        }
        return parsed.buildUpon()
            .scheme("https")
            .authority(targetHost)
            .build()
            .toString()
    }

    fun extractIntentFallbackUrl(intentUrl: String): String? {
        if (!intentUrl.startsWith("intent://", ignoreCase = true)) return null
        val marker = "S.browser_fallback_url="
        val idx = intentUrl.indexOf(marker)
        if (idx < 0) return null
        val start = idx + marker.length
        val end = intentUrl.indexOf(';', start).takeIf { it >= 0 } ?: intentUrl.length
        val encoded = intentUrl.substring(start, end)
        val decoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull() ?: return null
        if (!isSafeWebUrl(decoded)) return null
        return normalizeFacebookDesktopUrl(decoded)
    }

    fun resolveInAppNavigationUrl(rawUrl: String?): ProducerNavigationDecision {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == "about:blank") {
            return ProducerNavigationDecision.StayInWebView
        }
        if (trimmed.startsWith("intent://", ignoreCase = true)) {
            val fallback = extractIntentFallbackUrl(trimmed)
            return if (fallback != null) {
                ProducerNavigationDecision.RewriteAndLoad(fallback)
            } else {
                ProducerNavigationDecision.BlockExternal
            }
        }
        if (!isSafeWebUrl(trimmed)) {
            return ProducerNavigationDecision.BlockExternal
        }
        val normalized = normalizeFacebookDesktopUrl(trimmed)
        return if (normalized != trimmed) {
            ProducerNavigationDecision.RewriteAndLoad(normalized)
        } else {
            ProducerNavigationDecision.StayInWebView
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun configureFacebookProducerWebView(webView: WebView) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            userAgentString = FACEBOOK_DESKTOP_USER_AGENT
            useWideViewPort = true
            loadWithOverviewMode = true
            layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }
        }
        webView.isHorizontalScrollBarEnabled = true
        webView.isVerticalScrollBarEnabled = true
        webView.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS

        runCatching {
            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(webView, true)
        }
    }
}

object FacebookProducerSessionManager {
    private var persistentWebView: WebView? = null
    var loadingProgress by mutableIntStateOf(0)
    var hasPageError by mutableStateOf(false)
    var errorDetail by mutableStateOf<String?>(null)
    var canGoBack by mutableStateOf(false)
    var currentUrl by mutableStateOf<String?>(null)

    var customVideoView by mutableStateOf<View?>(null)
    var customViewCallback: WebChromeClient.CustomViewCallback? = null
    var fileChooserHandler: ((ValueCallback<Array<Uri>>?, Intent) -> Boolean)? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(context: Context): WebView {
        persistentWebView?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }

        val newWv = WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            isNestedScrollingEnabled = true
            FacebookProducerWebHelper.configureFacebookProducerWebView(this)

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val reqUrl = request?.url?.toString()
                    return when (val decision = FacebookProducerWebHelper.resolveInAppNavigationUrl(reqUrl)) {
                        is ProducerNavigationDecision.StayInWebView -> false
                        is ProducerNavigationDecision.RewriteAndLoad -> {
                            view?.loadUrl(
                                decision.url,
                                FacebookProducerWebHelper.DESKTOP_REQUEST_HEADERS
                            )
                            true
                        }
                        is ProducerNavigationDecision.BlockExternal -> true
                    }
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    hasPageError = false
                    errorDetail = null
                    currentUrl = url
                    canGoBack = view?.canGoBack() == true
                    view?.evaluateJavascript(FacebookProducerWebHelper.DESKTOP_VIEWPORT_JS, null)
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    currentUrl = url
                    canGoBack = view?.canGoBack() == true
                    view?.evaluateJavascript(FacebookProducerWebHelper.DESKTOP_VIEWPORT_JS, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    loadingProgress = 100
                    currentUrl = url
                    canGoBack = view?.canGoBack() == true
                    view?.evaluateJavascript(FacebookProducerWebHelper.DESKTOP_VIEWPORT_JS, null)
                    runCatching { CookieManager.getInstance().flush() }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        hasPageError = true
                        errorDetail = error?.description?.toString()
                            ?: "Connection error loading Facebook Live Producer."
                    }
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loadingProgress = newProgress
                }

                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (customVideoView != null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    customVideoView = view
                    customViewCallback = callback
                }

                override fun onHideCustomView() {
                    customVideoView = null
                    customViewCallback?.onCustomViewHidden()
                    customViewCallback = null
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?
                ): Boolean {
                    val chooserIntent = runCatching {
                        fileChooserParams?.createIntent()
                    }.getOrNull() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                    return fileChooserHandler?.invoke(filePathCallback, chooserIntent) ?: false
                }

                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean {
                    val parentWebView = view ?: return false
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val popupWebView = WebView(parentWebView.context)
                    FacebookProducerWebHelper.configureFacebookProducerWebView(popupWebView)
                    popupWebView.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            popup: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val targetUrl = request?.url?.toString()
                            when (val d = FacebookProducerWebHelper.resolveInAppNavigationUrl(targetUrl)) {
                                is ProducerNavigationDecision.RewriteAndLoad -> {
                                    parentWebView.loadUrl(
                                        d.url,
                                        FacebookProducerWebHelper.DESKTOP_REQUEST_HEADERS
                                    )
                                }
                                is ProducerNavigationDecision.StayInWebView -> {
                                    if (!targetUrl.isNullOrBlank()) {
                                        parentWebView.loadUrl(
                                            targetUrl,
                                            FacebookProducerWebHelper.DESKTOP_REQUEST_HEADERS
                                        )
                                    }
                                }
                                is ProducerNavigationDecision.BlockExternal -> Unit
                            }
                            popup?.destroy()
                            return true
                        }
                    }
                    transport.webView = popupWebView
                    resultMsg.sendToTarget()
                    return true
                }
            }

            loadUrl(
                FacebookProducerWebHelper.FACEBOOK_PRODUCER_URL,
                FacebookProducerWebHelper.DESKTOP_REQUEST_HEADERS
            )
        }

        persistentWebView = newWv
        return newWv
    }

    fun reload() {
        val wv = persistentWebView ?: return
        hasPageError = false
        errorDetail = null
        if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
            wv.loadUrl(
                FacebookProducerWebHelper.FACEBOOK_PRODUCER_URL,
                FacebookProducerWebHelper.DESKTOP_REQUEST_HEADERS
            )
        } else {
            wv.reload()
        }
    }

    fun goBack(): Boolean {
        val wv = persistentWebView ?: return false
        return if (wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            false
        }
    }

    fun detachCurrentView() {
        persistentWebView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
        }
    }
}

@Composable
fun FacebookProducerScreen(
    facebookDestinations: List<StreamDestination>,
    onSaveCredentials: (destinationId: String, rtmpUrl: String, streamKey: String) -> Unit,
    onDeleteCredentials: (destinationId: String) -> Unit,
    onClose: () -> Unit,
    onStatusNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    isEmbedded: Boolean = false
) {
    val palette = LocalObsPalette.current
    val context = LocalContext.current
    val activity = context as? Activity

    var isFullscreen by remember { mutableStateOf(false) }
    var isLandscape by remember { mutableStateOf(false) }
    var showCredentialsDialog by remember { mutableStateOf(false) }
    var inlineNotice by remember { mutableStateOf<String?>(null) }
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    var isNetworkOnline by remember { mutableStateOf(isDeviceNetworkAvailable(context)) }

    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uris = runCatching {
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
        }.getOrNull()
        pendingFileCallback?.onReceiveValue(uris)
        pendingFileCallback = null
    }

    DisposableEffect(fileChooserLauncher) {
        FacebookProducerSessionManager.fileChooserHandler = { callback, intent ->
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = callback
            runCatching {
                fileChooserLauncher.launch(intent)
                true
            }.getOrElse {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = null
                false
            }
        }
        onDispose {
            FacebookProducerSessionManager.fileChooserHandler = null
        }
    }

    // Monitor live network state for Connection Status badge
    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            onDispose {}
        } else {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    isNetworkOnline = true
                }

                override fun onLost(network: Network) {
                    isNetworkOnline = isDeviceNetworkAvailable(context)
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    isNetworkOnline = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                }
            }
            runCatching {
                cm.registerNetworkCallback(NetworkRequest.Builder().build(), callback)
            }
            onDispose {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }

    // Sync Android immersive mode & restore on exit for fullscreen mode only
    if (!isEmbedded) {
        SideEffect {
            activity?.window?.let { window ->
                runCatching {
                    val controller = WindowCompat.getInsetsController(window, window.decorView)
                    controller.systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    if (isFullscreen) {
                        controller.hide(WindowInsetsCompat.Type.systemBars())
                    } else {
                        controller.hide(WindowInsetsCompat.Type.statusBars())
                        controller.show(WindowInsetsCompat.Type.navigationBars())
                    }
                }
            }
        }
    }

    DisposableEffect(isEmbedded) {
        onDispose {
            runCatching { CookieManager.getInstance().flush() }
            pendingFileCallback?.onReceiveValue(null)
            pendingFileCallback = null
            if (!isEmbedded) {
                FacebookProducerSessionManager.customViewCallback?.onCustomViewHidden()
                FacebookProducerSessionManager.customViewCallback = null
                FacebookProducerSessionManager.customVideoView = null
                activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                activity?.window?.let { window ->
                    runCatching {
                        val controller = WindowCompat.getInsetsController(window, window.decorView)
                        controller.show(WindowInsetsCompat.Type.navigationBars())
                        controller.hide(WindowInsetsCompat.Type.statusBars())
                    }
                }
            }
        }
    }

    fun handleBackAction() {
        when {
            FacebookProducerSessionManager.customVideoView != null -> {
                FacebookProducerSessionManager.customViewCallback?.onCustomViewHidden()
                FacebookProducerSessionManager.customViewCallback = null
                FacebookProducerSessionManager.customVideoView = null
            }
            showCredentialsDialog -> showCredentialsDialog = false
            FacebookProducerSessionManager.goBack() -> Unit
            else -> onClose()
        }
    }

    BackHandler { handleBackAction() }

    val connectionStatus = when {
        !isNetworkOnline -> ProducerConnectionStatus.OFFLINE
        FacebookProducerSessionManager.hasPageError -> ProducerConnectionStatus.ERROR
        FacebookProducerSessionManager.loadingProgress in 1..99 -> ProducerConnectionStatus.LOADING
        else -> ProducerConnectionStatus.ONLINE
    }

    Column(
        modifier = modifier
            .then(
                if (!isEmbedded) {
                    Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)
                } else {
                    Modifier.fillMaxWidth()
                }
            )
            .background(palette.bgTop)
            .testTag("fb_producer_screen")
    ) {
        // Compact native mobile toolbar strictly OUTSIDE the WebView
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.headerBg)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .border(width = 0.8.dp, color = palette.divider)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp)
                .testTag("fb_producer_toolbar"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = { handleBackAction() },
                modifier = Modifier
                    .size(48.dp)
                    .testTag("fb_producer_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = palette.textPrimary
                )
            }

            IconButton(
                onClick = {
                    FacebookProducerSessionManager.reload()
                },
                modifier = Modifier
                    .size(48.dp)
                    .testTag("fb_producer_refresh_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh",
                    tint = palette.neonGlow
                )
            }

            // Real Connection Status pill
            val statusColor = when (connectionStatus) {
                ProducerConnectionStatus.ONLINE -> palette.onAirDot
                ProducerConnectionStatus.LOADING -> palette.neonGlow
                ProducerConnectionStatus.OFFLINE -> palette.warningOrange
                ProducerConnectionStatus.ERROR -> palette.liveRed
            }
            Row(
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.panelInnerBg)
                    .border(0.8.dp, statusColor.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("fb_producer_status_badge"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Text(
                    text = connectionStatus.label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = palette.textPrimary,
                    maxLines = 1
                )
            }

            // Fullscreen toggle
            IconButton(
                onClick = { isFullscreen = !isFullscreen },
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isFullscreen) palette.neonGlow.copy(alpha = 0.16f) else Color.Transparent)
                    .testTag("fb_producer_fullscreen_button")
            ) {
                Icon(
                    imageVector = if (isFullscreen) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen,
                    contentDescription = if (isFullscreen) "Exit Fullscreen" else "Fullscreen",
                    tint = if (isFullscreen) palette.neonGlow else palette.textPrimary
                )
            }

            // Landscape rotation toggle
            IconButton(
                onClick = {
                    val next = !isLandscape
                    isLandscape = next
                    activity?.requestedOrientation = if (next) {
                        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isLandscape) palette.neonGlow.copy(alpha = 0.16f) else Color.Transparent)
                    .testTag("fb_producer_landscape_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.ScreenRotation,
                    contentDescription = if (isLandscape) "Unlock Landscape" else "Landscape",
                    tint = if (isLandscape) palette.neonGlow else palette.textPrimary
                )
            }

            // Save Facebook Server URL / Stream Key to OBS settings
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsFacebookBlue.copy(alpha = 0.24f))
                    .border(0.9.dp, ObsFacebookBlue, RoundedCornerShape(10.dp))
                    .clickable { showCredentialsDialog = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("fb_producer_save_key_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Key,
                    contentDescription = "Save Stream Key",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Save Key",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = Color.White,
                    maxLines = 1
                )
            }

            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("fb_producer_close_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Close Producer",
                    tint = palette.textSecondary
                )
            }
        }

        if (FacebookProducerSessionManager.loadingProgress in 1..99) {
            LinearProgressIndicator(
                progress = { FacebookProducerSessionManager.loadingProgress / 100f },
                color = ObsFacebookBlue,
                trackColor = palette.panelInnerBg,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
            )
        }

        if (inlineNotice != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.panelInnerBg)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = inlineNotice!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.neonGlow,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Dismiss",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.textSecondary,
                    modifier = Modifier.clickable { inlineNotice = null }
                )
            }
        }

        if (!isNetworkOnline || FacebookProducerSessionManager.hasPageError) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.liveRed.copy(alpha = 0.16f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (!isNetworkOnline) {
                        "Device is offline. Connect to internet and tap Refresh."
                    } else {
                        FacebookProducerSessionManager.errorDetail ?: "Unable to load Facebook Live Producer."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black)
        ) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("fb_producer_webview"),
                factory = { ctx ->
                    val wv = FacebookProducerSessionManager.getOrCreateWebView(ctx)
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv
                },
                update = { wv ->
                    (wv.parent as? ViewGroup)?.let { parent ->
                        // Attached and running
                    }
                },
                onRelease = { view ->
                    runCatching { CookieManager.getInstance().flush() }
                    // CRITICAL: Detach view from parent but DO NOT destroy or stopLoading
                    // This preserves login state and live producer session across tab switches & settings scroll!
                    (view.parent as? ViewGroup)?.removeView(view)
                }
            )

            FacebookProducerSessionManager.customVideoView?.let { videoView ->
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black),
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            (videoView.parent as? ViewGroup)?.removeView(videoView)
                            addView(
                                videoView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    }
                )
            }
        }
    }

    if (showCredentialsDialog) {
        SaveFacebookCredentialsDialog(
            facebookDestinations = facebookDestinations,
            onSave = { destId, rtmpUrl, streamKey ->
                onSaveCredentials(destId, rtmpUrl, streamKey)
                val msg = "Facebook Server URL & Stream Key saved to OBS."
                inlineNotice = msg
                onStatusNotice(msg)
            },
            onDelete = { destId ->
                onDeleteCredentials(destId)
                val msg = "Facebook Stream Key removed from OBS."
                inlineNotice = msg
                onStatusNotice(msg)
            },
            onDismiss = { showCredentialsDialog = false }
        )
    }
}

private fun isDeviceNetworkAvailable(context: Context): Boolean {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
    return runCatching {
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)
}
