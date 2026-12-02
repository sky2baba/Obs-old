package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Title
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.ObsScene
import com.example.model.ObsSource
import com.example.model.SceneAudioSource
import com.example.model.SourceType
import com.example.ui.theme.LocalObsPalette

@Composable
fun ScenesAndSourcesRow(
    scenes: List<ObsScene>,
    selectedSceneId: String,
    sources: List<ObsSource>,
    onSelectScene: (String) -> Unit,
    onAddSceneClick: () -> Unit,
    onToggleSceneVisibility: (String) -> Unit,
    onToggleSceneAudioSource: (String, SceneAudioSource) -> Unit = { _, _ -> },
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
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ScenesPanel(
            scenes = scenes,
            selectedSceneId = selectedSceneId,
            onSelectScene = onSelectScene,
            onAddSceneClick = onAddSceneClick,
            onToggleSceneVisibility = onToggleSceneVisibility,
            onToggleSceneAudioSource = onToggleSceneAudioSource,
            onRenameSceneClick = onRenameSceneClick,
            onDuplicateScene = onDuplicateScene,
            onMoveScene = onMoveScene,
            onSetDefaultScene = onSetDefaultScene,
            onDeleteScene = onDeleteScene,
            modifier = Modifier.weight(1f)
        )

        SourcesPanel(
            sources = sources,
            onAddSourceClick = onAddSourceClick,
            onToggleSourceVisibility = onToggleSourceVisibility,
            onToggleSourceLock = onToggleSourceLock,
            onConfigureSourceClick = onConfigureSourceClick,
            onRenameSource = onRenameSource,
            onDuplicateSource = onDuplicateSource,
            onMoveSource = onMoveSource,
            onDeleteSource = onDeleteSource,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ScenesPanel(
    scenes: List<ObsScene>,
    selectedSceneId: String,
    onSelectScene: (String) -> Unit,
    onAddSceneClick: () -> Unit,
    onToggleSceneVisibility: (String) -> Unit,
    onToggleSceneAudioSource: (String, SceneAudioSource) -> Unit,
    onRenameSceneClick: (ObsScene) -> Unit,
    onDuplicateScene: (String) -> Unit,
    onMoveScene: (String, Boolean) -> Unit,
    onSetDefaultScene: (String) -> Unit,
    onDeleteScene: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current

    ObsGlowingCard(
        modifier = modifier.testTag("scenes_panel"),
        cornerRadius = 16.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Layers,
                    contentDescription = null,
                    tint = palette.neonGlow,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.panel_scenes),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onAddSceneClick,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("add_scene_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.cd_add_scene),
                        tint = palette.neonGlow,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Compact Scene Action Bar (+ / Duplicate / Up / Down / Delete)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PanelActionChip(
                    icon = Icons.Rounded.ContentCopy,
                    contentDescription = "Duplicate scene",
                    testTag = "duplicate_scene_button",
                    enabled = selectedSceneId.isNotEmpty(),
                    onClick = { onDuplicateScene(selectedSceneId) },
                    modifier = Modifier.weight(1f)
                )
                PanelActionChip(
                    icon = Icons.Rounded.ArrowUpward,
                    contentDescription = "Move scene up",
                    testTag = "move_scene_up_button",
                    enabled = selectedSceneId.isNotEmpty(),
                    onClick = { onMoveScene(selectedSceneId, true) },
                    modifier = Modifier.weight(1f)
                )
                PanelActionChip(
                    icon = Icons.Rounded.ArrowDownward,
                    contentDescription = "Move scene down",
                    testTag = "move_scene_down_button",
                    enabled = selectedSceneId.isNotEmpty(),
                    onClick = { onMoveScene(selectedSceneId, false) },
                    modifier = Modifier.weight(1f)
                )
                PanelActionChip(
                    icon = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete scene",
                    testTag = "delete_scene_button",
                    enabled = scenes.size > 1,
                    tint = if (scenes.size > 1) palette.liveRed else palette.textMuted,
                    onClick = { onDeleteScene(selectedSceneId) },
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(thickness = 1.dp, color = palette.divider)
            Spacer(modifier = Modifier.height(4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 165.dp, max = 215.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                scenes.forEachIndexed { index, scene ->
                    val isSelected = scene.id == selectedSceneId
                    SceneRowItem(
                        scene = scene,
                        isSelected = isSelected,
                        onSelect = { onSelectScene(scene.id) },
                        onToggleVisibility = { onToggleSceneVisibility(scene.id) },
                        onSetAudioSource = { nextSrc -> onToggleSceneAudioSource(scene.id, nextSrc) },
                        onRename = { onRenameSceneClick(scene) },
                        onDuplicate = { onDuplicateScene(scene.id) },
                        onSetDefault = { onSetDefaultScene(scene.name) },
                        onDelete = { onDeleteScene(scene.id) }
                    )
                    if (!isSelected && index < scenes.lastIndex) {
                        HorizontalDivider(thickness = 0.7.dp, color = palette.divider)
                    }
                }
            }
        }
    }
}

@Composable
private fun SceneRowItem(
    scene: ObsScene,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onToggleVisibility: () -> Unit,
    onSetAudioSource: (SceneAudioSource) -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onSetDefault: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalObsPalette.current
    var menuExpanded by remember { mutableStateOf(false) }
    val rowShape = RoundedCornerShape(10.dp)
    val rowBorderColor by animateColorAsState(
        targetValue = if (isSelected) palette.neonGlow.copy(alpha = 0.85f) else Color.Transparent,
        animationSpec = tween(180),
        label = "scene_row_border"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .then(
                if (isSelected) {
                    Modifier
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    palette.activeGradientStart.copy(alpha = 0.88f),
                                    palette.activeGradientEnd.copy(alpha = 0.78f)
                                )
                            )
                        )
                        .border(0.9.dp, rowBorderColor, rowShape)
                } else {
                    Modifier.background(Color.Transparent)
                }
            )
            .padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = scene.name,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 12.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (isSelected) Color.White else palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onSelect)
                .padding(vertical = 6.dp)
                .testTag("scene_row_${scene.id}")
        )

        Icon(
            imageVector = if (scene.audioSource == SceneAudioSource.MAIN_MICROPHONE) {
                Icons.Rounded.Mic
            } else {
                Icons.Rounded.MusicNote
            },
            contentDescription = scene.audioSource.label,
            tint = if (isSelected) Color.White.copy(alpha = 0.85f) else palette.textMuted,
            modifier = Modifier.size(13.dp)
        )

        IconButton(
            onClick = onToggleVisibility,
            modifier = Modifier
                .size(30.dp)
                .testTag("scene_eye_${scene.id}")
        ) {
            Icon(
                imageVector = if (scene.isVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                contentDescription = stringResource(R.string.cd_toggle_visibility),
                tint = when {
                    isSelected -> Color.White
                    scene.isVisible -> palette.textPrimary
                    else -> palette.textMuted
                },
                modifier = Modifier.size(16.dp)
            )
        }

        Box {
            IconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(26.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.cd_more_options),
                    tint = if (isSelected) Color.White else palette.textPrimary,
                    modifier = Modifier.size(15.dp)
                )
            }

            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                modifier = Modifier.background(palette.panelBg)
            ) {
                val nextAudio = if (scene.audioSource == SceneAudioSource.MAIN_MICROPHONE) {
                    SceneAudioSource.SCENE_MEDIA_AUDIO
                } else {
                    SceneAudioSource.MAIN_MICROPHONE
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "Audio: ${nextAudio.label}",
                            color = palette.neonGlow
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onSetAudioSource(nextAudio)
                    }
                )
                DropdownMenuItem(
                    text = { Text("Rename Scene", color = palette.textPrimary) },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Duplicate Scene", color = palette.textPrimary) },
                    onClick = {
                        menuExpanded = false
                        onDuplicate()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Set as Default Scene", color = palette.textPrimary) },
                    onClick = {
                        menuExpanded = false
                        onSetDefault()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Delete Scene", color = palette.liveRed) },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )
            }
        }
    }
}

@Composable
private fun SourcesPanel(
    sources: List<ObsSource>,
    onAddSourceClick: () -> Unit,
    onToggleSourceVisibility: (String) -> Unit,
    onToggleSourceLock: (String) -> Unit,
    onConfigureSourceClick: (ObsSource) -> Unit,
    onRenameSource: (ObsSource) -> Unit,
    onDuplicateSource: (String) -> Unit,
    onMoveSource: (String, Boolean) -> Unit,
    onDeleteSource: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current
    var selectedSourceId by remember(sources) {
        mutableStateOf(sources.firstOrNull()?.id)
    }

    LaunchedEffect(sources) {
        if (sources.none { it.id == selectedSourceId }) {
            selectedSourceId = sources.firstOrNull()?.id
        }
    }

    val activeSource = sources.firstOrNull { it.id == selectedSourceId } ?: sources.firstOrNull()

    ObsGlowingCard(
        modifier = modifier.testTag("sources_panel"),
        cornerRadius = 16.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.CameraAlt,
                    contentDescription = null,
                    tint = palette.neonGlow,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.panel_sources),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = onAddSourceClick,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("add_source_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.cd_add_source),
                        tint = palette.neonGlow,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Compact Source Action Bar (Edit / Up / Down / Delete)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PanelActionChip(
                    icon = Icons.Rounded.Edit,
                    contentDescription = "Edit source",
                    testTag = "edit_source_button",
                    enabled = activeSource != null,
                    onClick = { activeSource?.let(onConfigureSourceClick) },
                    modifier = Modifier.weight(1f)
                )
                PanelActionChip(
                    icon = Icons.Rounded.ArrowUpward,
                    contentDescription = "Move source up",
                    testTag = "move_source_up_button",
                    enabled = activeSource != null,
                    onClick = { activeSource?.let { onMoveSource(it.id, true) } },
                    modifier = Modifier.weight(1f)
                )
                PanelActionChip(
                    icon = Icons.Rounded.ArrowDownward,
                    contentDescription = "Move source down",
                    testTag = "move_source_down_button",
                    enabled = activeSource != null,
                    onClick = { activeSource?.let { onMoveSource(it.id, false) } },
                    modifier = Modifier.weight(1f)
                )
                PanelActionChip(
                    icon = Icons.Rounded.DeleteOutline,
                    contentDescription = "Delete source",
                    testTag = "delete_source_button",
                    enabled = activeSource != null,
                    tint = if (activeSource != null) palette.liveRed else palette.textMuted,
                    onClick = { activeSource?.let { onDeleteSource(it.id) } },
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(thickness = 1.dp, color = palette.divider)
            Spacer(modifier = Modifier.height(4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 165.dp, max = 215.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                sources.forEachIndexed { index, source ->
                    val isSelected = source.id == activeSource?.id
                    SourceRowItem(
                        source = source,
                        isSelected = isSelected,
                        onRowClick = {
                            selectedSourceId = source.id
                            onConfigureSourceClick(source)
                        },
                        onSelectOnly = { selectedSourceId = source.id },
                        onToggleVisibility = { onToggleSourceVisibility(source.id) },
                        onToggleLock = { onToggleSourceLock(source.id) },
                        onConfigure = { onConfigureSourceClick(source) },
                        onRename = { onRenameSource(source) },
                        onDuplicate = { onDuplicateSource(source.id) },
                        onMoveUp = { onMoveSource(source.id, true) },
                        onMoveDown = { onMoveSource(source.id, false) },
                        onDelete = { onDeleteSource(source.id) }
                    )
                    if (index < sources.lastIndex) {
                        HorizontalDivider(thickness = 0.7.dp, color = palette.divider)
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceRowItem(
    source: ObsSource,
    isSelected: Boolean,
    onRowClick: () -> Unit,
    onSelectOnly: () -> Unit,
    onToggleVisibility: () -> Unit,
    onToggleLock: () -> Unit,
    onConfigure: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit
) {
    val palette = LocalObsPalette.current
    var menuExpanded by remember { mutableStateOf(false) }

    val icon = when (source.type) {
        SourceType.WEBCAM -> Icons.Rounded.CameraAlt
        SourceType.SCREEN_CAPTURE -> Icons.Rounded.Computer
        SourceType.IMAGE -> Icons.Rounded.Image
        SourceType.STREAM_LINK -> Icons.Rounded.Sensors
        SourceType.AUDIO_MP3 -> Icons.Rounded.LibraryMusic
        SourceType.ANIMATION_BACKGROUND -> Icons.Rounded.AutoAwesome
        SourceType.TEXT -> Icons.Rounded.Title
        SourceType.LOGO -> Icons.Rounded.Star
    }

    val rowShape = RoundedCornerShape(8.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .then(
                if (isSelected) {
                    Modifier
                        .background(palette.neonBorder.copy(alpha = 0.16f))
                        .border(0.8.dp, palette.neonGlow.copy(alpha = 0.55f), rowShape)
                } else {
                    Modifier
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = {
                        onSelectOnly()
                        onRowClick()
                    })
                    .padding(vertical = 5.dp)
                    .testTag("source_row_${source.id}"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (source.isVisible) palette.textPrimary else palette.textMuted,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = source.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 11.5.sp),
                    color = if (source.isVisible) palette.textPrimary else palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            IconButton(
                onClick = onToggleLock,
                modifier = Modifier
                    .size(28.dp)
                    .testTag("source_lock_${source.id}")
            ) {
                Icon(
                    imageVector = if (source.isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                    contentDescription = stringResource(R.string.cd_toggle_lock),
                    tint = if (source.isLocked) palette.warningOrange else palette.textMuted,
                    modifier = Modifier.size(14.dp)
                )
            }

            IconButton(
                onClick = onToggleVisibility,
                modifier = Modifier
                    .size(28.dp)
                    .testTag("source_eye_${source.id}")
            ) {
                Icon(
                    imageVector = if (source.isVisible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                    contentDescription = stringResource(R.string.cd_toggle_visibility),
                    tint = if (source.isVisible) palette.textPrimary else palette.textMuted,
                    modifier = Modifier.size(15.dp)
                )
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(24.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = palette.textPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.background(palette.panelBg)
                ) {
                    DropdownMenuItem(
                        text = { Text("Configure Source", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onConfigure()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename Source", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Duplicate Source", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onDuplicate()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(if (source.isLocked) "Unlock Source" else "Lock Source", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onToggleLock()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move Up", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onMoveUp()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Move Down", color = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onMoveDown()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Remove Source", color = palette.liveRed) },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PanelActionChip(
    icon: ImageVector,
    contentDescription: String,
    testTag: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null
) {
    val palette = LocalObsPalette.current
    val resolvedTint = tint ?: if (enabled) palette.textPrimary else palette.textMuted

    Box(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(palette.buttonNeutralBg.copy(alpha = if (enabled) 0.85f else 0.35f))
            .border(
                width = 0.7.dp,
                color = palette.buttonNeutralBorder.copy(alpha = if (enabled) 0.75f else 0.25f),
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = resolvedTint,
            modifier = Modifier.size(16.dp)
        )
    }
}
