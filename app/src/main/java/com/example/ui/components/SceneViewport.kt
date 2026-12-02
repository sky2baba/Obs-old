package com.example.ui.components

import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.AnimatedBackgroundRenderer
import com.example.data.SharedMediaPlayerController
import com.example.data.StreamCaptureManager
import com.example.model.LinkSourceRuntimeStatus
import com.example.model.MediaPlaybackState
import com.example.model.MediaScaleMode
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.SourceType
import com.example.model.TextAlignmentMode
import com.example.model.TextFontFamily
import com.example.model.TextScrollDirection
import com.example.service.BroadcastSessionManager
import com.example.ui.theme.LocalObsPalette
import com.example.ui.theme.ObsBadgeBg
import com.example.ui.theme.ObsMonoTelemetryStyle
import com.example.viewmodel.formatMillis
import kotlin.math.roundToInt

@Composable
fun SinglePreviewViewport(
    previewScene: ObsScene,
    isStreaming: Boolean,
    hasCameraPermission: Boolean,
    useFrontCamera: Boolean,
    mediaPlayback: MediaPlaybackState,
    mediaController: SharedMediaPlayerController? = null,
    linkStatuses: Map<String, LinkSourceRuntimeStatus> = emptyMap(),
    anySceneHasCamera: Boolean = previewScene.sources.any { it.type == SourceType.WEBCAM && it.isVisible },
    onRetryMedia: () -> Unit = {},
    onRetryLinkSource: (String) -> Unit = { onRetryMedia() },
    onSignInLinkSource: (ObsSource) -> Unit = {},
    onOpenInBrowserLinkSource: (ObsSource) -> Unit = {},
    onRequestCameraPermission: (() -> Unit)? = null,
    onUpdateLogoPosition: ((String, Float, Float, Int) -> Unit)? = null,
    onUpdateWebcamPosition: ((String, Float, Float, Float?, Boolean?) -> Unit)? = null,
    onUpdateTextPosition: ((String, Float, Float) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current

    DisposableEffect(Unit) {
        onDispose {
            StreamCaptureManager.clearViewport(false)
            BroadcastSessionManager.setPreviewMirrorSurface(null)
        }
    }

    ObsGlowingCard(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .testTag("preview_viewport"),
        cornerRadius = 16.dp,
        isHighlighted = isStreaming
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    StreamCaptureManager.updateViewport(coords, false)
                }
        ) {
            if (isStreaming) {
                // Keep CameraX PreviewView warm at full viewport dimensions behind GL mirror when any scene uses camera
                if (hasCameraPermission && anySceneHasCamera) {
                    val activeCam = previewScene.sources.firstOrNull { it.type == SourceType.WEBCAM && it.isVisible }
                    CameraXPreviewLayer(
                        useFrontCamera = activeCam?.useFrontCamera ?: useFrontCamera,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(0.01f)
                    )
                }

                // Exact live-composited GL mirror (instant Cut / 200 ms Fade transitions & isolated videos)
                GlMirrorPreviewSurfaceView(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("live_gl_mirror_preview")
                )
            } else {
                BroadcastSessionManager.setPreviewMirrorSurface(null)
                SceneCompositorCanvas(
                    scene = previewScene,
                    isStreaming = false,
                    showLiveCameraFeed = hasCameraPermission,
                    hasCameraPermission = hasCameraPermission,
                    useFrontCamera = useFrontCamera,
                    mediaPlayback = mediaPlayback,
                    mediaController = mediaController,
                    linkStatuses = linkStatuses,
                    onRetryLinkSource = onRetryLinkSource,
                    onSignInLinkSource = onSignInLinkSource,
                    onOpenInBrowserLinkSource = onOpenInBrowserLinkSource,
                    onRequestCameraPermission = onRequestCameraPermission,
                    onUpdateLogoPosition = onUpdateLogoPosition,
                    onUpdateWebcamPosition = onUpdateWebcamPosition,
                    onUpdateTextPosition = onUpdateTextPosition
                )
            }

            // Top-left Preview glass badge
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsBadgeBg.copy(alpha = 0.85f))
                    .border(
                        width = 0.9.dp,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                palette.neonGlow.copy(alpha = 0.72f),
                                palette.neonBorder.copy(alpha = 0.30f)
                            )
                        ),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Visibility,
                    contentDescription = null,
                    tint = palette.neonGlow,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (isStreaming) "Preview (Live)" else "Preview",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = Color.White
                )
            }

            // Active source status indicator when reconnecting
            val anyReconnecting = mediaPlayback.isReconnectingVideo ||
                previewScene.sources.any { src -> linkStatuses[src.id]?.showPleaseWait == true }
            if (anyReconnecting) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xDD2E1B04))
                        .border(1.dp, palette.warningOrange, RoundedCornerShape(10.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    CircularProgressIndicator(
                        color = palette.warningOrange,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Please wait",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun GlMirrorPreviewSurfaceView(modifier: Modifier = Modifier) {
    var activeSurface by remember { mutableStateOf<Surface?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            BroadcastSessionManager.setPreviewMirrorSurface(null)
            activeSurface?.release()
            activeSurface = null
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                isOpaque = true
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        val s = Surface(st)
                        activeSurface = s
                        BroadcastSessionManager.setPreviewMirrorSurface(s)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = Unit

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        BroadcastSessionManager.setPreviewMirrorSurface(null)
                        activeSurface?.release()
                        activeSurface = null
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
        modifier = modifier
    )
}

@Composable
fun PlayerControlBar(
    activeMediaSource: ObsSource?,
    playback: MediaPlaybackState,
    onPreviousTrack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNextTrack: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current
    val isAnimPreset = activeMediaSource?.type == SourceType.ANIMATION_BACKGROUND && activeMediaSource.activeMediaUri == null
    val hasMedia = activeMediaSource != null && (activeMediaSource.activeMediaUri != null || isAnimPreset)
    val isPlaying = if (isAnimPreset) {
        activeMediaSource?.isAnimationPlaying == true
    } else {
        playback.isPlaying || (activeMediaSource?.isMediaPlaying == true && hasMedia)
    }
    val isMuted = activeMediaSource?.muteMedia == true || playback.isMuted
    val durationMs = playback.durationMs.coerceAtLeast(0L)
    val positionMs = playback.positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L))

    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val sliderFraction = if (isScrubbing) {
        scrubFraction
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    ObsGlowingCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("player_control_bar"),
        cornerRadius = 14.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = onPreviousTrack,
                    enabled = hasMedia,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(48.dp)
                        .testTag("player_previous_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous video",
                        tint = if (hasMedia) palette.textPrimary else palette.textMuted,
                        modifier = Modifier.size(22.dp)
                    )
                }

                IconButton(
                    onClick = onTogglePlayPause,
                    enabled = hasMedia,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (hasMedia) palette.neonBorder.copy(alpha = 0.22f)
                            else palette.buttonNeutralBg.copy(alpha = 0.4f)
                        )
                        .testTag("player_play_pause_button")
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = if (hasMedia) palette.neonGlow else palette.textMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }

                IconButton(
                    onClick = onNextTrack,
                    enabled = hasMedia,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(48.dp)
                        .testTag("player_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "Next video",
                        tint = if (hasMedia) palette.textPrimary else palette.textMuted,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Slider(
                    value = sliderFraction,
                    onValueChange = { frac ->
                        isScrubbing = true
                        scrubFraction = frac
                    },
                    onValueChangeFinished = {
                        if (durationMs > 0L) {
                            onSeekTo((scrubFraction * durationMs).toLong())
                        }
                        isScrubbing = false
                    },
                    enabled = hasMedia && durationMs > 0L,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.neonGlow,
                        activeTrackColor = palette.neonBorder,
                        inactiveTrackColor = palette.sliderInactiveTrack,
                        disabledThumbColor = palette.textMuted,
                        disabledActiveTrackColor = palette.textMuted.copy(alpha = 0.4f)
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .testTag("player_seek_slider")
                )

                IconButton(
                    onClick = onToggleMute,
                    enabled = hasMedia,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(48.dp)
                        .testTag("player_mute_button")
                ) {
                    Icon(
                        imageVector = if (isMuted) {
                            Icons.AutoMirrored.Rounded.VolumeOff
                        } else {
                            Icons.AutoMirrored.Rounded.VolumeUp
                        },
                        contentDescription = stringResource(R.string.cd_mute_audio),
                        tint = when {
                            !hasMedia -> palette.textMuted
                            isMuted -> palette.liveRed
                            else -> palette.neonGlow
                        },
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = activeMediaSource?.let { src ->
                        val count = src.resolvedMediaPlaylist.size
                        val trackLabel = if (count > 1) " (${src.currentMediaIndex + 1}/$count)" else ""
                        when {
                            src.type == SourceType.ANIMATION_BACKGROUND && src.activeMediaUri == null ->
                                "${src.name} • ${src.animationPreset.label}"
                            src.type == SourceType.AUDIO_MP3 && src.activeMediaUri != null ->
                                "♪ ${src.displayTrackName()}$trackLabel"
                            src.activeMediaUri != null -> "${src.name}$trackLabel"
                            else -> "No stream link loaded"
                        }
                    } ?: "No stream link loaded",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                val displayedPos = if (isScrubbing && durationMs > 0L) {
                    (scrubFraction * durationMs).toLong()
                } else {
                    positionMs
                }
                Text(
                    text = "${formatMillis(displayedPos)} / ${formatMillis(durationMs)}",
                    style = ObsMonoTelemetryStyle.copy(fontSize = 10.5.sp),
                    color = palette.neonGlow
                )
            }
        }
    }
}

@Composable
private fun SceneCompositorCanvas(
    scene: ObsScene,
    isStreaming: Boolean,
    showLiveCameraFeed: Boolean,
    hasCameraPermission: Boolean,
    useFrontCamera: Boolean,
    mediaPlayback: MediaPlaybackState,
    mediaController: SharedMediaPlayerController?,
    linkStatuses: Map<String, LinkSourceRuntimeStatus>,
    onRetryLinkSource: (String) -> Unit,
    onSignInLinkSource: (ObsSource) -> Unit,
    onOpenInBrowserLinkSource: (ObsSource) -> Unit,
    onRequestCameraPermission: (() -> Unit)? = null,
    onUpdateLogoPosition: ((String, Float, Float, Int) -> Unit)? = null,
    onUpdateWebcamPosition: ((String, Float, Float, Float?, Boolean?) -> Unit)? = null,
    onUpdateTextPosition: ((String, Float, Float) -> Unit)? = null
) {
    val palette = LocalObsPalette.current

    if (!scene.isVisible) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF020409)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Rounded.VisibilityOff,
                    contentDescription = null,
                    tint = palette.textMuted,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = "Scene Hidden",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            }
        }
        return
    }

    // Strict user-controlled `scene.sources` list order (index 0 = bottom layer, last = top layer)
    val visibleSources = scene.sources.filter { it.isVisible }
    val hasWebcam = visibleSources.any { it.type == SourceType.WEBCAM }
    val hasScreen = visibleSources.any { it.type == SourceType.SCREEN_CAPTURE }
    val hasAnyVisualSource = visibleSources.any { it.type != SourceType.AUDIO_MP3 }

    Box(modifier = Modifier.fillMaxSize()) {
        // Layer 0: Cyber studio backdrop
        CyberStudioBackdrop(
            variant = scene.visualVariant,
            hasScreenCapture = hasScreen,
            hasWebcamPlaceholder = hasWebcam
        )

        // Strict `scene.sources` list index layer rendering
        visibleSources.forEach { src ->
            key(src.id) {
                when (src.type) {
                    SourceType.IMAGE -> {
                        if (src.imageUri != null) {
                            val parsedImageUri = remember(src.imageUri) { Uri.parse(src.imageUri) }
                            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                val left = maxWidth * src.posX.coerceIn(0f, 0.95f)
                                val top = maxHeight * src.posY.coerceIn(0f, 0.95f)
                                val w = maxWidth * src.widthFraction.coerceIn(0.1f, 1f)
                                val h = maxHeight * src.heightFraction.coerceIn(0.1f, 1f)
                                AsyncImage(
                                    model = parsedImageUri,
                                    contentDescription = src.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .offset(x = left, y = top)
                                        .size(width = w, height = h)
                                        .alpha(src.opacity.coerceIn(0.1f, 1f))
                                        .graphicsLayer {
                                            rotationZ = src.rotationDegrees
                                            scaleX = if (src.isMirrored) -1f else 1f
                                        }
                                )
                            }
                        }
                    }

                    SourceType.STREAM_LINK -> {
                        val activeUri = src.activeMediaUri
                        val slotStatus = linkStatuses[src.id]
                        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                            val left = maxWidth * src.posX.coerceIn(0f, 0.95f)
                            val top = maxHeight * src.posY.coerceIn(0f, 0.95f)
                            val w = maxWidth * src.widthFraction.coerceIn(0.1f, 1f)
                            val h = maxHeight * src.heightFraction.coerceIn(0.1f, 1f)

                            Box(
                                modifier = Modifier
                                    .offset(x = left, y = top)
                                    .size(width = w, height = h)
                                    .clipToBounds()
                                    .alpha(src.opacity.coerceIn(0.1f, 1f))
                                    .graphicsLayer {
                                        rotationZ = src.rotationDegrees
                                        scaleX = (if (src.isMirrored) -src.zoomScale else src.zoomScale)
                                        scaleY = src.zoomScale
                                    }
                            ) {
                                if (activeUri != null && mediaController != null) {
                                    val videoSize = mediaController.getSlotVideoSize(src.id)
                                    if (videoSize.first > 0 && videoSize.second > 0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color(0xFF020612))
                                        )
                                    }
                                    MediaSourceSlotPlayerLayer(
                                        source = src,
                                        mediaController = mediaController,
                                        isStreaming = isStreaming,
                                        modifier = Modifier.fillMaxSize()
                                    )

                                    val showPleaseWait = slotStatus?.showPleaseWait == true ||
                                        (slotStatus == null && mediaPlayback.isReconnectingVideo)
                                    val errText = slotStatus?.errorMessage ?: mediaPlayback.errorMessage
                                    val isBuffering = slotStatus?.isBuffering ?: mediaPlayback.isBuffering
                                    val isReady = slotStatus?.isReady ?: mediaPlayback.isReady

                                    if (showPleaseWait) {
                                        LinkFallbackCard(
                                            title = "Please wait",
                                            subtitle = "Reconnecting ${src.name}...",
                                            showSpinner = true,
                                            showRetry = false,
                                            showSignIn = false,
                                            showOpenBrowser = false,
                                            onRetry = { onRetryLinkSource(src.id) },
                                            onSignIn = { onSignInLinkSource(src) },
                                            onOpenBrowser = { onOpenInBrowserLinkSource(src) }
                                        )
                                    } else if (errText != null || slotStatus?.requiresLogin == true || slotStatus?.isDrmProtected == true) {
                                        val title = when {
                                            slotStatus?.isDrmProtected == true -> "DRM Protected Stream"
                                            slotStatus?.requiresLogin == true -> "Sign in required"
                                            else -> errText ?: "Link not working"
                                        }
                                        LinkFallbackCard(
                                            title = title,
                                            subtitle = src.name,
                                            showSpinner = false,
                                            showRetry = slotStatus?.isDrmProtected != true,
                                            showSignIn = slotStatus?.requiresLogin == true,
                                            showOpenBrowser = slotStatus?.isDrmProtected == true || errText != null,
                                            onRetry = { onRetryLinkSource(src.id) },
                                            onSignIn = { onSignInLinkSource(src) },
                                            onOpenBrowser = { onOpenInBrowserLinkSource(src) }
                                        )
                                    } else if (isBuffering && !isReady) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color(0x88040B1A)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Column(
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                CircularProgressIndicator(
                                                    color = palette.neonGlow,
                                                    strokeWidth = 2.5.dp,
                                                    modifier = Modifier.size(26.dp)
                                                )
                                                Text(
                                                    text = "Loading...",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = Color.White
                                                )
                                            }
                                        }
                                    }
                                } else if (activeUri == null) {
                                    Row(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color(0xBB05142E))
                                            .border(1.dp, palette.neonGlow.copy(alpha = 0.75f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.VideoLibrary,
                                            contentDescription = null,
                                            tint = palette.neonGlow,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "${src.name} • Tap + to add link/video",
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SourceType.ANIMATION_BACKGROUND -> {
                        val animVideoUri = src.activeMediaUri
                        if (!animVideoUri.isNullOrBlank() && mediaController != null) {
                            val boxFracX = if (src.animationFullScreen) 0f else src.posX.coerceIn(0f, 0.95f)
                            val boxFracY = if (src.animationFullScreen) 0f else src.posY.coerceIn(0f, 0.95f)
                            val boxFracW = if (src.animationFullScreen) 1f else src.widthFraction.coerceIn(0.1f, 1f)
                            val boxFracH = if (src.animationFullScreen) 1f else src.heightFraction.coerceIn(0.1f, 1f)
                            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                                val left = maxWidth * boxFracX
                                val top = maxHeight * boxFracY
                                val w = maxWidth * boxFracW
                                val h = maxHeight * boxFracH
                                Box(
                                    modifier = Modifier
                                        .offset(x = left, y = top)
                                        .size(width = w, height = h)
                                        .clipToBounds()
                                        .alpha(src.opacity.coerceIn(0.1f, 1f))
                                        .graphicsLayer {
                                            rotationZ = src.rotationDegrees
                                            scaleX = if (src.isMirrored) -1f else 1f
                                        }
                                ) {
                                    MediaSourceSlotPlayerLayer(
                                        source = src,
                                        mediaController = mediaController,
                                        isStreaming = isStreaming,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        } else {
                            RenderProceduralAnimationLayer(source = src)
                        }
                    }

                    SourceType.AUDIO_MP3 -> {
                        if (!hasAnyVisualSource || !src.activeMediaUri.isNullOrBlank()) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Row(
                                    modifier = Modifier
                                        .align(if (hasAnyVisualSource) Alignment.BottomStart else Alignment.Center)
                                        .padding(8.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xCC041024))
                                        .border(0.9.dp, palette.neonGlow.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.LibraryMusic,
                                        contentDescription = "Audio track",
                                        tint = palette.neonGlow,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = if (!hasAnyVisualSource) {
                                            "AUDIO ONLY • ${src.displayTrackName()}"
                                        } else {
                                            src.displayTrackName()
                                        },
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    SourceType.WEBCAM -> {
                        RenderWebcamSourceLayer(
                            webcamSource = src,
                            showLiveCameraFeed = showLiveCameraFeed,
                            hasCameraPermission = hasCameraPermission,
                            useFrontCamera = useFrontCamera,
                            onRequestCameraPermission = onRequestCameraPermission,
                            onUpdateWebcamPosition = onUpdateWebcamPosition
                        )
                    }

                    SourceType.TEXT -> {
                        if (src.textOverlay.isNotBlank()) {
                            RenderTextSourceLayer(
                                textSource = src,
                                onUpdateTextPosition = onUpdateTextPosition
                            )
                        }
                    }

                    SourceType.LOGO -> {
                        RenderLogoSourceLayer(
                            logoSource = src,
                            onUpdateLogoPosition = onUpdateLogoPosition
                        )
                    }

                    SourceType.SCREEN_CAPTURE -> Unit
                }
            }
        }
    }
}

@Composable
private fun LinkFallbackCard(
    title: String,
    subtitle: String,
    showSpinner: Boolean,
    showRetry: Boolean,
    showSignIn: Boolean,
    showOpenBrowser: Boolean,
    onRetry: () -> Unit,
    onSignIn: () -> Unit,
    onOpenBrowser: () -> Unit
) {
    val palette = LocalObsPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xDD040B1A))
            .border(1.dp, palette.warningOrange.copy(alpha = 0.75f))
            .testTag("link_fallback_card"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            if (showSpinner) {
                CircularProgressIndicator(
                    color = palette.warningOrange,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(26.dp)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = title,
                    tint = palette.liveRed,
                    modifier = Modifier.size(26.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                textAlign = TextAlign.Center
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showSignIn) {
                    Button(
                        onClick = onSignIn,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder)
                    ) {
                        Icon(Icons.Rounded.Login, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Sign in", color = Color.White, fontSize = 11.sp)
                    }
                }
                if (showRetry) {
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder),
                        modifier = Modifier.testTag("media_retry_button")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Retry", color = Color.White, fontSize = 11.sp)
                    }
                }
                if (showOpenBrowser) {
                    OutlinedButton(onClick = onOpenBrowser) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp), tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Open in browser", color = Color.White, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderWebcamSourceLayer(
    webcamSource: ObsSource,
    showLiveCameraFeed: Boolean,
    hasCameraPermission: Boolean,
    useFrontCamera: Boolean,
    onRequestCameraPermission: (() -> Unit)?,
    onUpdateWebcamPosition: ((String, Float, Float, Float?, Boolean?) -> Unit)?
) {
    val palette = LocalObsPalette.current
    if (webcamSource.isWebcamFullScreen) {
        if (showLiveCameraFeed) {
            CameraXPreviewLayer(
                useFrontCamera = useFrontCamera || webcamSource.useFrontCamera,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(webcamSource.opacity.coerceIn(0.1f, 1f))
                    .graphicsLayer {
                        scaleX = if (webcamSource.isMirrored) -1f else 1f
                    }
            )
        } else if (!hasCameraPermission) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xDD040F24))
                    .clickable { onRequestCameraPermission?.invoke() },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Videocam,
                        contentDescription = "Camera Permission Required",
                        tint = palette.neonGlow,
                        modifier = Modifier.size(34.dp)
                    )
                    Text(
                        text = "Camera Permission Required",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White
                    )
                    Text(
                        text = "Tap here to allow camera feed",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.neonGlow
                    )
                }
            }
        }
    } else {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val totalW = maxWidth
            val totalH = maxHeight
            val pipW = totalW * webcamSource.webcamWidthPercent.coerceIn(0.2f, 0.85f)
            val pipH = pipW * 0.75f
            val maxX = (totalW - pipW).coerceAtLeast(0.dp)
            val maxY = (totalH - pipH).coerceAtLeast(0.dp)
            val curX = maxX * webcamSource.webcamPosX.coerceIn(0f, 1f)
            val curY = maxY * webcamSource.webcamPosY.coerceIn(0f, 1f)

            Box(
                modifier = Modifier
                    .offset(x = curX, y = curY)
                    .size(width = pipW, height = pipH)
                    .alpha(webcamSource.opacity.coerceIn(0.1f, 1f))
                    .graphicsLayer {
                        rotationZ = webcamSource.rotationDegrees
                        scaleX = if (webcamSource.isMirrored) -1f else 1f
                    }
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF040F22))
                    .border(1.5.dp, palette.neonGlow, RoundedCornerShape(8.dp))
                    .pointerInput(webcamSource.id, webcamSource.isLocked, onUpdateWebcamPosition) {
                        if (onUpdateWebcamPosition != null && !webcamSource.isLocked) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val totalWPx = totalW.toPx()
                                val totalHPx = totalH.toPx()
                                val pipWPx = pipW.toPx()
                                val pipHPx = pipH.toPx()
                                val maxXPx = (totalWPx - pipWPx).coerceAtLeast(1f)
                                val maxYPx = (totalHPx - pipHPx).coerceAtLeast(1f)
                                val curXPx = webcamSource.webcamPosX * maxXPx
                                val curYPx = webcamSource.webcamPosY * maxYPx
                                val newXPx = (curXPx + dragAmount.x).coerceIn(0f, maxXPx)
                                val newYPx = (curYPx + dragAmount.y).coerceIn(0f, maxYPx)
                                onUpdateWebcamPosition(
                                    webcamSource.id,
                                    newXPx / maxXPx,
                                    newYPx / maxYPx,
                                    webcamSource.webcamWidthPercent,
                                    webcamSource.isWebcamFullScreen
                                )
                            }
                        }
                    }
            ) {
                if (showLiveCameraFeed) {
                    CameraXPreviewLayer(
                        useFrontCamera = useFrontCamera || webcamSource.useFrontCamera,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (!hasCameraPermission) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { onRequestCameraPermission?.invoke() },
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Videocam,
                                contentDescription = "Enable Camera",
                                tint = palette.neonGlow,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Tap to Enable",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                                color = Color.White
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "CAM",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = palette.neonGlow
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(3.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0xDD000000))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF00E676))
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = "CAM",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun RenderProceduralAnimationLayer(source: ObsSource) {
    var frameNs by remember(source.id) { mutableLongStateOf(System.nanoTime()) }
    val playing = source.isAnimationPlaying && source.isMediaPlaying
    if (playing && Build.FINGERPRINT != "robolectric") {
        LaunchedEffect(source.id, playing, source.animationSpeed, source.animationPreset) {
            while (true) {
                withFrameNanos { frameNs = it }
            }
        }
    }
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawIntoCanvas { canvas ->
            AnimatedBackgroundRenderer.renderSource(
                canvas = canvas.nativeCanvas,
                source = source,
                containerWidth = size.width,
                containerHeight = size.height,
                nowNs = frameNs
            )
        }
    }
}

@Composable
private fun RenderTextSourceLayer(
    textSource: ObsSource,
    onUpdateTextPosition: ((String, Float, Float) -> Unit)?
) {
    val palette = LocalObsPalette.current
    val textOpacity = textSource.opacity.coerceIn(0.1f, 1f)
    val textColor = Color(textSource.textColorHex).copy(alpha = textOpacity)
    val bgColor = Color(textSource.textBgColorHex).copy(
        alpha = (textSource.textBgOpacity.coerceIn(0f, 1f) * textOpacity)
    )
    val composeFont = when (textSource.textFontFamily) {
        TextFontFamily.DEFAULT -> FontFamily.Default
        TextFontFamily.SANS_SERIF -> FontFamily.SansSerif
        TextFontFamily.SERIF -> FontFamily.Serif
        TextFontFamily.MONOSPACE -> FontFamily.Monospace
        TextFontFamily.BOLD_CONDENSED -> FontFamily.SansSerif
    }
    val textAlign = when (textSource.textAlignment) {
        TextAlignmentMode.LEFT -> TextAlign.Start
        TextAlignmentMode.CENTER -> TextAlign.Center
        TextAlignmentMode.RIGHT -> TextAlign.End
    }
    val textStyle = TextStyle(
        color = textColor,
        fontSize = textSource.textSizeSp.coerceIn(8f, 36f).sp,
        fontWeight = FontWeight.Bold,
        fontFamily = composeFont,
        textAlign = textAlign,
        shadow = if (textSource.textHasShadow) {
            Shadow(Color.Black.copy(alpha = 0.85f), Offset(2f, 2f), 4f)
        } else null
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val totalW = maxWidth
        val totalH = maxHeight
        if (textSource.isTextScrolling) {
            val durationMs = (5200f / textSource.scrollSpeed.coerceIn(0.3f, 3.0f)).toInt().coerceAtLeast(1200)
            val infiniteTransition = rememberInfiniteTransition(label = "text_ticker")
            val progress by infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = durationMs, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "ticker_progress"
            )
            val safeX = textSource.textPosX.coerceIn(0.03f, 0.97f)
            val safeY = textSource.textPosY.coerceIn(0.05f, 0.96f)
            val yOffset = (totalH - 32.dp).coerceAtLeast(0.dp) * safeY
            val dirBias = if (textSource.textScrollDirection == TextScrollDirection.RIGHT_TO_LEFT) {
                1f - progress * 2f
            } else {
                -1f + progress * 2f
            }
            Box(
                modifier = Modifier
                    .offset(y = yOffset)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .graphicsLayer { rotationZ = textSource.rotationDegrees }
                    .clip(RoundedCornerShape(5.dp))
                    .background(bgColor)
                    .border(0.7.dp, palette.neonBorder.copy(alpha = 0.55f * textOpacity), RoundedCornerShape(5.dp))
                    .clipToBounds()
                    .padding(vertical = 3.dp)
                    .pointerInput(textSource.id, textSource.isLocked, textSource.textPosX, textSource.textPosY, onUpdateTextPosition) {
                        if (onUpdateTextPosition != null && !textSource.isLocked) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val maxWPx = totalW.toPx().coerceAtLeast(1f)
                                val maxHPx = (totalH.toPx() - 32.dp.toPx()).coerceAtLeast(1f)
                                val nextX = (textSource.textPosX + dragAmount.x / maxWPx).coerceIn(0.03f, 0.97f)
                                val nextY = (textSource.textPosY + dragAmount.y / maxHPx).coerceIn(0.05f, 0.96f)
                                onUpdateTextPosition(textSource.id, nextX, nextY)
                            }
                        }
                    },
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = "${textSource.textOverlay}   •   ${textSource.textOverlay}",
                    style = textStyle,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.layout { measurable, constraints ->
                        val p = measurable.measure(constraints.copy(maxWidth = Int.MAX_VALUE))
                        val availW = constraints.maxWidth
                        val span = (availW + p.width) * 0.5f
                        val xOff = ((availW - p.width) * 0.5f + span * dirBias).roundToInt()
                        layout(availW, p.height) {
                            p.placeRelative(xOff, 0)
                        }
                    }
                )
            }
        } else {
            val safeX = textSource.textPosX.coerceIn(0.03f, 0.97f)
            val safeY = textSource.textPosY.coerceIn(0.05f, 0.96f)
            Box(
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(
                            constraints.copy(maxWidth = (constraints.maxWidth * 0.92f).roundToInt().coerceAtLeast(48))
                        )
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            val maxX = (constraints.maxWidth - p.width).coerceAtLeast(0)
                            val maxY = (constraints.maxHeight - p.height).coerceAtLeast(0)
                            p.placeRelative(
                                (maxX * safeX).roundToInt(),
                                (maxY * safeY).roundToInt()
                            )
                        }
                    }
                    .graphicsLayer { rotationZ = textSource.rotationDegrees }
                    .clip(RoundedCornerShape(5.dp))
                    .background(bgColor)
                    .border(0.7.dp, palette.neonBorder.copy(alpha = 0.55f * textOpacity), RoundedCornerShape(5.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
                    .pointerInput(textSource.id, textSource.isLocked, textSource.textPosX, textSource.textPosY, onUpdateTextPosition) {
                        if (onUpdateTextPosition != null && !textSource.isLocked) {
                            detectDragGestures { change, dragAmount ->
                                change.consume()
                                val maxXPx = totalW.toPx().coerceAtLeast(1f)
                                val maxYPx = (totalH.toPx() - 28.dp.toPx()).coerceAtLeast(1f)
                                val newX = (textSource.textPosX + dragAmount.x / maxXPx).coerceIn(0.03f, 0.97f)
                                val newY = (textSource.textPosY + dragAmount.y / maxYPx).coerceIn(0.05f, 0.96f)
                                onUpdateTextPosition(textSource.id, newX, newY)
                            }
                        }
                    }
            ) {
                Text(
                    text = textSource.textOverlay,
                    style = textStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun RenderLogoSourceLayer(
    logoSource: ObsSource,
    onUpdateLogoPosition: ((String, Float, Float, Int) -> Unit)?
) {
    val palette = LocalObsPalette.current
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val totalW = maxWidth
        val totalH = maxHeight
        val logoSizeDp = logoSource.logoSizeDp.coerceIn(20, 120).dp
        val maxX = (totalW - logoSizeDp).coerceAtLeast(0.dp)
        val maxY = (totalH - logoSizeDp).coerceAtLeast(0.dp)
        val curX = maxX * logoSource.logoPosX.coerceIn(0f, 1f)
        val curY = maxY * logoSource.logoPosY.coerceIn(0f, 1f)

        val parsedLogoUri = remember(logoSource.logoUri) {
            logoSource.logoUri?.let { Uri.parse(it) }
        }

        Box(
            modifier = Modifier
                .offset(x = curX, y = curY)
                .size(logoSizeDp)
                .alpha(logoSource.opacity.coerceIn(0.1f, 1f))
                .graphicsLayer { rotationZ = logoSource.rotationDegrees }
                .clip(CircleShape)
                .background(Color(0xBB051228))
                .border(1.2.dp, palette.neonGlow.copy(alpha = 0.9f), CircleShape)
                .pointerInput(logoSource.id, logoSource.isLocked, onUpdateLogoPosition) {
                    if (onUpdateLogoPosition != null && !logoSource.isLocked) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            val totalWPx = totalW.toPx()
                            val totalHPx = totalH.toPx()
                            val sizePx = logoSizeDp.toPx()
                            val maxXPx = (totalWPx - sizePx).coerceAtLeast(1f)
                            val maxYPx = (totalHPx - sizePx).coerceAtLeast(1f)
                            val curXPx = logoSource.logoPosX * maxXPx
                            val curYPx = logoSource.logoPosY * maxYPx
                            val newXPx = (curXPx + dragAmount.x).coerceIn(0f, maxXPx)
                            val newYPx = (curYPx + dragAmount.y).coerceIn(0f, maxYPx)
                            onUpdateLogoPosition(
                                logoSource.id,
                                newXPx / maxXPx,
                                newYPx / maxYPx,
                                logoSource.logoSizeDp
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            if (parsedLogoUri != null) {
                AsyncImage(
                    model = parsedLogoUri,
                    contentDescription = logoSource.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = logoSource.name,
                    tint = palette.neonGlow,
                    modifier = Modifier.size((logoSource.logoSizeDp * 0.45f).coerceAtLeast(12f).dp)
                )
            }
        }
    }
}

@Composable
private fun CyberStudioBackdrop(
    variant: Int,
    hasScreenCapture: Boolean,
    hasWebcamPlaceholder: Boolean
) {
    val palette = LocalObsPalette.current
    val accent = when (variant % 5) {
        1 -> Color(0xFF00E5FF)
        2 -> Color(0xFF2979FF)
        3 -> Color(0xFF00B0FF)
        4 -> Color(0xFF536DFE)
        else -> palette.neonGlow
    }

    Spacer(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                val bgBrush = Brush.radialGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.42f),
                        Color(0xFF061B42),
                        Color(0xFF020714)
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.46f),
                    radius = size.maxDimension * 0.68f
                )

                val cx = size.width / 2f
                val cy = size.height * 0.48f
                val r = size.minDimension * 0.36f
                val outerRingStroke = Stroke(width = 1.5.dp.toPx())
                val innerRingStroke = Stroke(width = 2.dp.toPx())
                val arcRectTopLeft = Offset(cx - r * 1.02f, cy - r * 1.02f)
                val arcRectSize = Size(r * 2.04f, r * 2.04f)
                val hoodPath = if (hasWebcamPlaceholder) {
                    Path().apply {
                        moveTo(cx, cy - r * 0.62f)
                        quadraticTo(cx + r * 0.52f, cy - r * 0.2f, cx + r * 0.68f, size.height)
                        lineTo(cx - r * 0.68f, size.height)
                        quadraticTo(cx - r * 0.52f, cy - r * 0.2f, cx, cy - r * 0.62f)
                        close()
                    }
                } else null
                val hoodFillBrush = Brush.verticalGradient(
                    colors = listOf(Color(0xFF06152E), Color(0xFF020816))
                )
                val hoodStroke = Stroke(width = 1.6.dp.toPx())
                val eyeY = cy - r * 0.14f
                val horizonBrush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, accent, Color.Transparent)
                )
                val horizonY = size.height - 2.dp.toPx()
                val horizonStroke = 2.dp.toPx()
                val reticleStroke = 1.4.dp.toPx()
                val pad = 10.dp.toPx()
                val len = 14.dp.toPx()

                onDrawBehind {
                    drawRect(brush = bgBrush)

                    drawCircle(
                        color = accent.copy(alpha = 0.25f),
                        radius = r * 1.15f,
                        center = Offset(cx, cy),
                        style = outerRingStroke
                    )
                    drawCircle(
                        color = accent.copy(alpha = 0.45f),
                        radius = r * 0.88f,
                        center = Offset(cx, cy),
                        style = innerRingStroke
                    )

                    for (seg in 0 until 6) {
                        drawArc(
                            color = accent.copy(alpha = 0.65f),
                            startAngle = seg * 60f + 10f,
                            sweepAngle = 36f,
                            useCenter = false,
                            topLeft = arcRectTopLeft,
                            size = arcRectSize,
                            style = innerRingStroke
                        )
                    }

                    if (hoodPath != null) {
                        drawPath(path = hoodPath, brush = hoodFillBrush)
                        drawPath(
                            path = hoodPath,
                            color = accent.copy(alpha = 0.85f),
                            style = hoodStroke
                        )
                        drawOval(
                            color = Color(0xFF9BE7FF),
                            topLeft = Offset(cx - r * 0.22f, eyeY),
                            size = Size(r * 0.14f, r * 0.06f)
                        )
                        drawOval(
                            color = Color(0xFF9BE7FF),
                            topLeft = Offset(cx + r * 0.08f, eyeY),
                            size = Size(r * 0.14f, r * 0.06f)
                        )
                    }

                    if (hasScreenCapture) {
                        val frameColor = accent.copy(alpha = 0.45f)
                        drawLine(
                            color = frameColor,
                            start = Offset(size.width - pad - len, size.height - pad),
                            end = Offset(size.width - pad, size.height - pad),
                            strokeWidth = reticleStroke
                        )
                        drawLine(
                            color = frameColor,
                            start = Offset(size.width - pad, size.height - pad - len),
                            end = Offset(size.width - pad, size.height - pad),
                            strokeWidth = reticleStroke
                        )
                    }

                    drawLine(
                        brush = horizonBrush,
                        start = Offset(0f, horizonY),
                        end = Offset(size.width, horizonY),
                        strokeWidth = horizonStroke
                    )
                }
            }
    )
}

@Composable
private fun CameraXPreviewLayer(
    useFrontCamera: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(lifecycleOwner, useFrontCamera) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val executor = ContextCompat.getMainExecutor(context)
        cameraProviderFuture.addListener({
            runCatching {
                val provider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                provider.unbindAll()
                provider.bindToLifecycle(lifecycleOwner, selector, preview)
            }
        }, executor)

        onDispose {
            StreamCaptureManager.registerCameraPreviewView(null)
            runCatching {
                cameraProviderFuture.get().unbindAll()
            }
        }
    }

    AndroidView(
        factory = {
            StreamCaptureManager.registerCameraPreviewView(previewView)
            previewView
        },
        update = {
            StreamCaptureManager.registerCameraPreviewView(it)
        },
        modifier = modifier
    )
}

@Composable
private fun MediaSourceSlotPlayerLayer(
    source: ObsSource,
    mediaController: SharedMediaPlayerController,
    isStreaming: Boolean,
    modifier: Modifier = Modifier
) {
    val ownerToken = remember(source.id) { Any() }
    var activeSurface by remember { mutableStateOf<Surface?>(null) }
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    var viewSize by remember { mutableStateOf(0 to 0) }
    val slotStatuses by mediaController.slotStatuses.collectAsStateWithLifecycle()
    val slotDim = slotStatuses[source.id]?.let { it.width to it.height } ?: (0 to 0)
    val videoSize = if (slotDim.first > 0 && slotDim.second > 0) slotDim else mediaController.getSlotVideoSize(source.id)

    LaunchedEffect(mediaController, source.id, activeSurface, isStreaming) {
        val s = activeSurface
        if (s != null && s.isValid && !isStreaming) {
            mediaController.attachSlotPreviewSurface(source.id, ownerToken, s)
        }
    }

    LaunchedEffect(textureViewRef, viewSize, videoSize, source.mediaScaleMode) {
        val tv = textureViewRef ?: return@LaunchedEffect
        val vw = if (viewSize.first > 0) viewSize.first else tv.width
        val vh = if (viewSize.second > 0) viewSize.second else tv.height
        applyTextureScaleTransform(tv, vw, vh, videoSize.first, videoSize.second, source.mediaScaleMode)
    }

    DisposableEffect(mediaController, source.id) {
        onDispose {
            mediaController.detachSlotPreviewSurface(source.id, ownerToken)
            activeSurface?.release()
            activeSurface = null
            textureViewRef = null
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                isOpaque = false
                textureViewRef = this
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                        viewSize = w to h
                        val surface = Surface(st)
                        activeSurface = surface
                        mediaController.attachSlotPreviewSurface(source.id, ownerToken, surface)
                        val dims = mediaController.getSlotVideoSize(source.id)
                        applyTextureScaleTransform(this@apply, w, h, dims.first, dims.second, source.mediaScaleMode)
                    }

                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                        viewSize = w to h
                        val dims = mediaController.getSlotVideoSize(source.id)
                        applyTextureScaleTransform(this@apply, w, h, dims.first, dims.second, source.mediaScaleMode)
                    }

                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                        mediaController.detachSlotPreviewSurface(source.id, ownerToken)
                        val oldSurface = activeSurface
                        activeSurface = null
                        oldSurface?.release()
                        return true
                    }

                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                }
            }
        },
        update = { tv ->
            textureViewRef = tv
            val vw = if (viewSize.first > 0) viewSize.first else tv.width
            val vh = if (viewSize.second > 0) viewSize.second else tv.height
            applyTextureScaleTransform(tv, vw, vh, videoSize.first, videoSize.second, source.mediaScaleMode)
        },
        modifier = modifier
    )
}

private fun applyTextureScaleTransform(
    textureView: TextureView,
    viewWidth: Int,
    viewHeight: Int,
    videoWidth: Int,
    videoHeight: Int,
    scaleMode: MediaScaleMode
) {
    if (viewWidth <= 0 || viewHeight <= 0) return
    val matrix = Matrix()
    if (scaleMode == MediaScaleMode.STRETCH || videoWidth <= 0 || videoHeight <= 0) {
        textureView.setTransform(matrix)
        textureView.invalidate()
        return
    }

    val viewRatio = viewWidth.toFloat() / viewHeight.toFloat()
    val videoRatio = videoWidth.toFloat() / videoHeight.toFloat()

    val scaleX: Float
    val scaleY: Float
    when (scaleMode) {
        MediaScaleMode.FIT -> {
            if (videoRatio > viewRatio) {
                scaleX = 1f
                scaleY = viewRatio / videoRatio
            } else {
                scaleX = videoRatio / viewRatio
                scaleY = 1f
            }
        }
        MediaScaleMode.FILL -> {
            if (videoRatio > viewRatio) {
                scaleX = videoRatio / viewRatio
                scaleY = 1f
            } else {
                scaleX = 1f
                scaleY = viewRatio / videoRatio
            }
        }
        MediaScaleMode.STRETCH -> {
            scaleX = 1f
            scaleY = 1f
        }
    }

    matrix.setScale(scaleX, scaleY, viewWidth / 2f, viewHeight / 2f)
    textureView.setTransform(matrix)
    textureView.invalidate()
}
