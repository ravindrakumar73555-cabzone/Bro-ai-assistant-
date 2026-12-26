package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.BroMode
import com.example.data.BroRuntimeState
import com.example.ui.components.BroVoiceOrb

private data class QuickPrompt(
    val label: String,
    val prompt: String,
    val icon: ImageVector
)

private val QUICK_PROMPTS = listOf(
    QuickPrompt("टाइम बताओ", "भाई अभी टाइम क्या हो रहा है और बैटरी कितनी है?", Icons.Rounded.Schedule),
    QuickPrompt("WhatsApp देखो", "मेरा WhatsApp मैसेज चेक करो", Icons.Rounded.MarkChatUnread),
    QuickPrompt("YouTube गाना", "YouTube पर कोई बढ़िया गाना चलाओ", Icons.Rounded.MusicNote),
    QuickPrompt("का हाल बा?", "का हाल बा भाई, आज कुछ बढ़िया बतावऽ?", Icons.Rounded.Bolt),
    QuickPrompt("कॉल लगाओ", "मम्मी को कॉल लगाओ", Icons.Rounded.Call),
)

@Composable
fun HomeScreen(
    runtime: BroRuntimeState,
    handsFreeEnabled: Boolean,
    simulatedLock: Boolean,
    onToggleService: (Boolean) -> Unit,
    onToggleHandsFree: (Boolean) -> Unit,
    onOrbClick: () -> Unit,
    onSendText: (String) -> Unit,
    onOpenSetup: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isLocked = runtime.isDeviceActuallyLocked || simulatedLock
    var inputText by rememberSaveable { mutableStateOf("") }

    val previewBg = if (LocalInspectionMode.current) {
        painterResource(R.drawable.bro_ambient_bg_1798125429483)
    } else null

    Box(modifier = modifier.fillMaxSize()) {
        // Generated ambient aurora backdrop
        AsyncImage(
            model = R.drawable.bro_ambient_bg_1798125429483,
            contentDescription = stringResource(R.string.cd_ambient_bg),
            placeholder = previewBg,
            error = previewBg,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        // Subtle scrim for crisp typography contrast
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.background.copy(alpha = 0.52f),
                            Color.Transparent,
                            MaterialTheme.colorScheme.background.copy(alpha = 0.85f)
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.Center)
                .imePadding()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(12.dp))

                // Top Header Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = stringResource(R.string.brand_subtitle),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusChip(
                            icon = if (runtime.isOnline) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                            label = if (runtime.isOnline) {
                                stringResource(R.string.status_online)
                            } else {
                                stringResource(R.string.status_offline)
                            },
                            tint = if (runtime.isOnline) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                            container = if (runtime.isOnline) {
                                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f)
                            } else {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.9f)
                            },
                            onClick = onOpenSetup,
                            testTag = "network_status_chip"
                        )
                        StatusChip(
                            icon = if (isLocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                            label = when {
                                simulatedLock && !runtime.isDeviceActuallyLocked ->
                                    stringResource(R.string.status_test_lock)
                                isLocked -> stringResource(R.string.status_locked)
                                else -> stringResource(R.string.status_unlocked)
                            },
                            tint = if (isLocked) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            container = if (isLocked) {
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.9f)
                            } else {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                            },
                            onClick = onOpenSetup,
                            testTag = "lock_status_chip"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Hero Voice Orb
                BroVoiceOrb(
                    mode = runtime.mode,
                    audioLevel = runtime.audioLevel,
                    onClick = onOrbClick,
                    orbSize = 210.dp
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Mode Label
                val modeHeadline = when (runtime.mode) {
                    BroMode.OFF -> stringResource(R.string.state_idle)
                    BroMode.WAKE_LISTENING -> stringResource(R.string.state_wake_listening)
                    BroMode.COMMAND_LISTENING -> stringResource(R.string.state_command_listening)
                    BroMode.THINKING -> stringResource(R.string.state_thinking)
                    BroMode.SPEAKING -> stringResource(R.string.state_speaking)
                    BroMode.ERROR -> stringResource(R.string.state_error)
                }
                Text(
                    text = modeHeadline,
                    style = MaterialTheme.typography.titleMedium,
                    color = when (runtime.mode) {
                        BroMode.ERROR -> MaterialTheme.colorScheme.error
                        BroMode.SPEAKING, BroMode.THINKING -> MaterialTheme.colorScheme.secondary
                        BroMode.COMMAND_LISTENING -> MaterialTheme.colorScheme.primary
                        BroMode.WAKE_LISTENING -> MaterialTheme.colorScheme.tertiary
                        BroMode.OFF -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Live Subtitle / Reply Card
                val displayedReply = when {
                    runtime.mode == BroMode.ERROR && !runtime.errorMessage.isNullOrBlank() ->
                        runtime.errorMessage
                    runtime.streamingReply.isNotBlank() -> runtime.streamingReply
                    runtime.lastBroReply.isNotBlank() -> runtime.lastBroReply
                    else -> ""
                }
                AnimatedContent(
                    targetState = Triple(runtime.heardTranscript, displayedReply, runtime.mode == BroMode.ERROR),
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "reply_card"
                ) { (heard, reply, isErr) ->
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = if (isErr) {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f)
                        } else {
                            MaterialTheme.colorScheme.surface.copy(alpha = 0.78f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (isErr) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (heard.isNotBlank()) {
                                Text(
                                    text = "“$heard”",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = reply.ifBlank {
                                    "“Hey Bro” बोलो या नीचे किसी बटन पर टैप करो — हिंदी, भोजपुरी या English, मैं तुरंत समझ जाऊँगा।"
                                },
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = if (reply.isNotBlank()) FontWeight.Medium else FontWeight.Normal
                                ),
                                color = if (isErr) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                            AnimatedVisibility(visible = runtime.lastAction != null) {
                                runtime.lastAction?.let { badge ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier
                                            .padding(top = 4.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when {
                                                    badge.blockedByLock -> MaterialTheme.colorScheme.secondaryContainer
                                                    badge.succeeded -> MaterialTheme.colorScheme.primaryContainer
                                                    else -> MaterialTheme.colorScheme.errorContainer
                                                }
                                            )
                                            .padding(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (badge.blockedByLock) Icons.Rounded.Lock else Icons.Rounded.Bolt,
                                            contentDescription = null,
                                            tint = when {
                                                badge.blockedByLock -> MaterialTheme.colorScheme.secondary
                                                badge.succeeded -> MaterialTheme.colorScheme.primary
                                                else -> MaterialTheme.colorScheme.error
                                            },
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = badge.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Primary ON / OFF Background Service Control Card
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = if (runtime.isServiceEnabled) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (runtime.isServiceEnabled) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("power_control_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (runtime.isServiceEnabled) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHigh
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PowerSettingsNew,
                                    contentDescription = null,
                                    tint = if (runtime.isServiceEnabled) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = if (runtime.isServiceEnabled) {
                                        stringResource(R.string.power_on_title)
                                    } else {
                                        stringResource(R.string.power_off_title)
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (runtime.isServiceEnabled) {
                                        stringResource(R.string.power_on_subtitle)
                                    } else {
                                        stringResource(R.string.power_off_subtitle)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Switch(
                            checked = runtime.isServiceEnabled,
                            onCheckedChange = onToggleService,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                                checkedTrackColor = MaterialTheme.colorScheme.primary,
                                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                            ),
                            modifier = Modifier.testTag("bro_power_switch")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Quick Hands-Free / Tap-to-Talk Toggle + Try Prompts
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusChip(
                        icon = if (handsFreeEnabled) Icons.Rounded.Hearing else Icons.Rounded.TouchApp,
                        label = if (handsFreeEnabled) {
                            stringResource(R.string.mode_handsfree_chip)
                        } else {
                            stringResource(R.string.mode_tap_chip)
                        },
                        tint = if (handsFreeEnabled) {
                            MaterialTheme.colorScheme.tertiary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        container = if (handsFreeEnabled) {
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f)
                        },
                        onClick = { onToggleHandsFree(!handsFreeEnabled) },
                        testTag = "handsfree_mode_chip"
                    )
                    QUICK_PROMPTS.forEach { item ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .clip(CircleShape)
                                .testTag("quick_chip_${item.label}")
                                .clickable { onSendText(item.prompt) }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // Docked Command Text Input Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.input_placeholder),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.82f),
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (inputText.isNotBlank()) {
                                onSendText(inputText)
                                inputText = ""
                            }
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("command_input_field")
                )

                IconButton(
                    onClick = {
                        if (inputText.isNotBlank()) {
                            onSendText(inputText)
                            inputText = ""
                        } else {
                            onOrbClick()
                        }
                    },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("send_command_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = stringResource(R.string.cd_send_message),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusChip(
    icon: ImageVector,
    label: String,
    tint: Color,
    container: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = CircleShape,
        color = container,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
        modifier = Modifier
            .clip(CircleShape)
            .testTag(testTag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tint
            )
        }
    }
}
