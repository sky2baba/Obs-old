package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ObsUiState
import com.example.model.SceneTransitionMode
import com.example.model.SettingsSectionId
import com.example.model.StreamDestination
import com.example.model.StreamPlatform
import com.example.model.StudioSettings
import com.example.ui.components.FacebookProducerScreen
import com.example.ui.components.ObsGlowingCard
import com.example.ui.theme.LocalObsPalette
import com.example.ui.theme.ObsFacebookBlue
import com.example.ui.theme.ObsMonoTelemetryStyle

@Composable
fun SettingsContent(
    state: ObsUiState,
    onBackClick: () -> Unit,
    onToggleSection: (SettingsSectionId) -> Unit,
    onUpdateSettings: ((StudioSettings) -> StudioSettings) -> Unit,
    onOpenPicker: (title: String, options: List<String>, current: String, onSelected: (String) -> Unit) -> Unit,
    onOpenCustomBitrateDialog: () -> Unit,
    onOpenPermissionsDialog: () -> Unit,
    onRequestBatteryOptimizationExemption: () -> Unit,
    onOpenFacebookProducer: () -> Unit = {},
    onOpenFacebookCredentials: () -> Unit = {},
    facebookDestinations: List<StreamDestination> = emptyList(),
    onSaveFacebookCredentials: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteFacebookCredentials: (String) -> Unit = {},
    onStatusNotice: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler { onBackClick() }

    val palette = LocalObsPalette.current
    val settings = state.settings

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. Streaming Section (Recording & Audio sections completely removed)
            SettingsCategoryCard(
                title = "Streaming",
                testTag = "settings_section_streaming",
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Sensors,
                        contentDescription = null,
                        tint = palette.neonGlow,
                        modifier = Modifier.size(20.dp)
                    )
                },
                expanded = SettingsSectionId.STREAMING in state.expandedSections,
                onToggleExpand = { onToggleSection(SettingsSectionId.STREAMING) }
            ) {
                SettingsValueRow(
                    label = "Resolution",
                    value = settings.resolution,
                    testTag = "settings_resolution_row",
                    onClick = {
                        onOpenPicker(
                            "Output Resolution",
                            listOf(
                                "240P (426×240)",
                                "360P (640×360)",
                                "480P (854×480)",
                                "540P (960×540)",
                                "720P (1280×720)",
                                "1080P (1920×1080)"
                            ),
                            settings.resolution
                        ) { selected ->
                            onUpdateSettings { it.copy(resolution = selected) }
                        }
                    }
                )

                SettingsDivider()

                SettingsValueRow(
                    label = "FPS",
                    value = "${settings.fps} FPS",
                    isMonospaceValue = true,
                    testTag = "settings_fps_row",
                    onClick = {
                        onOpenPicker(
                            "Frame Rate",
                            listOf("15 FPS", "24 FPS", "30 FPS", "60 FPS"),
                            "${settings.fps} FPS"
                        ) { selected ->
                            val fps = selected.substringBefore(" ").toIntOrNull() ?: 30
                            onUpdateSettings { it.copy(fps = fps) }
                        }
                    }
                )

                SettingsDivider()

                SettingsValueRow(
                    label = "Bitrate",
                    value = "${settings.bitrateKbps} kbps",
                    isMonospaceValue = true,
                    testTag = "settings_bitrate_row",
                    onClick = {
                        onOpenPicker(
                            "Video Bitrate",
                            listOf(
                                "500 kbps",
                                "800 kbps",
                                "1000 kbps",
                                "1500 kbps",
                                "2500 kbps",
                                "3500 kbps",
                                "4500 kbps",
                                "6000 kbps",
                                "Custom..."
                            ),
                            "${settings.bitrateKbps} kbps"
                        ) { selected ->
                            if (selected == "Custom...") {
                                onOpenCustomBitrateDialog()
                            } else {
                                val kbps = selected.substringBefore(" ").toIntOrNull() ?: 1500
                                onUpdateSettings { it.copy(bitrateKbps = kbps) }
                            }
                        }
                    }
                )

                SettingsDivider()

                SettingsValueRow(
                    label = "Keyframe Interval",
                    value = "${settings.keyframeIntervalSec}s",
                    isMonospaceValue = true,
                    testTag = "settings_keyframe_row",
                    onClick = {
                        onOpenPicker(
                            "Keyframe Interval",
                            listOf("1s", "2s", "3s", "4s"),
                            "${settings.keyframeIntervalSec}s"
                        ) { selected ->
                            val sec = selected.removeSuffix("s").toIntOrNull() ?: 2
                            onUpdateSettings { it.copy(keyframeIntervalSec = sec) }
                        }
                    }
                )

                SettingsDivider()

                SettingsValueRow(
                    label = "Encoder",
                    value = settings.streamingEncoder,
                    onClick = {
                        onOpenPicker(
                            "Streaming Encoder",
                            listOf("Hardware (MediaCodec)", "Software (x264)"),
                            settings.streamingEncoder
                        ) { selected ->
                            onUpdateSettings { it.copy(streamingEncoder = selected) }
                        }
                    }
                )

                SettingsDivider()

                SettingsValueRow(
                    label = "Streaming Quality",
                    value = settings.streamingQuality,
                    onClick = {
                        onOpenPicker(
                            "Streaming Quality",
                            listOf("Low Latency", "Balanced", "High Quality", "Ultra"),
                            settings.streamingQuality
                        ) { selected ->
                            onUpdateSettings { it.copy(streamingQuality = selected) }
                        }
                    }
                )

                SettingsDivider()

                SettingsValueRow(
                    label = "Camera Lens",
                    value = settings.cameraSelection,
                    onClick = {
                        onOpenPicker(
                            "Camera Selection",
                            listOf("Front Camera", "Back Camera"),
                            settings.cameraSelection
                        ) { selected ->
                            onUpdateSettings { it.copy(cameraSelection = selected) }
                        }
                    }
                )

                SettingsDivider()

                SettingsInfoRow(
                    label = "Audio Output Profile",
                    value = "AAC • ${settings.audioSampleRateHz} Hz • Stereo • ${settings.audioBitrateKbps} kbps",
                    testTag = "settings_audio_profile_row"
                )
            }

            // 2. Advanced Settings Section
            SettingsCategoryCard(
                title = "Advanced Settings",
                testTag = "settings_section_advanced",
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = null,
                        tint = palette.neonGlow,
                        modifier = Modifier.size(19.dp)
                    )
                },
                expanded = SettingsSectionId.ADVANCED in state.expandedSections,
                onToggleExpand = { onToggleSection(SettingsSectionId.ADVANCED) }
            ) {
                SettingsSwitchRow(
                    label = "Hardware Acceleration",
                    checked = settings.hardwareAcceleration,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(hardwareAcceleration = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Performance Optimization",
                    checked = settings.performanceOptimization,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(performanceOptimization = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Single Media Source",
                    checked = settings.singleMediaSource,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(singleMediaSource = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Common Master Clock",
                    checked = settings.commonMasterClock,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(commonMasterClock = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Timestamp Preservation",
                    checked = settings.timestampPreservation,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(timestampPreservation = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Audio Buffer Protection",
                    checked = settings.audioBufferProtection,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(audioBufferProtection = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Audio-Video Auto Sync",
                    checked = settings.audioVideoAutoSync,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(audioVideoAutoSync = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Player Position Preservation",
                    checked = settings.playerPositionPreservation,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(playerPositionPreservation = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Automatic Recovery",
                    checked = settings.automaticRecovery,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(automaticRecovery = checked) }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Network Reconnect",
                    checked = settings.networkReconnect,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(networkReconnect = checked) }
                    }
                )
                SettingsDivider()
                SettingsValueRow(
                    label = "Network Settings",
                    value = settings.networkSettings,
                    onClick = {
                        onOpenPicker(
                            "Network Optimization",
                            listOf("Auto", "Low Latency Mode", "Dynamic Bitrate", "Wi-Fi Only"),
                            settings.networkSettings
                        ) { selected ->
                            onUpdateSettings { it.copy(networkSettings = selected) }
                        }
                    }
                )
                SettingsDivider()
                SettingsValueRow(
                    label = "Permissions",
                    value = "Manage",
                    onClick = onOpenPermissionsDialog
                )
                SettingsDivider()
                SettingsValueRow(
                    label = "Background Streaming (Battery)",
                    value = if (state.isBatteryOptimizationIgnored) "Unrestricted" else "Allow Unrestricted",
                    testTag = "settings_battery_exemption_row",
                    onClick = onRequestBatteryOptimizationExemption
                )

                // Xiaomi / Oppo / Vivo / Samsung background tip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.panelInnerBg)
                        .border(0.8.dp, palette.neonBorder.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = palette.neonGlow,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Tip for Xiaomi, Oppo, Vivo & Samsung: Lock OBS Studio in Recents and enable Auto-Start so live streaming never stops when screen is off.",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = palette.textSecondary
                    )
                }
            }

            // 3. Interface Section
            SettingsCategoryCard(
                title = "Interface",
                testTag = "settings_section_interface",
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Palette,
                        contentDescription = null,
                        tint = palette.neonGlow,
                        modifier = Modifier.size(19.dp)
                    )
                },
                expanded = SettingsSectionId.INTERFACE in state.expandedSections,
                onToggleExpand = { onToggleSection(SettingsSectionId.INTERFACE) }
            ) {
                SettingsValueRow(
                    label = "Theme",
                    value = settings.themeName,
                    onClick = {
                        onOpenPicker(
                            "Studio Theme",
                            listOf("Neon Blue", "Cyber Cyan", "Deep Indigo", "Light Theme"),
                            settings.themeName
                        ) { selected ->
                            onUpdateSettings { it.copy(themeName = selected) }
                        }
                    }
                )
                SettingsDivider()
                SettingsValueRow(
                    label = "Preview Quality",
                    value = settings.previewQuality,
                    onClick = {
                        onOpenPicker(
                            "Preview Quality",
                            listOf("Low", "Medium", "High"),
                            settings.previewQuality
                        ) { selected ->
                            onUpdateSettings { it.copy(previewQuality = selected) }
                        }
                    }
                )
                SettingsDivider()
                SettingsSwitchRow(
                    label = "Animation",
                    checked = settings.animationEnabled,
                    onCheckedChange = { checked ->
                        onUpdateSettings { it.copy(animationEnabled = checked) }
                    }
                )
                SettingsDivider()
                SettingsValueRow(
                    label = "Scene Transition",
                    value = settings.sceneTransition.label,
                    testTag = "settings_scene_transition_row",
                    onClick = {
                        onOpenPicker(
                            "Scene Transition",
                            SceneTransitionMode.entries.map { it.label },
                            settings.sceneTransition.label
                        ) { selected ->
                            val nextMode = SceneTransitionMode.entries.firstOrNull { it.label == selected }
                                ?: SceneTransitionMode.CUT
                            onUpdateSettings { it.copy(sceneTransition = nextMode) }
                        }
                    }
                )
                SettingsDivider()
                SettingsValueRow(
                    label = "Default Scene",
                    value = settings.defaultSceneName,
                    onClick = {
                        onOpenPicker(
                            "Default Launch Scene",
                            state.scenes.map { it.name },
                            settings.defaultSceneName
                        ) { selected ->
                            onUpdateSettings { it.copy(defaultSceneName = selected) }
                        }
                    }
                )
            }

            // 4. About Section
            SettingsCategoryCard(
                title = "About",
                testTag = "settings_section_about",
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = palette.neonGlow,
                        modifier = Modifier.size(19.dp)
                    )
                },
                expanded = SettingsSectionId.ABOUT in state.expandedSections,
                onToggleExpand = { onToggleSection(SettingsSectionId.ABOUT) }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "OBS Studio Android",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Developer: Sachin Yadav",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Mobile: +91 9627144423",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary
                    )
                    Text(
                        text = "Company: SM DEVELOPMENT TEAM",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.neonGlow
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Background: Electrical Engineer with a passionate expertise in Android development and mobile studio engineering.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
            }

            // 5. Dedicated Facebook Live Producer Card
            FacebookLiveProducerCard(
                onOpenProducer = onOpenFacebookProducer,
                onOpenCredentials = onOpenFacebookCredentials,
                expanded = SettingsSectionId.FACEBOOK_PRODUCER in state.expandedSections,
                onToggleExpand = { onToggleSection(SettingsSectionId.FACEBOOK_PRODUCER) },
                facebookDestinations = facebookDestinations,
                onSaveCredentials = onSaveFacebookCredentials,
                onDeleteCredentials = onDeleteFacebookCredentials,
                onStatusNotice = onStatusNotice
            )
        }
    }
}

@Composable
private fun FacebookLiveProducerCard(
    onOpenProducer: () -> Unit,
    onOpenCredentials: () -> Unit,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    facebookDestinations: List<StreamDestination>,
    onSaveCredentials: (String, String, String) -> Unit,
    onDeleteCredentials: (String) -> Unit,
    onStatusNotice: (String) -> Unit = {}
) {
    val palette = LocalObsPalette.current
    val context = LocalContext.current
    val clipboard = remember(context) {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    }

    fun handleQuickPaste() {
        val clip = clipboard?.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString()?.trim()
        } else null
        if (text.isNullOrBlank()) {
            onStatusNotice("Clipboard is empty. Copy Stream Key from Facebook Producer first.")
        } else {
            val fbSlot = facebookDestinations.firstOrNull() ?: StreamDestination(
                id = "fb_1",
                platform = StreamPlatform.FACEBOOK,
                slotNumber = 1,
                displayName = "Facebook Live 1",
                rtmpUrl = StreamPlatform.FACEBOOK.defaultRtmpUrl
            )
            val isUrl = text.startsWith("rtmp://", ignoreCase = true) || text.startsWith("rtmps://", ignoreCase = true)
            val rtmpUrl = if (isUrl) text else fbSlot.rtmpUrl.ifBlank { StreamPlatform.FACEBOOK.defaultRtmpUrl }
            val streamKey = if (isUrl) fbSlot.streamKey else text
            onSaveCredentials(fbSlot.id, rtmpUrl, streamKey)
            onStatusNotice("Saved Facebook Stream Key to OBS (Slot 1) & Enabled!")
        }
    }

    SettingsCategoryCard(
        title = "Facebook Live Producer",
        testTag = "settings_section_facebook_producer",
        icon = {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(ObsFacebookBlue),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "f",
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    color = Color.White
                )
            }
        },
        expanded = expanded,
        onToggleExpand = onToggleExpand
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onOpenProducer,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ObsFacebookBlue),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .testTag("settings_open_fullscreen_producer_button")
                ) {
                    Text(
                        text = "Fullscreen",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                }

                OutlinedButton(
                    onClick = onOpenCredentials,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 40.dp)
                        .testTag("settings_configure_facebook_key_row")
                ) {
                    Text(
                        text = "Stream Key",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                }

                Button(
                    onClick = { handleQuickPaste() },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = palette.neonGlow.copy(alpha = 0.25f)),
                    modifier = Modifier
                        .weight(1.2f)
                        .heightIn(min = 40.dp)
                        .testTag("settings_quick_paste_key_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentPaste,
                        contentDescription = null,
                        tint = palette.neonGlow,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Paste Key",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = palette.neonGlow
                    )
                }
            }

            SettingsDivider()

            // Embedded Live Facebook Producer Studio inside card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(460.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, palette.neonBorder.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            ) {
                FacebookProducerScreen(
                    facebookDestinations = facebookDestinations,
                    onSaveCredentials = onSaveCredentials,
                    onDeleteCredentials = onDeleteCredentials,
                    onClose = onToggleExpand,
                    onStatusNotice = onStatusNotice,
                    isEmbedded = true,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun SettingsCategoryCard(
    title: String,
    testTag: String,
    icon: @Composable () -> Unit,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalObsPalette.current

    ObsGlowingCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        cornerRadius = 16.dp,
        isHighlighted = expanded
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                icon()
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    tint = palette.neonGlow.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp)
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = fadeIn() + expandVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut() + shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness = 1.dp, color = palette.divider)
                    content()
                }
            }
        }
    }
}

@Composable
private fun SettingsValueRow(
    label: String,
    value: String,
    isMonospaceValue: Boolean = false,
    testTag: String? = null,
    onClick: () -> Unit
) {
    val palette = LocalObsPalette.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = palette.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = if (isMonospaceValue) {
                ObsMonoTelemetryStyle.copy(fontSize = 13.5.sp)
            } else {
                MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium
                )
            },
            color = if (isMonospaceValue) palette.neonGlow else palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 185.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = palette.textSecondary,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalObsPalette.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = palette.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = palette.neonBorder,
                uncheckedThumbColor = palette.textSecondary,
                uncheckedTrackColor = palette.panelInnerBg,
                uncheckedBorderColor = palette.divider
            )
        )
    }
}

@Composable
private fun SettingsInfoRow(
    label: String,
    value: String,
    testTag: String? = null
) {
    val palette = LocalObsPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = palette.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = ObsMonoTelemetryStyle.copy(fontSize = 12.sp),
            color = palette.neonGlow,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsDivider() {
    val palette = LocalObsPalette.current
    HorizontalDivider(
        thickness = 0.8.dp,
        color = palette.divider,
        modifier = Modifier.padding(horizontal = 12.dp)
    )
}
