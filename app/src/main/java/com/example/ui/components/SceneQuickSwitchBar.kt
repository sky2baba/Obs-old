package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ObsScene
import com.example.model.SceneAudioSource
import com.example.ui.theme.LocalObsPalette

/**
 * Prominent instant scene-switcher bar usable in both portrait and landscape.
 * Active live scene is highlighted red with an "ON AIR" indicator, paired with a compact
 * per-scene "Audio source" toggle ("Main microphone" or "Scene media audio").
 */
@Composable
fun SceneQuickSwitchBar(
    scenes: List<ObsScene>,
    selectedSceneId: String,
    isStreaming: Boolean,
    activeAudioSource: SceneAudioSource,
    onSelectScene: (String) -> Unit,
    onToggleAudioSource: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current

    ObsGlowingCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("scene_quick_switch_bar"),
        cornerRadius = 14.dp,
        isHighlighted = isStreaming
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                scenes.forEach { scene ->
                    val isSelected = scene.id == selectedSceneId
                    val isOnAir = isSelected && isStreaming
                    val borderColor by animateColorAsState(
                        targetValue = when {
                            isOnAir -> palette.liveRed
                            isSelected -> palette.neonGlow
                            else -> palette.divider
                        },
                        animationSpec = tween(120),
                        label = "scene_pill_border"
                    )

                    val pillShape = RoundedCornerShape(10.dp)
                    Row(
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(pillShape)
                            .then(
                                when {
                                    isOnAir -> Modifier.background(
                                        Brush.horizontalGradient(
                                            colors = listOf(Color(0xFFD50000), Color(0xFFB71C1C))
                                        )
                                    )
                                    isSelected -> Modifier.background(
                                        Brush.horizontalGradient(
                                            colors = listOf(palette.activeGradientStart, palette.activeGradientEnd)
                                        )
                                    )
                                    else -> Modifier.background(palette.panelInnerBg)
                                }
                            )
                            .border(width = if (isSelected) 1.2.dp else 0.8.dp, color = borderColor, shape = pillShape)
                            .clickable { onSelectScene(scene.id) }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("scene_bar_item_${scene.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isOnAir) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                            )
                        }
                        Text(
                            text = scene.name,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            ),
                            color = if (isSelected) Color.White else palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isOnAir) {
                            Text(
                                text = "ON AIR",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                ),
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0x55000000))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                    .testTag("scene_bar_on_air_badge")
                            )
                        }
                    }
                }
            }

            // Compact per-scene Audio source toggle ("Main microphone" / "Scene media audio")
            val isMic = activeAudioSource == SceneAudioSource.MAIN_MICROPHONE
            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(palette.panelInnerBg)
                    .border(
                        width = 0.9.dp,
                        color = if (isMic) palette.neonGlow.copy(alpha = 0.8f) else palette.divider,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable(onClick = onToggleAudioSource)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("scene_audio_source_button"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isMic) Icons.Rounded.Mic else Icons.Rounded.MusicNote,
                    contentDescription = "Audio source",
                    tint = palette.neonGlow,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isMic) "Main microphone" else "Scene media audio",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
