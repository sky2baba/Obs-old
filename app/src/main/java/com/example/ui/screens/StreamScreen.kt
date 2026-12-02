package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.DestinationLiveStatus
import com.example.model.ObsUiState
import com.example.model.StreamDestination
import com.example.model.StreamPlatform
import com.example.ui.components.ObsGlowingCard
import com.example.ui.theme.LocalObsPalette
import com.example.ui.theme.ObsCustomSlate
import com.example.ui.theme.ObsFacebookBlue
import com.example.ui.theme.ObsMonoTelemetryStyle
import com.example.ui.theme.ObsTwitchPurple
import com.example.ui.theme.ObsYoutubeRed
import java.util.Locale

@Composable
fun StreamDestinationScreen(
    state: ObsUiState,
    onToggleDestinationEnabled: (String, Boolean) -> Unit,
    onEditDestinationClick: (StreamDestination) -> Unit,
    onClearDestinationClick: (String) -> Unit,
    onSaveClick: () -> Unit,
    onStartOrStopClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current
    val keyVisibilityMap = remember { mutableStateMapOf<String, Boolean>() }
    val estUpload = state.stats.estimatedUploadMbps
    val uploadWarning = estUpload != null && state.requiredUploadMbps > estUpload && state.enabledDestinationCount > 0

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ObsGlowingCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("platforms_card"),
                cornerRadius = 16.dp,
                isHighlighted = state.stats.isStreaming
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sensors,
                            contentDescription = null,
                            tint = palette.neonGlow,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Platforms",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(palette.neonGlow.copy(alpha = 0.14f))
                                .border(0.8.dp, palette.neonGlow.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "${state.enabledDestinationCount} / 20 ON",
                                style = ObsMonoTelemetryStyle.copy(fontSize = 11.sp),
                                color = palette.neonGlow
                            )
                        }
                    }

                    HorizontalDivider(thickness = 1.dp, color = palette.divider)

                    // 20 destination slots (5 Facebook, 5 YouTube, 5 Twitch, 5 Custom RTMP)
                    state.destinations.forEachIndexed { index, dest ->
                        val isKeyVisible = keyVisibilityMap[dest.id] == true
                        DestinationSlotCard(
                            destination = dest,
                            showStreamKey = isKeyVisible,
                            onToggleKeyVisibility = {
                                keyVisibilityMap[dest.id] = !isKeyVisible
                            },
                            onToggleEnabled = { enabled ->
                                onToggleDestinationEnabled(dest.id, enabled)
                            },
                            onEditEndpoint = { onEditDestinationClick(dest) },
                            onClear = { onClearDestinationClick(dest.id) }
                        )
                        if (index < state.destinations.lastIndex) {
                            HorizontalDivider(
                                thickness = 0.8.dp,
                                color = palette.divider,
                                modifier = Modifier.padding(horizontal = 12.dp)
                            )
                        }
                    }

                    HorizontalDivider(thickness = 1.dp, color = palette.divider)

                    // Footer summary
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(palette.panelInnerBg.copy(alpha = 0.5f))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Active Destinations ${state.enabledDestinationCount} / 20",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = palette.textPrimary
                            )
                            Text(
                                text = "Upload Needed ≈ ${String.format(Locale.US, "%.1f", state.requiredUploadMbps)} Mbps",
                                style = ObsMonoTelemetryStyle.copy(fontSize = 12.sp),
                                color = if (uploadWarning) palette.warningOrange else palette.neonGlow
                            )
                        }

                        Text(
                            text = "5 slots per platform. Turn on any to go live together.",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                            color = palette.textSecondary
                        )

                        if (uploadWarning && estUpload != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.warningOrange.copy(alpha = 0.14f))
                                    .border(0.8.dp, palette.warningOrange.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = palette.warningOrange,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Estimated upload (${String.format(Locale.US, "%.1f", estUpload)} Mbps) is below total target bitrate.",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }
                }
            }

            // Primary Save + Start/Stop Stream actions (ONLY in-app Start/Stop button)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onSaveClick,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("stream_save_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Save,
                        contentDescription = null,
                        tint = palette.neonGlow,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_save),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = palette.textPrimary
                    )
                }

                val isLive = state.stats.isStreaming
                val primaryBrush = if (isLive) {
                    Brush.horizontalGradient(listOf(Color(0xFFD5002F), palette.liveRed))
                } else {
                    Brush.horizontalGradient(listOf(palette.activeGradientStart, palette.activeGradientEnd))
                }
                Button(
                    onClick = onStartOrStopClick,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(),
                    modifier = Modifier
                        .weight(1.45f)
                        .height(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(primaryBrush)
                        .testTag("stream_start_stop_button")
                ) {
                    Icon(
                        imageVector = if (isLive) Icons.Rounded.Stop else Icons.Rounded.Sensors,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isLive) {
                            stringResource(R.string.action_stop_stream)
                        } else {
                            stringResource(R.string.action_start_stream)
                        },
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun DestinationSlotCard(
    destination: StreamDestination,
    showStreamKey: Boolean,
    onToggleKeyVisibility: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onEditEndpoint: () -> Unit,
    onClear: () -> Unit
) {
    val palette = LocalObsPalette.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Row 1: Platform icon + display name + status badge + Trash + Switch
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlatformBrandBadge(platform = destination.platform)
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = destination.displayName,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            DestinationStatusBadge(
                status = destination.liveStatus,
                bitrateKbps = destination.currentBitrateKbps
            )

            IconButton(
                onClick = onClear,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(40.dp)
                    .testTag("clear_dest_${destination.id}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "Clear ${destination.displayName}",
                    tint = palette.textMuted,
                    modifier = Modifier.size(18.dp)
                )
            }

            Switch(
                checked = destination.enabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = palette.neonBorder,
                    uncheckedThumbColor = palette.textSecondary,
                    uncheckedTrackColor = palette.panelInnerBg,
                    uncheckedBorderColor = palette.divider
                ),
                modifier = Modifier.testTag("switch_dest_${destination.id}")
            )
        }

        // Row 2: Server URL
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onEditEndpoint)
                .padding(horizontal = 4.dp, vertical = 6.dp)
                .testTag("url_dest_${destination.id}"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Server URL",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                color = palette.textSecondary,
                modifier = Modifier.width(84.dp)
            )
            Text(
                text = destination.rtmpUrl.ifBlank { "Not set" },
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                color = if (destination.rtmpUrl.isBlank()) palette.textMuted else palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Edit Server URL",
                tint = palette.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }

        // Row 3: Stream Key with Eye Toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onEditEndpoint)
                .padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                .testTag("key_dest_${destination.id}"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Stream Key",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                color = palette.textSecondary,
                modifier = Modifier.width(84.dp)
            )
            Text(
                text = when {
                    destination.streamKey.isBlank() -> "Not set"
                    showStreamKey -> destination.streamKey
                    else -> "••••••••••••"
                },
                style = ObsMonoTelemetryStyle.copy(fontSize = 12.sp),
                color = if (destination.streamKey.isBlank()) palette.textMuted else palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onToggleKeyVisibility,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("eye_dest_${destination.id}")
            ) {
                Icon(
                    imageVector = if (showStreamKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = stringResource(R.string.cd_toggle_stream_key),
                    tint = palette.textSecondary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Edit Stream Key",
                tint = palette.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }

        if (destination.statusDetail.isNotBlank() && destination.liveStatus == DestinationLiveStatus.ERROR) {
            Text(
                text = destination.statusDetail,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                color = palette.liveRed,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun DestinationStatusBadge(
    status: DestinationLiveStatus,
    bitrateKbps: Int
) {
    val palette = LocalObsPalette.current
    val (bg, border, textColor, label) = when (status) {
        DestinationLiveStatus.LIVE -> Tuple4(
            palette.onAirBg,
            palette.onAirBorder,
            palette.onAirDot,
            if (bitrateKbps > 0) "Live ${bitrateKbps}k" else "Live"
        )
        DestinationLiveStatus.CONNECTING -> Tuple4(
            palette.neonBorder.copy(alpha = 0.18f),
            palette.neonGlow,
            palette.neonGlow,
            "Connecting"
        )
        DestinationLiveStatus.RECONNECTING -> Tuple4(
            palette.warningOrange.copy(alpha = 0.16f),
            palette.warningOrange,
            palette.warningOrange,
            "Reconnecting"
        )
        DestinationLiveStatus.ERROR -> Tuple4(
            palette.liveRed.copy(alpha = 0.16f),
            palette.liveRed,
            palette.liveRed,
            "Error"
        )
        DestinationLiveStatus.IDLE -> Tuple4(
            palette.panelInnerBg,
            palette.divider,
            palette.textMuted,
            "Idle"
        )
    }

    Box(
        modifier = Modifier
            .padding(end = 4.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(0.7.dp, border, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold),
            color = textColor,
            maxLines = 1
        )
    }
}

private data class Tuple4<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)

@Composable
private fun PlatformBrandBadge(platform: StreamPlatform) {
    val (bg, icon) = when (platform) {
        StreamPlatform.FACEBOOK -> ObsFacebookBlue to Icons.Rounded.Cast
        StreamPlatform.YOUTUBE -> ObsYoutubeRed to Icons.Rounded.PlayArrow
        StreamPlatform.TWITCH -> ObsTwitchPurple to Icons.Rounded.Sensors
        StreamPlatform.CUSTOM -> ObsCustomSlate to Icons.Rounded.Sensors
    }
    Box(
        modifier = Modifier
            .size(width = 28.dp, height = 20.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(bg),
        contentAlignment = Alignment.Center
    ) {
        if (platform == StreamPlatform.FACEBOOK) {
            Text(
                text = "f",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold
                ),
                color = Color.White
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = platform.title,
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}
