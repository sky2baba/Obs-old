package com.example.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.data.AnimationClockRegistry
import com.example.data.LinkCategory
import com.example.data.VideoLinkExtractor
import com.example.model.AnimationCategory
import com.example.model.AnimationPreset
import com.example.model.BroadcastStats
import com.example.model.LinkSourceRuntimeStatus
import com.example.model.MediaScaleMode
import com.example.model.ObsSource
import com.example.model.SourceType
import com.example.model.StreamDestination
import com.example.model.TextAlignmentMode
import com.example.model.TextFontFamily
import com.example.model.TextScrollDirection
import com.example.ui.theme.LocalObsPalette
import com.example.ui.theme.ObsMonoTelemetryStyle
import java.util.Locale
import java.util.UUID

@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmText: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val palette = LocalObsPalette.current
    var text by remember { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.neonGlow,
                    unfocusedBorderColor = palette.divider,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary,
                    focusedLabelColor = palette.neonGlow,
                    unfocusedLabelColor = palette.textSecondary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder)
            ) {
                Text(confirmText, color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = palette.textSecondary)
            }
        }
    )
}

@Composable
fun AddSourceDialog(
    onDismiss: () -> Unit,
    onPickImageForSource: () -> Unit,
    onPickLogoForSource: () -> Unit,
    onPickMediaVideoForSource: () -> Unit,
    onPickMediaFileForSource: () -> Unit,
    onPickMediaFolderForSource: () -> Unit = {},
    onPickMp3FilesForSource: () -> Unit = onPickMediaFileForSource,
    onPickAnimationVideoForSource: () -> Unit = onPickMediaVideoForSource,
    onScanQrClick: () -> Unit = {},
    scannedQrUrl: String? = null,
    pendingImageUri: String?,
    pendingLogoUri: String?,
    pendingMediaUri: String?,
    pendingMediaPlaylist: List<String> = emptyList(),
    pendingAudioPlaylist: List<String> = emptyList(),
    pendingAnimationVideoUri: String? = null,
    onAddSource: (ObsSource) -> Unit
) {
    val palette = LocalObsPalette.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var selectedType by remember { mutableStateOf(SourceType.STREAM_LINK) }
    var name by remember { mutableStateOf(SourceType.STREAM_LINK.displayName) }

    // Scrolling / Overlay Text state
    var overlayText by remember { mutableStateOf("LIVE NOW") }
    var textColorHex by remember { mutableStateOf(0xFFFFFFFFL) }
    var textBgColorHex by remember { mutableStateOf(0xAA030A18L) }
    var textBgOpacity by remember { mutableFloatStateOf(0.72f) }
    var textHasShadow by remember { mutableStateOf(true) }
    var textAlignment by remember { mutableStateOf(TextAlignmentMode.CENTER) }
    var textFontFamily by remember { mutableStateOf(TextFontFamily.DEFAULT) }
    var textScrollDirection by remember { mutableStateOf(TextScrollDirection.RIGHT_TO_LEFT) }
    var isTextScrolling by remember { mutableStateOf(false) }
    var scrollSpeed by remember { mutableFloatStateOf(1.0f) }
    var textSizeSp by remember { mutableFloatStateOf(12f) }
    var textPosX by remember { mutableFloatStateOf(0.5f) }
    var textPosY by remember { mutableFloatStateOf(0.88f) }

    // Animation Background state
    var animCategory by remember { mutableStateOf(AnimationCategory.WATER_AND_LAKE) }
    var animPreset by remember { mutableStateOf(AnimationPreset.MOVING_WATER) }
    var animSpeed by remember { mutableFloatStateOf(1.0f) }
    var animBrightness by remember { mutableFloatStateOf(1.0f) }
    var animFullScreen by remember { mutableStateOf(true) }
    var animPlaying by remember { mutableStateOf(true) }
    var animVideoCleared by remember { mutableStateOf(false) }
    val previewAnimClockId = remember { "preview_add_anim_${UUID.randomUUID().toString().take(6)}" }

    // Audio MP3 state
    var mp3UrlInput by remember { mutableStateOf("") }
    var mp3Playlist by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(pendingAudioPlaylist) {
        if (pendingAudioPlaylist.isNotEmpty()) {
            mp3Playlist = pendingAudioPlaylist
            if (mp3UrlInput.isBlank()) {
                mp3UrlInput = pendingAudioPlaylist.first()
            }
        }
    }
    LaunchedEffect(pendingAnimationVideoUri) {
        if (!pendingAnimationVideoUri.isNullOrBlank()) {
            animVideoCleared = false
        }
    }

    var loopMedia by remember { mutableStateOf(true) }
    var muteMedia by remember { mutableStateOf(false) }
    var muteManuallyChanged by remember { mutableStateOf(false) }
    var mediaScaleMode by remember { mutableStateOf(MediaScaleMode.FIT) }
    var customUrlInput by remember { mutableStateOf(pendingMediaUri ?: "") }
    var opacity by remember { mutableFloatStateOf(1.0f) }
    var rotationDegrees by remember { mutableFloatStateOf(0f) }
    var isMirrored by remember { mutableStateOf(false) }

    LaunchedEffect(scannedQrUrl) {
        if (!scannedQrUrl.isNullOrBlank()) {
            selectedType = SourceType.STREAM_LINK
            customUrlInput = scannedQrUrl
            if (!muteManuallyChanged) {
                muteMedia = true
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Add Source", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SourceType.entries.forEach { type ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                selectedType = type
                                name = type.displayName
                            }
                            .padding(vertical = 3.dp)
                            .testTag("source_type_option_${type.name.lowercase()}"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedType == type,
                            onClick = {
                                selectedType = type
                                name = type.displayName
                            },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = palette.neonGlow,
                                unselectedColor = palette.textSecondary
                            )
                        )
                        Text(
                            text = type.displayName,
                            color = palette.textPrimary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Source Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.neonGlow,
                        unfocusedBorderColor = palette.divider,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (selectedType == SourceType.TEXT) {
                    ScrollingTextEditorPanel(
                        textValue = overlayText,
                        onTextValueChange = { overlayText = it },
                        textColorHex = textColorHex,
                        onTextColorChange = { textColorHex = it },
                        textBgColorHex = textBgColorHex,
                        onTextBgColorChange = { textBgColorHex = it },
                        textBgOpacity = textBgOpacity,
                        onTextBgOpacityChange = { textBgOpacity = it },
                        textOpacity = opacity,
                        onTextOpacityChange = { opacity = it },
                        textSizeSp = textSizeSp,
                        onTextSizeChange = { textSizeSp = it },
                        textPosX = textPosX,
                        onTextPosXChange = { textPosX = it },
                        textPosY = textPosY,
                        onTextPosYChange = { textPosY = it },
                        isScrolling = isTextScrolling,
                        onIsScrollingChange = { isTextScrolling = it },
                        scrollSpeed = scrollSpeed,
                        onScrollSpeedChange = { scrollSpeed = it },
                        scrollDirection = textScrollDirection,
                        onScrollDirectionChange = { textScrollDirection = it },
                        textAlignment = textAlignment,
                        onTextAlignmentChange = { textAlignment = it },
                        textFontFamily = textFontFamily,
                        onTextFontFamilyChange = { textFontFamily = it },
                        hasShadow = textHasShadow,
                        onHasShadowChange = { textHasShadow = it }
                    )
                }

                if (selectedType == SourceType.ANIMATION_BACKGROUND) {
                    val activeAnimVideo = if (animVideoCleared) null else pendingAnimationVideoUri
                    AnimationBackgroundEditorPanel(
                        sourceIdForClock = previewAnimClockId,
                        selectedCategory = animCategory,
                        onCategoryChange = { animCategory = it },
                        selectedPreset = animPreset,
                        onPresetChange = { animPreset = it },
                        mediaUri = activeAnimVideo,
                        onPickVideoAnimation = onPickAnimationVideoForSource,
                        onClearVideoAnimation = { animVideoCleared = true },
                        animationSpeed = animSpeed,
                        onSpeedChange = { animSpeed = it },
                        opacity = opacity,
                        onOpacityChange = { opacity = it },
                        brightness = animBrightness,
                        onBrightnessChange = { animBrightness = it },
                        scaleMode = mediaScaleMode,
                        onScaleModeChange = { mediaScaleMode = it },
                        fullScreen = animFullScreen,
                        onFullScreenChange = { animFullScreen = it },
                        loopPlayback = loopMedia,
                        onLoopPlaybackChange = { loopMedia = it },
                        isPlaying = animPlaying,
                        onPlayClick = { animPlaying = true },
                        onPauseClick = { animPlaying = false },
                        onStopClick = {
                            animPlaying = false
                            AnimationClockRegistry.reset(previewAnimClockId)
                        }
                    )
                }

                if (selectedType == SourceType.AUDIO_MP3) {
                    AudioMp3EditorPanel(
                        mediaUrl = mp3UrlInput,
                        onMediaUrlChange = { mp3UrlInput = it },
                        playlist = mp3Playlist,
                        onPlaylistChange = { mp3Playlist = it },
                        onPickMp3Files = onPickMp3FilesForSource,
                        loopPlayback = loopMedia,
                        onLoopPlaybackChange = { loopMedia = it },
                        muteAudio = muteMedia,
                        onMuteAudioChange = {
                            muteManuallyChanged = true
                            muteMedia = it
                        }
                    )
                }

                if (selectedType == SourceType.IMAGE) {
                    OutlinedButton(
                        onClick = onPickImageForSource,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Image, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (pendingImageUri != null) "Image Selected (Change)" else "Choose Image via Photo Picker",
                            color = palette.textPrimary
                        )
                    }
                }

                if (selectedType == SourceType.LOGO) {
                    LogoCircularPreview(
                        logoUri = pendingLogoUri,
                        label = name
                    )
                    OutlinedButton(
                        onClick = onPickLogoForSource,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (pendingLogoUri != null) "Logo Selected (Change)" else "Upload Logo from Device",
                            color = palette.textPrimary
                        )
                    }
                }

                if (selectedType == SourceType.STREAM_LINK) {
                    OutlinedTextField(
                        value = customUrlInput,
                        onValueChange = { nextVal ->
                            val wasEmpty = customUrlInput.isBlank()
                            customUrlInput = nextVal
                            val cat = VideoLinkExtractor.classifyUrl(nextVal)
                            if (wasEmpty && !muteManuallyChanged &&
                                (cat == LinkCategory.WEB_PAGE || cat == LinkCategory.DIRECT_STREAM || cat == LinkCategory.MJPEG_STREAM)
                            ) {
                                muteMedia = true
                            }
                        },
                        label = { Text("Link Video URL (Page / Stream / RTSP / MP4)") },
                        singleLine = true,
                        trailingIcon = {
                            Row {
                                IconButton(
                                    onClick = {
                                        clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { pasted ->
                                            val extracted = VideoLinkExtractor.extractFirstUrlFromText(pasted)
                                            customUrlInput = extracted
                                            if (!muteManuallyChanged && VideoLinkExtractor.classifyUrl(extracted) != LinkCategory.LOCAL_MEDIA) {
                                                muteMedia = true
                                            }
                                        }
                                    },
                                    modifier = Modifier.testTag("paste_stream_link_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentPaste,
                                        contentDescription = "Paste link",
                                        tint = palette.neonGlow
                                    )
                                }
                                IconButton(
                                    onClick = onScanQrClick,
                                    modifier = Modifier.testTag("scan_qr_link_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.QrCodeScanner,
                                        contentDescription = "Scan QR",
                                        tint = palette.neonGlow
                                    )
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.neonGlow,
                            unfocusedBorderColor = palette.divider,
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stream_link_url_input")
                    )

                    val selectedCount = when {
                        pendingMediaPlaylist.isNotEmpty() -> pendingMediaPlaylist.size
                        pendingMediaUri != null -> 1
                        else -> 0
                    }
                    if (selectedCount > 0) {
                        Text(
                            text = "Loaded $selectedCount local media file(s) ready to play",
                            color = palette.neonGlow,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }

                    OutlinedButton(
                        onClick = onPickMediaVideoForSource,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (selectedCount > 0) "Pick Videos Again ($selectedCount)" else "Choose Video via Photo Picker",
                            color = palette.textPrimary
                        )
                    }
                    OutlinedButton(
                        onClick = onPickMediaFileForSource,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.AudioFile, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Select Video / Audio Files",
                            color = palette.textPrimary
                        )
                    }
                    OutlinedButton(
                        onClick = onPickMediaFolderForSource,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Upload Media Folder",
                            color = palette.textPrimary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Loop Media", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = loopMedia,
                            onCheckedChange = { loopMedia = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = palette.neonBorder
                            )
                        )
                    }
                    MediaScaleModeSelector(
                        selected = mediaScaleMode,
                        onSelect = { mediaScaleMode = it }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Link Audio", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = !muteMedia,
                            onCheckedChange = { audioOn ->
                                muteManuallyChanged = true
                                muteMedia = !audioOn
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = palette.neonBorder
                            )
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Mirror Video", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = isMirrored,
                            onCheckedChange = { isMirrored = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = palette.neonBorder
                            ),
                            modifier = Modifier.testTag("add_source_mirror_switch")
                        )
                    }
                }

                if (selectedType != SourceType.AUDIO_MP3) {
                    TransformControlsSection(
                        opacity = opacity,
                        onOpacityChange = { opacity = it },
                        rotationDegrees = rotationDegrees,
                        onRotationChange = { rotationDegrees = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedInput = VideoLinkExtractor.extractFirstUrlFromText(customUrlInput)
                    val (effectiveMediaUri, finalList, finalMuted) = when (selectedType) {
                        SourceType.AUDIO_MP3 -> {
                            val cleanUrl = mp3UrlInput.trim()
                            val list = when {
                                mp3Playlist.isNotEmpty() -> mp3Playlist
                                cleanUrl.isNotBlank() -> listOf(cleanUrl)
                                else -> emptyList()
                            }
                            Triple(list.firstOrNull(), list, muteMedia)
                        }
                        SourceType.ANIMATION_BACKGROUND -> {
                            val animVid = if (animVideoCleared) null else pendingAnimationVideoUri
                            val list = if (!animVid.isNullOrBlank()) listOf(animVid) else emptyList()
                            Triple(animVid, list, true)
                        }
                        else -> {
                            val effUri = trimmedInput.takeIf { it.isNotBlank() } ?: pendingMediaUri
                            val list = when {
                                trimmedInput.isNotBlank() -> listOf(trimmedInput)
                                pendingMediaPlaylist.isNotEmpty() -> pendingMediaPlaylist
                                effUri != null -> listOf(effUri)
                                else -> emptyList()
                            }
                            val muted = if (trimmedInput.isNotBlank() && !muteManuallyChanged &&
                                VideoLinkExtractor.classifyUrl(trimmedInput) != LinkCategory.LOCAL_MEDIA
                            ) true else muteMedia
                            Triple(list.firstOrNull() ?: effUri, list, muted)
                        }
                    }

                    onAddSource(
                        ObsSource(
                            id = "pending",
                            name = name.trim().ifEmpty { selectedType.displayName },
                            type = selectedType,
                            opacity = opacity,
                            rotationDegrees = rotationDegrees,
                            textOverlay = overlayText,
                            textColorHex = textColorHex,
                            textBgColorHex = textBgColorHex,
                            textBgOpacity = textBgOpacity,
                            textHasShadow = textHasShadow,
                            textAlignment = textAlignment,
                            textFontFamily = textFontFamily,
                            textScrollDirection = textScrollDirection,
                            isTextScrolling = isTextScrolling,
                            scrollSpeed = scrollSpeed,
                            textSizeSp = textSizeSp,
                            textPosX = textPosX,
                            textPosY = textPosY,
                            animationCategory = animCategory,
                            animationPreset = animPreset,
                            animationSpeed = animSpeed,
                            animationBrightness = animBrightness,
                            animationFullScreen = animFullScreen,
                            isAnimationPlaying = animPlaying,
                            imageUri = pendingImageUri,
                            logoUri = pendingLogoUri,
                            mediaUri = effectiveMediaUri,
                            mediaPlaylist = finalList,
                            isMediaPlaying = if (selectedType == SourceType.ANIMATION_BACKGROUND) animPlaying else effectiveMediaUri != null,
                            loopMedia = loopMedia,
                            muteMedia = finalMuted,
                            mediaScaleMode = mediaScaleMode,
                            isMirrored = isMirrored
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder),
                modifier = Modifier.testTag("confirm_add_source_button")
            ) {
                Text("Add", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = palette.textSecondary)
            }
        }
    )
}

@Composable
fun ConfigureSourceDialog(
    source: ObsSource,
    pendingImageUri: String?,
    pendingLogoUri: String?,
    pendingMediaUri: String?,
    pendingMediaPlaylist: List<String> = emptyList(),
    pendingAudioPlaylist: List<String> = emptyList(),
    pendingAnimationVideoUri: String? = null,
    linkStatus: LinkSourceRuntimeStatus? = null,
    scannedQrUrl: String? = null,
    onPickImage: () -> Unit,
    onPickLogo: () -> Unit,
    onPickMediaVideo: () -> Unit,
    onPickMediaFile: () -> Unit,
    onPickMediaFolder: () -> Unit = {},
    onPickMp3Files: () -> Unit = onPickMediaFile,
    onPickAnimationVideo: () -> Unit = onPickMediaVideo,
    onScanQrClick: () -> Unit = {},
    onPickVideoElement: (String) -> Unit = {},
    onSignInPage: (String) -> Unit = {},
    onRetrySource: () -> Unit = {},
    onOpenInBrowser: (String) -> Unit = {},
    onToggleMediaPlayPause: () -> Unit = {},
    onNextMediaTrack: () -> Unit = {},
    onPreviousMediaTrack: () -> Unit = {},
    onSetAnimationPlayState: (playing: Boolean, stopAndReset: Boolean) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
    onSave: (ObsSource) -> Unit
) {
    val palette = LocalObsPalette.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var name by remember { mutableStateOf(source.name) }
    var textOverlay by remember { mutableStateOf(source.textOverlay) }
    var textColorHex by remember { mutableStateOf(source.textColorHex) }
    var textBgColorHex by remember { mutableStateOf(source.textBgColorHex) }
    var textBgOpacity by remember { mutableFloatStateOf(source.textBgOpacity) }
    var textHasShadow by remember { mutableStateOf(source.textHasShadow) }
    var textAlignment by remember { mutableStateOf(source.textAlignment) }
    var textFontFamily by remember { mutableStateOf(source.textFontFamily) }
    var textScrollDirection by remember { mutableStateOf(source.textScrollDirection) }
    var isTextScrolling by remember { mutableStateOf(source.isTextScrolling) }
    var scrollSpeed by remember { mutableFloatStateOf(source.scrollSpeed) }
    var textSizeSp by remember { mutableFloatStateOf(source.textSizeSp) }
    var textPosX by remember { mutableFloatStateOf(source.textPosX) }
    var textPosY by remember { mutableFloatStateOf(source.textPosY) }

    var animCategory by remember { mutableStateOf(source.animationCategory) }
    var animPreset by remember { mutableStateOf(source.animationPreset) }
    var animSpeed by remember { mutableFloatStateOf(source.animationSpeed) }
    var animBrightness by remember { mutableFloatStateOf(source.animationBrightness) }
    var animFullScreen by remember { mutableStateOf(source.animationFullScreen) }
    var animPlaying by remember { mutableStateOf(source.isAnimationPlaying) }
    var animVideoCleared by remember { mutableStateOf(false) }

    var useFrontCam by remember { mutableStateOf(source.useFrontCamera) }
    var loopMedia by remember { mutableStateOf(source.loopMedia) }
    var muteMedia by remember { mutableStateOf(source.muteMedia) }
    var mediaScaleMode by remember { mutableStateOf(source.mediaScaleMode) }
    var opacity by remember { mutableFloatStateOf(source.opacity) }
    var rotationDegrees by remember { mutableFloatStateOf(source.rotationDegrees) }
    var logoPosX by remember { mutableFloatStateOf(source.logoPosX) }
    var logoPosY by remember { mutableFloatStateOf(source.logoPosY) }
    var logoSizeDp by remember { mutableIntStateOf(source.logoSizeDp) }
    var webcamPosX by remember { mutableFloatStateOf(source.webcamPosX) }
    var webcamPosY by remember { mutableFloatStateOf(source.webcamPosY) }
    var webcamWidthPercent by remember { mutableFloatStateOf(source.webcamWidthPercent) }
    var isWebcamFullScreen by remember { mutableStateOf(source.isWebcamFullScreen) }
    var isMirrored by remember { mutableStateOf(source.isMirrored) }
    var cropLeft by remember { mutableFloatStateOf(source.cropLeft) }
    var cropTop by remember { mutableFloatStateOf(source.cropTop) }
    var cropRight by remember { mutableFloatStateOf(source.cropRight) }
    var cropBottom by remember { mutableFloatStateOf(source.cropBottom) }
    var zoomScale by remember { mutableFloatStateOf(source.zoomScale) }

    val resolvedImageUri = pendingImageUri ?: source.imageUri
    val resolvedLogoUri = pendingLogoUri ?: source.logoUri
    val resolvedMediaPlaylist = when {
        pendingMediaPlaylist.isNotEmpty() -> pendingMediaPlaylist
        pendingMediaUri != null -> listOf(pendingMediaUri)
        else -> source.resolvedMediaPlaylist
    }
    val resolvedMediaUri = when {
        pendingMediaPlaylist.isNotEmpty() -> pendingMediaPlaylist.first()
        pendingMediaUri != null -> pendingMediaUri
        else -> source.activeMediaUri
    }
    var customUrlInput by remember { mutableStateOf(resolvedMediaUri ?: "") }

    var mp3Playlist by remember { mutableStateOf(source.resolvedMediaPlaylist) }
    var mp3UrlInput by remember { mutableStateOf(source.activeMediaUri ?: "") }
    LaunchedEffect(pendingAudioPlaylist) {
        if (pendingAudioPlaylist.isNotEmpty()) {
            mp3Playlist = pendingAudioPlaylist
            mp3UrlInput = pendingAudioPlaylist.first()
        }
    }
    LaunchedEffect(pendingAnimationVideoUri) {
        if (!pendingAnimationVideoUri.isNullOrBlank()) {
            animVideoCleared = false
        }
    }

    LaunchedEffect(scannedQrUrl) {
        if (!scannedQrUrl.isNullOrBlank()) {
            customUrlInput = scannedQrUrl
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Configure ${source.type.displayName}", color = palette.textPrimary)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Source Label") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.neonGlow,
                        unfocusedBorderColor = palette.divider,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (source.type == SourceType.TEXT) {
                    ScrollingTextEditorPanel(
                        textValue = textOverlay,
                        onTextValueChange = { textOverlay = it },
                        textColorHex = textColorHex,
                        onTextColorChange = { textColorHex = it },
                        textBgColorHex = textBgColorHex,
                        onTextBgColorChange = { textBgColorHex = it },
                        textBgOpacity = textBgOpacity,
                        onTextBgOpacityChange = { textBgOpacity = it },
                        textOpacity = opacity,
                        onTextOpacityChange = { opacity = it },
                        textSizeSp = textSizeSp,
                        onTextSizeChange = { textSizeSp = it },
                        textPosX = textPosX,
                        onTextPosXChange = { textPosX = it },
                        textPosY = textPosY,
                        onTextPosYChange = { textPosY = it },
                        isScrolling = isTextScrolling,
                        onIsScrollingChange = { isTextScrolling = it },
                        scrollSpeed = scrollSpeed,
                        onScrollSpeedChange = { scrollSpeed = it },
                        scrollDirection = textScrollDirection,
                        onScrollDirectionChange = { textScrollDirection = it },
                        textAlignment = textAlignment,
                        onTextAlignmentChange = { textAlignment = it },
                        textFontFamily = textFontFamily,
                        onTextFontFamilyChange = { textFontFamily = it },
                        hasShadow = textHasShadow,
                        onHasShadowChange = { textHasShadow = it }
                    )
                }

                if (source.type == SourceType.ANIMATION_BACKGROUND) {
                    val activeAnimVideo = when {
                        animVideoCleared -> null
                        !pendingAnimationVideoUri.isNullOrBlank() -> pendingAnimationVideoUri
                        else -> source.activeMediaUri
                    }
                    AnimationBackgroundEditorPanel(
                        sourceIdForClock = source.id,
                        selectedCategory = animCategory,
                        onCategoryChange = { animCategory = it },
                        selectedPreset = animPreset,
                        onPresetChange = { animPreset = it },
                        mediaUri = activeAnimVideo,
                        onPickVideoAnimation = onPickAnimationVideo,
                        onClearVideoAnimation = { animVideoCleared = true },
                        animationSpeed = animSpeed,
                        onSpeedChange = { animSpeed = it },
                        opacity = opacity,
                        onOpacityChange = { opacity = it },
                        brightness = animBrightness,
                        onBrightnessChange = { animBrightness = it },
                        scaleMode = mediaScaleMode,
                        onScaleModeChange = { mediaScaleMode = it },
                        fullScreen = animFullScreen,
                        onFullScreenChange = { animFullScreen = it },
                        loopPlayback = loopMedia,
                        onLoopPlaybackChange = { loopMedia = it },
                        isPlaying = animPlaying,
                        onPlayClick = {
                            animPlaying = true
                            onSetAnimationPlayState(true, false)
                        },
                        onPauseClick = {
                            animPlaying = false
                            onSetAnimationPlayState(false, false)
                        },
                        onStopClick = {
                            animPlaying = false
                            AnimationClockRegistry.reset(source.id)
                            onSetAnimationPlayState(false, true)
                        }
                    )
                }

                if (source.type == SourceType.AUDIO_MP3) {
                    if (mp3Playlist.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.panelInnerBg)
                                .border(1.dp, palette.neonBorder.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val trackIdx = source.currentMediaIndex.coerceIn(0, mp3Playlist.lastIndex)
                            Text(
                                text = "Now Playing (${trackIdx + 1}/${mp3Playlist.size}): ${source.displayTrackName()}",
                                color = palette.neonGlow,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = onPreviousMediaTrack, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous track", tint = palette.textPrimary)
                                }
                                IconButton(
                                    onClick = onToggleMediaPlayPause,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(palette.neonBorder.copy(alpha = 0.25f))
                                ) {
                                    Icon(
                                        imageVector = if (source.isMediaPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (source.isMediaPlaying) "Pause" else "Play",
                                        tint = palette.neonGlow
                                    )
                                }
                                IconButton(onClick = onNextMediaTrack, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next track", tint = palette.textPrimary)
                                }
                            }
                        }
                    }

                    AudioMp3EditorPanel(
                        mediaUrl = mp3UrlInput,
                        onMediaUrlChange = { mp3UrlInput = it },
                        playlist = mp3Playlist,
                        onPlaylistChange = { mp3Playlist = it },
                        onPickMp3Files = onPickMp3Files,
                        loopPlayback = loopMedia,
                        onLoopPlaybackChange = { loopMedia = it },
                        muteAudio = muteMedia,
                        onMuteAudioChange = { muteMedia = it }
                    )
                }

                if (source.type == SourceType.IMAGE) {
                    OutlinedButton(
                        onClick = onPickImage,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Image, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (resolvedImageUri != null) "Replace Photo Picker Image" else "Pick Image from Gallery",
                            color = palette.textPrimary
                        )
                    }
                }

                if (source.type == SourceType.LOGO) {
                    LogoCircularPreview(
                        logoUri = resolvedLogoUri,
                        label = name
                    )
                    OutlinedButton(
                        onClick = onPickLogo,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Star, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (resolvedLogoUri != null) "Change Logo from Device" else "Upload Logo from Device",
                            color = palette.textPrimary
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.panelInnerBg)
                            .border(1.dp, palette.neonBorder.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Logo Position & Size",
                            color = palette.neonGlow,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                "Top-L" to (0.05f to 0.05f),
                                "Top-R" to (0.95f to 0.05f),
                                "Center" to (0.50f to 0.50f),
                                "Btm-L" to (0.05f to 0.95f),
                                "Btm-R" to (0.95f to 0.95f)
                            ).forEach { (label, pos) ->
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(palette.neonBorder.copy(alpha = 0.25f))
                                        .border(0.8.dp, palette.neonGlow.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                        .clickable {
                                            logoPosX = pos.first
                                            logoPosY = pos.second
                                        }
                                        .padding(vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                        color = Color.White
                                    )
                                }
                            }
                        }

                        Text("Horizontal X: ${(logoPosX * 100).toInt()}%", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = logoPosX,
                            onValueChange = { logoPosX = it },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                        )

                        Text("Vertical Y: ${(logoPosY * 100).toInt()}%", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = logoPosY,
                            onValueChange = { logoPosY = it },
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                        )

                        Text("Logo Size: ${logoSizeDp}dp", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = logoSizeDp.toFloat(),
                            onValueChange = { logoSizeDp = it.toInt() },
                            valueRange = 20f..100f,
                            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                        )
                    }
                }

                if (source.type == SourceType.STREAM_LINK) {
                    if (linkStatus != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.panelInnerBg)
                                .border(1.dp, palette.neonGlow.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = linkStatus.extractionMethod.badgeLabel,
                                    color = palette.neonGlow,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    modifier = Modifier.testTag("link_extraction_badge")
                                )
                                val dimsText = if (linkStatus.width > 0 && linkStatus.height > 0) {
                                    "${linkStatus.width}×${linkStatus.height} • ${linkStatus.fps} fps"
                                } else {
                                    "${linkStatus.fps} fps"
                                }
                                Text(
                                    text = dimsText,
                                    color = palette.textPrimary,
                                    style = ObsMonoTelemetryStyle.copy(fontSize = 11.sp),
                                    modifier = Modifier.testTag("link_resolution_fps")
                                )
                            }
                            if (linkStatus.showPleaseWait) {
                                Text("Status: Please wait", color = palette.warningOrange, style = MaterialTheme.typography.labelSmall)
                            } else if (!linkStatus.errorMessage.isNullOrBlank()) {
                                Text("Error: ${linkStatus.errorMessage}", color = palette.liveRed, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = customUrlInput,
                        onValueChange = { customUrlInput = it },
                        label = { Text("Link Video URL (Page / Stream / RTSP / MP4)") },
                        singleLine = true,
                        trailingIcon = {
                            Row {
                                IconButton(
                                    onClick = {
                                        clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { pasted ->
                                            customUrlInput = VideoLinkExtractor.extractFirstUrlFromText(pasted)
                                        }
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentPaste,
                                        contentDescription = "Paste link",
                                        tint = palette.neonGlow
                                    )
                                }
                                IconButton(onClick = onScanQrClick) {
                                    Icon(
                                        imageVector = Icons.Rounded.QrCodeScanner,
                                        contentDescription = "Scan QR",
                                        tint = palette.neonGlow
                                    )
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.neonGlow,
                            unfocusedBorderColor = palette.divider,
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    val activeTargetUrl = customUrlInput.trim().ifBlank { resolvedMediaUri.orEmpty() }
                    if (activeTargetUrl.isNotBlank() &&
                        VideoLinkExtractor.classifyUrl(activeTargetUrl) != LinkCategory.LOCAL_MEDIA
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = { onPickVideoElement(activeTargetUrl) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("pick_the_video_button")
                            ) {
                                Icon(Icons.Rounded.TouchApp, contentDescription = null, tint = palette.neonGlow, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Pick the video", color = palette.textPrimary, fontSize = 11.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onSignInPage(activeTargetUrl) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("sign_in_link_button")
                            ) {
                                Icon(Icons.Rounded.Login, contentDescription = null, tint = palette.neonGlow, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Sign in", color = palette.textPrimary, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = onRetrySource,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("retry_link_source_button")
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = palette.neonGlow, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Retry", color = palette.textPrimary, fontSize = 11.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { onOpenInBrowser(activeTargetUrl) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("open_in_browser_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = palette.neonGlow, modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Open in browser", color = palette.textPrimary, fontSize = 11.sp, maxLines = 1)
                            }
                        }
                    }

                    if (resolvedMediaPlaylist.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.panelInnerBg)
                                .border(1.dp, palette.neonBorder.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            val trackIdx = if (pendingMediaPlaylist.isNotEmpty()) 0 else source.currentMediaIndex.coerceIn(0, resolvedMediaPlaylist.lastIndex)
                            Text(
                                text = "Playlist: Track ${trackIdx + 1} of ${resolvedMediaPlaylist.size}",
                                color = palette.neonGlow,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(onClick = onPreviousMediaTrack, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous track", tint = palette.textPrimary)
                                }
                                IconButton(
                                    onClick = onToggleMediaPlayPause,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(palette.neonBorder.copy(alpha = 0.25f))
                                ) {
                                    Icon(
                                        imageVector = if (source.isMediaPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (source.isMediaPlaying) "Pause" else "Play",
                                        tint = palette.neonGlow
                                    )
                                }
                                IconButton(onClick = onNextMediaTrack, modifier = Modifier.size(48.dp)) {
                                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next track", tint = palette.textPrimary)
                                }
                            }
                        }
                    }

                    OutlinedButton(onClick = onPickMediaVideo, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (resolvedMediaUri != null) "Choose Videos (${resolvedMediaPlaylist.size})" else "Choose Video via Photo Picker",
                            color = palette.textPrimary
                        )
                    }
                    OutlinedButton(onClick = onPickMediaFile, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.AudioFile, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Select Video / Audio Files", color = palette.textPrimary)
                    }
                    OutlinedButton(onClick = onPickMediaFolder, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = palette.neonGlow)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Upload Media Folder", color = palette.textPrimary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Loop Media", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = loopMedia,
                            onCheckedChange = { loopMedia = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = palette.neonBorder)
                        )
                    }
                    MediaScaleModeSelector(
                        selected = mediaScaleMode,
                        onSelect = { mediaScaleMode = it }
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Link Audio", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = !muteMedia,
                            onCheckedChange = { audioOn -> muteMedia = !audioOn },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = palette.neonBorder)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Mirror Video", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = isMirrored,
                            onCheckedChange = { isMirrored = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = palette.neonBorder),
                            modifier = Modifier.testTag("configure_source_mirror_switch")
                        )
                    }

                    // Last-resort manual Crop & Zoom controls
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.panelInnerBg)
                            .border(0.8.dp, palette.divider, RoundedCornerShape(8.dp))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Manual Crop & Zoom",
                                color = palette.neonGlow,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                            )
                            TextButton(
                                onClick = {
                                    cropLeft = 0f
                                    cropTop = 0f
                                    cropRight = 0f
                                    cropBottom = 0f
                                    zoomScale = 1f
                                }
                            ) {
                                Text("Reset", color = palette.textSecondary, fontSize = 11.sp)
                            }
                        }
                        Text(
                            text = String.format(Locale.US, "Zoom: %.1fx", zoomScale),
                            color = palette.textPrimary,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Slider(
                            value = zoomScale,
                            onValueChange = { zoomScale = it },
                            valueRange = 1.0f..3.0f,
                            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                        )
                        Text("Crop Left: ${(cropLeft * 100).toInt()}%", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = cropLeft,
                            onValueChange = { cropLeft = it },
                            valueRange = 0f..0.45f,
                            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                        )
                        Text("Crop Top: ${(cropTop * 100).toInt()}%", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = cropTop,
                            onValueChange = { cropTop = it },
                            valueRange = 0f..0.45f,
                            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                        )
                        Text("Crop Right: ${(cropRight * 100).toInt()}%", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = cropRight,
                            onValueChange = { cropRight = it },
                            valueRange = 0f..0.45f,
                            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                        )
                        Text("Crop Bottom: ${(cropBottom * 100).toInt()}%", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = cropBottom,
                            onValueChange = { cropBottom = it },
                            valueRange = 0f..0.45f,
                            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                        )
                    }
                }

                if (source.type == SourceType.WEBCAM) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, palette.divider, RoundedCornerShape(8.dp))
                            .clickable { useFrontCam = !useFrontCam }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Camera Lens", color = palette.textPrimary)
                        Text(
                            text = if (useFrontCam) "Front Camera" else "Back Camera",
                            color = palette.neonGlow,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Full Screen Camera", color = palette.textPrimary, style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = isWebcamFullScreen,
                            onCheckedChange = { isWebcamFullScreen = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = palette.neonBorder)
                        )
                    }

                    if (!isWebcamFullScreen) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.panelInnerBg)
                                .border(1.dp, palette.neonBorder.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Facecam PiP Position & Size",
                                color = palette.neonGlow,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    "Top-L" to (0.04f to 0.04f),
                                    "Top-R" to (0.96f to 0.04f),
                                    "Btm-L" to (0.04f to 0.96f),
                                    "Btm-R" to (0.96f to 0.96f)
                                ).forEach { (label, pos) ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(palette.neonBorder.copy(alpha = 0.25f))
                                            .border(0.8.dp, palette.neonGlow.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                            .clickable {
                                                webcamPosX = pos.first
                                                webcamPosY = pos.second
                                            }
                                            .padding(vertical = 5.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("Small" to 0.25f, "Medium" to 0.35f, "Large" to 0.50f).forEach { (label, w) ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (kotlin.math.abs(webcamWidthPercent - w) < 0.04f) palette.neonBorder else palette.neonBorder.copy(alpha = 0.2f))
                                            .border(0.8.dp, palette.neonGlow.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
                                            .clickable { webcamWidthPercent = w }
                                            .padding(vertical = 5.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                                            color = Color.White
                                        )
                                    }
                                }
                            }
                            Text("Horizontal X: ${(webcamPosX * 100).toInt()}%", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = webcamPosX,
                                onValueChange = { webcamPosX = it },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                            )
                            Text("Vertical Y: ${(webcamPosY * 100).toInt()}%", color = palette.textPrimary, style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = webcamPosY,
                                onValueChange = { webcamPosY = it },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
                            )
                        }
                    }
                }

                if (source.type != SourceType.AUDIO_MP3) {
                    TransformControlsSection(
                        opacity = opacity,
                        onOpacityChange = { opacity = it },
                        rotationDegrees = rotationDegrees,
                        onRotationChange = { rotationDegrees = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val (effectiveMediaUri, finalPlaylist) = when (source.type) {
                        SourceType.AUDIO_MP3 -> {
                            val cleanUrl = mp3UrlInput.trim()
                            val list = when {
                                mp3Playlist.isNotEmpty() -> mp3Playlist
                                cleanUrl.isNotBlank() -> listOf(cleanUrl)
                                else -> emptyList()
                            }
                            list.firstOrNull() to list
                        }
                        SourceType.ANIMATION_BACKGROUND -> {
                            val animVid = when {
                                animVideoCleared -> null
                                !pendingAnimationVideoUri.isNullOrBlank() -> pendingAnimationVideoUri
                                else -> source.activeMediaUri
                            }
                            val list = if (!animVid.isNullOrBlank()) listOf(animVid) else emptyList()
                            animVid to list
                        }
                        else -> {
                            val trimmedUrl = customUrlInput.trim()
                            val effUri = trimmedUrl.takeIf { it.isNotBlank() } ?: resolvedMediaUri
                            val list = when {
                                trimmedUrl.isNotBlank() && trimmedUrl != source.activeMediaUri -> listOf(trimmedUrl)
                                resolvedMediaPlaylist.isNotEmpty() -> resolvedMediaPlaylist
                                effUri != null -> listOf(effUri)
                                else -> emptyList()
                            }
                            effUri to list
                        }
                    }

                    onSave(
                        source.copy(
                            name = name.trim().ifEmpty { source.name },
                            textOverlay = textOverlay,
                            textColorHex = textColorHex,
                            textBgColorHex = textBgColorHex,
                            textBgOpacity = textBgOpacity,
                            textHasShadow = textHasShadow,
                            textAlignment = textAlignment,
                            textFontFamily = textFontFamily,
                            textScrollDirection = textScrollDirection,
                            isTextScrolling = isTextScrolling,
                            scrollSpeed = scrollSpeed,
                            textSizeSp = textSizeSp,
                            textPosX = textPosX,
                            textPosY = textPosY,
                            animationCategory = animCategory,
                            animationPreset = animPreset,
                            animationSpeed = animSpeed,
                            animationBrightness = animBrightness,
                            animationFullScreen = animFullScreen,
                            isAnimationPlaying = animPlaying,
                            imageUri = resolvedImageUri,
                            logoUri = resolvedLogoUri,
                            mediaUri = effectiveMediaUri,
                            mediaPlaylist = finalPlaylist,
                            loopMedia = loopMedia,
                            muteMedia = muteMedia,
                            useFrontCamera = useFrontCam,
                            mediaScaleMode = mediaScaleMode,
                            opacity = opacity,
                            rotationDegrees = rotationDegrees,
                            logoPosX = logoPosX,
                            logoPosY = logoPosY,
                            logoSizeDp = logoSizeDp,
                            webcamPosX = webcamPosX,
                            webcamPosY = webcamPosY,
                            webcamWidthPercent = webcamWidthPercent,
                            isWebcamFullScreen = isWebcamFullScreen,
                            isMirrored = isMirrored,
                            cropLeft = cropLeft,
                            cropTop = cropTop,
                            cropRight = cropRight,
                            cropBottom = cropBottom,
                            zoomScale = zoomScale
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder),
                modifier = Modifier.testTag("confirm_configure_source_button")
            ) {
                Text("Save", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = palette.textSecondary)
            }
        }
    )
}

@Composable
private fun TransformControlsSection(
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
    rotationDegrees: Float,
    onRotationChange: (Float) -> Unit
) {
    val palette = LocalObsPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.panelInnerBg)
            .border(0.8.dp, palette.divider, RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = "Opacity: ${(opacity * 100).toInt()}%",
            color = palette.textPrimary,
            style = MaterialTheme.typography.labelSmall
        )
        Slider(
            value = opacity,
            onValueChange = onOpacityChange,
            valueRange = 0.1f..1.0f,
            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
        )
        Text(
            text = "Rotation: ${rotationDegrees.toInt()}°",
            color = palette.textPrimary,
            style = MaterialTheme.typography.labelSmall
        )
        Slider(
            value = rotationDegrees,
            onValueChange = onRotationChange,
            valueRange = 0f..360f,
            colors = SliderDefaults.colors(thumbColor = palette.neonGlow, activeTrackColor = palette.neonBorder)
        )
    }
}

@Composable
private fun MediaScaleModeSelector(
    selected: MediaScaleMode,
    onSelect: (MediaScaleMode) -> Unit
) {
    val palette = LocalObsPalette.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Video Screen Fit",
            color = palette.textPrimary,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MediaScaleMode.entries.forEach { mode ->
                val isSelected = mode == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) palette.neonBorder else palette.panelInnerBg)
                        .border(
                            width = 1.dp,
                            color = if (isSelected) palette.neonGlow else palette.divider,
                            shape = RoundedCornerShape(8.dp)
                        )
                        .clickable { onSelect(mode) }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = mode.label,
                        color = if (isSelected) Color.White else palette.textPrimary,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    )
                }
            }
        }
    }
}

@Composable
fun OptionPickerDialog(
    title: String,
    options: List<String>,
    selectedOption: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val palette = LocalObsPalette.current

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text(title, style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                options.forEach { option ->
                    val selected = option == selectedOption
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selected) palette.neonBorder.copy(alpha = 0.18f) else Color.Transparent
                            )
                            .clickable { onSelect(option) }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { onSelect(option) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = palette.neonGlow,
                                unselectedColor = palette.textSecondary
                            )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = option,
                            color = palette.textPrimary,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = palette.neonGlow)
            }
        }
    )
}

@Composable
fun DestinationEditDialog(
    destination: StreamDestination,
    onDismiss: () -> Unit,
    onSave: (rtmpUrl: String, streamKey: String) -> Unit
) {
    val palette = LocalObsPalette.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var rtmpUrl by remember { mutableStateOf(destination.rtmpUrl) }
    var streamKey by remember { mutableStateOf(destination.streamKey) }
    var showKey by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text(destination.displayName, color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = rtmpUrl,
                    onValueChange = { rtmpUrl = it },
                    label = { Text("Server URL (rtmp:// or rtmps://)") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { rtmpUrl = it }
                            }
                        ) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste Server URL", tint = palette.neonGlow)
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.neonGlow,
                        unfocusedBorderColor = palette.divider,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dest_server_url_input")
                )
                OutlinedTextField(
                    value = streamKey,
                    onValueChange = { streamKey = it },
                    label = { Text("Stream Key") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = "Toggle key visibility",
                                    tint = palette.textSecondary
                                )
                            }
                            IconButton(
                                onClick = {
                                    clipboard.getText()?.text?.trim()?.takeIf { it.isNotEmpty() }?.let { streamKey = it }
                                }
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste Stream Key", tint = palette.neonGlow)
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.neonGlow,
                        unfocusedBorderColor = palette.divider,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dest_stream_key_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(rtmpUrl.trim(), streamKey.trim()) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder),
                modifier = Modifier.testTag("save_destination_dialog_button")
            ) {
                Text("Save", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = palette.textSecondary)
            }
        }
    )
}

@Composable
fun CustomBitrateDialog(
    currentBitrateKbps: Int,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit
) {
    val palette = LocalObsPalette.current
    var text by remember { mutableStateOf(currentBitrateKbps.toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Custom Bitrate (kbps)", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input -> text = input.filter { it.isDigit() } },
                    label = { Text("Enter bitrate (300 - 12000 kbps)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.neonGlow,
                        unfocusedBorderColor = palette.divider,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val kbps = (text.toIntOrNull() ?: currentBitrateKbps).coerceIn(300, 12000)
                    onSave(kbps)
                },
                colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder)
            ) {
                Text("Apply", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = palette.textSecondary)
            }
        }
    )
}

@Composable
fun PermissionsDialog(
    hasCamera: Boolean,
    hasMic: Boolean,
    hasNotifications: Boolean,
    onRequestCamera: () -> Unit,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalObsPalette.current

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Device Permissions", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PermissionStatusRow(
                    title = "Camera (Webcam Source)",
                    granted = hasCamera,
                    onGrant = onRequestCamera
                )
                PermissionStatusRow(
                    title = "Microphone (Webcam Live Voice)",
                    granted = hasMic,
                    onGrant = onRequestMic
                )
                PermissionStatusRow(
                    title = "Notifications (Background Live Service)",
                    granted = hasNotifications,
                    onGrant = onRequestNotifications
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = palette.neonGlow)
            }
        }
    )
}

@Composable
private fun PermissionStatusRow(
    title: String,
    granted: Boolean,
    onGrant: () -> Unit
) {
    val palette = LocalObsPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.panelInnerBg)
            .border(1.dp, palette.divider, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
            contentDescription = null,
            tint = if (granted) palette.onAirDot else Color(0xFFFFB300),
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = title,
            color = palette.textPrimary,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            modifier = Modifier.weight(1f)
        )
        if (!granted) {
            TextButton(onClick = onGrant) {
                Text("Grant", color = palette.neonGlow, fontWeight = FontWeight.Bold)
            }
        } else {
            Text("Granted", color = palette.onAirDot, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun StudioQuickMenuDialog(
    stats: BroadcastStats,
    onResetScenes: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenChecklist: () -> Unit = {},
    onOpenLog: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val palette = LocalObsPalette.current

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("OBS Studio Session", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.panelInnerBg)
                        .border(1.dp, palette.neonGlow.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Telemetry & Reliability",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.neonGlow
                        )
                        Text(
                            text = "Bitrate: ${if (stats.isStreaming) "${stats.activeBitrateKbps}/${stats.targetBitrateKbps} kbps" else "Idle"} • FPS: ${stats.currentFps}/${stats.targetFps}",
                            style = ObsMonoTelemetryStyle.copy(fontSize = 12.sp),
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Status: ${stats.connectionPhase.name} • Dropped: ${stats.droppedFrames} • Reconnects: ${stats.reconnectCount}",
                            style = ObsMonoTelemetryStyle.copy(fontSize = 11.5.sp),
                            color = palette.textSecondary
                        )
                        Text(
                            text = "A/V Drift: ${stats.avSyncDriftMs} ms • Underruns: ${stats.audioBufferUnderruns} • Overload: ${if (stats.isEncoderOverloaded) "HIGH (${stats.encoderOverloadCount})" else "${stats.encoderOverloadCount}"}",
                            style = ObsMonoTelemetryStyle.copy(fontSize = 11.5.sp),
                            color = if (stats.isEncoderOverloaded || kotlin.math.abs(stats.avSyncDriftMs) > 100L) palette.liveRed else palette.textSecondary
                        )
                    }
                }

                HorizontalDivider(color = palette.divider)

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenChecklist()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Device Setup Checklist", color = palette.textPrimary)
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenLog()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("View Disconnect & Recovery Log", color = palette.textPrimary)
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenPermissions()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Manage Permissions", color = palette.textPrimary)
                }

                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenSettings()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Stream & Encoder Settings", color = palette.textPrimary)
                }

                TextButton(
                    onClick = {
                        onResetScenes()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Reset Default Scenes", color = palette.neonGlow)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = palette.neonGlow)
            }
        }
    )
}

@Composable
fun BroadcastLogDialog(
    logs: List<com.example.service.BroadcastLogEntry>,
    onDismiss: () -> Unit
) {
    val palette = LocalObsPalette.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Stream Disconnect & Recovery Log", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (logs.isEmpty()) {
                    Text("No events recorded yet.", color = palette.textSecondary, style = MaterialTheme.typography.bodyMedium)
                } else {
                    logs.forEach { entry ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.panelInnerBg)
                                .padding(8.dp)
                        ) {
                            Text(entry.formattedTime, color = palette.neonGlow, style = ObsMonoTelemetryStyle.copy(fontSize = 10.sp))
                            Text("[${entry.tag}] ${entry.message}", color = palette.textPrimary, style = ObsMonoTelemetryStyle.copy(fontSize = 11.sp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        val text = logs.joinToString("\n") { "[${it.formattedTime}] [${it.tag}] ${it.message}" }
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                    }
                ) {
                    Text("Copy Log", color = palette.neonGlow)
                }
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder)
                ) {
                    Text("Close", color = Color.White)
                }
            }
        }
    )
}

@Composable
private fun LogoCircularPreview(
    logoUri: String?,
    label: String
) {
    val palette = LocalObsPalette.current
    val parsedUri = remember(logoUri) { logoUri?.let { Uri.parse(it) } }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .background(palette.panelInnerBg)
                .border(2.dp, palette.neonGlow, CircleShape)
                .testTag("logo_circular_preview"),
            contentAlignment = Alignment.Center
        ) {
            if (parsedUri != null) {
                AsyncImage(
                    model = parsedUri,
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = label,
                    tint = palette.neonGlow,
                    modifier = Modifier.size(32.dp)
                )
            }
        }
        Text(
            text = if (parsedUri != null) "Live Circle Logo Preview" else "Circle Logo Frame",
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary
        )
    }
}

@Composable
fun StopConfirmationDialog(
    onConfirmStop: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalObsPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Stop Live Stream?", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Text(
                "Are you sure you want to stop live streaming? Once started, the stream runs reliably in the background until you explicitly confirm stop here or in the notification.",
                color = palette.textSecondary,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirmStop,
                colors = ButtonDefaults.buttonColors(containerColor = palette.liveRed),
                modifier = Modifier.testTag("confirm_stop_stream_button")
            ) {
                Text("Yes, Stop Stream", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Keep Streaming", color = palette.neonGlow, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun DeviceChecklistDialog(
    onOpenBatteryExemption: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalObsPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(16.dp),
        containerColor = palette.panelBg,
        title = {
            Text("Device Setup Checklist", color = palette.textPrimary, style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Follow these steps to ensure uninterrupted 24/7 background streaming on your phone (Xiaomi, Oppo, Vivo, Realme, Samsung, Huawei):",
                    color = palette.textSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
                ChecklistItem("1. Battery Optimization", "Exempt OBS Studio from battery restrictions so the OS never kills the background stream.") {
                    OutlinedButton(onClick = onOpenBatteryExemption, modifier = Modifier.fillMaxWidth()) {
                        Text("Grant Battery Exemption", color = palette.neonGlow)
                    }
                }
                ChecklistItem("2. Auto-Start & Background", "Go to phone Settings > Apps > OBS Studio > Battery / Permissions, and enable 'Autostart' and 'Unrestricted background activity'.")
                ChecklistItem("3. Lock in Recents", "Open Recent Apps / Multitasking screen, long press OBS Studio card, and tap 'Lock' or 'Keep open' so swiping all apps away won't kill streaming.")
                ChecklistItem("4. Power & Network", "Keep phone plugged into a charger for long hours streaming and connect to stable Wi-Fi or strong mobile data.")
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = palette.neonBorder)
            ) {
                Text("Got It", color = Color.White)
            }
        }
    )
}

@Composable
private fun ChecklistItem(title: String, description: String, content: (@Composable () -> Unit)? = null) {
    val palette = LocalObsPalette.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(palette.panelInnerBg)
            .border(0.8.dp, palette.neonGlow.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(title, color = palette.neonGlow, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
        Text(description, color = palette.textPrimary, style = MaterialTheme.typography.bodySmall)
        content?.invoke()
    }
}
