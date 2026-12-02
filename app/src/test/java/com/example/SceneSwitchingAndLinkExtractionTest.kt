package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.AudioCrossfadeProcessor
import com.example.data.LinkCategory
import com.example.data.SettingsRepository
import com.example.data.SharedMediaPlayerController
import com.example.data.VideoLinkExtractor
import com.example.model.LinkSourceRuntimeStatus
import com.example.model.MediaScaleMode
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.SceneAudioSource
import com.example.model.SceneTransitionMode
import com.example.model.SourceType
import com.example.model.StreamDestination
import com.example.model.StreamPlatform
import com.example.model.StudioSettings
import com.example.service.BroadcastSessionManager
import com.example.viewmodel.ObsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SceneSwitchingAndLinkExtractionTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `test 1 - live scene switching updates active scene without stopping or restarting broadcast`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        BroadcastSessionManager.stopStreaming(app, clearRecovery = true)

        val viewModel = ObsViewModel(app)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val validDest = listOf(
            StreamDestination(
                id = "fb_1",
                platform = StreamPlatform.FACEBOOK,
                slotNumber = 1,
                displayName = "Facebook Live 1",
                enabled = true,
                rtmpUrl = "rtmps://live-api-s.facebook.com:443/rtmp/",
                streamKey = "live_test_key_12345"
            )
        )

        BroadcastSessionManager.syncSceneGraph(
            scenes = viewModel.uiState.value.scenes,
            selectedSceneId = "scene_1",
            transitionMode = SceneTransitionMode.CUT
        )
        BroadcastSessionManager.startStreaming(
            context = app,
            destinations = validDest,
            settings = StudioSettings()
        )
        assertTrue(BroadcastSessionManager.isStreaming.value)
        assertEquals("scene_1", BroadcastSessionManager.getActiveSceneId())

        // Switch Scene 1 -> Scene 2 while LIVE
        viewModel.selectScene("scene_gaming")
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue("Stream must stay live across scene switch", BroadcastSessionManager.isStreaming.value)
        assertEquals("scene_gaming", BroadcastSessionManager.getActiveSceneId())
        assertEquals("scene_gaming", BroadcastSessionManager.sessionActiveSceneId.value)
        assertEquals("scene_gaming", viewModel.uiState.value.selectedSceneId)

        BroadcastSessionManager.stopStreaming(app, clearRecovery = true)
    }

    @Test
    fun `test 2 - rapid 1-2-3-1 scene switching 10x stays stable and audio crossfades smoothly`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        BroadcastSessionManager.stopStreaming(app, clearRecovery = true)

        val scene1 = ObsScene("scene_1", "Scene 1", audioSource = SceneAudioSource.SCENE_MEDIA_AUDIO)
        val scene2 = ObsScene("scene_2", "Scene 2", audioSource = SceneAudioSource.MAIN_MICROPHONE)
        val scene3 = ObsScene("scene_3", "Scene 3", audioSource = SceneAudioSource.SCENE_MEDIA_AUDIO)
        val scenes = listOf(scene1, scene2, scene3)

        BroadcastSessionManager.syncSceneGraph(scenes, "scene_1", SceneTransitionMode.FADE)
        BroadcastSessionManager.startStreaming(
            context = app,
            destinations = listOf(
                StreamDestination(
                    id = "yt_1",
                    platform = StreamPlatform.YOUTUBE,
                    slotNumber = 1,
                    displayName = "YouTube Live 1",
                    enabled = true,
                    rtmpUrl = "rtmp://a.rtmp.youtube.com/live2",
                    streamKey = "yt_key_xyz"
                )
            ),
            settings = StudioSettings(sceneTransition = SceneTransitionMode.FADE)
        )

        val sequence = listOf("scene_1", "scene_2", "scene_3", "scene_1")
        repeat(10) {
            sequence.forEach { target ->
                BroadcastSessionManager.switchActiveScene(target)
                assertTrue(BroadcastSessionManager.isStreaming.value)
                assertEquals(target, BroadcastSessionManager.getActiveSceneId())
            }
        }

        // Verify 50 ms (2205 sample) AudioCrossfadeProcessor ramps smoothly without drop to zero
        val crossfader = AudioCrossfadeProcessor(crossfadeSamples = 2205)
        val blockSize = 1024
        val scene1Pcm = ShortArray(blockSize) { 10000 }
        val scene2Pcm = ShortArray(blockSize) { -10000 }
        val outBytes = ByteArray(blockSize * 2)

        crossfader.processBlock("scene_1", scene1Pcm, ShortArray(blockSize), outBytes, blockSize)
        assertFalse(crossfader.isCrossfading())

        crossfader.processBlock("scene_2", scene2Pcm, scene1Pcm, outBytes, blockSize)
        assertTrue("Crossfade should remain active across first 1024 of 2205 samples", crossfader.isCrossfading())

        // First sample should stay near outgoing (+10000), midpoint moves smoothly toward incoming (-10000)
        val firstSample = ((outBytes[1].toInt() shl 8) or (outBytes[0].toInt() and 0xFF)).toShort().toInt()
        val lastSample = ((outBytes[(blockSize - 1) * 2 + 1].toInt() shl 8) or (outBytes[(blockSize - 1) * 2].toInt() and 0xFF)).toShort().toInt()
        assertTrue("Crossfade start ($firstSample) must blend smoothly from outgoing", firstSample > 9000)
        assertTrue("Crossfade end of block 1 ($lastSample) must progress toward incoming", lastSample < firstSample)

        BroadcastSessionManager.stopStreaming(app, clearRecovery = true)
    }

    @Test
    fun `test 3 - hidden scene 3 link video stays prewarmed in multi-slot controller`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val controller = SharedMediaPlayerController(app)

        val scene1 = ObsScene(
            id = "scene_1",
            name = "Scene 1",
            sources = listOf(ObsSource("src_1", "Cam 1", SourceType.WEBCAM, isVisible = true))
        )
        val scene2 = ObsScene(
            id = "scene_2",
            name = "Scene 2",
            sources = listOf(ObsSource("src_2", "Link 2", SourceType.STREAM_LINK, isVisible = true, mediaUri = "https://example.com/s2.m3u8"))
        )
        val scene3 = ObsScene(
            id = "scene_3",
            name = "Scene 3",
            sources = listOf(ObsSource("src_3", "Link 3", SourceType.STREAM_LINK, isVisible = true, mediaUri = "https://example.com/s3.m3u8"))
        )

        controller.syncAllSceneSources(
            scenes = listOf(scene1, scene2, scene3),
            activeSceneId = "scene_1",
            onTrackCompleted = {}
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val statuses = controller.slotStatuses.value
        assertNotNull("Background Scene 2 Link Video must stay preloaded", statuses["src_2"])
        assertNotNull("Background Scene 3 Link Video must stay preloaded", statuses["src_3"])

        controller.releasePlayer()
    }

    @Test
    fun `test 4 - video link extractor scores stream URLs and builds shadow dom + iframe isolation js`() {
        assertEquals(0, VideoLinkExtractor.scoreNetworkMediaCandidate("https://cdn.example.com/banner.jpg", "image/jpeg"))
        assertEquals(0, VideoLinkExtractor.scoreNetworkMediaCandidate("https://google-analytics.com/collect.m3u8", "application/x-mpegURL"))
        assertTrue(
            VideoLinkExtractor.scoreNetworkMediaCandidate(
                "https://stream.example.com/live/master.m3u8?token=abc",
                "application/vnd.apple.mpegurl"
            ) >= 100
        )
        assertTrue(
            VideoLinkExtractor.scoreNetworkMediaCandidate(
                "https://cam.local/mjpg/video.mjpg",
                "multipart/x-mixed-replace"
            ) >= 80
        )

        val js = VideoLinkExtractor.buildIsolationAndAutoPlayJs(
            savedSelector = "#player video",
            savedIframePath = "0",
            shouldMute = true
        )
        assertTrue(js.contains("shadowRoot"))
        assertTrue(js.contains("querySelectorAll('iframe')"))
        assertTrue(js.contains("onCrossOriginIframe"))
        assertTrue(js.contains("100vw"))
        assertTrue(js.contains("wantMute = true"))
    }

    @Test
    fun `test 5 - shared browser URL loads into link video with audio OFF by default`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val viewModel = ObsViewModel(app)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        viewModel.handleIncomingSharedLink("Check cam: https://cam.example.com/viewer.html?cam=1")
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val linkSrc = viewModel.uiState.value.activeScene.sources.first { it.type == SourceType.STREAM_LINK }
        assertEquals("https://cam.example.com/viewer.html?cam=1", linkSrc.activeMediaUri)
        assertTrue("Incoming Link Video must start playing immediately", linkSrc.isMediaPlaying)
        assertTrue("Incoming Link Video audio must default to OFF (muteMedia = true)", linkSrc.muteMedia)
    }

    @Test
    fun `test 6 - direct mp4 hls rtsp and mjpeg links bypass webpage isolation`() {
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("https://cdn.example.com/clip.mp4"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("https://live.example.com/stream/index.m3u8"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("rtsp://192.168.1.50:554/stream1"))
        assertEquals(LinkCategory.MJPEG_STREAM, VideoLinkExtractor.classifyUrl("http://192.168.1.10/mjpg/video.mjpg"))
        assertEquals(LinkCategory.WEB_PAGE, VideoLinkExtractor.classifyUrl("https://player.example.com/watch?v=123"))
        assertEquals(LinkCategory.INVALID, VideoLinkExtractor.classifyUrl("javascript:alert(1)"))
    }

    @Test
    fun `test 7 - crop zoom mirror audio source and scene transition persist across repository roundtrip`() = runBlocking(Dispatchers.IO) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = SettingsRepository(context)

        val customScene = ObsScene(
            id = "scene_crop",
            name = "Cropped Scene",
            audioSource = SceneAudioSource.MAIN_MICROPHONE,
            sources = listOf(
                ObsSource(
                    id = "src_cropped",
                    name = "Link Video",
                    type = SourceType.STREAM_LINK,
                    mediaUri = "https://example.com/page",
                    muteMedia = true,
                    isMirrored = true,
                    mediaScaleMode = MediaScaleMode.FILL,
                    cropLeft = 0.1f,
                    cropTop = 0.15f,
                    cropRight = 0.1f,
                    cropBottom = 0.2f,
                    zoomScale = 2.4f,
                    savedElementSelector = "video.main-player",
                    savedIframePath = "0,1"
                )
            )
        )
        try {
            repo.saveStudioState(
                scenes = listOf(customScene),
                destinations = emptyList(),
                selectedSceneId = "scene_crop",
                expandedSections = emptySet(),
                settings = StudioSettings(sceneTransition = SceneTransitionMode.FADE)
            )

            val snapshot = repo.getLatestSnapshot()
            assertEquals("scene_crop", snapshot.selectedSceneId)
            assertEquals(SceneTransitionMode.FADE, snapshot.settings.sceneTransition)
            assertEquals(SceneAudioSource.MAIN_MICROPHONE, snapshot.scenes.first().audioSource)

            val loadedSource = snapshot.scenes.first().sources.first()
            assertTrue(loadedSource.isMirrored)
            assertTrue(loadedSource.muteMedia)
            assertEquals(MediaScaleMode.FILL, loadedSource.mediaScaleMode)
            assertEquals(0.1f, loadedSource.cropLeft, 0.001f)
            assertEquals(0.15f, loadedSource.cropTop, 0.001f)
            assertEquals(0.1f, loadedSource.cropRight, 0.001f)
            assertEquals(0.2f, loadedSource.cropBottom, 0.001f)
            assertEquals(2.4f, loadedSource.zoomScale, 0.001f)
            assertEquals("video.main-player", loadedSource.savedElementSelector)
            assertEquals("0,1", loadedSource.savedIframePath)

            // Verify LinkSourceRuntimeStatus frozen/reconnecting triggers "Please wait" fallback
            assertTrue(LinkSourceRuntimeStatus(sourceId = "src_cropped", isReconnecting = true).showPleaseWait)
            assertTrue(LinkSourceRuntimeStatus(sourceId = "src_cropped", isFrozen = true).showPleaseWait)
            assertFalse(LinkSourceRuntimeStatus(sourceId = "src_cropped", isReady = true).showPleaseWait)
        } finally {
            repo.saveStudioState(
                scenes = com.example.model.defaultObsScenes(),
                destinations = com.example.model.defaultStreamDestinations(),
                selectedSceneId = "scene_1",
                expandedSections = com.example.model.SettingsSectionId.entries.toSet(),
                settings = StudioSettings()
            )
        }
    }

    @Test
    fun `test 8 - scene bar, transition setting, and please wait fallback UI tags render properly`() {
        composeRule.waitForIdle()

        // Scene bar and per-scene audio source button render on Home
        composeRule.onNodeWithTag("scene_quick_switch_bar").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("scene_bar_item_scene_1").assertIsDisplayed()
        composeRule.onNodeWithTag("scene_audio_source_button").assertIsDisplayed()

        // Tapping audio source toggles between Scene media audio and Main microphone
        composeRule.onNodeWithText("Scene media audio").assertIsDisplayed()
        composeRule.onNodeWithTag("scene_audio_source_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Main microphone").assertIsDisplayed()

        // Tapping Scene 2 in Scene Bar switches active scene immediately
        composeRule.onNodeWithTag("scene_bar_item_scene_gaming").performClick()
        composeRule.waitForIdle()

        // Settings tab exposes Scene Transition setting (Cut vs Fade)
        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_scene_transition_row").performScrollTo().assertIsDisplayed()

        // Return Home and verify Add Source dialog exposes Link Video QR scan button
        composeRule.onNodeWithTag("nav_home_tab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_source_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("scan_qr_link_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `test 9 - radio links and audio stream urls are classified as DIRECT_STREAM for smooth HD audio`() {
        // Direct stream extensions
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("https://example.com/audio.mp3"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("https://example.com/audio.aac"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("https://example.com/radio.pls"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("https://example.com/stream.m3u"))

        // Common internet radio / FM stream URLs
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("http://stream.zeno.fm/f3wvbbk8v18uv"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("http://icecast.example.com/stream"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("http://shoutcast.example.com:8000/live"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("http://uk1.internet-radio.com:8004/"))
        assertEquals(LinkCategory.DIRECT_STREAM, VideoLinkExtractor.classifyUrl("https://stream.radioparadise.com/aac-128"))

        // Regular web pages remain WEB_PAGE
        assertEquals(LinkCategory.WEB_PAGE, VideoLinkExtractor.classifyUrl("https://example.com/news/article"))
    }
}
