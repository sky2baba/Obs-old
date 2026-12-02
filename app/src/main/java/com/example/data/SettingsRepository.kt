package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.model.AnimationCategory
import com.example.model.AnimationPreset
import com.example.model.MediaScaleMode
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.SceneAudioSource
import com.example.model.SceneTransitionMode
import com.example.model.SettingsSectionId
import com.example.model.SourceType
import com.example.model.StreamDestination
import com.example.model.StreamPlatform
import com.example.model.StudioSettings
import com.example.model.TextAlignmentMode
import com.example.model.TextFontFamily
import com.example.model.TextScrollDirection
import com.example.model.defaultObsScenes
import com.example.model.defaultStreamDestinations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private object ObsDataStoreProvider {
    private val stores = ConcurrentHashMap<String, DataStore<Preferences>>()
    private val writeMutexes = ConcurrentHashMap<String, Mutex>()

    fun get(context: Context): DataStore<Preferences> {
        val appCtx = context.applicationContext ?: context
        val file = appCtx.preferencesDataStoreFile("obs_studio_settings")
        return stores.getOrPut(file.absolutePath) {
            PreferenceDataStoreFactory.create(
                produceFile = { file }
            )
        }
    }

    fun mutex(context: Context): Mutex {
        val appCtx = context.applicationContext ?: context
        val path = appCtx.preferencesDataStoreFile("obs_studio_settings").absolutePath
        return writeMutexes.getOrPut(path) { Mutex() }
    }
}

private val Context.obsDataStore: DataStore<Preferences>
    get() = ObsDataStoreProvider.get(this)

data class PersistedStudioSnapshot(
    val settings: StudioSettings,
    val scenes: List<ObsScene>,
    val destinations: List<StreamDestination>,
    val selectedSceneId: String,
    val expandedSections: Set<SettingsSectionId>,
    val hasSavedLayout: Boolean,
    val activeStreamRecovery: Boolean
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val BITRATE_KBPS = intPreferencesKey("bitrate_kbps")
        val STREAMING_ENCODER = stringPreferencesKey("streaming_encoder")
        val RESOLUTION = stringPreferencesKey("resolution")
        val FPS = intPreferencesKey("fps")
        val KEYFRAME_INTERVAL = intPreferencesKey("keyframe_interval_sec")
        val STREAMING_QUALITY = stringPreferencesKey("streaming_quality")
        val CAMERA_SELECTION = stringPreferencesKey("camera_selection")

        val HARDWARE_ACCEL = booleanPreferencesKey("hardware_accel")
        val PERF_OPTIMIZATION = booleanPreferencesKey("perf_optimization")
        val NETWORK_SETTINGS = stringPreferencesKey("network_settings")
        val AUDIO_SAMPLE_RATE = intPreferencesKey("audio_sample_rate_hz")
        val AUDIO_CHANNELS = intPreferencesKey("audio_channels")
        val AUDIO_BITRATE_KBPS = intPreferencesKey("audio_bitrate_kbps")
        val SINGLE_MEDIA_SOURCE = booleanPreferencesKey("single_media_source")
        val COMMON_MASTER_CLOCK = booleanPreferencesKey("common_master_clock")
        val TIMESTAMP_PRESERVATION = booleanPreferencesKey("timestamp_preservation")
        val AUDIO_BUFFER_PROTECTION = booleanPreferencesKey("audio_buffer_protection")
        val AV_AUTO_SYNC = booleanPreferencesKey("audio_video_auto_sync")
        val PLAYER_POS_PRESERVATION = booleanPreferencesKey("player_position_preservation")
        val AUTOMATIC_RECOVERY = booleanPreferencesKey("automatic_recovery")
        val NETWORK_RECONNECT = booleanPreferencesKey("network_reconnect")

        val THEME_NAME = stringPreferencesKey("theme_name")
        val PREVIEW_QUALITY = stringPreferencesKey("preview_quality")
        val ANIMATION_ENABLED = booleanPreferencesKey("animation_enabled")
        val DEFAULT_SCENE_NAME = stringPreferencesKey("default_scene_name")
        val SCENE_TRANSITION = stringPreferencesKey("scene_transition")

        val SCENES_JSON = stringPreferencesKey("scenes_json")
        val DESTINATIONS_JSON = stringPreferencesKey("destinations_json")
        val SELECTED_SCENE_ID = stringPreferencesKey("selected_scene_id")
        val EXPANDED_SECTIONS = stringPreferencesKey("expanded_sections")
        val ACTIVE_STREAM_RECOVERY = booleanPreferencesKey("active_stream_recovery")
    }

    val snapshotFlow: Flow<PersistedStudioSnapshot> = context.obsDataStore.data.map { prefs ->
        val settings = readSettings(prefs)
        val scenesJson = prefs[Keys.SCENES_JSON]
        val scenes = scenesJson?.let { decodeScenes(it) }?.takeIf { it.isNotEmpty() } ?: defaultObsScenes()
        val destJson = prefs[Keys.DESTINATIONS_JSON]
        val destinations = destJson?.let { decodeDestinations(it) } ?: defaultStreamDestinations()
        val fallbackSceneId = scenes.first().id
        val savedSelectedId = prefs[Keys.SELECTED_SCENE_ID]?.takeIf { id -> scenes.any { it.id == id } }
        val expanded = prefs[Keys.EXPANDED_SECTIONS]?.let { decodeSections(it) }
            ?.let { saved -> if (SettingsSectionId.FACEBOOK_PRODUCER !in saved) saved + SettingsSectionId.FACEBOOK_PRODUCER else saved }
            ?: SettingsSectionId.entries.toSet()

        PersistedStudioSnapshot(
            settings = settings,
            scenes = scenes,
            destinations = destinations,
            selectedSceneId = savedSelectedId ?: fallbackSceneId,
            expandedSections = expanded,
            hasSavedLayout = scenesJson != null || savedSelectedId != null,
            activeStreamRecovery = prefs[Keys.ACTIVE_STREAM_RECOVERY] ?: false
        )
    }

    suspend fun getLatestSnapshot(): PersistedStudioSnapshot = snapshotFlow.first()

    suspend fun updateSettings(transform: (StudioSettings) -> StudioSettings) {
        withContext(Dispatchers.IO + NonCancellable) {
            ObsDataStoreProvider.mutex(context).withLock {
                context.obsDataStore.edit { prefs ->
                    val current = readSettings(prefs)
                    val updated = transform(current)
                    writeSettings(prefs, updated)
                }
            }
        }
    }

    suspend fun saveDestinations(destinations: List<StreamDestination>) {
        withContext(Dispatchers.IO + NonCancellable) {
            ObsDataStoreProvider.mutex(context).withLock {
                context.obsDataStore.edit { prefs ->
                    prefs[Keys.DESTINATIONS_JSON] = encodeDestinations(destinations)
                }
            }
        }
    }

    suspend fun setActiveStreamRecovery(active: Boolean) {
        withContext(Dispatchers.IO + NonCancellable) {
            ObsDataStoreProvider.mutex(context).withLock {
                context.obsDataStore.edit { prefs ->
                    prefs[Keys.ACTIVE_STREAM_RECOVERY] = active
                }
            }
        }
    }

    suspend fun saveStudioState(
        scenes: List<ObsScene>,
        destinations: List<StreamDestination>,
        selectedSceneId: String,
        expandedSections: Set<SettingsSectionId>,
        settings: StudioSettings? = null
    ) {
        withContext(Dispatchers.IO + NonCancellable) {
            ObsDataStoreProvider.mutex(context).withLock {
                context.obsDataStore.edit { prefs ->
                    prefs[Keys.SCENES_JSON] = encodeScenes(scenes)
                    prefs[Keys.DESTINATIONS_JSON] = encodeDestinations(destinations)
                    prefs[Keys.SELECTED_SCENE_ID] = selectedSceneId
                    prefs[Keys.EXPANDED_SECTIONS] = expandedSections.joinToString(",") { it.name }
                    if (settings != null) {
                        writeSettings(prefs, settings)
                    }
                }
            }
        }
    }

    private fun writeSettings(prefs: androidx.datastore.preferences.core.MutablePreferences, s: StudioSettings) {
        prefs[Keys.BITRATE_KBPS] = s.bitrateKbps
        prefs[Keys.STREAMING_ENCODER] = s.streamingEncoder
        prefs[Keys.RESOLUTION] = s.resolution
        prefs[Keys.FPS] = s.fps
        prefs[Keys.KEYFRAME_INTERVAL] = s.keyframeIntervalSec
        prefs[Keys.STREAMING_QUALITY] = s.streamingQuality
        prefs[Keys.AUDIO_SAMPLE_RATE] = s.audioSampleRateHz
        prefs[Keys.AUDIO_CHANNELS] = s.audioChannels
        prefs[Keys.AUDIO_BITRATE_KBPS] = s.audioBitrateKbps
        prefs[Keys.CAMERA_SELECTION] = s.cameraSelection
        prefs[Keys.HARDWARE_ACCEL] = s.hardwareAcceleration
        prefs[Keys.PERF_OPTIMIZATION] = s.performanceOptimization
        prefs[Keys.NETWORK_SETTINGS] = s.networkSettings
        prefs[Keys.SINGLE_MEDIA_SOURCE] = s.singleMediaSource
        prefs[Keys.COMMON_MASTER_CLOCK] = s.commonMasterClock
        prefs[Keys.TIMESTAMP_PRESERVATION] = s.timestampPreservation
        prefs[Keys.AUDIO_BUFFER_PROTECTION] = s.audioBufferProtection
        prefs[Keys.AV_AUTO_SYNC] = s.audioVideoAutoSync
        prefs[Keys.PLAYER_POS_PRESERVATION] = s.playerPositionPreservation
        prefs[Keys.AUTOMATIC_RECOVERY] = s.automaticRecovery
        prefs[Keys.NETWORK_RECONNECT] = s.networkReconnect
        prefs[Keys.THEME_NAME] = s.themeName
        prefs[Keys.PREVIEW_QUALITY] = s.previewQuality
        prefs[Keys.ANIMATION_ENABLED] = s.animationEnabled
        prefs[Keys.DEFAULT_SCENE_NAME] = s.defaultSceneName
        prefs[Keys.SCENE_TRANSITION] = s.sceneTransition.name
    }

    private fun readSettings(prefs: Preferences): StudioSettings {
        val defaults = StudioSettings()
        val transitionName = prefs[Keys.SCENE_TRANSITION] ?: defaults.sceneTransition.name
        val transition = SceneTransitionMode.entries.firstOrNull { it.name == transitionName }
            ?: defaults.sceneTransition
        return StudioSettings(
            bitrateKbps = prefs[Keys.BITRATE_KBPS] ?: defaults.bitrateKbps,
            streamingEncoder = prefs[Keys.STREAMING_ENCODER] ?: defaults.streamingEncoder,
            resolution = prefs[Keys.RESOLUTION] ?: defaults.resolution,
            fps = prefs[Keys.FPS] ?: defaults.fps,
            keyframeIntervalSec = prefs[Keys.KEYFRAME_INTERVAL] ?: defaults.keyframeIntervalSec,
            streamingQuality = prefs[Keys.STREAMING_QUALITY] ?: defaults.streamingQuality,
            audioSampleRateHz = prefs[Keys.AUDIO_SAMPLE_RATE] ?: defaults.audioSampleRateHz,
            audioChannels = prefs[Keys.AUDIO_CHANNELS] ?: defaults.audioChannels,
            audioBitrateKbps = prefs[Keys.AUDIO_BITRATE_KBPS] ?: defaults.audioBitrateKbps,
            cameraSelection = prefs[Keys.CAMERA_SELECTION] ?: defaults.cameraSelection,
            hardwareAcceleration = prefs[Keys.HARDWARE_ACCEL] ?: defaults.hardwareAcceleration,
            performanceOptimization = prefs[Keys.PERF_OPTIMIZATION] ?: defaults.performanceOptimization,
            networkSettings = prefs[Keys.NETWORK_SETTINGS] ?: defaults.networkSettings,
            singleMediaSource = prefs[Keys.SINGLE_MEDIA_SOURCE] ?: defaults.singleMediaSource,
            commonMasterClock = prefs[Keys.COMMON_MASTER_CLOCK] ?: defaults.commonMasterClock,
            timestampPreservation = prefs[Keys.TIMESTAMP_PRESERVATION] ?: defaults.timestampPreservation,
            audioBufferProtection = prefs[Keys.AUDIO_BUFFER_PROTECTION] ?: defaults.audioBufferProtection,
            audioVideoAutoSync = prefs[Keys.AV_AUTO_SYNC] ?: defaults.audioVideoAutoSync,
            playerPositionPreservation = prefs[Keys.PLAYER_POS_PRESERVATION] ?: defaults.playerPositionPreservation,
            automaticRecovery = prefs[Keys.AUTOMATIC_RECOVERY] ?: defaults.automaticRecovery,
            networkReconnect = prefs[Keys.NETWORK_RECONNECT] ?: defaults.networkReconnect,
            themeName = prefs[Keys.THEME_NAME] ?: defaults.themeName,
            previewQuality = prefs[Keys.PREVIEW_QUALITY] ?: defaults.previewQuality,
            animationEnabled = prefs[Keys.ANIMATION_ENABLED] ?: defaults.animationEnabled,
            defaultSceneName = prefs[Keys.DEFAULT_SCENE_NAME] ?: defaults.defaultSceneName,
            sceneTransition = transition
        )
    }

    private fun encodeDestinations(destinations: List<StreamDestination>): String {
        val arr = JSONArray()
        destinations.forEach { d ->
            val obj = JSONObject()
            obj.put("id", d.id)
            obj.put("platform", d.platform.name)
            obj.put("slotNumber", d.slotNumber)
            obj.put("displayName", d.displayName)
            obj.put("enabled", d.enabled)
            obj.put("rtmpUrl", d.rtmpUrl)
            obj.put("streamKeyEnc", KeystoreCrypto.encrypt(d.streamKey))
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeDestinations(raw: String): List<StreamDestination> {
        val defaults = defaultStreamDestinations()
        val parsed = runCatching {
            val arr = JSONArray(raw)
            val mapById = HashMap<String, StreamDestination>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optString("id", "")
                val platformName = obj.optString("platform", StreamPlatform.CUSTOM.name)
                val platform = StreamPlatform.entries.firstOrNull { it.name == platformName } ?: StreamPlatform.CUSTOM
                val slotNumber = obj.optInt("slotNumber", 1)
                val displayName = obj.optString("displayName", "${platform.title} $slotNumber")
                val enabled = obj.optBoolean("enabled", false)
                val rtmpUrl = obj.optString("rtmpUrl", platform.defaultRtmpUrl)
                val encKey = obj.optString("streamKeyEnc", "")
                val key = if (encKey.isNotEmpty()) KeystoreCrypto.decrypt(encKey) else ""
                if (id.isNotEmpty()) {
                    mapById[id] = StreamDestination(
                        id = id,
                        platform = platform,
                        slotNumber = slotNumber,
                        displayName = displayName,
                        enabled = enabled,
                        rtmpUrl = rtmpUrl,
                        streamKey = key
                    )
                }
            }
            defaults.map { def -> mapById[def.id] ?: def }
        }.getOrNull()
        return parsed ?: defaults
    }

    private fun encodeScenes(scenes: List<ObsScene>): String {
        val arr = JSONArray()
        scenes.forEach { scene ->
            val obj = JSONObject()
            obj.put("id", scene.id)
            obj.put("name", scene.name)
            obj.put("isVisible", scene.isVisible)
            obj.put("visualVariant", scene.visualVariant)
            obj.put("audioSource", scene.audioSource.name)
            val srcArr = JSONArray()
            scene.sources.forEach { src ->
                val sObj = JSONObject()
                sObj.put("id", src.id)
                sObj.put("name", src.name)
                sObj.put("type", src.type.name)
                sObj.put("isVisible", src.isVisible)
                sObj.put("isLocked", src.isLocked)
                sObj.put("opacity", src.opacity.toDouble())
                sObj.put("rotationDegrees", src.rotationDegrees.toDouble())
                sObj.put("textOverlay", src.textOverlay)
                sObj.put("textColorHex", src.textColorHex)
                sObj.put("textBgColorHex", src.textBgColorHex)
                sObj.put("textBgOpacity", src.textBgOpacity.toDouble())
                sObj.put("textHasShadow", src.textHasShadow)
                sObj.put("textAlignment", src.textAlignment.name)
                sObj.put("textFontFamily", src.textFontFamily.name)
                sObj.put("textScrollDirection", src.textScrollDirection.name)
                sObj.put("isTextScrolling", src.isTextScrolling)
                sObj.put("scrollSpeed", src.scrollSpeed.toDouble())
                sObj.put("textSizeSp", src.textSizeSp.toDouble())
                sObj.put("textPosX", src.textPosX.toDouble())
                sObj.put("textPosY", src.textPosY.toDouble())
                sObj.put("animationCategory", src.animationCategory.name)
                sObj.put("animationPreset", src.animationPreset.name)
                sObj.put("animationSpeed", src.animationSpeed.toDouble())
                sObj.put("animationBrightness", src.animationBrightness.toDouble())
                sObj.put("animationFullScreen", src.animationFullScreen)
                sObj.put("isAnimationPlaying", src.isAnimationPlaying)
                if (src.imageUri != null) sObj.put("imageUri", src.imageUri)
                if (src.logoUri != null) sObj.put("logoUri", src.logoUri)
                if (src.mediaUri != null) sObj.put("mediaUri", src.mediaUri)
                val plArr = JSONArray()
                src.mediaPlaylist.forEach { plArr.put(it) }
                sObj.put("mediaPlaylist", plArr)
                sObj.put("currentMediaIndex", src.currentMediaIndex)
                sObj.put("isMediaPlaying", src.isMediaPlaying)
                sObj.put("loopMedia", src.loopMedia)
                sObj.put("muteMedia", src.muteMedia)
                sObj.put("useFrontCamera", src.useFrontCamera)
                sObj.put("mediaScaleMode", src.mediaScaleMode.name)
                sObj.put("logoPosX", src.logoPosX.toDouble())
                sObj.put("logoPosY", src.logoPosY.toDouble())
                sObj.put("logoSizeDp", src.logoSizeDp)
                sObj.put("webcamPosX", src.webcamPosX.toDouble())
                sObj.put("webcamPosY", src.webcamPosY.toDouble())
                sObj.put("webcamWidthPercent", src.webcamWidthPercent.toDouble())
                sObj.put("isWebcamFullScreen", src.isWebcamFullScreen)
                sObj.put("posX", src.posX.toDouble())
                sObj.put("posY", src.posY.toDouble())
                sObj.put("widthFraction", src.widthFraction.toDouble())
                sObj.put("heightFraction", src.heightFraction.toDouble())
                sObj.put("isMirrored", src.isMirrored)
                sObj.put("cropLeft", src.cropLeft.toDouble())
                sObj.put("cropTop", src.cropTop.toDouble())
                sObj.put("cropRight", src.cropRight.toDouble())
                sObj.put("cropBottom", src.cropBottom.toDouble())
                sObj.put("zoomScale", src.zoomScale.toDouble())
                if (src.savedElementSelector != null) sObj.put("savedElementSelector", src.savedElementSelector)
                if (src.savedIframePath != null) sObj.put("savedIframePath", src.savedIframePath)
                if (src.linkHeadersJson != null) sObj.put("linkHeadersJson", src.linkHeadersJson)
                srcArr.put(sObj)
            }
            obj.put("sources", srcArr)
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeScenes(raw: String): List<ObsScene>? = runCatching {
        val arr = JSONArray(raw)
        val out = mutableListOf<ObsScene>()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val srcArr = obj.optJSONArray("sources") ?: JSONArray()
            val sources = mutableListOf<ObsSource>()
            for (j in 0 until srcArr.length()) {
                val sObj = srcArr.getJSONObject(j)
                val rawTypeName = sObj.optString("type", SourceType.WEBCAM.name)
                val typeName = if (rawTypeName == "MEDIA") SourceType.STREAM_LINK.name else rawTypeName
                val type = SourceType.entries.firstOrNull { it.name == typeName } ?: SourceType.WEBCAM
                val plArr = sObj.optJSONArray("mediaPlaylist")
                val playlist = buildList {
                    if (plArr != null) {
                        for (k in 0 until plArr.length()) {
                            val item = plArr.optString(k, "")
                            if (item.isNotEmpty()) add(item)
                        }
                    }
                }
                sources.add(
                    ObsSource(
                        id = sObj.getString("id"),
                        name = sObj.getString("name"),
                        type = type,
                        isVisible = sObj.optBoolean("isVisible", true),
                        isLocked = sObj.optBoolean("isLocked", false),
                        opacity = sObj.optDouble("opacity", 1.0).toFloat(),
                        rotationDegrees = sObj.optDouble("rotationDegrees", 0.0).toFloat(),
                        textOverlay = sObj.optString("textOverlay", "LIVE STREAM"),
                        textColorHex = sObj.optLong("textColorHex", 0xFFFFFFFFL),
                        textBgColorHex = sObj.optLong("textBgColorHex", 0xAA030A18L),
                        textBgOpacity = sObj.optDouble("textBgOpacity", 0.72).toFloat(),
                        textHasShadow = sObj.optBoolean("textHasShadow", true),
                        textAlignment = TextAlignmentMode.entries.firstOrNull {
                            it.name == sObj.optString("textAlignment", TextAlignmentMode.CENTER.name)
                        } ?: TextAlignmentMode.CENTER,
                        textFontFamily = TextFontFamily.entries.firstOrNull {
                            it.name == sObj.optString("textFontFamily", TextFontFamily.DEFAULT.name)
                        } ?: TextFontFamily.DEFAULT,
                        textScrollDirection = TextScrollDirection.entries.firstOrNull {
                            it.name == sObj.optString("textScrollDirection", TextScrollDirection.RIGHT_TO_LEFT.name)
                        } ?: TextScrollDirection.RIGHT_TO_LEFT,
                        isTextScrolling = sObj.optBoolean("isTextScrolling", false),
                        scrollSpeed = sObj.optDouble("scrollSpeed", 1.0).toFloat(),
                        textSizeSp = sObj.optDouble("textSizeSp", 12.0).toFloat(),
                        textPosX = sObj.optDouble("textPosX", 0.5).toFloat(),
                        textPosY = sObj.optDouble("textPosY", 0.88).toFloat(),
                        animationCategory = AnimationCategory.entries.firstOrNull {
                            it.name == sObj.optString("animationCategory", AnimationCategory.WATER_AND_LAKE.name)
                        } ?: AnimationCategory.WATER_AND_LAKE,
                        animationPreset = AnimationPreset.entries.firstOrNull {
                            it.name == sObj.optString("animationPreset", AnimationPreset.MOVING_WATER.name)
                        } ?: AnimationPreset.MOVING_WATER,
                        animationSpeed = sObj.optDouble("animationSpeed", 1.0).toFloat(),
                        animationBrightness = sObj.optDouble("animationBrightness", 1.0).toFloat(),
                        animationFullScreen = sObj.optBoolean("animationFullScreen", true),
                        isAnimationPlaying = sObj.optBoolean("isAnimationPlaying", true),
                        imageUri = if (!sObj.isNull("imageUri")) sObj.optString("imageUri") else null,
                        logoUri = if (!sObj.isNull("logoUri")) sObj.optString("logoUri") else null,
                        mediaUri = if (!sObj.isNull("mediaUri")) sObj.optString("mediaUri") else null,
                        mediaPlaylist = playlist,
                        currentMediaIndex = sObj.optInt("currentMediaIndex", 0),
                        isMediaPlaying = sObj.optBoolean("isMediaPlaying", true),
                        loopMedia = sObj.optBoolean("loopMedia", true),
                        muteMedia = sObj.optBoolean("muteMedia", false),
                        useFrontCamera = sObj.optBoolean("useFrontCamera", true),
                        mediaScaleMode = MediaScaleMode.entries.firstOrNull {
                            it.name == sObj.optString("mediaScaleMode", MediaScaleMode.FIT.name)
                        } ?: MediaScaleMode.FIT,
                        logoPosX = sObj.optDouble("logoPosX", 0.05).toFloat(),
                        logoPosY = sObj.optDouble("logoPosY", 0.82).toFloat(),
                        logoSizeDp = sObj.optInt("logoSizeDp", 36),
                        webcamPosX = sObj.optDouble("webcamPosX", 0.65).toFloat(),
                        webcamPosY = sObj.optDouble("webcamPosY", 0.05).toFloat(),
                        webcamWidthPercent = sObj.optDouble("webcamWidthPercent", 0.34).toFloat(),
                        isWebcamFullScreen = sObj.optBoolean("isWebcamFullScreen", false),
                        posX = sObj.optDouble("posX", 0.0).toFloat(),
                        posY = sObj.optDouble("posY", 0.0).toFloat(),
                        widthFraction = sObj.optDouble("widthFraction", 1.0).toFloat(),
                        heightFraction = sObj.optDouble("heightFraction", 1.0).toFloat(),
                        isMirrored = sObj.optBoolean("isMirrored", false),
                        cropLeft = sObj.optDouble("cropLeft", 0.0).toFloat(),
                        cropTop = sObj.optDouble("cropTop", 0.0).toFloat(),
                        cropRight = sObj.optDouble("cropRight", 0.0).toFloat(),
                        cropBottom = sObj.optDouble("cropBottom", 0.0).toFloat(),
                        zoomScale = sObj.optDouble("zoomScale", 1.0).toFloat(),
                        savedElementSelector = if (!sObj.isNull("savedElementSelector")) sObj.optString("savedElementSelector") else null,
                        savedIframePath = if (!sObj.isNull("savedIframePath")) sObj.optString("savedIframePath") else null,
                        linkHeadersJson = if (!sObj.isNull("linkHeadersJson")) sObj.optString("linkHeadersJson") else null
                    )
                )
            }
            val audioSourceName = obj.optString("audioSource", SceneAudioSource.SCENE_MEDIA_AUDIO.name)
            val audioSource = SceneAudioSource.entries.firstOrNull { it.name == audioSourceName }
                ?: SceneAudioSource.SCENE_MEDIA_AUDIO
            out.add(
                ObsScene(
                    id = obj.getString("id"),
                    name = obj.getString("name"),
                    isVisible = obj.optBoolean("isVisible", true),
                    visualVariant = obj.optInt("visualVariant", i % 5),
                    audioSource = audioSource,
                    sources = sources
                )
            )
        }
        out
    }.getOrNull()

    private fun decodeSections(raw: String): Set<SettingsSectionId> {
        if (raw.isBlank()) return emptySet()
        return raw.split(",")
            .mapNotNull { token -> SettingsSectionId.entries.firstOrNull { it.name == token.trim() } }
            .toSet()
    }
}
