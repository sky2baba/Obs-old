package com.example

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.AnimatedBackgroundRenderer
import com.example.data.AnimationClockRegistry
import com.example.data.RtmpStreamerEngine
import com.example.data.SettingsRepository
import com.example.model.AnimationCategory
import com.example.model.AnimationPreset
import com.example.model.MediaScaleMode
import com.example.model.ObsSource
import com.example.model.ObsUiState
import com.example.model.SettingsSectionId
import com.example.model.SourceType
import com.example.model.StreamConnectionPhase
import com.example.model.StudioSettings
import com.example.model.TextAlignmentMode
import com.example.model.TextFontFamily
import com.example.model.TextScrollDirection
import com.example.ui.components.AddSourceDialog
import com.example.ui.screens.SettingsContent
import com.example.ui.theme.ObsStudioTheme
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
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UpgradeFeaturesTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `all 6 animation categories and 30 presets render dynamic motion frames`() {
        assertEquals(6, AnimationCategory.entries.size)
        assertEquals(30, AnimationPreset.entries.size)
        AnimationCategory.entries.forEach { cat ->
            assertEquals(5, AnimationPreset.byCategory(cat).size)
        }

        val bmp1 = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        val bmp2 = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
        val c1 = Canvas(bmp1)
        val c2 = Canvas(bmp2)
        val rect = RectF(0f, 0f, 160f, 90f)

        AnimationPreset.entries.forEach { preset ->
            bmp1.eraseColor(0)
            bmp2.eraseColor(0)
            AnimatedBackgroundRenderer.renderPreset(c1, preset, rect, timeSec = 0.25f)
            AnimatedBackgroundRenderer.renderPreset(c2, preset, rect, timeSec = 2.75f)

            var hasNonBlackPixel = false
            var diffCount = 0
            for (y in 0 until 90) {
                for (x in 0 until 160) {
                    val p1 = bmp1.getPixel(x, y)
                    val p2 = bmp2.getPixel(x, y)
                    if (p1 != 0) hasNonBlackPixel = true
                    if (p1 != p2) diffCount++
                }
            }
            assertTrue("Preset ${preset.id} drew nothing", hasNonBlackPixel)
            assertTrue("Preset ${preset.id} must visibly animate across time", diffCount > 0)
        }
        bmp1.recycle()
        bmp2.recycle()
    }

    @Test
    fun `animation clock registry advances pauses freezes and stops cleanly`() {
        val id = "clock_test_src"
        AnimationClockRegistry.reset(id)

        val t0 = AnimationClockRegistry.advanceAndGetSeconds(id, 1_000_000_000L, speed = 1.0f, isPlaying = true, loop = true)
        assertEquals(0f, t0, 0.001f)

        val t1 = AnimationClockRegistry.advanceAndGetSeconds(id, 1_100_000_000L, speed = 2.0f, isPlaying = true, loop = true)
        assertEquals(0.2f, t1, 0.01f)

        // Pausing must freeze accumulated phase
        val tPaused = AnimationClockRegistry.advanceAndGetSeconds(id, 1_200_000_000L, speed = 2.0f, isPlaying = false, loop = true)
        assertEquals(t1, tPaused, 0.001f)

        // Reset zeroes phase
        AnimationClockRegistry.reset(id)
        assertEquals(0f, AnimationClockRegistry.getCurrentSeconds(id), 0.001f)
    }

    @Test
    fun `rtmp streamer engine maintains shared monotonic master clock and rebases on reconnect`() {
        val engine = RtmpStreamerEngine()
        engine.rebaseTimelineForSession()
        val lastTs = AtomicInteger(0)

        val t1 = engine.computeMonotonicTimestampMs(1_000_000L, lastTs)
        val t2 = engine.computeMonotonicTimestampMs(1_000_033L, lastTs)
        val t3AudioBefore = engine.computeMonotonicTimestampMs(1_000_020L, lastTs)
        val t4 = engine.computeMonotonicTimestampMs(1_000_066L, lastTs)

        assertEquals(0, t1)
        assertEquals(33, t2)
        // Monotonic guard clamps backward sample to current head
        assertTrue(t3AudioBefore >= t2)
        assertEquals(66, t4)

        // Reconnect / restart rebases cleanly to 0 rather than reusing stale 66ms+ timestamps
        engine.rebaseTimelineForSession()
        val reconnectedTs = AtomicInteger(0)
        val postReconnectFirst = engine.computeMonotonicTimestampMs(5_000_500L, reconnectedTs)
        val postReconnectSecond = engine.computeMonotonicTimestampMs(5_000_533L, reconnectedTs)
        assertEquals(0, postReconnectFirst)
        assertEquals(33, postReconnectSecond)
    }

    @Test
    fun `viewmodel manages scrolling text mp3 animations source renaming duplication and layer order`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = ObsViewModel(app)

        // Studio defaults match 720p 30fps 2s IDR, 48kHz stereo 128kbps AAC, sync & recovery ON
        val defaults = StudioSettings()
        assertEquals(1280 to 720, defaults.resolutionDimensions())
        assertEquals(30, defaults.fps)
        assertEquals(2, defaults.keyframeIntervalSec)
        assertEquals(48000, defaults.audioSampleRateHz)
        assertEquals(2, defaults.audioChannels)
        assertEquals(128, defaults.audioBitrateKbps)
        assertTrue(defaults.singleMediaSource)
        assertTrue(defaults.commonMasterClock)
        assertTrue(defaults.timestampPreservation)
        assertTrue(defaults.audioBufferProtection)
        assertTrue(defaults.audioVideoAutoSync)
        assertTrue(defaults.playerPositionPreservation)
        assertTrue(defaults.automaticRecovery)
        assertTrue(defaults.networkReconnect)

        // Add Animation Background + Audio MP3 + two independent Scrolling Texts
        vm.addSourceToActiveScene(
            name = "Aurora BG",
            type = SourceType.ANIMATION_BACKGROUND,
            animationCategory = AnimationCategory.OCEAN_AND_SKY,
            animationPreset = AnimationPreset.AURORA,
            animationSpeed = 1.4f,
            animationBrightness = 1.2f,
            animationFullScreen = true,
            mediaScaleMode = MediaScaleMode.FILL
        )
        vm.addSourceToActiveScene(
            name = "LoFi Radio",
            type = SourceType.AUDIO_MP3,
            mediaUri = "content://audio/track_one.mp3",
            mediaPlaylist = listOf("content://audio/track_one.mp3", "content://audio/track_two.mp3"),
            loopMedia = true,
            muteMedia = false
        )
        vm.addSourceToActiveScene(
            name = "Ticker L2R",
            type = SourceType.TEXT,
            textOverlay = "WELCOME TO LIVE",
            textColorHex = 0xFF00E5FF,
            textBgColorHex = 0xFF000000,
            textBgOpacity = 0.8f,
            textHasShadow = true,
            textAlignment = TextAlignmentMode.LEFT,
            textFontFamily = TextFontFamily.MONOSPACE,
            textScrollDirection = TextScrollDirection.LEFT_TO_RIGHT,
            isTextScrolling = true,
            scrollSpeed = 1.5f,
            textPosX = 0.01f, // should clamp inside safe area
            textPosY = 0.99f  // should clamp inside safe area
        )

        val ticker = vm.uiState.value.activeScene.sources.first { it.name == "Ticker L2R" }
        assertTrue(ticker.textPosX in 0.03f..0.97f)
        assertTrue(ticker.textPosY in 0.05f..0.96f)
        assertEquals(TextScrollDirection.LEFT_TO_RIGHT, ticker.textScrollDirection)
        assertEquals(TextFontFamily.MONOSPACE, ticker.textFontFamily)

        // Rename & Duplicate source
        vm.renameSource(ticker.id, "Breaking Banner")
        assertTrue(vm.uiState.value.activeScene.sources.any { it.id == ticker.id && it.name == "Breaking Banner" })

        vm.duplicateSource(ticker.id)
        val duplicate = vm.uiState.value.activeScene.sources.first { it.name == "Breaking Banner (Copy)" }
        assertNotEquals(ticker.id, duplicate.id)

        // Move source down & verify strict index change
        val idxBefore = vm.uiState.value.activeScene.sources.indexOfFirst { it.id == ticker.id }
        vm.moveSource(ticker.id, moveUp = false)
        val idxAfter = vm.uiState.value.activeScene.sources.indexOfFirst { it.id == ticker.id }
        assertEquals(idxBefore + 1, idxAfter)

        // MP3 playlist track title & controls work independently
        val mp3 = vm.uiState.value.activeScene.sources.first { it.name == "LoFi Radio" }
        assertEquals("track_one.mp3", mp3.displayTrackName())
        vm.nextMediaTrack(mp3.id)
        assertEquals("track_two.mp3", vm.uiState.value.activeScene.sources.first { it.id == mp3.id }.displayTrackName())

        // Animation Play/Pause/Stop state
        val anim = vm.uiState.value.activeScene.sources.first { it.name == "Aurora BG" }
        vm.setAnimationPlayState(anim.id, playing = false)
        assertFalse(vm.uiState.value.activeScene.sources.first { it.id == anim.id }.isAnimationPlaying)
        vm.setAnimationPlayState(anim.id, playing = true)
        assertTrue(vm.uiState.value.activeScene.sources.first { it.id == anim.id }.isAnimationPlaying)

        // Clean up
        vm.resetDefaultScenes()
    }

    @Test
    fun `settings repository persists new scrolling text animation and sync flags`(): Unit = runBlocking(Dispatchers.IO) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val repo = SettingsRepository(app)

        val customSettings = StudioSettings(
            audioSampleRateHz = 48000,
            audioChannels = 2,
            audioBitrateKbps = 128,
            automaticRecovery = true,
            networkReconnect = true,
            commonMasterClock = true,
            audioVideoAutoSync = true
        )
        val customScene = com.example.model.ObsScene(
            id = "scene_persist",
            name = "Persist Show",
            sources = listOf(
                ObsSource(
                    id = "s_anim",
                    name = "Galaxy BG",
                    type = SourceType.ANIMATION_BACKGROUND,
                    animationCategory = AnimationCategory.SPACE_AND_ABSTRACT,
                    animationPreset = AnimationPreset.GALAXY,
                    animationSpeed = 1.75f,
                    animationBrightness = 1.3f,
                    animationFullScreen = true
                ),
                ObsSource(
                    id = "s_txt",
                    name = "News Ticker",
                    type = SourceType.TEXT,
                    textOverlay = "HELLO WORLD",
                    textScrollDirection = TextScrollDirection.LEFT_TO_RIGHT,
                    textFontFamily = TextFontFamily.SERIF,
                    textAlignment = TextAlignmentMode.RIGHT,
                    isTextScrolling = true
                ),
                ObsSource(
                    id = "s_mp3",
                    name = "Music",
                    type = SourceType.AUDIO_MP3,
                    mediaUri = "content://audio/song.mp3",
                    mediaPlaylist = listOf("content://audio/song.mp3")
                )
            )
        )

        repo.saveStudioState(
            scenes = listOf(customScene),
            destinations = com.example.model.defaultStreamDestinations(),
            selectedSceneId = "scene_persist",
            expandedSections = SettingsSectionId.entries.toSet(),
            settings = customSettings
        )
        val restored = withTimeout(2000L) { repo.snapshotFlow.first() }
        val rScene = restored.scenes.first { it.id == "scene_persist" }
        val rAnim = rScene.sources.first { it.id == "s_anim" }
        val rText = rScene.sources.first { it.id == "s_txt" }
        val rMp3 = rScene.sources.first { it.id == "s_mp3" }

        assertEquals(AnimationCategory.SPACE_AND_ABSTRACT, rAnim.animationCategory)
        assertEquals(AnimationPreset.GALAXY, rAnim.animationPreset)
        assertEquals(1.75f, rAnim.animationSpeed, 0.001f)
        assertEquals(TextScrollDirection.LEFT_TO_RIGHT, rText.textScrollDirection)
        assertEquals(TextFontFamily.SERIF, rText.textFontFamily)
        assertEquals(TextAlignmentMode.RIGHT, rText.textAlignment)
        assertEquals(SourceType.AUDIO_MP3, rMp3.type)
        assertEquals(48000, restored.settings.audioSampleRateHz)
        assertTrue(restored.settings.automaticRecovery)

        // Reset defaults
        repo.saveStudioState(
            scenes = com.example.model.defaultObsScenes(),
            destinations = com.example.model.defaultStreamDestinations(),
            selectedSceneId = "scene_1",
            expandedSections = SettingsSectionId.entries.toSet(),
            settings = StudioSettings()
        )
    }

    @Test
    fun `settings screen shows audio profile and permanent av sync and auto recovery toggles in 4 cards`() {
        composeRule.setContent {
            ObsStudioTheme {
                SettingsContent(
                    state = ObsUiState(
                        expandedSections = setOf(
                            SettingsSectionId.STREAMING,
                            SettingsSectionId.ADVANCED
                        )
                    ),
                    onBackClick = {},
                    onToggleSection = {},
                    onUpdateSettings = {},
                    onOpenPicker = { _, _, _, _ -> },
                    onOpenCustomBitrateDialog = {},
                    onOpenPermissionsDialog = {},
                    onRequestBatteryOptimizationExemption = {}
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_audio_profile_row").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("AAC • 48000 Hz • Stereo • 128 kbps").assertIsDisplayed()
        composeRule.onNodeWithText("Common Master Clock").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Audio-Video Auto Sync").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Automatic Recovery").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Network Reconnect").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Audio Mixer").assertDoesNotExist()
        composeRule.onNodeWithText("Recording").assertDoesNotExist()
    }

    @Test
    fun `add source dialog exposes scrolling text animation background and mp3 audio panels`() {
        composeRule.setContent {
            ObsStudioTheme {
                AddSourceDialog(
                    onDismiss = {},
                    onPickImageForSource = {},
                    onPickLogoForSource = {},
                    onPickMediaVideoForSource = {},
                    onPickMediaFileForSource = {},
                    pendingImageUri = null,
                    pendingLogoUri = null,
                    pendingMediaUri = null,
                    onAddSource = {}
                )
            }
        }
        composeRule.waitForIdle()

        // Default remains STREAM_LINK
        composeRule.onNodeWithTag("stream_link_url_input").performScrollTo().assertIsDisplayed()

        // Switch to MP3 / Audio
        composeRule.onNodeWithTag("source_type_option_audio_mp3").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pick_mp3_files_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("mp3_url_input").performScrollTo().assertIsDisplayed()

        // Switch to Animation Background
        composeRule.onNodeWithTag("source_type_option_animation_background").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("animation_live_preview").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("anim_play_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("anim_pause_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("anim_stop_button").performScrollTo().assertIsDisplayed()

        // Switch to Scrolling Text
        composeRule.onNodeWithTag("source_type_option_text").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("text_live_preview_box").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("text_scrolling_switch").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `stream connection phase enum includes all accurate connection states`() {
        assertEquals(6, StreamConnectionPhase.entries.size)
        assertTrue(StreamConnectionPhase.DISCONNECTED in StreamConnectionPhase.entries)
        assertTrue(StreamConnectionPhase.ERROR in StreamConnectionPhase.entries)
    }
}
