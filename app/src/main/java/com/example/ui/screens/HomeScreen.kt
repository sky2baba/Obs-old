package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.data.SharedMediaPlayerController
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.ObsUiState
import com.example.model.SceneAudioSource
import com.example.model.SourceType
import com.example.ui.components.PlayerControlBar
import com.example.ui.components.SceneQuickSwitchBar
import com.example.ui.components.ScenesAndSourcesRow
import com.example.ui.components.SinglePreviewViewport

@Composable
fun HomeDashboardContent(
    state: ObsUiState,
    mediaController: SharedMediaPlayerController? = null,
    onSelectScene: (String) -> Unit,
    onAddSceneClick: () -> Unit,
    onToggleSceneVisibility: (String) -> Unit,
    onToggleSceneAudioSource: (String, SceneAudioSource) -> Unit = { _, _ -> },
    onToggleActiveSceneAudioSource: () -> Unit = {},
    onRenameSceneClick: (ObsScene) -> Unit,
    onDuplicateScene: (String) -> Unit,
    onMoveScene: (String, Boolean) -> Unit,
    onSetDefaultScene: (String) -> Unit,
    onDeleteScene: (String) -> Unit,
    onAddSourceClick: () -> Unit,
    onToggleSourceVisibility: (String) -> Unit,
    onToggleSourceLock: (String) -> Unit,
    onConfigureSourceClick: (ObsSource) -> Unit,
    onRenameSource: (ObsSource) -> Unit = {},
    onDuplicateSource: (String) -> Unit = {},
    onMoveSource: (String, Boolean) -> Unit,
    onDeleteSource: (String) -> Unit,
    onToggleMediaPlayPause: (String) -> Unit = {},
    onToggleMediaMute: (String) -> Unit = {},
    onNextMediaTrack: (String) -> Unit = {},
    onPreviousMediaTrack: (String) -> Unit = {},
    onSeekMediaTo: (Long) -> Unit = {},
    onRetryMedia: () -> Unit = {},
    onRetryLinkSource: (String) -> Unit = { onRetryMedia() },
    onSignInLinkSource: (ObsSource) -> Unit = {},
    onOpenInBrowserLinkSource: (ObsSource) -> Unit = {},
    onRequestCameraPermission: () -> Unit = {},
    onUpdateLogoPosition: (String, Float, Float, Int) -> Unit = { _, _, _, _ -> },
    onUpdateWebcamPosition: (String, Float, Float, Float?, Boolean?) -> Unit = { _, _, _, _, _ -> },
    onUpdateTextPosition: (String, Float, Float) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val activeMediaSource = state.activeScene.sources.firstOrNull {
        it.type == SourceType.STREAM_LINK && it.isVisible
    } ?: state.activeScene.sources.firstOrNull {
        it.type == SourceType.AUDIO_MP3 && it.isVisible
    } ?: state.activeScene.sources.firstOrNull {
        it.type == SourceType.ANIMATION_BACKGROUND && it.isVisible
    } ?: state.activeScene.sources.firstOrNull {
        it.type == SourceType.STREAM_LINK || it.type == SourceType.AUDIO_MP3
    }
    val anySceneHasCamera = state.scenes.any { sc ->
        sc.isVisible && sc.sources.any { it.type == SourceType.WEBCAM && it.isVisible }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val isLandscape = maxWidth >= 600.dp

        if (isLandscape) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    modifier = Modifier
                        .weight(1.22f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SinglePreviewViewport(
                        previewScene = state.activeScene,
                        isStreaming = state.stats.isStreaming,
                        hasCameraPermission = state.hasCameraPermission,
                        useFrontCamera = state.settings.cameraSelection == "Front Camera",
                        mediaPlayback = state.mediaPlayback,
                        mediaController = mediaController,
                        linkStatuses = state.linkStatuses,
                        anySceneHasCamera = anySceneHasCamera,
                        onRetryMedia = onRetryMedia,
                        onRetryLinkSource = onRetryLinkSource,
                        onSignInLinkSource = onSignInLinkSource,
                        onOpenInBrowserLinkSource = onOpenInBrowserLinkSource,
                        onRequestCameraPermission = onRequestCameraPermission,
                        onUpdateLogoPosition = onUpdateLogoPosition,
                        onUpdateWebcamPosition = onUpdateWebcamPosition,
                        onUpdateTextPosition = onUpdateTextPosition
                    )

                    SceneQuickSwitchBar(
                        scenes = state.scenes,
                        selectedSceneId = state.selectedSceneId,
                        isStreaming = state.stats.isStreaming,
                        activeAudioSource = state.activeScene.audioSource,
                        onSelectScene = onSelectScene,
                        onToggleAudioSource = onToggleActiveSceneAudioSource
                    )

                    PlayerControlBar(
                        activeMediaSource = activeMediaSource,
                        playback = state.mediaPlayback,
                        onPreviousTrack = { activeMediaSource?.let { onPreviousMediaTrack(it.id) } },
                        onTogglePlayPause = { activeMediaSource?.let { onToggleMediaPlayPause(it.id) } },
                        onNextTrack = { activeMediaSource?.let { onNextMediaTrack(it.id) } },
                        onSeekTo = onSeekMediaTo,
                        onToggleMute = { activeMediaSource?.let { onToggleMediaMute(it.id) } }
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                ) {
                    ScenesAndSourcesRow(
                        scenes = state.scenes,
                        selectedSceneId = state.selectedSceneId,
                        sources = state.activeScene.sources,
                        onSelectScene = onSelectScene,
                        onAddSceneClick = onAddSceneClick,
                        onToggleSceneVisibility = onToggleSceneVisibility,
                        onToggleSceneAudioSource = onToggleSceneAudioSource,
                        onRenameSceneClick = onRenameSceneClick,
                        onDuplicateScene = onDuplicateScene,
                        onMoveScene = onMoveScene,
                        onSetDefaultScene = onSetDefaultScene,
                        onDeleteScene = onDeleteScene,
                        onAddSourceClick = onAddSourceClick,
                        onToggleSourceVisibility = onToggleSourceVisibility,
                        onToggleSourceLock = onToggleSourceLock,
                        onConfigureSourceClick = onConfigureSourceClick,
                        onRenameSource = onRenameSource,
                        onDuplicateSource = onDuplicateSource,
                        onMoveSource = onMoveSource,
                        onDeleteSource = onDeleteSource
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 600.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SinglePreviewViewport(
                        previewScene = state.activeScene,
                        isStreaming = state.stats.isStreaming,
                        hasCameraPermission = state.hasCameraPermission,
                        useFrontCamera = state.settings.cameraSelection == "Front Camera",
                        mediaPlayback = state.mediaPlayback,
                        mediaController = mediaController,
                        linkStatuses = state.linkStatuses,
                        anySceneHasCamera = anySceneHasCamera,
                        onRetryMedia = onRetryMedia,
                        onRetryLinkSource = onRetryLinkSource,
                        onSignInLinkSource = onSignInLinkSource,
                        onOpenInBrowserLinkSource = onOpenInBrowserLinkSource,
                        onRequestCameraPermission = onRequestCameraPermission,
                        onUpdateLogoPosition = onUpdateLogoPosition,
                        onUpdateWebcamPosition = onUpdateWebcamPosition,
                        onUpdateTextPosition = onUpdateTextPosition
                    )

                    SceneQuickSwitchBar(
                        scenes = state.scenes,
                        selectedSceneId = state.selectedSceneId,
                        isStreaming = state.stats.isStreaming,
                        activeAudioSource = state.activeScene.audioSource,
                        onSelectScene = onSelectScene,
                        onToggleAudioSource = onToggleActiveSceneAudioSource
                    )

                    PlayerControlBar(
                        activeMediaSource = activeMediaSource,
                        playback = state.mediaPlayback,
                        onPreviousTrack = { activeMediaSource?.let { onPreviousMediaTrack(it.id) } },
                        onTogglePlayPause = { activeMediaSource?.let { onToggleMediaPlayPause(it.id) } },
                        onNextTrack = { activeMediaSource?.let { onNextMediaTrack(it.id) } },
                        onSeekTo = onSeekMediaTo,
                        onToggleMute = { activeMediaSource?.let { onToggleMediaMute(it.id) } }
                    )

                    ScenesAndSourcesRow(
                        scenes = state.scenes,
                        selectedSceneId = state.selectedSceneId,
                        sources = state.activeScene.sources,
                        onSelectScene = onSelectScene,
                        onAddSceneClick = onAddSceneClick,
                        onToggleSceneVisibility = onToggleSceneVisibility,
                        onToggleSceneAudioSource = onToggleSceneAudioSource,
                        onRenameSceneClick = onRenameSceneClick,
                        onDuplicateScene = onDuplicateScene,
                        onMoveScene = onMoveScene,
                        onSetDefaultScene = onSetDefaultScene,
                        onDeleteScene = onDeleteScene,
                        onAddSourceClick = onAddSourceClick,
                        onToggleSourceVisibility = onToggleSourceVisibility,
                        onToggleSourceLock = onToggleSourceLock,
                        onConfigureSourceClick = onConfigureSourceClick,
                        onRenameSource = onRenameSource,
                        onDuplicateSource = onDuplicateSource,
                        onMoveSource = onMoveSource,
                        onDeleteSource = onDeleteSource
                    )
                }
            }
        }
    }
}
