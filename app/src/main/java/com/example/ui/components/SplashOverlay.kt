package com.example.ui.components

import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI

@Composable
fun StudioCircularSplashOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val progress = remember { Animatable(0f) }
    val scaleAnim = remember { Animatable(0.84f) }
    var visible by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        scaleAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 550, easing = FastOutSlowInEasing)
        )
    }

    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2000, easing = LinearEasing)
        )
        visible = false
        onFinished()
    }

    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(animationSpec = tween(durationMillis = 240)),
        modifier = modifier
    ) {
        val bgBrush = remember {
            Brush.radialGradient(
                colors = listOf(
                    Color(0xFF0A2454),
                    Color(0xFF050E24),
                    Color(0xFF020612)
                )
            )
        }
        val innerFillBrush = remember {
            Brush.radialGradient(
                colors = listOf(
                    Color(0xFF0E326E),
                    Color(0xFF061635),
                    Color(0xFF030A1C)
                )
            )
        }
        val ringSweep = progress.value * 360f
        val ringRotation = progress.value * 90f

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(bgBrush)
                .testTag("sm_splash_overlay")
                .semantics { contentDescription = "SM DEVELOPMENT TEAM - SM TEAM" },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(250.dp)
                    .graphicsLayer {
                        scaleX = scaleAnim.value
                        scaleY = scaleAnim.value
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val outerRadius = size.minDimension * 0.46f
                    val textRadius = size.minDimension * 0.37f
                    val innerRadius = size.minDimension * 0.275f

                    // Soft outer ambient halo
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF00D8FF).copy(alpha = 0.24f),
                                Color(0xFF2979FF).copy(alpha = 0.08f),
                                Color.Transparent
                            ),
                            center = Offset(cx, cy),
                            radius = outerRadius * 1.18f
                        ),
                        radius = outerRadius * 1.18f,
                        center = Offset(cx, cy)
                    )

                    // Base subtle circular track
                    drawCircle(
                        color = Color(0xFF1A4B8C).copy(alpha = 0.45f),
                        radius = outerRadius,
                        center = Offset(cx, cy),
                        style = Stroke(width = 3.dp.toPx())
                    )

                    // Animated 2-second full circular sweep arc
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color(0xFF1976D2),
                                Color(0xFF00E5FF),
                                Color(0xFF80F3FF),
                                Color(0xFF00B0FF),
                                Color(0xFF1976D2)
                            ),
                            center = Offset(cx, cy)
                        ),
                        startAngle = -90f + ringRotation,
                        sweepAngle = ringSweep.coerceAtLeast(18f),
                        useCenter = false,
                        topLeft = Offset(cx - outerRadius, cy - outerRadius),
                        size = Size(outerRadius * 2f, outerRadius * 2f),
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    )

                    // Middle subtle ring enclosing the circular SM DEVELOPMENT TEAM text
                    drawCircle(
                        color = Color(0xFF00D8FF).copy(alpha = 0.32f),
                        radius = innerRadius * 1.07f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.2.dp.toPx())
                    )

                    // Full-circle curved text: "SM DEVELOPMENT TEAM"
                    val circlePath = AndroidPath().apply {
                        addCircle(cx, cy, textRadius, AndroidPath.Direction.CW)
                    }
                    val ringLabel = "SM DEVELOPMENT TEAM  •  SM DEVELOPMENT TEAM  •  "
                    val circumference = (2.0 * PI * textRadius).toFloat()
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color(0xFFE0F7FF).toArgb()
                        textSize = 12.5.sp.toPx()
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        letterSpacing = 0.14f
                    }
                    // Scale textSize gracefully so the repeated ring text fills 360 degrees without clipping
                    val measured = paint.measureText(ringLabel)
                    if (measured > 0f) {
                        paint.textSize = paint.textSize * (circumference / measured) * 0.96f
                    }
                    drawContext.canvas.nativeCanvas.save()
                    drawContext.canvas.nativeCanvas.rotate(-90f + ringRotation * 0.65f, cx, cy)
                    drawContext.canvas.nativeCanvas.drawTextOnPath(ringLabel, circlePath, 0f, paint.textSize * 0.34f, paint)
                    drawContext.canvas.nativeCanvas.restore()
                }

                // Inner glowing circle ("gola ke beech me SM TEAM")
                Box(
                    modifier = Modifier
                        .size(126.dp)
                        .clip(CircleShape)
                        .background(innerFillBrush)
                        .border(
                            width = 2.dp,
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF80F3FF),
                                    Color(0xFF00B8FF),
                                    Color(0xFF2979FF)
                                )
                            ),
                            shape = CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "SM TEAM",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.4.sp
                            ),
                            color = Color.White,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .size(width = 46.dp, height = 2.5.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(
                                            Color.Transparent,
                                            Color(0xFF00E5FF),
                                            Color.Transparent
                                        )
                                    )
                                )
                        )
                    }
                }
            }
        }
    }
}
