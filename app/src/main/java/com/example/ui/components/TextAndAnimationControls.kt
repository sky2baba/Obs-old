package com.example.ui.components

import android.graphics.RectF
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AnimatedBackgroundRenderer
import com.example.data.AnimationClockRegistry
import com.example.model.AnimationCategory
import com.example.model.AnimationPreset
import com.example.model.MediaScaleMode
import com.example.model.TextAlignmentMode
import com.example.model.TextFontFamily
import com.example.model.TextScrollDirection
import com.example.ui.theme.LocalObsPalette
import kotlin.math.roundToInt

@Composable
fun ScrollingTextEditorPanel(
    textValue: String,
    onTextValueChange: (String) -> Unit,
    textColorHex: Long,
    onTextColorChange: (Long) -> Unit,
    textBgColorHex: Long,
    onTextBgColorChange: (Long) -> Unit,
    textBgOpacity: Float,
    onTextBgOpacityChange: (Float) -> Unit,
    textOpacity: Float,
    onTextOpacityChange: (Float) -> Unit,
    textSizeSp: Float,
    onTextSizeChange: (Float) -> Unit,
    textPosX: Float,
    onTextPosXChange: (Float) -> Unit,
    textPosY: Float,
    onTextPosYChange: (Float) -> Unit,
    isScrolling: Boolean,
    onIsScrollingChange: (Boolean) -> Unit,
    scrollSpeed: Float,
    onScrollSpeedChange: (Float) -> Unit,
    scrollDirection: TextScrollDirection,
    onScrollDirectionChange: (TextScrollDirection) -> Unit,
    textAlignment: TextAlignmentMode,
    onTextAlignmentChange: (TextAlignmentMode) -> Unit,
    textFontFamily: TextFontFamily,
    onTextFontFamilyChange: (TextFontFamily) -> Unit,
    hasShadow: Boolean,
    onHasShadowChange: (Boolean) -> Unit
) {
    val palette = LocalObsPalette.current

    val textColors = remember {
        listOf(0xFFFFFFFFL, 0xFF00E5FFL, 0xFFFFD600L, 0xFF00E676L, 0xFFFF3B4EL, 0xFFFF80ABL)
    }
    val bgColors = remember {
        listOf(0xAA030A18L, 0xFF000000L, 0xFF0B2545L, 0xFF4A0E2EL, 0xFF1B4332L, 0xFFB00020L)
    }

    // Live interactive preview box
    Text(
        text = "Live Text Preview (Drag inside to position)",
        color = palette.textSecondary,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold
    )
    LiveTextPreviewBox(
        textValue = textValue.ifBlank { "LIVE STREAM" },
        textColorHex = textColorHex,
        textBgColorHex = textBgColorHex,
        textBgOpacity = textBgOpacity,
        textOpacity = textOpacity,
        textSizeSp = textSizeSp,
        textPosX = textPosX,
        textPosY = textPosY,
        isScrolling = isScrolling,
        scrollSpeed = scrollSpeed,
        scrollDirection = scrollDirection,
        textAlignment = textAlignment,
        textFontFamily = textFontFamily,
        hasShadow = hasShadow,
        onDragPosition = { nx, ny ->
            onTextPosXChange(nx.coerceIn(0.03f, 0.97f))
            onTextPosYChange(ny.coerceIn(0.05f, 0.96f))
        }
    )

    OutlinedTextField(
        value = textValue,
        onValueChange = onTextValueChange,
        label = { Text("Scrolling / Overlay Text") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("text_overlay_input")
    )

    // Preset Positions
    Text("Position Presets (Safe Area)", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val presets = listOf(
            "Top" to (0.5f to 0.08f),
            "Bottom" to (0.5f to 0.88f),
            "Left" to (0.05f to 0.50f),
            "Center" to (0.5f to 0.50f),
            "Right" to (0.95f to 0.50f)
        )
        presets.forEach { (label, coords) ->
            SmallChoiceChip(
                label = label,
                selected = kotlin.math.abs(textPosX - coords.first) < 0.06f && kotlin.math.abs(textPosY - coords.second) < 0.06f,
                onClick = {
                    onTextPosXChange(coords.first)
                    onTextPosYChange(coords.second)
                },
                testTag = "text_pos_preset_${label.lowercase()}"
            )
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text("X: ${(textPosX * 100).roundToInt()}%", color = palette.textPrimary, fontSize = 11.sp)
            Slider(value = textPosX, onValueChange = onTextPosXChange, valueRange = 0.03f..0.97f)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("Y: ${(textPosY * 100).roundToInt()}%", color = palette.textPrimary, fontSize = 11.sp)
            Slider(value = textPosY, onValueChange = onTextPosYChange, valueRange = 0.05f..0.96f)
        }
    }

    // Text Size & Opacity
    Text("Text Size: ${textSizeSp.roundToInt()} sp", color = palette.textPrimary, fontSize = 11.sp)
    Slider(value = textSizeSp, onValueChange = onTextSizeChange, valueRange = 8f..32f)

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Text Opacity: ${(textOpacity * 100).roundToInt()}%", color = palette.textPrimary, fontSize = 11.sp)
            Slider(value = textOpacity, onValueChange = onTextOpacityChange, valueRange = 0.1f..1f)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("BG Opacity: ${(textBgOpacity * 100).roundToInt()}%", color = palette.textPrimary, fontSize = 11.sp)
            Slider(value = textBgOpacity, onValueChange = onTextBgOpacityChange, valueRange = 0f..1f)
        }
    }

    // Font & Alignment
    Text("Font Style", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        TextFontFamily.entries.forEach { font ->
            SmallChoiceChip(
                label = font.label,
                selected = textFontFamily == font,
                onClick = { onTextFontFamilyChange(font) }
            )
        }
    }

    Text("Alignment & Shadow", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextAlignmentMode.entries.forEach { align ->
                SmallChoiceChip(
                    label = align.label,
                    selected = textAlignment == align,
                    onClick = { onTextAlignmentChange(align) }
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Shadow", color = palette.textPrimary, fontSize = 11.sp)
            Spacer(modifier = Modifier.width(4.dp))
            Switch(checked = hasShadow, onCheckedChange = onHasShadowChange)
        }
    }

    // Colors
    Text("Text Color", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        textColors.forEach { hex ->
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(hex))
                    .border(
                        width = if (textColorHex == hex) 2.2.dp else 1.dp,
                        color = if (textColorHex == hex) palette.neonGlow else palette.divider,
                        shape = CircleShape
                    )
                    .clickable { onTextColorChange(hex) }
            )
        }
    }

    Text("Background Color", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        bgColors.forEach { hex ->
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(hex).copy(alpha = 1f))
                    .border(
                        width = if (textBgColorHex == hex) 2.2.dp else 1.dp,
                        color = if (textBgColorHex == hex) palette.neonGlow else palette.divider,
                        shape = CircleShape
                    )
                    .clickable { onTextBgColorChange(hex) }
            )
        }
    }

    // Continuous Scrolling & Direction
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Continuous Scrolling / Loop", color = palette.textPrimary, fontSize = 13.sp)
        Switch(
            checked = isScrolling,
            onCheckedChange = onIsScrollingChange,
            modifier = Modifier.testTag("text_scrolling_switch")
        )
    }

    if (isScrolling) {
        Text("Scroll Speed: ${String.format("%.1fx", scrollSpeed)}", color = palette.textPrimary, fontSize = 11.sp)
        Slider(value = scrollSpeed, onValueChange = onScrollSpeedChange, valueRange = 0.3f..3.0f)

        Text("Scroll Direction", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TextScrollDirection.entries.forEach { dir ->
                SmallChoiceChip(
                    label = dir.label,
                    selected = scrollDirection == dir,
                    onClick = { onScrollDirectionChange(dir) },
                    testTag = "text_dir_${dir.name.lowercase()}"
                )
            }
        }
    }
}

@Composable
private fun LiveTextPreviewBox(
    textValue: String,
    textColorHex: Long,
    textBgColorHex: Long,
    textBgOpacity: Float,
    textOpacity: Float,
    textSizeSp: Float,
    textPosX: Float,
    textPosY: Float,
    isScrolling: Boolean,
    scrollSpeed: Float,
    scrollDirection: TextScrollDirection,
    textAlignment: TextAlignmentMode,
    textFontFamily: TextFontFamily,
    hasShadow: Boolean,
    onDragPosition: (Float, Float) -> Unit
) {
    val palette = LocalObsPalette.current
    var frameNs by remember { mutableLongStateOf(0L) }
    if (isScrolling && Build.FINGERPRINT != "robolectric") {
        LaunchedEffect(isScrolling, scrollSpeed, scrollDirection) {
            while (true) {
                withFrameNanos { frameNs = it }
            }
        }
    }

    val composeFont = when (textFontFamily) {
        TextFontFamily.DEFAULT -> FontFamily.Default
        TextFontFamily.SANS_SERIF -> FontFamily.SansSerif
        TextFontFamily.SERIF -> FontFamily.Serif
        TextFontFamily.MONOSPACE -> FontFamily.Monospace
        TextFontFamily.BOLD_CONDENSED -> FontFamily.SansSerif
    }
    val textAlign = when (textAlignment) {
        TextAlignmentMode.LEFT -> TextAlign.Start
        TextAlignmentMode.CENTER -> TextAlign.Center
        TextAlignmentMode.RIGHT -> TextAlign.End
    }
    val bgColor = Color(textBgColorHex).copy(alpha = (textBgOpacity * textOpacity).coerceIn(0f, 1f))
    val fgColor = Color(textColorHex).copy(alpha = textOpacity.coerceIn(0.1f, 1f))
    val style = TextStyle(
        color = fgColor,
        fontSize = (textSizeSp * 0.85f).coerceIn(9f, 22f).sp,
        fontWeight = FontWeight.Bold,
        fontFamily = composeFont,
        textAlign = textAlign,
        shadow = if (hasShadow) Shadow(Color.Black.copy(alpha = 0.85f), Offset(1.5f, 1.5f), 3f) else null
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF060E1F))
            .border(1.dp, palette.neonBorder.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    val nx = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0.03f, 0.97f)
                    val ny = (change.position.y / size.height.toFloat().coerceAtLeast(1f)).coerceIn(0.05f, 0.96f)
                    onDragPosition(nx, ny)
                }
            }
            .padding(6.dp)
            .testTag("text_live_preview_box")
    ) {
        val boxW = maxWidth
        val boxH = maxHeight
        if (isScrolling) {
            val topFrac = textPosY.coerceIn(0.05f, 0.92f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints)
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            val y = ((constraints.maxHeight - p.height).coerceAtLeast(0) * topFrac).roundToInt()
                            p.placeRelative(0, y)
                        }
                    }
                    .clip(RoundedCornerShape(5.dp))
                    .background(bgColor)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                val periodMs = (4200f / scrollSpeed.coerceIn(0.3f, 3.0f)).toLong().coerceAtLeast(1200L)
                val progress = ((frameNs / 1_000_000L) % periodMs).toFloat() / periodMs.toFloat()
                val bias = if (scrollDirection == TextScrollDirection.RIGHT_TO_LEFT) {
                    (1f - progress * 2f)
                } else {
                    (-1f + progress * 2f)
                }
                Text(
                    text = "$textValue   •   $textValue",
                    style = style,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.layout { measurable, constraints ->
                        val p = measurable.measure(constraints.copy(maxWidth = Int.MAX_VALUE))
                        val availW = constraints.maxWidth
                        val xOff = ((availW * 0.5f) * bias).roundToInt()
                        layout(availW, p.height) {
                            p.placeRelative(xOff, 0)
                        }
                    }
                )
            }
        } else {
            Box(
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(constraints.copy(maxWidth = (constraints.maxWidth * 0.92f).roundToInt()))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            val maxX = (constraints.maxWidth - p.width).coerceAtLeast(0)
                            val maxY = (constraints.maxHeight - p.height).coerceAtLeast(0)
                            p.placeRelative(
                                (maxX * textPosX.coerceIn(0.03f, 0.97f)).roundToInt(),
                                (maxY * textPosY.coerceIn(0.05f, 0.96f)).roundToInt()
                            )
                        }
                    }
                    .clip(RoundedCornerShape(5.dp))
                    .background(bgColor)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(text = textValue, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // Subtle safe-area corner indicator
        Text(
            text = "${boxW.value.roundToInt()}×${boxH.value.roundToInt()} safe",
            color = palette.textSecondary.copy(alpha = 0.45f),
            fontSize = 8.sp,
            modifier = Modifier.align(Alignment.TopEnd)
        )
    }
}

@Composable
fun AnimationBackgroundEditorPanel(
    sourceIdForClock: String,
    selectedCategory: AnimationCategory,
    onCategoryChange: (AnimationCategory) -> Unit,
    selectedPreset: AnimationPreset,
    onPresetChange: (AnimationPreset) -> Unit,
    mediaUri: String?,
    onPickVideoAnimation: () -> Unit,
    onClearVideoAnimation: () -> Unit,
    animationSpeed: Float,
    onSpeedChange: (Float) -> Unit,
    opacity: Float,
    onOpacityChange: (Float) -> Unit,
    brightness: Float,
    onBrightnessChange: (Float) -> Unit,
    scaleMode: MediaScaleMode,
    onScaleModeChange: (MediaScaleMode) -> Unit,
    fullScreen: Boolean,
    onFullScreenChange: (Boolean) -> Unit,
    loopPlayback: Boolean,
    onLoopPlaybackChange: (Boolean) -> Unit,
    isPlaying: Boolean,
    onPlayClick: () -> Unit,
    onPauseClick: () -> Unit,
    onStopClick: () -> Unit
) {
    val palette = LocalObsPalette.current

    // Live animation preview canvas
    var frameNs by remember { mutableLongStateOf(System.nanoTime()) }
    if (isPlaying && Build.FINGERPRINT != "robolectric") {
        LaunchedEffect(isPlaying, selectedPreset, animationSpeed) {
            while (true) {
                withFrameNanos { frameNs = it }
            }
        }
    }

    Text(
        text = if (mediaUri.isNullOrBlank()) "Live Animation Preview (${selectedPreset.label})" else "Imported Video Animation",
        color = palette.textSecondary,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(106.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF040914))
            .border(1.dp, palette.neonBorder.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .testTag("animation_live_preview"),
        contentAlignment = Alignment.Center
    ) {
        if (mediaUri.isNullOrBlank()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val t = AnimationClockRegistry.advanceAndGetSeconds(
                    sourceId = sourceIdForClock,
                    nowNs = frameNs,
                    speed = animationSpeed,
                    isPlaying = isPlaying,
                    loop = loopPlayback
                )
                drawIntoCanvas { canvas ->
                    AnimatedBackgroundRenderer.renderPreset(
                        canvas = canvas.nativeCanvas,
                        preset = selectedPreset,
                        dstRect = RectF(0f, 0f, size.width, size.height),
                        timeSec = t,
                        opacity = opacity,
                        brightness = brightness,
                        scaleMode = scaleMode
                    )
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, tint = palette.neonGlow, modifier = Modifier.size(28.dp))
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = mediaUri.substringAfterLast('/').substringAfterLast(':').ifBlank { "Imported Animation Video" },
                    color = palette.textPrimary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                Text("Plays in Scene Viewport & Live RTMP", color = palette.neonGlow, fontSize = 9.sp)
            }
        }
    }

    // Start / Pause / Stop Transport Controls
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onPlayClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isPlaying) palette.neonGlow.copy(alpha = 0.25f) else palette.panelInnerBg,
                contentColor = if (isPlaying) palette.neonGlow else palette.textPrimary
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("anim_play_button")
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(3.dp))
            Text("Start", fontSize = 11.sp)
        }
        Button(
            onClick = onPauseClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (!isPlaying) palette.warningOrange.copy(alpha = 0.22f) else palette.panelInnerBg,
                contentColor = if (!isPlaying) palette.warningOrange else palette.textPrimary
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("anim_pause_button")
        ) {
            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(3.dp))
            Text("Pause", fontSize = 11.sp)
        }
        Button(
            onClick = onStopClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.panelInnerBg,
                contentColor = palette.textPrimary
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("anim_stop_button")
        ) {
            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(3.dp))
            Text("Stop", fontSize = 11.sp)
        }
    }

    // Category Tabs (6 categories)
    Text("Animation Category", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AnimationCategory.entries.forEach { cat ->
            SmallChoiceChip(
                label = cat.label,
                selected = selectedCategory == cat,
                onClick = {
                    onCategoryChange(cat)
                    val first = AnimationPreset.byCategory(cat).firstOrNull()
                    if (first != null && selectedPreset.category != cat) {
                        onPresetChange(first)
                    }
                },
                testTag = "anim_cat_${cat.name.lowercase()}"
            )
        }
    }

    // Presets in Category (30 total across 6 categories)
    Text("Preset (${selectedCategory.label})", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AnimationPreset.byCategory(selectedCategory).forEach { preset ->
            SmallChoiceChip(
                label = preset.label,
                selected = selectedPreset == preset && mediaUri.isNullOrBlank(),
                onClick = {
                    if (!mediaUri.isNullOrBlank()) onClearVideoAnimation()
                    onPresetChange(preset)
                },
                testTag = "anim_preset_${preset.id}"
            )
        }
    }

    // User-imported MP4 / Video animation
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onPickVideoAnimation,
            modifier = Modifier
                .weight(1f)
                .testTag("anim_import_mp4_button")
        ) {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(if (mediaUri.isNullOrBlank()) "Import MP4 / Video Animation" else "Change Video Animation", fontSize = 11.sp)
        }
        if (!mediaUri.isNullOrBlank()) {
            IconButton(onClick = onClearVideoAnimation) {
                Icon(Icons.Rounded.Clear, contentDescription = "Use Procedural Preset", tint = palette.warningOrange)
            }
        }
    }

    // Speed, Opacity, Brightness
    Text("Speed: ${String.format("%.2fx", animationSpeed)}", color = palette.textPrimary, fontSize = 11.sp)
    Slider(value = animationSpeed, onValueChange = onSpeedChange, valueRange = 0.25f..3.0f)

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Opacity: ${(opacity * 100).roundToInt()}%", color = palette.textPrimary, fontSize = 11.sp)
            Slider(value = opacity, onValueChange = onOpacityChange, valueRange = 0.1f..1.0f)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("Brightness: ${(brightness * 100).roundToInt()}%", color = palette.textPrimary, fontSize = 11.sp)
            Slider(value = brightness, onValueChange = onBrightnessChange, valueRange = 0.3f..1.7f)
        }
    }

    // Fit, Fill, Stretch + Fullscreen + Loop
    Text("Scaling", color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        MediaScaleMode.entries.forEach { mode ->
            SmallChoiceChip(
                label = mode.label,
                selected = scaleMode == mode,
                onClick = { onScaleModeChange(mode) }
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Full-Screen Background", color = palette.textPrimary, fontSize = 12.sp)
        Switch(checked = fullScreen, onCheckedChange = onFullScreenChange)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Loop Playback", color = palette.textPrimary, fontSize = 12.sp)
        Switch(checked = loopPlayback, onCheckedChange = onLoopPlaybackChange)
    }
}

@Composable
fun AudioMp3EditorPanel(
    mediaUrl: String,
    onMediaUrlChange: (String) -> Unit,
    playlist: List<String>,
    onPlaylistChange: (List<String>) -> Unit,
    onPickMp3Files: () -> Unit,
    loopPlayback: Boolean,
    onLoopPlaybackChange: (Boolean) -> Unit,
    muteAudio: Boolean,
    onMuteAudioChange: (Boolean) -> Unit
) {
    val palette = LocalObsPalette.current

    OutlinedButton(
        onClick = onPickMp3Files,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pick_mp3_files_button")
    ) {
        Icon(Icons.Rounded.LibraryMusic, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text("Select MP3 / Audio Playlist Files")
    }

    OutlinedTextField(
        value = mediaUrl,
        onValueChange = {
            onMediaUrlChange(it)
            if (playlist.isEmpty() && it.isNotBlank()) {
                onPlaylistChange(listOf(it.trim()))
            }
        },
        label = { Text("Direct Audio / MP3 URL (Optional)") },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mp3_url_input")
    )

    if (playlist.isNotEmpty()) {
        Text(
            text = "Playlist (${playlist.size} track(s))",
            color = palette.neonGlow,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(palette.panelInnerBg.copy(alpha = 0.6f))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            playlist.take(6).forEachIndexed { idx, uri ->
                val trackLabel = runCatching { android.net.Uri.decode(uri) }.getOrDefault(uri)
                    .substringAfterLast('/').substringBefore('?').substringAfterLast(':')
                    .ifBlank { "Track ${idx + 1}" }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${idx + 1}. $trackLabel",
                        color = palette.textPrimary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            val next = playlist.toMutableList().apply { removeAt(idx) }
                            onPlaylistChange(next)
                            onMediaUrlChange(next.firstOrNull().orEmpty())
                        },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Remove track", tint = palette.textSecondary, modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (playlist.size > 6) {
                Text("+ ${playlist.size - 6} more track(s)", color = palette.textSecondary, fontSize = 10.sp)
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Repeat / Loop Playlist", color = palette.textPrimary, fontSize = 12.sp)
        Switch(checked = loopPlayback, onCheckedChange = onLoopPlaybackChange)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("Mute Audio Output", color = palette.textPrimary, fontSize = 12.sp)
        Switch(checked = muteAudio, onCheckedChange = onMuteAudioChange)
    }

    Text(
        text = "Audio plays independently and mixes directly with Animated Backgrounds, Text & Logo overlays into 48 kHz Stereo AAC.",
        color = palette.textSecondary,
        fontSize = 10.sp
    )
}

@Composable
fun SmallChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String? = null
) {
    val palette = LocalObsPalette.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) palette.neonGlow.copy(alpha = 0.22f) else palette.panelInnerBg)
            .border(
                width = 1.dp,
                color = if (selected) palette.neonGlow else palette.divider,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) palette.neonGlow else palette.textPrimary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1
        )
    }
}
