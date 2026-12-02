package com.example

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.SharedMediaPlayerController
import com.example.model.MediaPlaybackState
import com.example.model.MediaScaleMode
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.ObsUiState
import com.example.model.SourceType
import com.example.ui.screens.HomeDashboardContent
import com.example.ui.theme.ObsStudioTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaPlayerOverlayTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `player control bar renders cleanly below preview with previous play pause next seek slider and speaker mute`() {
        var isPlaying by mutableStateOf(true)
        var isMuted by mutableStateOf(false)
        var trackIndex by mutableIntStateOf(0)
        val playlist = listOf(
            "https://example.com/stream_1.m3u8",
            "https://example.com/stream_2.mp4",
            "https://example.com/stream_3.mp4"
        )

        composeRule.setContent {
            val streamSource = ObsSource(
                id = "src_stream_test",
                name = "Live Feed",
                type = SourceType.STREAM_LINK,
                isVisible = true,
                mediaUri = playlist[trackIndex],
                mediaPlaylist = playlist,
                currentMediaIndex = trackIndex,
                isMediaPlaying = isPlaying,
                muteMedia = isMuted,
                mediaScaleMode = MediaScaleMode.FIT
            )
            val scene = ObsScene(
                id = "scene_1",
                name = "Scene 1",
                isVisible = true,
                sources = listOf(streamSource)
            )
            val state = ObsUiState(
                scenes = listOf(scene),
                selectedSceneId = scene.id,
                mediaPlayback = MediaPlaybackState(
                    activeUri = playlist[trackIndex],
                    isPlaying = isPlaying,
                    isReady = true,
                    positionMs = 15_000L,
                    durationMs = 120_000L,
                    isMuted = isMuted
                )
            )

            ObsStudioTheme {
                HomeDashboardContent(
                    state = state,
                    mediaController = null,
                    onSelectScene = {},
                    onAddSceneClick = {},
                    onToggleSceneVisibility = {},
                    onRenameSceneClick = {},
                    onDuplicateScene = {},
                    onMoveScene = { _, _ -> },
                    onSetDefaultScene = {},
                    onDeleteScene = {},
                    onAddSourceClick = {},
                    onToggleSourceVisibility = {},
                    onToggleSourceLock = {},
                    onConfigureSourceClick = {},
                    onMoveSource = { _, _ -> },
                    onDeleteSource = {},
                    onToggleMediaPlayPause = { isPlaying = !isPlaying },
                    onToggleMediaMute = { isMuted = !isMuted },
                    onNextMediaTrack = { trackIndex = (trackIndex + 1) % playlist.size },
                    onPreviousMediaTrack = {
                        trackIndex = if (trackIndex - 1 < 0) playlist.lastIndex else trackIndex - 1
                    }
                )
            }
        }

        composeRule.waitForIdle()

        // Dedicated player control bar appears below preview with all transport controls + speaker mute
        composeRule.onNodeWithTag("player_control_bar").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("player_previous_button").assertIsDisplayed()
        composeRule.onNodeWithTag("player_play_pause_button").assertIsDisplayed()
        composeRule.onNodeWithTag("player_next_button").assertIsDisplayed()
        composeRule.onNodeWithTag("player_seek_slider").assertIsDisplayed()
        composeRule.onNodeWithTag("player_mute_button").assertIsDisplayed()
        composeRule.onNodeWithText("Live Feed (1/3)").assertIsDisplayed()

        // Clicking controls updates state cleanly
        composeRule.onNodeWithTag("player_next_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, trackIndex)
        composeRule.onNodeWithText("Live Feed (2/3)").assertIsDisplayed()

        composeRule.onNodeWithTag("player_previous_button").performClick()
        composeRule.waitForIdle()
        assertEquals(0, trackIndex)

        composeRule.onNodeWithTag("player_play_pause_button").performClick()
        composeRule.waitForIdle()
        assertFalse(isPlaying)

        composeRule.onNodeWithTag("player_mute_button").performClick()
        composeRule.waitForIdle()
        assertTrue(isMuted)
    }

    @Test
    fun `shared media player controller syncState reflects active uri playing and mute flags`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val controller = SharedMediaPlayerController(app)
        val uri = "https://example.com/live/clip.mp4"

        controller.syncState(
            sourceId = "src_stream_test",
            mediaUri = uri,
            isPlaying = true,
            loopMedia = true,
            hasPlaylist = false,
            isMuted = false,
            onTrackCompleted = {}
        )

        val ready = controller.playbackState.value
        assertEquals(uri, ready.activeUri)
        assertTrue(ready.isPlaying)
        assertTrue(ready.isReady)
        assertFalse(ready.isMuted)

        controller.syncState(
            sourceId = "src_stream_test",
            mediaUri = uri,
            isPlaying = false,
            loopMedia = true,
            hasPlaylist = false,
            isMuted = true,
            onTrackCompleted = {}
        )

        val mutedPaused = controller.playbackState.value
        assertFalse(mutedPaused.isPlaying)
        assertTrue(mutedPaused.isMuted)

        controller.releasePlayer()
    }
}
