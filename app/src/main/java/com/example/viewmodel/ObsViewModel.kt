package com.example.viewmodel

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.SettingsRepository
import com.example.data.SharedMediaPlayerController
import com.example.data.StreamCaptureManager
import com.example.data.StreamDiagnosticsSnapshot
import com.example.data.VideoLinkExtractor
import com.example.model.AnimationCategory
import com.example.model.AnimationPreset
import com.example.model.MediaScaleMode
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.ObsUiState
import com.example.model.SceneAudioSource
import com.example.model.SettingsSectionId
import com.example.model.SourceType
import com.example.model.StreamDestination
import com.example.model.StudioSettings
import com.example.model.TextAlignmentMode
import com.example.model.TextFontFamily
import com.example.model.TextScrollDirection
import com.example.model.defaultObsScenes
import com.example.service.BroadcastSessionManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

class ObsViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepo = SettingsRepository(application)
    val mediaPlayerController: SharedMediaPlayerController =
        BroadcastSessionManager.getMediaController(application)

    private val _uiState = MutableStateFlow(ObsUiState())
    val uiState: StateFlow<ObsUiState> = _uiState.asStateFlow()

    private var initialSnapshotLoaded = false
    private var hasUserMutatedLayoutBeforeLoad = false
    private var hasUserMutatedSettingsBeforeLoad = false
    private var hasUserMutatedDestinationsBeforeLoad = false
    private var pendingSettingsWrites = 0
    private val persistenceMutex = Mutex()

    init {
        BroadcastSessionManager.attachSceneProviders(
            sceneProvider = { _uiState.value.activeScene },
            hasCameraPermissionProvider = { _uiState.value.hasCameraPermission }
        )
        refreshPermissions()
        refreshEstimatedUploadSpeed()

        viewModelScope.launch {
            settingsRepo.snapshotFlow.collect { snapshot ->
                _uiState.update { state ->
                    if (!initialSnapshotLoaded) {
                        initialSnapshotLoaded = true
                        val resolvedSceneId = if (!snapshot.hasSavedLayout) {
                            snapshot.scenes.firstOrNull { it.name == snapshot.settings.defaultSceneName }?.id
                                ?: snapshot.selectedSceneId
                        } else {
                            snapshot.selectedSceneId
                        }
                        state.copy(
                            settings = if (hasUserMutatedSettingsBeforeLoad || pendingSettingsWrites > 0) state.settings else snapshot.settings,
                            scenes = if (hasUserMutatedLayoutBeforeLoad) state.scenes else snapshot.scenes,
                            destinations = if (hasUserMutatedDestinationsBeforeLoad) {
                                state.destinations
                            } else {
                                snapshot.destinations.map { snapDest ->
                                    val currentDest = state.destinations.firstOrNull { it.id == snapDest.id }
                                    if (snapDest.streamKey.isEmpty() && currentDest?.streamKey?.isNotEmpty() == true) {
                                        snapDest.copy(streamKey = currentDest.streamKey, enabled = currentDest.enabled)
                                    } else {
                                        snapDest
                                    }
                                }
                            },
                            selectedSceneId = if (hasUserMutatedLayoutBeforeLoad) state.selectedSceneId else resolvedSceneId,
                            expandedSections = if (hasUserMutatedLayoutBeforeLoad) state.expandedSections else snapshot.expandedSections
                        )
                    } else if (!hasUserMutatedSettingsBeforeLoad && pendingSettingsWrites == 0) {
                        state.copy(settings = snapshot.settings)
                    } else {
                        state
                    }
                }
            }
        }

        // Observe process-scoped BroadcastSessionManager + ExoPlayer playback telemetry
        viewModelScope.launch {
            combine(
                BroadcastSessionManager.isStreaming,
                BroadcastSessionManager.connectionPhase,
                BroadcastSessionManager.elapsedSeconds,
                BroadcastSessionManager.totalBitrateKbps,
                BroadcastSessionManager.destinationStates,
                BroadcastSessionManager.diagnostics
            ) { values ->
                @Suppress("UNCHECKED_CAST")
                Tuple6(
                    values[0] as Boolean,
                    values[1] as com.example.model.StreamConnectionPhase,
                    values[2] as Long,
                    values[3] as Int,
                    values[4] as Map<String, com.example.data.RtmpMultiStreamer.DestinationRuntimeState>,
                    values[5] as StreamDiagnosticsSnapshot
                )
            }.collect { (streaming, phase, elapsed, kbps, destMap, diag) ->
                _uiState.update { state ->
                    val updatedDestinations = state.destinations.map { dest ->
                        val rt = destMap[dest.id]
                        if (rt != null) {
                            dest.copy(
                                liveStatus = rt.status,
                                statusDetail = rt.detail,
                                currentBitrateKbps = rt.bitrateKbps
                            )
                        } else {
                            dest.copy(
                                liveStatus = com.example.model.DestinationLiveStatus.IDLE,
                                statusDetail = "",
                                currentBitrateKbps = 0
                            )
                        }
                    }
                    state.copy(
                        destinations = updatedDestinations,
                        stats = state.stats.copy(
                            isStreaming = streaming,
                            connectionPhase = phase,
                            elapsedStreamSeconds = elapsed,
                            activeBitrateKbps = kbps,
                            targetBitrateKbps = if (streaming && diag.targetBitrateKbps > 0) diag.targetBitrateKbps else state.settings.bitrateKbps,
                            droppedFrames = if (streaming) diag.droppedFrames else 0,
                            currentFps = if (streaming && diag.actualFps > 0) diag.actualFps else state.settings.fps,
                            targetFps = if (streaming && diag.targetFps > 0) diag.targetFps else state.settings.fps,
                            encoderOverloadCount = if (streaming) diag.encoderOverloadCount else 0,
                            isEncoderOverloaded = streaming && diag.isEncoderOverloaded,
                            audioBufferUnderruns = if (streaming) diag.audioBufferUnderruns else 0,
                            avSyncDriftMs = if (streaming) diag.avSyncDriftMs else 0L,
                            reconnectCount = if (streaming) diag.reconnectCount else 0
                        )
                    )
                }
            }
        }

        viewModelScope.launch {
            BroadcastSessionManager.connectionErrorMessage.collect { errMsg ->
                _uiState.update { state ->
                    state.copy(stats = state.stats.copy(connectionErrorMessage = errMsg))
                }
            }
        }

        viewModelScope.launch {
            mediaPlayerController.playbackState.collect { playback ->
                _uiState.update { it.copy(mediaPlayback = playback) }
            }
        }

        viewModelScope.launch {
            mediaPlayerController.slotStatuses.collect { statuses ->
                _uiState.update { it.copy(linkStatuses = statuses) }
            }
        }

        viewModelScope.launch {
            BroadcastSessionManager.sessionActiveSceneId
                .filterNotNull()
                .collect { sessionSceneId ->
                    val current = _uiState.value
                    if (sessionSceneId != current.selectedSceneId &&
                        current.scenes.any { it.id == sessionSceneId }
                    ) {
                        _uiState.update { it.copy(selectedSceneId = sessionSceneId) }
                        persistLayout()
                    }
                }
        }

        viewModelScope.launch {
            _uiState
                .map { Triple(it.scenes, it.selectedSceneId, it.settings.sceneTransition) }
                .distinctUntilChanged()
                .collect { (scenes, selectedId, transition) ->
                    BroadcastSessionManager.syncSceneGraph(scenes, selectedId, transition)
                }
        }
    }

    private data class Tuple6<A, B, C, D, E, F>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
        val fifth: E,
        val sixth: F
    )

    private fun persistLayout(includeSettings: Boolean = false) {
        if (!initialSnapshotLoaded) {
            hasUserMutatedLayoutBeforeLoad = true
        }
        val snapshotState = _uiState.value
        viewModelScope.launch {
            withContext(NonCancellable) {
                persistenceMutex.withLock {
                    settingsRepo.saveStudioState(
                        scenes = snapshotState.scenes,
                        destinations = snapshotState.destinations,
                        selectedSceneId = snapshotState.selectedSceneId,
                        expandedSections = snapshotState.expandedSections,
                        settings = if (includeSettings) snapshotState.settings else null
                    )
                }
            }
        }
    }

    fun flushAllStateToDisk() {
        persistLayout(includeSettings = true)
    }

    fun setAppForeground(inForeground: Boolean) {
        StreamCaptureManager.setAppInForeground(inForeground)
    }

    fun refreshPermissions() {
        val ctx = getApplication<Application>()
        val cam = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        val mic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryIgnored = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && pm != null) {
            pm.isIgnoringBatteryOptimizations(ctx.packageName)
        } else {
            true
        }
        _uiState.update {
            it.copy(
                hasCameraPermission = cam,
                hasMicPermission = mic,
                hasNotificationPermission = notif,
                isBatteryOptimizationIgnored = batteryIgnored
            )
        }
    }

    fun refreshEstimatedUploadSpeed() {
        val ctx = getApplication<Application>()
        val mbps = runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching null
            val net = cm.activeNetwork ?: return@runCatching null
            val caps = cm.getNetworkCapabilities(net) ?: return@runCatching null
            val kbps = caps.linkUpstreamBandwidthKbps
            if (kbps > 0) kbps / 1000f else null
        }.getOrNull()
        _uiState.update { state ->
            state.copy(stats = state.stats.copy(estimatedUploadMbps = mbps))
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Scene Controls
    // ---------------------------------------------------------------------------------------------

    fun selectScene(sceneId: String) {
        BroadcastSessionManager.switchActiveScene(sceneId)
        _uiState.update { it.copy(selectedSceneId = sceneId) }
        persistLayout()
    }

    fun setSceneAudioSource(sceneId: String, audioSource: SceneAudioSource) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    if (scene.id == sceneId) scene.copy(audioSource = audioSource) else scene
                }
            )
        }
        persistLayout()
    }

    fun toggleActiveSceneAudioSource() {
        val active = _uiState.value.activeScene
        val next = if (active.audioSource == SceneAudioSource.MAIN_MICROPHONE) {
            SceneAudioSource.SCENE_MEDIA_AUDIO
        } else {
            SceneAudioSource.MAIN_MICROPHONE
        }
        setSceneAudioSource(active.id, next)
    }

    fun toggleSceneVisibility(sceneId: String) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    if (scene.id == sceneId) scene.copy(isVisible = !scene.isVisible) else scene
                }
            )
        }
        persistLayout()
    }

    fun addScene(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val newId = "scene_${UUID.randomUUID().toString().take(8)}"
        _uiState.update { state ->
            val newScene = ObsScene(
                id = newId,
                name = trimmed,
                visualVariant = state.scenes.size % 5,
                sources = listOf(
                    ObsSource("src_${UUID.randomUUID().toString().take(6)}", "Stream Link / Media", SourceType.STREAM_LINK, true),
                    ObsSource("src_${UUID.randomUUID().toString().take(6)}", "Text", SourceType.TEXT, true, textOverlay = trimmed.uppercase(Locale.US))
                )
            )
            state.copy(
                scenes = state.scenes + newScene,
                selectedSceneId = newId,
                stats = state.stats.copy(lastStatusNotice = "Added scene \"$trimmed\"")
            )
        }
        persistLayout()
    }

    fun renameScene(sceneId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { if (it.id == sceneId) it.copy(name = trimmed) else it }
            )
        }
        persistLayout()
    }

    fun duplicateScene(sceneId: String) {
        _uiState.update { state ->
            val original = state.scenes.firstOrNull { it.id == sceneId } ?: return@update state
            val newId = "scene_${UUID.randomUUID().toString().take(8)}"
            val copy = original.copy(
                id = newId,
                name = "${original.name} (Copy)",
                sources = original.sources.map { it.copy(id = "src_${UUID.randomUUID().toString().take(6)}") }
            )
            state.copy(scenes = state.scenes + copy, selectedSceneId = newId)
        }
        persistLayout()
    }

    fun moveScene(sceneId: String, moveUp: Boolean) {
        _uiState.update { state ->
            val mutable = state.scenes.toMutableList()
            val idx = mutable.indexOfFirst { it.id == sceneId }
            if (idx != -1) {
                val target = if (moveUp) idx - 1 else idx + 1
                if (target in mutable.indices) {
                    val item = mutable.removeAt(idx)
                    mutable.add(target, item)
                }
            }
            state.copy(scenes = mutable)
        }
        persistLayout()
    }

    fun deleteScene(sceneId: String) {
        _uiState.update { state ->
            if (state.scenes.size <= 1) {
                return@update state.copy(
                    stats = state.stats.copy(lastStatusNotice = "At least one scene is required")
                )
            }
            val remaining = state.scenes.filterNot { it.id == sceneId }
            val fallbackId = remaining.first().id
            state.copy(
                scenes = remaining,
                selectedSceneId = if (state.selectedSceneId == sceneId) fallbackId else state.selectedSceneId
            )
        }
        persistLayout()
    }

    fun resetDefaultScenes() {
        val defaults = defaultObsScenes()
        _uiState.update { state ->
            state.copy(
                scenes = defaults,
                selectedSceneId = defaults.first().id,
                stats = state.stats.copy(lastStatusNotice = "Scenes reset to default layout")
            )
        }
        persistLayout()
    }

    // ---------------------------------------------------------------------------------------------
    // Source Controls
    // ---------------------------------------------------------------------------------------------

    fun toggleSourceVisibility(sourceId: String) {
        _uiState.update { state ->
            val targetId = state.selectedSceneId
            state.copy(
                scenes = state.scenes.map { scene ->
                    if (scene.id == targetId) {
                        scene.copy(
                            sources = scene.sources.map { src ->
                                if (src.id == sourceId) src.copy(isVisible = !src.isVisible) else src
                            }
                        )
                    } else scene
                }
            )
        }
        persistLayout()
    }

    fun toggleSourceLock(sourceId: String) {
        _uiState.update { state ->
            val targetId = state.selectedSceneId
            state.copy(
                scenes = state.scenes.map { scene ->
                    if (scene.id == targetId) {
                        scene.copy(
                            sources = scene.sources.map { src ->
                                if (src.id == sourceId) src.copy(isLocked = !src.isLocked) else src
                            }
                        )
                    } else scene
                }
            )
        }
        persistLayout()
    }

    fun addSourceToActiveScene(
        name: String,
        type: SourceType,
        textOverlay: String = "LIVE",
        textColorHex: Long = 0xFFFFFFFF,
        textBgColorHex: Long = 0xAA030A18,
        textBgOpacity: Float = 0.72f,
        textHasShadow: Boolean = true,
        textAlignment: TextAlignmentMode = TextAlignmentMode.CENTER,
        textFontFamily: TextFontFamily = TextFontFamily.DEFAULT,
        textScrollDirection: TextScrollDirection = TextScrollDirection.RIGHT_TO_LEFT,
        isTextScrolling: Boolean = false,
        scrollSpeed: Float = 1.0f,
        textSizeSp: Float = 12f,
        textPosX: Float = 0.5f,
        textPosY: Float = 0.88f,
        animationCategory: AnimationCategory = AnimationCategory.WATER_AND_LAKE,
        animationPreset: AnimationPreset = AnimationPreset.MOVING_WATER,
        animationSpeed: Float = 1.0f,
        animationBrightness: Float = 1.0f,
        animationFullScreen: Boolean = true,
        isAnimationPlaying: Boolean = true,
        imageUri: String? = null,
        logoUri: String? = null,
        mediaUri: String? = null,
        mediaPlaylist: List<String> = emptyList(),
        loopMedia: Boolean = true,
        muteMedia: Boolean = false,
        mediaScaleMode: MediaScaleMode = MediaScaleMode.FIT,
        opacity: Float = 1.0f,
        rotationDegrees: Float = 0f,
        isMirrored: Boolean = false,
        posX: Float = 0f,
        posY: Float = 0f,
        widthFraction: Float = 1f,
        heightFraction: Float = 1f,
        cropLeft: Float = 0f,
        cropTop: Float = 0f,
        cropRight: Float = 0f,
        cropBottom: Float = 0f,
        zoomScale: Float = 1f,
        savedElementSelector: String? = null,
        savedIframePath: String? = null
    ) {
        val cleanName = name.trim().ifEmpty { type.displayName }
        val resolvedList = when {
            mediaPlaylist.isNotEmpty() -> mediaPlaylist
            !mediaUri.isNullOrBlank() -> listOf(mediaUri.trim())
            else -> emptyList()
        }
        val firstMedia = resolvedList.firstOrNull() ?: mediaUri?.takeIf { it.isNotBlank() }
        _uiState.update { state ->
            val targetSceneId = state.selectedSceneId
            val newSource = ObsSource(
                id = "src_${UUID.randomUUID().toString().take(8)}",
                name = cleanName,
                type = type,
                isVisible = true,
                opacity = opacity.coerceIn(0.1f, 1f),
                rotationDegrees = rotationDegrees,
                textOverlay = textOverlay,
                textColorHex = textColorHex,
                textBgColorHex = textBgColorHex,
                textBgOpacity = textBgOpacity.coerceIn(0f, 1f),
                textHasShadow = textHasShadow,
                textAlignment = textAlignment,
                textFontFamily = textFontFamily,
                textScrollDirection = textScrollDirection,
                isTextScrolling = isTextScrolling,
                scrollSpeed = scrollSpeed,
                textSizeSp = textSizeSp,
                textPosX = textPosX.coerceIn(0.03f, 0.97f),
                textPosY = textPosY.coerceIn(0.05f, 0.96f),
                animationCategory = animationCategory,
                animationPreset = animationPreset,
                animationSpeed = animationSpeed.coerceIn(0.2f, 3.0f),
                animationBrightness = animationBrightness.coerceIn(0.2f, 1.8f),
                animationFullScreen = animationFullScreen,
                isAnimationPlaying = isAnimationPlaying,
                imageUri = imageUri,
                logoUri = logoUri,
                mediaUri = firstMedia,
                mediaPlaylist = resolvedList,
                currentMediaIndex = 0,
                isMediaPlaying = firstMedia != null || type == SourceType.ANIMATION_BACKGROUND,
                loopMedia = loopMedia,
                muteMedia = muteMedia,
                useFrontCamera = state.settings.cameraSelection == "Front Camera",
                mediaScaleMode = mediaScaleMode,
                posX = posX,
                posY = posY,
                widthFraction = widthFraction,
                heightFraction = heightFraction,
                isMirrored = isMirrored,
                cropLeft = cropLeft,
                cropTop = cropTop,
                cropRight = cropRight,
                cropBottom = cropBottom,
                zoomScale = zoomScale,
                savedElementSelector = savedElementSelector,
                savedIframePath = savedIframePath
            )
            val updatedScenes = state.scenes.map { scene ->
                if (scene.id == targetSceneId) {
                    scene.copy(sources = scene.sources + newSource)
                } else scene
            }
            val notice = if ((type == SourceType.STREAM_LINK || type == SourceType.AUDIO_MP3) && resolvedList.size > 1) {
                "Added $cleanName (${resolvedList.size} items)"
            } else {
                "Added $cleanName"
            }
            state.copy(
                scenes = updatedScenes,
                stats = state.stats.copy(lastStatusNotice = notice)
            )
        }
        persistLayout()
    }

    fun handleIncomingSharedLink(sharedText: String) {
        val url = VideoLinkExtractor.extractFirstUrlFromText(sharedText)
        if (!VideoLinkExtractor.isSafeUrl(url)) return

        _uiState.update { state ->
            val scene = state.activeScene
            val existingMedia = scene.sources.firstOrNull { it.type == SourceType.STREAM_LINK }
            val updatedScenes = if (existingMedia != null) {
                state.scenes.map { sc ->
                    if (sc.id == scene.id) {
                        sc.copy(
                            sources = sc.sources.map { src ->
                                if (src.id == existingMedia.id) {
                                    src.copy(
                                        isVisible = true,
                                        mediaUri = url,
                                        mediaPlaylist = listOf(url),
                                        currentMediaIndex = 0,
                                        isMediaPlaying = true,
                                        muteMedia = true,
                                        savedElementSelector = null,
                                        savedIframePath = null
                                    )
                                } else src
                            }
                        )
                    } else sc
                }
            } else {
                val newSrc = ObsSource(
                    id = "src_${UUID.randomUUID().toString().take(8)}",
                    name = "Link Video",
                    type = SourceType.STREAM_LINK,
                    isVisible = true,
                    mediaUri = url,
                    mediaPlaylist = listOf(url),
                    currentMediaIndex = 0,
                    isMediaPlaying = true,
                    muteMedia = true
                )
                state.scenes.map { sc ->
                    if (sc.id == scene.id) sc.copy(sources = sc.sources + newSrc) else sc
                }
            }
            state.copy(
                scenes = updatedScenes,
                stats = state.stats.copy(lastStatusNotice = "Loaded shared Link Video in Preview")
            )
        }
        persistLayout()
    }

    fun updateSource(
        sourceId: String,
        name: String? = null,
        textOverlay: String? = null,
        textColorHex: Long? = null,
        textBgColorHex: Long? = null,
        textBgOpacity: Float? = null,
        textHasShadow: Boolean? = null,
        textAlignment: TextAlignmentMode? = null,
        textFontFamily: TextFontFamily? = null,
        textScrollDirection: TextScrollDirection? = null,
        isTextScrolling: Boolean? = null,
        scrollSpeed: Float? = null,
        textSizeSp: Float? = null,
        textPosX: Float? = null,
        textPosY: Float? = null,
        animationCategory: AnimationCategory? = null,
        animationPreset: AnimationPreset? = null,
        animationSpeed: Float? = null,
        animationBrightness: Float? = null,
        animationFullScreen: Boolean? = null,
        isAnimationPlaying: Boolean? = null,
        imageUri: String? = null,
        logoUri: String? = null,
        mediaUri: String? = null,
        mediaPlaylist: List<String>? = null,
        loopMedia: Boolean? = null,
        muteMedia: Boolean? = null,
        useFrontCamera: Boolean? = null,
        mediaScaleMode: MediaScaleMode? = null,
        opacity: Float? = null,
        rotationDegrees: Float? = null,
        logoPosX: Float? = null,
        logoPosY: Float? = null,
        logoSizeDp: Int? = null,
        webcamPosX: Float? = null,
        webcamPosY: Float? = null,
        webcamWidthPercent: Float? = null,
        isWebcamFullScreen: Boolean? = null,
        isMirrored: Boolean? = null,
        posX: Float? = null,
        posY: Float? = null,
        widthFraction: Float? = null,
        heightFraction: Float? = null,
        cropLeft: Float? = null,
        cropTop: Float? = null,
        cropRight: Float? = null,
        cropBottom: Float? = null,
        zoomScale: Float? = null,
        savedElementSelector: String? = null,
        savedIframePath: String? = null,
        clearSavedElementSelector: Boolean = false
    ) {
        _uiState.update { state ->
            val targetSceneId = state.selectedSceneId
            val updatedScenes = state.scenes.map { scene ->
                if (scene.id == targetSceneId) {
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId) {
                                val nextPlaylist = when {
                                    mediaPlaylist != null -> mediaPlaylist
                                    !mediaUri.isNullOrBlank() && mediaUri != src.mediaUri -> listOf(mediaUri)
                                    else -> src.mediaPlaylist
                                }
                                val playlistChanged = (mediaPlaylist != null && mediaPlaylist != src.mediaPlaylist) ||
                                    (!mediaUri.isNullOrBlank() && mediaUri != src.mediaUri)
                                val nextIndex = if (playlistChanged) 0 else src.currentMediaIndex
                                val nextUri = if (mediaPlaylist != null && mediaPlaylist.isEmpty() && mediaUri == null) {
                                    null
                                } else {
                                    nextPlaylist.getOrNull(nextIndex.coerceIn(0, (nextPlaylist.size - 1).coerceAtLeast(0)))
                                        ?: mediaUri
                                        ?: src.mediaUri
                                }
                                val resolvedSelector = when {
                                    clearSavedElementSelector -> null
                                    savedElementSelector != null -> savedElementSelector
                                    playlistChanged -> null
                                    else -> src.savedElementSelector
                                }
                                val resolvedIframe = when {
                                    clearSavedElementSelector -> null
                                    savedIframePath != null -> savedIframePath
                                    playlistChanged -> null
                                    else -> src.savedIframePath
                                }
                                src.copy(
                                    name = name ?: src.name,
                                    opacity = opacity?.coerceIn(0.1f, 1f) ?: src.opacity,
                                    rotationDegrees = rotationDegrees ?: src.rotationDegrees,
                                    textOverlay = textOverlay ?: src.textOverlay,
                                    textColorHex = textColorHex ?: src.textColorHex,
                                    textBgColorHex = textBgColorHex ?: src.textBgColorHex,
                                    textBgOpacity = textBgOpacity?.coerceIn(0f, 1f) ?: src.textBgOpacity,
                                    textHasShadow = textHasShadow ?: src.textHasShadow,
                                    textAlignment = textAlignment ?: src.textAlignment,
                                    textFontFamily = textFontFamily ?: src.textFontFamily,
                                    textScrollDirection = textScrollDirection ?: src.textScrollDirection,
                                    isTextScrolling = isTextScrolling ?: src.isTextScrolling,
                                    scrollSpeed = scrollSpeed ?: src.scrollSpeed,
                                    textSizeSp = textSizeSp ?: src.textSizeSp,
                                    textPosX = textPosX?.coerceIn(0.03f, 0.97f) ?: src.textPosX,
                                    textPosY = textPosY?.coerceIn(0.05f, 0.96f) ?: src.textPosY,
                                    animationCategory = animationCategory ?: src.animationCategory,
                                    animationPreset = animationPreset ?: src.animationPreset,
                                    animationSpeed = animationSpeed?.coerceIn(0.2f, 3.0f) ?: src.animationSpeed,
                                    animationBrightness = animationBrightness?.coerceIn(0.2f, 1.8f) ?: src.animationBrightness,
                                    animationFullScreen = animationFullScreen ?: src.animationFullScreen,
                                    isAnimationPlaying = isAnimationPlaying ?: src.isAnimationPlaying,
                                    imageUri = imageUri ?: src.imageUri,
                                    logoUri = logoUri ?: src.logoUri,
                                    mediaUri = nextUri,
                                    mediaPlaylist = nextPlaylist,
                                    currentMediaIndex = nextIndex,
                                    isMediaPlaying = if (playlistChanged && !nextUri.isNullOrBlank()) true else src.isMediaPlaying,
                                    loopMedia = loopMedia ?: src.loopMedia,
                                    muteMedia = muteMedia ?: src.muteMedia,
                                    useFrontCamera = useFrontCamera ?: src.useFrontCamera,
                                    mediaScaleMode = mediaScaleMode ?: src.mediaScaleMode,
                                    logoPosX = logoPosX ?: src.logoPosX,
                                    logoPosY = logoPosY ?: src.logoPosY,
                                    logoSizeDp = logoSizeDp ?: src.logoSizeDp,
                                    webcamPosX = webcamPosX ?: src.webcamPosX,
                                    webcamPosY = webcamPosY ?: src.webcamPosY,
                                    webcamWidthPercent = webcamWidthPercent ?: src.webcamWidthPercent,
                                    isWebcamFullScreen = isWebcamFullScreen ?: src.isWebcamFullScreen,
                                    isMirrored = isMirrored ?: src.isMirrored,
                                    posX = posX ?: src.posX,
                                    posY = posY ?: src.posY,
                                    widthFraction = widthFraction ?: src.widthFraction,
                                    heightFraction = heightFraction ?: src.heightFraction,
                                    cropLeft = cropLeft ?: src.cropLeft,
                                    cropTop = cropTop ?: src.cropTop,
                                    cropRight = cropRight ?: src.cropRight,
                                    cropBottom = cropBottom ?: src.cropBottom,
                                    zoomScale = zoomScale ?: src.zoomScale,
                                    savedElementSelector = resolvedSelector,
                                    savedIframePath = resolvedIframe
                                )
                            } else src
                        }
                    )
                } else scene
            }
            state.copy(scenes = updatedScenes)
        }
        persistLayout()
    }

    fun renameSource(sourceId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { state ->
            val targetSceneId = state.selectedSceneId
            state.copy(
                scenes = state.scenes.map { scene ->
                    if (scene.id != targetSceneId) scene else {
                        scene.copy(
                            sources = scene.sources.map { src ->
                                if (src.id == sourceId) src.copy(name = trimmed) else src
                            }
                        )
                    }
                }
            )
        }
        persistLayout()
    }

    fun duplicateSource(sourceId: String) {
        _uiState.update { state ->
            val targetSceneId = state.selectedSceneId
            state.copy(
                scenes = state.scenes.map { scene ->
                    if (scene.id != targetSceneId) scene else {
                        val orig = scene.sources.firstOrNull { it.id == sourceId } ?: return@map scene
                        val copy = orig.copy(
                            id = "src_${UUID.randomUUID().toString().take(8)}",
                            name = "${orig.name} (Copy)",
                            textPosY = (orig.textPosY - 0.08f).coerceIn(0.08f, 0.94f),
                            logoPosY = (orig.logoPosY - 0.08f).coerceIn(0.05f, 0.92f)
                        )
                        val idx = scene.sources.indexOfFirst { it.id == sourceId }
                        val mutable = scene.sources.toMutableList()
                        mutable.add((idx + 1).coerceIn(0, mutable.size), copy)
                        scene.copy(sources = mutable)
                    }
                },
                stats = state.stats.copy(lastStatusNotice = "Duplicated source")
            )
        }
        persistLayout()
    }

    fun setAnimationPlayState(sourceId: String, playing: Boolean, stopAndReset: Boolean = false) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId) {
                                src.copy(
                                    isAnimationPlaying = playing,
                                    isMediaPlaying = playing
                                )
                            } else src
                        }
                    )
                }
            )
        }
        if (stopAndReset) {
            if (mediaPlayerController.currentActiveUri != null) {
                mediaPlayerController.seekToSlot(sourceId, 0L)
            }
        }
        persistLayout()
    }

    fun toggleMediaPlayPause(sourceId: String) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId) {
                                if (src.type == SourceType.ANIMATION_BACKGROUND) {
                                    val next = !src.isAnimationPlaying
                                    src.copy(isAnimationPlaying = next, isMediaPlaying = next)
                                } else {
                                    src.copy(isMediaPlaying = !src.isMediaPlaying)
                                }
                            } else src
                        }
                    )
                }
            )
        }
        persistLayout()
    }

    fun toggleMediaMute(sourceId: String) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId) src.copy(muteMedia = !src.muteMedia) else src
                        }
                    )
                }
            )
        }
        persistLayout()
    }

    fun nextMediaTrack(sourceId: String) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId) {
                                val list = src.resolvedMediaPlaylist
                                if (list.isEmpty()) src else {
                                    val nextIdx = (src.currentMediaIndex + 1) % list.size
                                    src.copy(
                                        currentMediaIndex = nextIdx,
                                        mediaUri = list[nextIdx],
                                        isMediaPlaying = true
                                    )
                                }
                            } else src
                        }
                    )
                }
            )
        }
        persistLayout()
    }

    fun previousMediaTrack(sourceId: String) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId) {
                                val list = src.resolvedMediaPlaylist
                                if (list.isEmpty()) src else {
                                    val prevIdx = if (src.currentMediaIndex - 1 < 0) list.lastIndex else src.currentMediaIndex - 1
                                    src.copy(
                                        currentMediaIndex = prevIdx,
                                        mediaUri = list[prevIdx],
                                        isMediaPlaying = true
                                    )
                                }
                            } else src
                        }
                    )
                }
            )
        }
        persistLayout()
    }

    fun seekMediaTo(positionMs: Long) {
        mediaPlayerController.seekTo(positionMs)
    }

    fun retryMedia() {
        mediaPlayerController.retry()
    }

    fun retryLinkSource(sourceId: String) {
        mediaPlayerController.retrySlot(sourceId)
    }

    fun updateLogoPosition(sourceId: String, posX: Float, posY: Float, sizeDp: Int? = null) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId && !src.isLocked) {
                                src.copy(
                                    logoPosX = posX.coerceIn(0f, 1f),
                                    logoPosY = posY.coerceIn(0f, 1f),
                                    logoSizeDp = sizeDp ?: src.logoSizeDp
                                )
                            } else src
                        }
                    )
                }
            )
        }
        persistLayout()
    }

    fun updateWebcamPosition(
        sourceId: String,
        posX: Float,
        posY: Float,
        widthPercent: Float? = null,
        isFullScreen: Boolean? = null
    ) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId && !src.isLocked) {
                                src.copy(
                                    webcamPosX = posX.coerceIn(0f, 1f),
                                    webcamPosY = posY.coerceIn(0f, 1f),
                                    webcamWidthPercent = widthPercent?.coerceIn(0.2f, 1.0f) ?: src.webcamWidthPercent,
                                    isWebcamFullScreen = isFullScreen ?: src.isWebcamFullScreen
                                )
                            } else src
                        }
                    )
                }
            )
        }
        persistLayout()
    }

    fun updateTextPosition(sourceId: String, posX: Float, posY: Float) {
        _uiState.update { state ->
            state.copy(
                scenes = state.scenes.map { scene ->
                    scene.copy(
                        sources = scene.sources.map { src ->
                            if (src.id == sourceId && !src.isLocked) {
                                src.copy(
                                    textPosX = posX.coerceIn(0f, 1f),
                                    textPosY = posY.coerceIn(0.05f, 0.96f)
                                )
                            } else src
                        }
                    )
                }
            )
        }
        persistLayout()
    }

    fun moveSource(sourceId: String, moveUp: Boolean) {
        _uiState.update { state ->
            val targetSceneId = state.selectedSceneId
            state.copy(
                scenes = state.scenes.map { scene ->
                    if (scene.id != targetSceneId) scene else {
                        val mutable = scene.sources.toMutableList()
                        val idx = mutable.indexOfFirst { it.id == sourceId }
                        if (idx != -1) {
                            val targetIdx = if (moveUp) idx - 1 else idx + 1
                            if (targetIdx in mutable.indices) {
                                val item = mutable.removeAt(idx)
                                mutable.add(targetIdx, item)
                            }
                        }
                        scene.copy(sources = mutable)
                    }
                }
            )
        }
        persistLayout()
    }

    fun deleteSource(sourceId: String) {
        _uiState.update { state ->
            val targetSceneId = state.selectedSceneId
            state.copy(
                scenes = state.scenes.map { scene ->
                    if (scene.id == targetSceneId) {
                        scene.copy(sources = scene.sources.filterNot { it.id == sourceId })
                    } else scene
                }
            )
        }
        persistLayout()
    }

    // ---------------------------------------------------------------------------------------------
    // 20-Slot Multi-Destination Controls & Streaming Start/Stop
    // ---------------------------------------------------------------------------------------------

    fun toggleDestinationEnabled(destinationId: String, enabled: Boolean) {
        hasUserMutatedDestinationsBeforeLoad = true
        _uiState.update { state ->
            state.copy(
                destinations = state.destinations.map { dest ->
                    if (dest.id == destinationId) dest.copy(enabled = enabled) else dest
                }
            )
        }
        persistLayout()
    }

    fun updateDestinationEndpoint(destinationId: String, rtmpUrl: String, streamKey: String) {
        hasUserMutatedDestinationsBeforeLoad = true
        val cleanUrl = rtmpUrl.trim()
        val cleanKey = streamKey.trim()
        _uiState.update { state ->
            state.copy(
                destinations = state.destinations.map { dest ->
                    if (dest.id == destinationId) {
                        dest.copy(
                            rtmpUrl = cleanUrl,
                            streamKey = cleanKey,
                            enabled = if (cleanKey.isNotEmpty() && cleanUrl.isNotEmpty()) true else dest.enabled
                        )
                    } else dest
                },
                stats = state.stats.copy(lastStatusNotice = "Destination updated")
            )
        }
        persistLayout()
    }

    fun clearDestination(destinationId: String) {
        hasUserMutatedDestinationsBeforeLoad = true
        _uiState.update { state ->
            state.copy(
                destinations = state.destinations.map { dest ->
                    if (dest.id == destinationId) {
                        dest.copy(
                            enabled = false,
                            streamKey = "",
                            rtmpUrl = dest.platform.defaultRtmpUrl
                        )
                    } else dest
                }
            )
        }
        persistLayout()
    }

    fun saveDestinationsExplicitly() {
        hasUserMutatedDestinationsBeforeLoad = true
        val destinations = _uiState.value.destinations
        viewModelScope.launch {
            persistenceMutex.withLock {
                settingsRepo.saveDestinations(destinations)
            }
        }
        _uiState.update { state ->
            state.copy(stats = state.stats.copy(lastStatusNotice = "Destinations saved securely"))
        }
    }

    fun startOrStopStreaming(): Boolean {
        val current = _uiState.value
        if (current.stats.isStreaming) {
            BroadcastSessionManager.stopStreaming(getApplication(), clearRecovery = true)
            _uiState.update { state ->
                state.copy(
                    stats = state.stats.copy(lastStatusNotice = "Live stream stopped")
                )
            }
            return true
        }

        var enabled = current.configuredEnabledDestinations
        if (enabled.isEmpty()) {
            val withKey = current.destinations.filter {
                it.hasValidEndpoint() || (it.streamKey.isNotBlank() && it.rtmpUrl.isNotBlank())
            }
            if (withKey.isNotEmpty()) {
                val autoEnabled = current.destinations.map { dest ->
                    if (dest.hasValidEndpoint() || (dest.streamKey.isNotBlank() && dest.rtmpUrl.isNotBlank())) {
                        dest.copy(enabled = true)
                    } else dest
                }
                _uiState.update { it.copy(destinations = autoEnabled) }
                persistLayout()
                enabled = autoEnabled.filter { it.enabled && it.hasValidEndpoint() }
            }
        }

        if (enabled.isEmpty()) {
            _uiState.update { state ->
                state.copy(
                    stats = state.stats.copy(
                        lastStatusNotice = "Turn ON at least one destination with a valid Server URL and Stream Key"
                    )
                )
            }
            return false
        }

        refreshEstimatedUploadSpeed()
        val started = BroadcastSessionManager.startStreaming(
            context = getApplication(),
            destinations = enabled,
            settings = current.settings
        )
        if (started) {
            _uiState.update { state ->
                state.copy(
                    stats = state.stats.copy(
                        lastStatusNotice = "Starting live stream to ${enabled.size} destination(s)"
                    )
                )
            }
        } else {
            _uiState.update { state ->
                state.copy(
                    stats = state.stats.copy(
                        lastStatusNotice = "Could not initialize video encoder. Please try again."
                    )
                )
            }
        }
        return started
    }

    fun toggleSettingsSection(section: SettingsSectionId) {
        _uiState.update { state ->
            val next = if (section in state.expandedSections) {
                state.expandedSections - section
            } else {
                state.expandedSections + section
            }
            state.copy(expandedSections = next)
        }
        persistLayout()
    }

    fun updateSettings(transform: (StudioSettings) -> StudioSettings) {
        if (!initialSnapshotLoaded) {
            hasUserMutatedSettingsBeforeLoad = true
        }
        pendingSettingsWrites++
        _uiState.update { it.copy(settings = transform(it.settings)) }
        viewModelScope.launch {
            try {
                withContext(NonCancellable) {
                    persistenceMutex.withLock {
                        settingsRepo.updateSettings(transform)
                    }
                }
            } finally {
                pendingSettingsWrites = (pendingSettingsWrites - 1).coerceAtLeast(0)
            }
        }
    }

    fun clearStatusNotice() {
        _uiState.update { state ->
            state.copy(stats = state.stats.copy(lastStatusNotice = null))
        }
    }

    override fun onCleared() {
        // NOTE: Do NOT stop BroadcastSessionManager here — live streams outlive ViewModel clearance
        // until the user explicitly taps Stop Stream!
        super.onCleared()
    }
}

fun formatDuration(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hrs = safe / 3600L
    val mins = (safe % 3600L) / 60L
    val secs = safe % 60L
    return String.format(Locale.US, "%02d:%02d:%02d", hrs, mins, secs)
}

fun formatMillis(ms: Long): String {
    val totalSecs = (ms.coerceAtLeast(0L)) / 1000L
    val mins = totalSecs / 60L
    val secs = totalSecs % 60L
    val hrs = mins / 60L
    val remMins = mins % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, remMins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", remMins, secs)
    }
}
