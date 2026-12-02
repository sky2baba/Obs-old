package com.example.model

import androidx.compose.runtime.Immutable

enum class SourceType(val displayName: String) {
    STREAM_LINK("Link Video"),
    AUDIO_MP3("MP3 / Audio"),
    ANIMATION_BACKGROUND("Animation Background"),
    WEBCAM("Webcam / Camera"),
    SCREEN_CAPTURE("Screen Capture"),
    IMAGE("Image"),
    LOGO("Logo"),
    TEXT("Text")
}

enum class AnimationCategory(val label: String) {
    WATER_AND_LAKE("Water & Lake"),
    MOUNTAINS_AND_NATURE("Mountains & Nature"),
    FLOWERS_AND_NATURE("Flowers & Nature"),
    OCEAN_AND_SKY("Ocean & Sky"),
    SPACE_AND_ABSTRACT("Space & Abstract"),
    VISUAL_EFFECTS("Visual Effects")
}

enum class AnimationPreset(
    val id: String,
    val label: String,
    val category: AnimationCategory
) {
    // Water and Lake
    MOVING_WATER("moving_water", "Moving Water", AnimationCategory.WATER_AND_LAKE),
    WATERFALLS("waterfalls", "Waterfalls", AnimationCategory.WATER_AND_LAKE),
    RIVER_FLOW("river_flow", "River Flow", AnimationCategory.WATER_AND_LAKE),
    LAKE_WAVES("lake_waves", "Lake Waves", AnimationCategory.WATER_AND_LAKE),
    RAIN("rain", "Rain", AnimationCategory.WATER_AND_LAKE),

    // Mountains and Nature
    MOVING_CLOUDS_MOUNTAIN("moving_clouds_mountain", "Moving Clouds", AnimationCategory.MOUNTAINS_AND_NATURE),
    MOUNTAINS("mountains", "Mountains", AnimationCategory.MOUNTAINS_AND_NATURE),
    FOG_AND_MIST("fog_and_mist", "Fog & Mist", AnimationCategory.MOUNTAINS_AND_NATURE),
    FORESTS("forests", "Forests", AnimationCategory.MOUNTAINS_AND_NATURE),
    SUNRISE_SUNSET("sunrise_sunset", "Sunrise & Sunset", AnimationCategory.MOUNTAINS_AND_NATURE),

    // Flowers and Nature
    FALLING_PETALS("falling_petals", "Falling Petals", AnimationCategory.FLOWERS_AND_NATURE),
    FALLING_LEAVES("falling_leaves", "Falling Leaves", AnimationCategory.FLOWERS_AND_NATURE),
    FLOATING_FLOWERS("floating_flowers", "Floating Flowers", AnimationCategory.FLOWERS_AND_NATURE),
    SNOW("snow", "Snow", AnimationCategory.FLOWERS_AND_NATURE),
    FIREFLIES("fireflies", "Fireflies", AnimationCategory.FLOWERS_AND_NATURE),

    // Ocean and Sky
    OCEAN_WAVES("ocean_waves", "Ocean Waves", AnimationCategory.OCEAN_AND_SKY),
    BEACH_SUNSET("beach_sunset", "Beach Sunset", AnimationCategory.OCEAN_AND_SKY),
    MOVING_CLOUDS_SKY("moving_clouds_sky", "Moving Clouds", AnimationCategory.OCEAN_AND_SKY),
    STARRY_SKY("starry_sky", "Starry Sky", AnimationCategory.OCEAN_AND_SKY),
    AURORA("aurora", "Aurora", AnimationCategory.OCEAN_AND_SKY),

    // Space and Abstract
    GALAXY("galaxy", "Galaxy", AnimationCategory.SPACE_AND_ABSTRACT),
    STARS("stars", "Stars", AnimationCategory.SPACE_AND_ABSTRACT),
    SPACE_PARTICLES("space_particles", "Space Particles", AnimationCategory.SPACE_AND_ABSTRACT),
    COLORFUL_MOVING_BG("colorful_moving_bg", "Colorful Moving", AnimationCategory.SPACE_AND_ABSTRACT),
    PARTICLE_ANIMATIONS("particle_animations", "Particle Animations", AnimationCategory.SPACE_AND_ABSTRACT),

    // Visual Effects
    LIGHT_EFFECTS("light_effects", "Light Effects", AnimationCategory.VISUAL_EFFECTS),
    SMOKE("smoke", "Smoke", AnimationCategory.VISUAL_EFFECTS),
    BUBBLES("bubbles", "Bubbles", AnimationCategory.VISUAL_EFFECTS),
    FLOATING_PARTICLES("floating_particles", "Floating Particles", AnimationCategory.VISUAL_EFFECTS),
    GLOWING_EFFECTS("glowing_effects", "Glowing Effects", AnimationCategory.VISUAL_EFFECTS);

    companion object {
        fun byCategory(category: AnimationCategory): List<AnimationPreset> =
            entries.filter { it.category == category }
    }
}

enum class TextScrollDirection(val label: String) {
    RIGHT_TO_LEFT("Right → Left"),
    LEFT_TO_RIGHT("Left → Right")
}

enum class TextAlignmentMode(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right")
}

enum class TextFontFamily(val label: String) {
    DEFAULT("Default"),
    SANS_SERIF("Sans"),
    SERIF("Serif"),
    MONOSPACE("Mono"),
    BOLD_CONDENSED("Condensed")
}

enum class MediaScaleMode(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    STRETCH("Stretch")
}

enum class SceneAudioSource(val label: String) {
    MAIN_MICROPHONE("Main microphone"),
    SCENE_MEDIA_AUDIO("Scene media audio")
}

enum class SceneTransitionMode(val label: String) {
    CUT("Cut (Instant)"),
    FADE("Fade (200 ms)")
}

enum class LinkExtractionMethod(val badgeLabel: String) {
    DIRECT("Direct stream"),
    EXTRACTED("Extracted stream"),
    ISOLATED("Isolated element"),
    LOCAL("Local media")
}

@Immutable
data class ObsSource(
    val id: String,
    val name: String,
    val type: SourceType,
    val isVisible: Boolean = true,
    val isLocked: Boolean = false,
    val opacity: Float = 1.0f,
    val rotationDegrees: Float = 0f,
    val textOverlay: String = "LIVE STREAM",
    val textColorHex: Long = 0xFFFFFFFF,
    val textBgColorHex: Long = 0xAA030A18,
    val textBgOpacity: Float = 0.72f,
    val textHasShadow: Boolean = true,
    val textAlignment: TextAlignmentMode = TextAlignmentMode.CENTER,
    val textFontFamily: TextFontFamily = TextFontFamily.DEFAULT,
    val textScrollDirection: TextScrollDirection = TextScrollDirection.RIGHT_TO_LEFT,
    val isTextScrolling: Boolean = false,
    val scrollSpeed: Float = 1.0f,
    val textSizeSp: Float = 12f,
    val textPosX: Float = 0.5f,
    val textPosY: Float = 0.88f,
    val animationCategory: AnimationCategory = AnimationCategory.WATER_AND_LAKE,
    val animationPreset: AnimationPreset = AnimationPreset.MOVING_WATER,
    val animationSpeed: Float = 1.0f,
    val animationBrightness: Float = 1.0f,
    val animationFullScreen: Boolean = true,
    val isAnimationPlaying: Boolean = true,
    val imageUri: String? = null,
    val logoUri: String? = null,
    val mediaUri: String? = null,
    val mediaPlaylist: List<String> = emptyList(),
    val currentMediaIndex: Int = 0,
    val isMediaPlaying: Boolean = true,
    val loopMedia: Boolean = true,
    val muteMedia: Boolean = false,
    val useFrontCamera: Boolean = true,
    val mediaScaleMode: MediaScaleMode = MediaScaleMode.FIT,
    val logoPosX: Float = 0.05f,
    val logoPosY: Float = 0.82f,
    val logoSizeDp: Int = 36,
    val webcamPosX: Float = 0.65f,
    val webcamPosY: Float = 0.05f,
    val webcamWidthPercent: Float = 0.34f,
    val isWebcamFullScreen: Boolean = false,
    // Generalized frame & Link Video transform/extraction state
    val posX: Float = 0f,
    val posY: Float = 0f,
    val widthFraction: Float = 1f,
    val heightFraction: Float = 1f,
    val isMirrored: Boolean = false,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 0f,
    val cropBottom: Float = 0f,
    val zoomScale: Float = 1f,
    val savedElementSelector: String? = null,
    val savedIframePath: String? = null,
    val linkHeadersJson: String? = null
) {
    val resolvedMediaPlaylist: List<String>
        get() = when {
            mediaPlaylist.isNotEmpty() -> mediaPlaylist
            !mediaUri.isNullOrBlank() -> listOf(mediaUri)
            else -> emptyList()
        }

    val activeMediaUri: String?
        get() {
            val list = resolvedMediaPlaylist
            if (list.isEmpty()) return mediaUri?.takeIf { it.isNotBlank() }
            return list[currentMediaIndex.coerceIn(0, list.lastIndex)]
        }

    fun displayTrackName(): String {
        val raw = activeMediaUri ?: return name
        val decoded = runCatching { android.net.Uri.decode(raw) }.getOrDefault(raw)
        val afterSlash = decoded.substringAfterLast('/').substringBefore('?')
        val afterColon = afterSlash.substringAfterLast(':')
        return afterColon.ifBlank { name }
    }
}

@Immutable
data class ObsScene(
    val id: String,
    val name: String,
    val isVisible: Boolean = true,
    val visualVariant: Int = 0,
    val audioSource: SceneAudioSource = SceneAudioSource.SCENE_MEDIA_AUDIO,
    val sources: List<ObsSource> = emptyList()
)

enum class StreamPlatform(
    val title: String,
    val defaultRtmpUrl: String
) {
    FACEBOOK("Facebook Live", "rtmps://live-api-s.facebook.com:443/rtmp/"),
    YOUTUBE("YouTube Live", "rtmp://a.rtmp.youtube.com/live2"),
    TWITCH("Twitch", "rtmp://live.twitch.tv/app"),
    CUSTOM("Custom RTMP", "")
}

enum class DestinationLiveStatus(val label: String) {
    IDLE("Idle"),
    CONNECTING("Connecting"),
    LIVE("Live"),
    RECONNECTING("Reconnecting"),
    ERROR("Error")
}

@Immutable
data class StreamDestination(
    val id: String,
    val platform: StreamPlatform,
    val slotNumber: Int,
    val displayName: String,
    val enabled: Boolean = false,
    val rtmpUrl: String = platform.defaultRtmpUrl,
    val streamKey: String = "",
    val liveStatus: DestinationLiveStatus = DestinationLiveStatus.IDLE,
    val statusDetail: String = "",
    val currentBitrateKbps: Int = 0
) {
    fun hasValidEndpoint(): Boolean {
        val url = rtmpUrl.trim()
        val key = streamKey.trim()
        val urlValid = (url.startsWith("rtmp://", ignoreCase = true) ||
            url.startsWith("rtmps://", ignoreCase = true)) && url.length > 10
        return urlValid && key.isNotEmpty()
    }
}

fun defaultStreamDestinations(): List<StreamDestination> = buildList {
    for (slot in 1..5) {
        add(
            StreamDestination(
                id = "fb_$slot",
                platform = StreamPlatform.FACEBOOK,
                slotNumber = slot,
                displayName = "Facebook Live $slot",
                rtmpUrl = StreamPlatform.FACEBOOK.defaultRtmpUrl
            )
        )
    }
    for (slot in 1..5) {
        add(
            StreamDestination(
                id = "yt_$slot",
                platform = StreamPlatform.YOUTUBE,
                slotNumber = slot,
                displayName = "YouTube Live $slot",
                rtmpUrl = StreamPlatform.YOUTUBE.defaultRtmpUrl
            )
        )
    }
    for (slot in 1..5) {
        add(
            StreamDestination(
                id = "tw_$slot",
                platform = StreamPlatform.TWITCH,
                slotNumber = slot,
                displayName = "Twitch $slot",
                rtmpUrl = StreamPlatform.TWITCH.defaultRtmpUrl
            )
        )
    }
    for (slot in 1..5) {
        add(
            StreamDestination(
                id = "custom_$slot",
                platform = StreamPlatform.CUSTOM,
                slotNumber = slot,
                displayName = "Custom RTMP $slot",
                rtmpUrl = ""
            )
        )
    }
}

enum class SettingsSectionId {
    STREAMING,
    ADVANCED,
    INTERFACE,
    ABOUT,
    FACEBOOK_PRODUCER
}

@Immutable
data class StudioSettings(
    // Streaming
    val bitrateKbps: Int = 1500,
    val streamingEncoder: String = "Hardware (MediaCodec)",
    val resolution: String = "720P (1280×720)",
    val fps: Int = 30,
    val keyframeIntervalSec: Int = 2,
    val streamingQuality: String = "Balanced",
    val audioSampleRateHz: Int = 48000,
    val audioChannels: Int = 2,
    val audioBitrateKbps: Int = 128,
    // Camera
    val cameraSelection: String = "Front Camera",
    // Advanced & Permanent A/V Sync / Automatic Recovery
    val hardwareAcceleration: Boolean = true,
    val performanceOptimization: Boolean = true,
    val networkSettings: String = "Auto",
    val singleMediaSource: Boolean = true,
    val commonMasterClock: Boolean = true,
    val timestampPreservation: Boolean = true,
    val audioBufferProtection: Boolean = true,
    val audioVideoAutoSync: Boolean = true,
    val playerPositionPreservation: Boolean = true,
    val automaticRecovery: Boolean = true,
    val networkReconnect: Boolean = true,
    // Interface
    val themeName: String = "Neon Blue",
    val previewQuality: String = "High",
    val animationEnabled: Boolean = true,
    val defaultSceneName: String = "Scene 1",
    val sceneTransition: SceneTransitionMode = SceneTransitionMode.CUT
) {
    fun resolutionDimensions(): Pair<Int, Int> = when {
        resolution.contains("1080") -> 1920 to 1080
        resolution.contains("720") -> 1280 to 720
        resolution.contains("540") -> 960 to 540
        resolution.contains("480") -> 854 to 480
        resolution.contains("360") -> 640 to 360
        resolution.contains("240") -> 426 to 240
        else -> 1280 to 720
    }
}

enum class StreamConnectionPhase {
    IDLE,
    CONNECTING,
    LIVE,
    RECONNECTING,
    DISCONNECTED,
    ERROR
}

@Immutable
data class MediaPlaybackState(
    val activeUri: String? = null,
    val currentTrackTitle: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isReady: Boolean = false,
    val errorMessage: String? = null,
    val isReconnectingVideo: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isMuted: Boolean = false,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0
)

@Immutable
data class BroadcastStats(
    val connectionPhase: StreamConnectionPhase = StreamConnectionPhase.IDLE,
    val isStreaming: Boolean = false,
    val elapsedStreamSeconds: Long = 0L,
    val activeBitrateKbps: Int = 0,
    val targetBitrateKbps: Int = 1500,
    val droppedFrames: Int = 0,
    val currentFps: Int = 30,
    val targetFps: Int = 30,
    val encoderOverloadCount: Int = 0,
    val isEncoderOverloaded: Boolean = false,
    val audioBufferUnderruns: Int = 0,
    val avSyncDriftMs: Long = 0L,
    val reconnectCount: Int = 0,
    val estimatedUploadMbps: Float? = null,
    val lastStatusNotice: String? = null,
    val connectionErrorMessage: String? = null
)

@Immutable
data class LinkSourceRuntimeStatus(
    val sourceId: String,
    val extractionMethod: LinkExtractionMethod = LinkExtractionMethod.DIRECT,
    val effectiveUrl: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val isReady: Boolean = false,
    val isBuffering: Boolean = false,
    val isReconnecting: Boolean = false,
    val isFrozen: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val requiresLogin: Boolean = false,
    val isDrmProtected: Boolean = false
) {
    val showPleaseWait: Boolean
        get() = isReconnecting || isFrozen
}

@Immutable
data class ObsUiState(
    val scenes: List<ObsScene> = defaultObsScenes(),
    val selectedSceneId: String = "scene_1",
    val destinations: List<StreamDestination> = defaultStreamDestinations(),
    val settings: StudioSettings = StudioSettings(),
    val stats: BroadcastStats = BroadcastStats(),
    val mediaPlayback: MediaPlaybackState = MediaPlaybackState(),
    val linkStatuses: Map<String, LinkSourceRuntimeStatus> = emptyMap(),
    val expandedSections: Set<SettingsSectionId> = setOf(
        SettingsSectionId.STREAMING,
        SettingsSectionId.ADVANCED,
        SettingsSectionId.INTERFACE,
        SettingsSectionId.ABOUT,
        SettingsSectionId.FACEBOOK_PRODUCER
    ),
    val hasCameraPermission: Boolean = false,
    val hasMicPermission: Boolean = false,
    val hasNotificationPermission: Boolean = false,
    val isBatteryOptimizationIgnored: Boolean = false
) {
    val activeScene: ObsScene
        get() = scenes.firstOrNull { it.id == selectedSceneId } ?: scenes.first()

    val previewScene: ObsScene
        get() = activeScene

    val enabledDestinationCount: Int
        get() = destinations.count { it.enabled }

    val configuredEnabledDestinations: List<StreamDestination>
        get() = destinations.filter { it.enabled && it.hasValidEndpoint() }

    val requiredUploadMbps: Float
        get() = (enabledDestinationCount * settings.bitrateKbps) / 1000f
}

fun defaultObsScenes(): List<ObsScene> = listOf(
    ObsScene(
        id = "scene_1",
        name = "Scene 1",
        visualVariant = 0,
        sources = listOf(
            ObsSource("src_stream_link", "Stream Link / Media", SourceType.STREAM_LINK, isVisible = true),
            ObsSource("src_webcam", "Webcam", SourceType.WEBCAM, isVisible = false),
            ObsSource("src_text", "Text", SourceType.TEXT, isVisible = true, textOverlay = "OBS STUDIO LIVE"),
            ObsSource("src_logo", "Logo", SourceType.LOGO, isVisible = true)
        )
    ),
    ObsScene(
        id = "scene_gaming",
        name = "Gaming",
        visualVariant = 1,
        sources = listOf(
            ObsSource("src_g_screen", "Screen Capture", SourceType.SCREEN_CAPTURE, isVisible = true),
            ObsSource("src_g_webcam", "Webcam", SourceType.WEBCAM, isVisible = true),
            ObsSource("src_g_text", "Text", SourceType.TEXT, isVisible = true, textOverlay = "GAMING LIVE"),
            ObsSource("src_g_logo", "Logo", SourceType.LOGO, isVisible = true)
        )
    ),
    ObsScene(
        id = "scene_brb",
        name = "BRB",
        visualVariant = 2,
        sources = listOf(
            ObsSource("src_b_image", "Image", SourceType.IMAGE, isVisible = true),
            ObsSource("src_b_text", "Text", SourceType.TEXT, isVisible = true, textOverlay = "BE RIGHT BACK"),
            ObsSource("src_b_logo", "Logo", SourceType.LOGO, isVisible = true)
        )
    ),
    ObsScene(
        id = "scene_ending",
        name = "Ending",
        visualVariant = 3,
        sources = listOf(
            ObsSource("src_e_image", "Image", SourceType.IMAGE, isVisible = true),
            ObsSource("src_e_text", "Text", SourceType.TEXT, isVisible = true, textOverlay = "THANKS FOR WATCHING"),
            ObsSource("src_e_logo", "Logo", SourceType.LOGO, isVisible = true)
        )
    )
)
