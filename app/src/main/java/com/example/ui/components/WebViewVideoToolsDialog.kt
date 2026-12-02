package com.example.ui.components

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.VideoLinkExtractor
import com.example.data.WebViewVideoSourceHost
import com.example.ui.theme.LocalObsPalette

/**
 * Visible WebView modal where the user taps any `<video>`, `<canvas>`, or MJPEG `<img>` once
 * to lock its CSS selector + iframe path (`Pick the video`) so OBS extracts only that video.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InteractiveVideoPickerDialog(
    url: String,
    onElementPicked: (selector: String, iframePath: String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalObsPalette.current
    val isSafe = remember(url) { VideoLinkExtractor.isSafeUrl(url) }
    var statusLabel by remember { mutableStateOf("Tap the video on the page once to isolate it") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            }
            webViewRef = null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Pick the video", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("interactive_video_picker_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = statusLabel,
                    color = palette.neonGlow,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                if (!isSafe) {
                    Text(
                        text = "Invalid or unsafe URL scheme.",
                        color = palette.liveRed,
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black)
                            .border(1.dp, palette.neonGlow.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                CookieManager.getInstance().setAcceptCookie(true)
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.mediaPlaybackRequiresUserGesture = false
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    settings.userAgentString = WebViewVideoSourceHost.DESKTOP_USER_AGENT
                                    addJavascriptInterface(
                                        object {
                                            @JavascriptInterface
                                            fun onElementPicked(selector: String, iframePath: String) {
                                                post {
                                                    if (selector.isNotBlank()) {
                                                        onElementPicked(selector, iframePath)
                                                    } else {
                                                        statusLabel = "Could not identify element; tap directly on the video"
                                                    }
                                                }
                                            }
                                        },
                                        "ObsLinkBridge"
                                    )
                                    webChromeClient = WebChromeClient()
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val next = request?.url?.toString() ?: return false
                                            return !VideoLinkExtractor.isSafeUrl(next)
                                        }

                                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                            super.onPageFinished(view, loadedUrl)
                                            view?.evaluateJavascript(VideoLinkExtractor.buildInteractivePickerJs(), null)
                                        }
                                    }
                                    loadUrl(url)
                                    webViewRef = this
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(340.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = palette.textSecondary)
            }
        }
    )
}

/**
 * Visible Sign-In WebView modal sharing persistent `CookieManager` cookies with the background
 * Link Video WebView host and ExoPlayer, so password/login-protected cameras & streams work cleanly.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebLoginDialog(
    url: String,
    onDoneReload: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalObsPalette.current
    val isSafe = remember(url) { VideoLinkExtractor.isSafeUrl(url) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { CookieManager.getInstance().flush() }
            runCatching {
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            }
            webViewRef = null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Sign in to Stream Page", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("web_login_dialog"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Sign in once below. Cookies will be shared automatically with Link Video.",
                    color = palette.textSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
                if (!isSafe) {
                    Text("Invalid URL.", color = palette.liveRed)
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black)
                            .border(1.dp, palette.neonGlow.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                CookieManager.getInstance().setAcceptCookie(true)
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.mediaPlaybackRequiresUserGesture = false
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    settings.userAgentString = WebViewVideoSourceHost.DESKTOP_USER_AGENT
                                    webChromeClient = WebChromeClient()
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val next = request?.url?.toString() ?: return false
                                            return !VideoLinkExtractor.isSafeUrl(next)
                                        }
                                    }
                                    loadUrl(url)
                                    webViewRef = this
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(340.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = palette.textSecondary)
                }
                Button(
                    onClick = {
                        runCatching { CookieManager.getInstance().flush() }
                        onDoneReload()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder)
                ) {
                    Text("Done & Reload", color = Color.White)
                }
            }
        }
    )
}
