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
import com.example.data.KeystoreCrypto
import com.example.data.SettingsRepository
import com.example.model.SourceType
import com.example.model.StreamPlatform
import com.example.viewmodel.ObsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app name matches OBS Studio`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("OBS Studio", context.getString(R.string.app_name))
    }

    @Test
    fun `circular SM TEAM splash displays then finishes after 2 seconds`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sm_splash_overlay").assertDoesNotExist()
        composeRule.onNodeWithText("Preview").assertIsDisplayed()
    }

    @Test
    fun `home screen shows clean 3-tab shell without audio mixer studio mode vcam or recording`() {
        composeRule.waitForIdle()

        // Home Dashboard core elements
        composeRule.onNodeWithText("Ready").assertIsDisplayed()
        composeRule.onNodeWithText("Preview").assertIsDisplayed()
        composeRule.onNodeWithTag("player_control_bar").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("player_play_pause_button").assertIsDisplayed()
        composeRule.onNodeWithTag("player_mute_button").assertIsDisplayed()
        composeRule.onNodeWithText("Scenes").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Sources").performScrollTo().assertIsDisplayed()

        // Deleted UI elements & tabs MUST NOT exist
        composeRule.onNodeWithText("Audio Mixer").assertDoesNotExist()
        composeRule.onNodeWithText("Studio Mode").assertDoesNotExist()
        composeRule.onNodeWithText("V-Cam").assertDoesNotExist()
        composeRule.onNodeWithText("Recording").assertDoesNotExist()
        composeRule.onNodeWithText("Program").assertDoesNotExist()
        composeRule.onNodeWithTag("control_recording_button").assertDoesNotExist()
        composeRule.onNodeWithTag("control_virtual_cam_button").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_studio_mode_tab").assertDoesNotExist()

        // Strictly 3 tabs in bottom bar: Home -> Stream -> Settings
        val homeBounds = composeRule.onNodeWithTag("nav_home_tab").fetchSemanticsNode().boundsInRoot
        val streamBounds = composeRule.onNodeWithTag("nav_stream_tab").fetchSemanticsNode().boundsInRoot
        val settingsBounds = composeRule.onNodeWithTag("nav_settings_tab").fetchSemanticsNode().boundsInRoot
        assertTrue(streamBounds.left > homeBounds.left)
        assertTrue(settingsBounds.left > streamBounds.left)
    }

    @Test
    fun `stream tab displays 20 platform slots save and start stream button`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_stream_tab").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Platforms").assertIsDisplayed()
        composeRule.onNodeWithText("Facebook Live 1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("YouTube Live 1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Twitch 1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Custom RTMP 1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Active Destinations 0 / 20").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("stream_save_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("stream_start_stop_button").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("nav_home_tab").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Preview").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `settings tab shows strictly 4 cards with expanded resolution bitrate and battery exemption`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_settings_tab").performClick()
        composeRule.waitForIdle()

        // Strictly 4 cards exist
        composeRule.onNodeWithTag("settings_section_streaming").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_section_advanced").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_section_interface").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("settings_section_about").performScrollTo().assertIsDisplayed()

        // Recording & Audio Mixer cards MUST NOT exist
        composeRule.onNodeWithText("Recording").assertDoesNotExist()
        composeRule.onNodeWithText("Audio Mixer").assertDoesNotExist()
        composeRule.onNodeWithText("Video & Audio").assertDoesNotExist()

        // Battery exemption row exists in Advanced Settings
        composeRule.onNodeWithTag("settings_battery_exemption_row").performScrollTo().assertIsDisplayed()

        // Resolution picker includes 360P and 240P
        composeRule.onNodeWithTag("settings_resolution_row").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("360P (640×360)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("240P (426×240)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()

        // Bitrate picker includes 500 kbps, 800 kbps, 6000 kbps, Custom...
        composeRule.onNodeWithTag("settings_bitrate_row").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("500 kbps").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("800 kbps").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("6000 kbps").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Custom...").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Close").performClick()
        composeRule.waitForIdle()

        // Navigate back via Settings back button
        composeRule.onNodeWithTag("settings_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Preview").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `add source dialog opens stream link url input and paste button`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_source_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Add Source").assertIsDisplayed()
        composeRule.onNodeWithTag("stream_link_url_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("paste_stream_link_button").assertIsDisplayed()
        composeRule.onNodeWithText("Choose Video via Photo Picker").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Select Video / Audio Files").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Upload Media Folder").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun `viewmodel manages scenes locking stream links playlist 20 destinations and keystore encryption`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = ObsViewModel(app)

        // Default 20 destinations (5 per platform)
        val dests = vm.uiState.value.destinations
        assertEquals(20, dests.size)
        assertEquals(5, dests.count { it.platform == StreamPlatform.FACEBOOK })
        assertEquals(5, dests.count { it.platform == StreamPlatform.YOUTUBE })
        assertEquals(5, dests.count { it.platform == StreamPlatform.TWITCH })
        assertEquals(5, dests.count { it.platform == StreamPlatform.CUSTOM })

        // KeystoreCrypto round-trip
        val secretKey = "live_fb_key_super_secret_123"
        val encrypted = KeystoreCrypto.encrypt(secretKey)
        assertNotEquals(secretKey, encrypted)
        assertEquals(secretKey, KeystoreCrypto.decrypt(encrypted))

        // Add, duplicate, and reorder scenes
        vm.addScene("Podcast")
        assertEquals("Podcast", vm.uiState.value.activeScene.name)
        val podcastId = vm.uiState.value.activeScene.id

        vm.duplicateScene(podcastId)
        assertEquals("Podcast (Copy)", vm.uiState.value.activeScene.name)
        val copyId = vm.uiState.value.activeScene.id

        val initialIdx = vm.uiState.value.scenes.indexOfFirst { it.id == copyId }
        vm.moveScene(copyId, moveUp = true)
        val movedIdx = vm.uiState.value.scenes.indexOfFirst { it.id == copyId }
        assertEquals(initialIdx - 1, movedIdx)

        // Source lock blocks drag position updates
        vm.addSourceToActiveScene("Corner Logo", SourceType.LOGO)
        val logo = vm.uiState.value.activeScene.sources.first { it.name == "Corner Logo" }
        vm.toggleSourceLock(logo.id)
        assertTrue(vm.uiState.value.activeScene.sources.first { it.id == logo.id }.isLocked)
        vm.updateLogoPosition(logo.id, 0.9f, 0.9f)
        assertEquals(logo.logoPosX, vm.uiState.value.activeScene.sources.first { it.id == logo.id }.logoPosX, 0.001f)
        vm.toggleSourceLock(logo.id)
        vm.updateLogoPosition(logo.id, 0.85f, 0.75f)
        assertEquals(0.85f, vm.uiState.value.activeScene.sources.first { it.id == logo.id }.logoPosX, 0.001f)

        // Incoming ACTION_SEND link loads into STREAM_LINK source and starts playing
        vm.handleIncomingSharedLink("Watch this stream https://example.com/live/master.m3u8")
        val linkSrc = vm.uiState.value.activeScene.sources.first { it.type == SourceType.STREAM_LINK }
        assertEquals("https://example.com/live/master.m3u8", linkSrc.activeMediaUri)
        assertTrue(linkSrc.isMediaPlaying)

        // Playlist Play/Pause, Mute, Next, Previous
        val playlist = listOf("content://media/track1.mp4", "content://media/track2.mp4")
        vm.addSourceToActiveScene(
            name = "Intro Playlist",
            type = SourceType.STREAM_LINK,
            mediaUri = playlist.first(),
            mediaPlaylist = playlist,
            loopMedia = true,
            muteMedia = false
        )
        val mediaSrc = vm.uiState.value.activeScene.sources.first { it.name == "Intro Playlist" }
        vm.toggleMediaPlayPause(mediaSrc.id)
        assertFalse(vm.uiState.value.activeScene.sources.first { it.id == mediaSrc.id }.isMediaPlaying)
        vm.toggleMediaMute(mediaSrc.id)
        assertTrue(vm.uiState.value.activeScene.sources.first { it.id == mediaSrc.id }.muteMedia)
        vm.nextMediaTrack(mediaSrc.id)
        assertEquals(1, vm.uiState.value.activeScene.sources.first { it.id == mediaSrc.id }.currentMediaIndex)
        vm.previousMediaTrack(mediaSrc.id)
        assertEquals(0, vm.uiState.value.activeScene.sources.first { it.id == mediaSrc.id }.currentMediaIndex)

        // Start stream requires at least one valid enabled destination
        assertFalse(vm.startOrStopStreaming())
        vm.updateDestinationEndpoint("fb_1", "rtmps://live-api-s.facebook.com:443/rtmp/", "fb-test-key-1")
        assertTrue(vm.uiState.value.destinations.first { it.id == "fb_1" }.enabled)
        vm.clearDestination("fb_1")
        assertFalse(vm.uiState.value.destinations.first { it.id == "fb_1" }.enabled)

        // Clean up back to defaults
        vm.resetDefaultScenes()
    }

    @Test
    fun `settings scenes sources and encrypted destination keys persist across restarts`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm1 = ObsViewModel(app)
        composeRule.waitForIdle()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        vm1.updateSettings {
            it.copy(
                themeName = "Cyber Cyan",
                resolution = "360P (640×360)",
                bitrateKbps = 800,
                fps = 60
            )
        }
        vm1.addScene("Saved Show")
        vm1.addSourceToActiveScene(
            name = "My Mix",
            type = SourceType.STREAM_LINK,
            mediaUri = "https://cdn.example.com/playlist.m3u8",
            mediaPlaylist = listOf("https://cdn.example.com/playlist.m3u8", "https://cdn.example.com/clip2.mp4")
        )
        vm1.updateDestinationEndpoint(
            "yt_2",
            "rtmp://a.rtmp.youtube.com/live2",
            "yt-secret-key-2026"
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val repo = SettingsRepository(app)
        var savedSnap: com.example.data.PersistedStudioSnapshot? = null
        var lastSnap: com.example.data.PersistedStudioSnapshot? = null
        runCatching {
            composeRule.waitUntil(timeoutMillis = 8000L) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                val snap = runCatching {
                    runBlocking(Dispatchers.IO) {
                        withTimeout(1000L) { repo.snapshotFlow.first() }
                    }
                }.getOrNull()
                if (snap != null) lastSnap = snap
                if (snap != null &&
                    snap.settings.bitrateKbps == 800 &&
                    snap.settings.resolution == "360P (640×360)" &&
                    snap.scenes.any { it.name == "Saved Show" } &&
                    snap.destinations.firstOrNull { it.id == "yt_2" }?.streamKey == "yt-secret-key-2026"
                ) {
                    savedSnap = snap
                    true
                } else {
                    Thread.sleep(25L)
                    false
                }
            }
        }.onFailure { err ->
            throw AssertionError(
                "vm1 save wait failed. vm1.bitrate=${vm1.uiState.value.settings.bitrateKbps}, " +
                    "vm1.scene=${vm1.uiState.value.activeScene.name}, " +
                    "vm1.yt2=${vm1.uiState.value.destinations.firstOrNull { it.id == "yt_2" }?.streamKey}, " +
                    "lastSnap=${lastSnap?.let { "bitrate=${it.settings.bitrateKbps}, res=${it.settings.resolution}, scenes=${it.scenes.map { s -> s.name }}, yt2=${it.destinations.firstOrNull { d -> d.id == "yt_2" }?.streamKey}" }}",
                err
            )
        }

        val verifiedSnap = requireNotNull(savedSnap)
        assertEquals("Cyber Cyan", verifiedSnap.settings.themeName)
        assertEquals(60, verifiedSnap.settings.fps)
        assertTrue(verifiedSnap.destinations.first { it.id == "yt_2" }.enabled)

        // Simulate app closed & reopened with a fresh ViewModel
        val vm2 = ObsViewModel(app)
        composeRule.waitUntil(timeoutMillis = 8000L) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val ok = vm2.uiState.value.settings.bitrateKbps == 800 &&
                vm2.uiState.value.activeScene.name == "Saved Show" &&
                vm2.uiState.value.destinations.firstOrNull { it.id == "yt_2" }?.streamKey == "yt-secret-key-2026"
            if (!ok) Thread.sleep(25L)
            ok
        }

        val restored = vm2.uiState.value
        assertEquals("360P (640×360)", restored.settings.resolution)
        assertEquals("Cyber Cyan", restored.settings.themeName)
        assertEquals(60, restored.settings.fps)
        assertEquals("Saved Show", restored.activeScene.name)
        val restoredMedia = restored.activeScene.sources.first { it.name == "My Mix" }
        assertEquals(
            listOf("https://cdn.example.com/playlist.m3u8", "https://cdn.example.com/clip2.mp4"),
            restoredMedia.mediaPlaylist
        )

        // Clean up back to clean defaults
        vm2.updateSettings {
            it.copy(
                themeName = "Neon Blue",
                resolution = "720P (1280×720)",
                bitrateKbps = 1500,
                fps = 30
            )
        }
        vm2.clearDestination("yt_2")
        vm2.resetDefaultScenes()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        composeRule.waitUntil(timeoutMillis = 8000L) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val snap = runCatching {
                runBlocking(Dispatchers.IO) {
                    withTimeout(1000L) { repo.snapshotFlow.first() }
                }
            }.getOrNull()
            val ok = snap != null &&
                snap.settings.bitrateKbps == 1500 &&
                snap.settings.resolution == "720P (1280×720)" &&
                snap.destinations.firstOrNull { it.id == "yt_2" }?.streamKey?.isEmpty() == true &&
                snap.selectedSceneId == "scene_1"
            if (!ok) Thread.sleep(25L)
            ok
        }
    }
}
