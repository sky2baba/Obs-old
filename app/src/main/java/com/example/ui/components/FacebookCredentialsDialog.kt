package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.StreamDestination
import com.example.model.StreamPlatform
import com.example.ui.theme.LocalObsPalette
import com.example.ui.theme.ObsFacebookBlue

@Composable
fun SaveFacebookCredentialsDialog(
    facebookDestinations: List<StreamDestination>,
    onSave: (destinationId: String, rtmpUrl: String, streamKey: String) -> Unit,
    onDelete: (destinationId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalObsPalette.current
    val context = LocalContext.current
    val clipboard = remember(context) {
        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    }

    val slots = remember(facebookDestinations) {
        facebookDestinations.ifEmpty {
            listOf(
                StreamDestination(
                    id = "fb_1",
                    platform = StreamPlatform.FACEBOOK,
                    slotNumber = 1,
                    displayName = "Facebook Live 1",
                    rtmpUrl = StreamPlatform.FACEBOOK.defaultRtmpUrl
                )
            )
        }
    }

    val initialSlot = remember(slots) {
        slots.firstOrNull { it.streamKey.isNotBlank() } ?: slots.first()
    }

    var selectedId by remember { mutableStateOf(initialSlot.id) }
    var serverUrl by remember(selectedId, slots) {
        val dest = slots.firstOrNull { it.id == selectedId }
        mutableStateOf(dest?.rtmpUrl?.ifBlank { StreamPlatform.FACEBOOK.defaultRtmpUrl } ?: StreamPlatform.FACEBOOK.defaultRtmpUrl)
    }
    var streamKey by remember(selectedId, slots) {
        val dest = slots.firstOrNull { it.id == selectedId }
        mutableStateOf(dest?.streamKey.orEmpty())
    }
    var showKey by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val selectedDest = slots.firstOrNull { it.id == selectedId }
    val hasSavedKey = !selectedDest?.streamKey.isNullOrBlank()

    fun readClipboardText(): String? {
        val clip = clipboard?.primaryClip ?: return null
        if (clip.itemCount <= 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun copyToClipboard(label: String, value: String) {
        if (value.isBlank()) return
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, value))
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = palette.neonGlow,
        unfocusedBorderColor = palette.divider,
        focusedTextColor = palette.textPrimary,
        unfocusedTextColor = palette.textPrimary,
        focusedLabelColor = palette.neonGlow,
        unfocusedLabelColor = palette.textSecondary,
        cursorColor = palette.neonGlow
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("fb_credentials_dialog"),
        containerColor = palette.panelBg,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textSecondary,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "OBS Facebook Stream Key",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = palette.textPrimary
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Copy your Server URL and Stream Key from Facebook Live Producer and save them into an OBS Facebook slot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    slots.forEach { slot ->
                        val isSelected = slot.id == selectedId
                        val configured = slot.streamKey.isNotBlank()
                        Row(
                            modifier = Modifier
                                .heightIn(min = 38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (isSelected) ObsFacebookBlue.copy(alpha = 0.25f)
                                    else palette.panelInnerBg
                                )
                                .border(
                                    width = if (isSelected) 1.2.dp else 0.8.dp,
                                    color = if (isSelected) ObsFacebookBlue else palette.divider,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable {
                                    selectedId = slot.id
                                    validationError = null
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("fb_cred_slot_${slot.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = slot.displayName.replace("Facebook Live ", "FB "),
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isSelected) palette.textPrimary else palette.textSecondary
                            )
                            if (configured) {
                                Text(
                                    text = "Saved",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                    color = palette.onAirDot
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = {
                        serverUrl = it
                        validationError = null
                    },
                    label = { Text("Server URL (RTMPS / RTMP)") },
                    singleLine = true,
                    colors = fieldColors,
                    trailingIcon = {
                        Row {
                            IconButton(
                                onClick = { readClipboardText()?.let { serverUrl = it } },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = "Paste Server URL",
                                    tint = palette.neonGlow,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { copyToClipboard("Facebook Server URL", serverUrl.trim()) },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy Server URL",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fb_cred_url_input")
                )

                OutlinedTextField(
                    value = streamKey,
                    onValueChange = {
                        streamKey = it
                        validationError = null
                    },
                    label = { Text("Persistent / Live Stream Key") },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    colors = fieldColors,
                    trailingIcon = {
                        Row {
                            IconButton(
                                onClick = { showKey = !showKey },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = if (showKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showKey) "Hide Stream Key" else "Show Stream Key",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { readClipboardText()?.let { streamKey = it } },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentPaste,
                                    contentDescription = "Paste Stream Key",
                                    tint = palette.neonGlow,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { copyToClipboard("Facebook Stream Key", streamKey.trim()) },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Copy Stream Key",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("fb_cred_key_input")
                )

                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.liveRed
                    )
                }

                Text(
                    text = "Encrypted at rest with Android Keystore. Start live streaming manually from the Stream tab.",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = palette.textMuted
                )

                val activeDest = selectedDest
                if (activeDest != null && activeDest.streamKey.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            onDelete(selectedId)
                            onDismiss()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.liveRed),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("fb_cred_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Delete Saved Key for ${activeDest.displayName}")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanUrl = serverUrl.trim()
                    val cleanKey = streamKey.trim()
                    when {
                        !cleanUrl.startsWith("rtmp://", ignoreCase = true) &&
                            !cleanUrl.startsWith("rtmps://", ignoreCase = true) -> {
                            validationError = "Enter a valid rtmps:// or rtmp:// Server URL."
                        }
                        cleanKey.isBlank() -> {
                            validationError = "Enter or paste your Facebook Stream Key."
                        }
                        else -> {
                            onSave(selectedId, cleanUrl, cleanKey)
                            onDismiss()
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = ObsFacebookBlue,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("fb_cred_save_button")
            ) {
                Text("Save to OBS")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("fb_cred_cancel_button")
            ) {
                Text("Cancel", color = palette.textSecondary)
            }
        }
    )
}
