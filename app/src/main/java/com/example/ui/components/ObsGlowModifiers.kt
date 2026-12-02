package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.StreamConnectionPhase
import com.example.ui.theme.LocalObsPalette
import com.example.ui.theme.ObsMonoTelemetryStyle
import com.example.viewmodel.formatDuration

enum class ObsRoute(val route: String) {
    HOME("home"),
    STREAM("stream"),
    SETTINGS("settings")
}

@Composable
fun ObsGlowingCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    borderWidth: Dp = 1.dp,
    isHighlighted: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val palette = LocalObsPalette.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val glowColor = if (isHighlighted) palette.neonGlow else palette.neonBorder

    val bgBrush = remember(palette.isLight, palette.panelInnerBg, palette.panelBg) {
        if (palette.isLight) {
            Brush.verticalGradient(
                colors = listOf(
                    palette.panelBg,
                    palette.panelInnerBg
                )
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    palette.panelInnerBg.copy(alpha = 0.80f),
                    palette.panelBg.copy(alpha = 0.88f),
                    Color(0xE0060D1E)
                )
            )
        }
    }

    val borderBrush = remember(palette.isLight, palette.neonGlow, palette.neonBorder, isHighlighted) {
        if (palette.isLight) {
            Brush.linearGradient(
                colors = listOf(
                    palette.neonGlow.copy(alpha = 0.55f),
                    palette.neonBorder.copy(alpha = 0.28f),
                    palette.neonGlow.copy(alpha = 0.42f)
                )
            )
        } else {
            val topAlpha = if (isHighlighted) 0.72f else 0.44f
            val midAlpha = if (isHighlighted) 0.36f else 0.16f
            Brush.linearGradient(
                colors = listOf(
                    palette.neonGlow.copy(alpha = topAlpha),
                    Color.White.copy(alpha = if (isHighlighted) 0.22f else 0.12f),
                    palette.neonBorder.copy(alpha = midAlpha),
                    palette.neonGlow.copy(alpha = if (isHighlighted) 0.46f else 0.28f)
                )
            )
        }
    }

    Box(
        modifier = modifier
            .drawWithCache {
                val radiusPx = cornerRadius.toPx()
                val glowOuterAlpha = if (palette.isLight) 0.06f else if (isHighlighted) 0.18f else 0.09f
                val glowInnerAlpha = if (palette.isLight) 0.10f else if (isHighlighted) 0.26f else 0.14f
                val outerExpand = 2.dp.toPx()
                val outerStroke = Stroke(width = 3.5.dp.toPx())
                val innerStroke = Stroke(width = 1.2.dp.toPx())
                val outerCorner = CornerRadius(radiusPx + outerExpand, radiusPx + outerExpand)
                val sheenBrush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = if (palette.isLight) 0.45f else 0.22f),
                        palette.neonGlow.copy(alpha = if (palette.isLight) 0.25f else 0.42f),
                        Color.White.copy(alpha = if (palette.isLight) 0.45f else 0.20f),
                        Color.Transparent
                    )
                )

                onDrawBehind {
                    drawRoundRect(
                        color = glowColor.copy(alpha = glowOuterAlpha),
                        topLeft = Offset(-outerExpand, -outerExpand),
                        size = Size(size.width + outerExpand * 2f, size.height + outerExpand * 2f),
                        cornerRadius = outerCorner,
                        style = outerStroke
                    )
                    drawRoundRect(
                        color = glowColor.copy(alpha = glowInnerAlpha),
                        topLeft = Offset(-0.5.dp.toPx(), -0.5.dp.toPx()),
                        size = Size(size.width + 1.dp.toPx(), size.height + 1.dp.toPx()),
                        cornerRadius = CornerRadius(radiusPx + 0.5.dp.toPx(), radiusPx + 0.5.dp.toPx()),
                        style = innerStroke
                    )
                    // Subtle frosted top specular edge
                    drawLine(
                        brush = sheenBrush,
                        start = Offset(radiusPx, 1.dp.toPx()),
                        end = Offset((size.width - radiusPx).coerceAtLeast(radiusPx), 1.dp.toPx()),
                        strokeWidth = 1.dp.toPx()
                    )
                }
            }
            .background(brush = bgBrush, shape = shape)
            .border(width = borderWidth, brush = borderBrush, shape = shape)
            .clip(shape),
        content = content
    )
}

@Composable
fun ObsSwirlLogo(
    modifier: Modifier = Modifier,
    tint: Color = LocalObsPalette.current.textPrimary,
    interiorColor: Color = if (LocalObsPalette.current.isLight) Color(0xFFEAF2FD) else Color(0xFF040B1A)
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val ringStroke = Stroke(width = size.minDimension * 0.055f)
            val bladeStroke = Stroke(width = size.minDimension * 0.11f, cap = StrokeCap.Round)
            val bladePaths = List(3) { i ->
                val angleDeg = i * 120.0 - 90.0
                val rad = Math.toRadians(angleDeg)
                val endRad = Math.toRadians(angleDeg + 95.0)
                val ctrlRad = Math.toRadians(angleDeg + 40.0)
                val start = Offset(
                    center.x + (radius * 0.16f) * kotlin.math.cos(rad).toFloat(),
                    center.y + (radius * 0.16f) * kotlin.math.sin(rad).toFloat()
                )
                val ctrl = Offset(
                    center.x + (radius * 0.68f) * kotlin.math.cos(ctrlRad).toFloat(),
                    center.y + (radius * 0.68f) * kotlin.math.sin(ctrlRad).toFloat()
                )
                val end = Offset(
                    center.x + (radius * 0.70f) * kotlin.math.cos(endRad).toFloat(),
                    center.y + (radius * 0.70f) * kotlin.math.sin(endRad).toFloat()
                )
                Path().apply {
                    moveTo(start.x, start.y)
                    quadraticTo(ctrl.x, ctrl.y, end.x, end.y)
                }
            }

            onDrawBehind {
                drawCircle(
                    color = tint,
                    radius = radius * 0.92f,
                    center = center,
                    style = ringStroke
                )
                drawCircle(
                    color = interiorColor,
                    radius = radius * 0.86f,
                    center = center
                )
                bladePaths.forEach { path ->
                    drawPath(path = path, color = tint, style = bladeStroke)
                }
            }
        }
    )
}

@Composable
fun ObsMainTopBar(
    connectionPhase: StreamConnectionPhase,
    elapsedSeconds: Long,
    onMenuClick: () -> Unit,
    modifier: Modifier = Modifier,
    bitrateKbps: Int = 0,
    onStatusPillClick: () -> Unit = {}
) {
    val palette = LocalObsPalette.current
    val shape = remember { RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp) }
    val bgBrush = remember(palette.isLight, palette.bgTop, palette.headerBg, palette.neonBorder) {
        Brush.horizontalGradient(
            colors = listOf(
                palette.headerBg.copy(alpha = if (palette.isLight) 0.94f else 0.88f),
                palette.panelInnerBg.copy(alpha = if (palette.isLight) 0.90f else 0.72f),
                palette.headerBg.copy(alpha = if (palette.isLight) 0.94f else 0.88f)
            )
        )
    }
    val borderBrush = remember(palette.neonBorder, palette.neonGlow) {
        Brush.horizontalGradient(
            colors = listOf(
                palette.neonBorder.copy(alpha = 0.25f),
                palette.neonGlow.copy(alpha = 0.65f),
                Color.White.copy(alpha = 0.22f),
                palette.neonGlow.copy(alpha = 0.65f),
                palette.neonBorder.copy(alpha = 0.25f)
            )
        )
    }
    val badgeBg = remember(palette.panelInnerBg, palette.neonBorder, palette.neonGlow) {
        Brush.linearGradient(
            colors = listOf(
                palette.neonGlow.copy(alpha = 0.22f),
                palette.neonBorder.copy(alpha = 0.12f),
                palette.panelInnerBg.copy(alpha = 0.85f)
            )
        )
    }

    val isLive = connectionPhase == StreamConnectionPhase.LIVE
    val isReconnecting = connectionPhase == StreamConnectionPhase.RECONNECTING ||
        connectionPhase == StreamConnectionPhase.CONNECTING
    val isError = connectionPhase == StreamConnectionPhase.ERROR
    val isPulsing = isLive || isReconnecting
    val pulseTransition = rememberInfiniteTransition(label = "live_status_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_dot_alpha"
    )

    val statusPillBg by animateColorAsState(
        targetValue = when {
            isLive -> palette.liveRed.copy(alpha = if (palette.isLight) 0.14f else 0.18f)
            isError -> palette.liveRed.copy(alpha = if (palette.isLight) 0.16f else 0.20f)
            isReconnecting -> palette.warningOrange.copy(alpha = if (palette.isLight) 0.16f else 0.20f)
            else -> palette.panelInnerBg.copy(alpha = 0.68f)
        },
        animationSpec = tween(250),
        label = "status_pill_bg"
    )
    val statusPillBorder by animateColorAsState(
        targetValue = when {
            isLive || isError -> palette.liveRed.copy(alpha = 0.78f)
            isReconnecting -> palette.warningOrange.copy(alpha = 0.85f)
            else -> palette.neonGlow.copy(alpha = 0.38f)
        },
        animationSpec = tween(250),
        label = "status_pill_border"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(bgBrush, shape)
            .border(width = 1.dp, brush = borderBrush, shape = shape)
            .clip(shape)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onMenuClick)
                    .padding(horizontal = 4.dp, vertical = 3.dp)
                    .testTag("top_brand_header"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(badgeBg)
                        .border(
                            width = 1.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    palette.neonGlow.copy(alpha = 0.85f),
                                    palette.neonBorder.copy(alpha = 0.35f)
                                )
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    ObsSwirlLogo(
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.brand_title),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.2).sp
                            ),
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.neonGlow.copy(alpha = 0.14f))
                                .border(
                                    width = 0.8.dp,
                                    color = palette.neonGlow.copy(alpha = 0.65f),
                                    shape = RoundedCornerShape(6.dp)
                                )
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.brand_subtitle).uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.8.sp
                                ),
                                color = palette.neonGlow,
                                maxLines = 1
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .width(80.dp)
                            .height(2.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        palette.neonGlow,
                                        palette.neonBorder.copy(alpha = 0.35f),
                                        Color.Transparent
                                    )
                                )
                            )
                    )
                }
            }

            val dotColor = when {
                isLive || isError -> palette.liveRed
                isReconnecting -> palette.warningOrange
                else -> palette.onAirDot
            }
            val statusLabel = when (connectionPhase) {
                StreamConnectionPhase.LIVE -> stringResource(R.string.status_live)
                StreamConnectionPhase.CONNECTING -> stringResource(R.string.status_connecting)
                StreamConnectionPhase.RECONNECTING -> stringResource(R.string.status_reconnecting)
                StreamConnectionPhase.DISCONNECTED -> stringResource(R.string.status_disconnected)
                StreamConnectionPhase.ERROR -> stringResource(R.string.status_error)
                StreamConnectionPhase.IDLE -> stringResource(R.string.status_ready)
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(statusPillBg)
                    .border(width = 1.dp, color = statusPillBorder, shape = RoundedCornerShape(12.dp))
                    .clickable(onClick = onStatusPillClick)
                    .padding(horizontal = 11.dp, vertical = 5.dp)
                    .testTag("top_status_pill")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .graphicsLayer {
                                alpha = if (isPulsing) pulseAlpha else 1f
                            }
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = palette.textPrimary
                    )
                    if (isLive && bitrateKbps > 0) {
                        Text(
                            text = "${bitrateKbps}k",
                            style = ObsMonoTelemetryStyle.copy(
                                fontSize = 10.sp
                            ),
                            color = palette.neonGlow
                        )
                    }
                }
                Text(
                    text = formatDuration(elapsedSeconds),
                    style = ObsMonoTelemetryStyle.copy(
                        fontSize = 11.5.sp,
                        letterSpacing = 0.6.sp
                    ),
                    color = if (isPulsing) palette.textPrimary else palette.textSecondary
                )
            }
        }
    }
}

@Composable
fun ObsSettingsTopBar(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current
    val shape = remember { RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp) }
    val bgBrush = remember(palette.isLight, palette.bgTop, palette.headerBg, palette.neonBorder) {
        Brush.horizontalGradient(
            colors = listOf(
                palette.headerBg.copy(alpha = if (palette.isLight) 0.94f else 0.88f),
                palette.panelInnerBg.copy(alpha = if (palette.isLight) 0.90f else 0.72f),
                palette.headerBg.copy(alpha = if (palette.isLight) 0.94f else 0.88f)
            )
        )
    }
    val borderBrush = remember(palette.neonBorder, palette.neonGlow) {
        Brush.horizontalGradient(
            colors = listOf(
                palette.neonBorder.copy(alpha = 0.25f),
                palette.neonGlow.copy(alpha = 0.65f),
                Color.White.copy(alpha = 0.22f),
                palette.neonGlow.copy(alpha = 0.65f),
                palette.neonBorder.copy(alpha = 0.25f)
            )
        )
    }
    val badgeBg = remember(palette.panelInnerBg, palette.neonBorder, palette.neonGlow) {
        Brush.linearGradient(
            colors = listOf(
                palette.neonGlow.copy(alpha = 0.22f),
                palette.neonBorder.copy(alpha = 0.12f),
                palette.panelInnerBg.copy(alpha = 0.85f)
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(bgBrush, shape)
            .border(width = 1.dp, brush = borderBrush, shape = shape)
            .clip(shape)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBackClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("settings_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = palette.neonGlow,
                    modifier = Modifier.size(30.dp)
                )
            }

            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(badgeBg)
                    .border(
                        width = 1.dp,
                        color = palette.neonGlow.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(11.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                ObsSwirlLogo(modifier = Modifier.size(24.dp))
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.brand_title),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = palette.textPrimary
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(palette.neonGlow.copy(alpha = 0.14f))
                            .border(
                                width = 0.8.dp,
                                color = palette.neonGlow.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(6.dp)
                            )
                            .padding(horizontal = 5.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.brand_subtitle).uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.7.sp
                            ),
                            color = palette.neonGlow
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(11.dp))
                    .background(palette.panelInnerBg.copy(alpha = 0.72f))
                    .border(
                        width = 1.dp,
                        color = palette.neonGlow.copy(alpha = 0.42f),
                        shape = RoundedCornerShape(11.dp)
                    )
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = stringResource(R.string.nav_settings),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = palette.textPrimary
                )
            }
        }
    }
}

@Composable
fun ObsBottomNavBar(
    currentRoute: ObsRoute,
    onNavigate: (ObsRoute) -> Unit,
    isStreaming: Boolean = false,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current
    val navShape = remember { RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp) }
    val navBgBrush = remember(palette.isLight, palette.headerBg, palette.bgTop) {
        Brush.verticalGradient(
            colors = listOf(
                palette.headerBg.copy(alpha = if (palette.isLight) 0.96f else 0.90f),
                palette.bgTop.copy(alpha = if (palette.isLight) 0.98f else 0.97f)
            )
        )
    }
    val topBorderBrush = remember(palette.neonBorder, palette.neonGlow) {
        Brush.horizontalGradient(
            colors = listOf(
                palette.neonBorder.copy(alpha = 0.18f),
                palette.neonGlow.copy(alpha = 0.48f),
                Color.White.copy(alpha = 0.18f),
                palette.neonGlow.copy(alpha = 0.48f),
                palette.neonBorder.copy(alpha = 0.18f)
            )
        )
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(navBgBrush, navShape)
            .border(width = 1.dp, brush = topBorderBrush, shape = navShape)
            .clip(navShape)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        ObsBottomNavItem(
            label = stringResource(R.string.nav_home),
            icon = Icons.Rounded.Home,
            selected = currentRoute == ObsRoute.HOME,
            showLiveDot = false,
            testTag = "nav_home_tab",
            onClick = { onNavigate(ObsRoute.HOME) },
            modifier = Modifier.weight(1f)
        )

        ObsBottomNavItem(
            label = stringResource(R.string.nav_stream),
            icon = Icons.Rounded.Sensors,
            selected = currentRoute == ObsRoute.STREAM,
            showLiveDot = isStreaming,
            testTag = "nav_stream_tab",
            onClick = { onNavigate(ObsRoute.STREAM) },
            modifier = Modifier.weight(1f)
        )

        ObsBottomNavItem(
            label = stringResource(R.string.nav_settings),
            icon = Icons.Rounded.Settings,
            selected = currentRoute == ObsRoute.SETTINGS,
            showLiveDot = false,
            testTag = "nav_settings_tab",
            onClick = { onNavigate(ObsRoute.SETTINGS) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ObsBottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    showLiveDot: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalObsPalette.current
    val shape = remember { RoundedCornerShape(12.dp) }
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.02f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "nav_scale"
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) palette.neonGlow.copy(alpha = 0.85f) else palette.divider.copy(alpha = 0.6f),
        animationSpec = tween(durationMillis = 180),
        label = "nav_border"
    )
    val iconTint by animateColorAsState(
        targetValue = if (selected) palette.neonGlow else palette.textSecondary,
        animationSpec = tween(durationMillis = 180),
        label = "nav_icon"
    )
    val bgBrush = remember(selected, palette.neonBorder, palette.panelInnerBg, palette.panelBg) {
        if (selected) {
            Brush.verticalGradient(
                colors = listOf(
                    palette.neonGlow.copy(alpha = 0.22f),
                    palette.neonBorder.copy(alpha = 0.14f),
                    palette.panelBg.copy(alpha = 0.85f)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    palette.panelInnerBg.copy(alpha = 0.45f),
                    palette.panelBg.copy(alpha = 0.65f)
                )
            )
        }
    }

    Box(
        modifier = modifier
            .height(52.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .drawWithCache {
                val glowStroke = Stroke(width = 2.5.dp.toPx())
                val expand = 1.2.dp.toPx()
                val cr = CornerRadius(13.dp.toPx(), 13.dp.toPx())
                onDrawBehind {
                    if (selected) {
                        drawRoundRect(
                            color = palette.neonGlow.copy(alpha = if (palette.isLight) 0.14f else 0.22f),
                            topLeft = Offset(-expand, -expand),
                            size = Size(size.width + expand * 2f, size.height + expand * 2f),
                            cornerRadius = cr,
                            style = glowStroke
                        )
                    }
                }
            }
            .background(bgBrush, shape)
            .border(
                width = if (selected) 1.2.dp else 0.8.dp,
                color = borderColor,
                shape = shape
            )
            .clip(shape)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
                if (showLiveDot) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(palette.liveRed)
                    )
                }
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = if (selected) palette.textPrimary else palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
