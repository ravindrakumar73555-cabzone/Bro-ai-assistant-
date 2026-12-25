package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.BroMode
import kotlin.math.min

@Composable
fun BroVoiceOrb(
    mode: BroMode,
    audioLevel: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    orbSize: Dp = 204.dp
) {
    val cyan = MaterialTheme.colorScheme.primary
    val saffron = MaterialTheme.colorScheme.secondary
    val emerald = MaterialTheme.colorScheme.tertiary
    val rose = MaterialTheme.colorScheme.error
    val surfaceHigh = MaterialTheme.colorScheme.surfaceContainerHigh
    val outline = MaterialTheme.colorScheme.outline

    val primaryGlow: Color
    val secondaryGlow: Color
    when (mode) {
        BroMode.OFF -> {
            primaryGlow = outline
            secondaryGlow = surfaceHigh
        }
        BroMode.WAKE_LISTENING -> {
            primaryGlow = emerald
            secondaryGlow = cyan
        }
        BroMode.COMMAND_LISTENING -> {
            primaryGlow = cyan
            secondaryGlow = saffron
        }
        BroMode.THINKING -> {
            primaryGlow = saffron
            secondaryGlow = cyan
        }
        BroMode.SPEAKING -> {
            primaryGlow = saffron
            secondaryGlow = Color(0xFFFFC178)
        }
        BroMode.ERROR -> {
            primaryGlow = rose
            secondaryGlow = saffron
        }
    }

    val infinite = rememberInfiniteTransition(label = "bro_orb_anim")
    val spin by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = when (mode) {
                    BroMode.THINKING -> 2200
                    BroMode.COMMAND_LISTENING -> 5200
                    BroMode.SPEAKING -> 4000
                    BroMode.WAKE_LISTENING -> 9000
                    else -> 18000
                },
                easing = LinearEasing
            )
        ),
        label = "orb_spin"
    )
    val breathe by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (mode == BroMode.SPEAKING || mode == BroMode.COMMAND_LISTENING) 750 else 2000,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_breathe"
    )
    val smoothedLevel by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 320f),
        label = "audio_level"
    )

    val cdText = stringResource(R.string.cd_voice_orb)
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .size(orbSize)
            .clip(CircleShape)
            .semantics { contentDescription = cdText }
            .testTag("bro_voice_orb")
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = primaryGlow),
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val diameter = min(size.width, size.height)
            val radius = diameter / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val pulseBoost = 1f + (smoothedLevel * 0.14f)
            val outerGlowRadius = radius * (if (mode == BroMode.OFF) 0.78f else breathe * pulseBoost)

            // Soft radial aura
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = if (mode == BroMode.OFF) 0.10f else 0.34f),
                        secondaryGlow.copy(alpha = if (mode == BroMode.OFF) 0.04f else 0.14f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = outerGlowRadius.coerceAtMost(radius)
                ),
                radius = radius,
                center = center
            )

            // Subtle outer orbital halo
            if (mode != BroMode.OFF) {
                drawCircle(
                    color = primaryGlow.copy(alpha = 0.18f),
                    radius = radius * (0.76f + smoothedLevel * 0.09f),
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }

            // Interlocking dual signature arcs (matching Bro launcher icon)
            val arcOuter = diameter * 0.68f
            val arcOffset = Offset((size.width - arcOuter) / 2f, (size.height - arcOuter) / 2f)
            val strokePx = if (mode == BroMode.OFF) 4.dp.toPx() else (6.5f + smoothedLevel * 3f).dp.toPx()

            rotate(degrees = spin, pivot = center) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            primaryGlow.copy(alpha = 0.0f),
                            primaryGlow,
                            primaryGlow.copy(alpha = 0.85f),
                            Color.Transparent
                        ),
                        center = center
                    ),
                    startAngle = 12f,
                    sweepAngle = 215f,
                    useCenter = false,
                    topLeft = arcOffset,
                    size = Size(arcOuter, arcOuter),
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }

            val arcInner = diameter * 0.56f
            val arcInnerOffset = Offset((size.width - arcInner) / 2f, (size.height - arcInner) / 2f)
            rotate(degrees = -spin * 0.72f + 90f, pivot = center) {
                drawArc(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color.Transparent,
                            secondaryGlow.copy(alpha = 0.9f),
                            secondaryGlow.copy(alpha = 0.45f),
                            Color.Transparent
                        ),
                        center = center
                    ),
                    startAngle = 35f,
                    sweepAngle = 195f,
                    useCenter = false,
                    topLeft = arcInnerOffset,
                    size = Size(arcInner, arcInner),
                    style = Stroke(width = strokePx * 0.78f, cap = StrokeCap.Round)
                )
            }

            // Core glass sphere
            val coreRadius = diameter * 0.22f * (if (mode == BroMode.OFF) 1f else (0.97f + smoothedLevel * 0.08f))
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryGlow.copy(alpha = if (mode == BroMode.OFF) 0.22f else 0.42f),
                        Color(0xFF0E1522),
                        Color(0xFF090D16)
                    ),
                    center = center - Offset(coreRadius * 0.2f, coreRadius * 0.25f),
                    radius = coreRadius * 1.4f
                ),
                radius = coreRadius,
                center = center
            )
            drawCircle(
                color = primaryGlow.copy(alpha = if (mode == BroMode.OFF) 0.35f else 0.7f),
                radius = coreRadius,
                center = center,
                style = Stroke(width = 1.5.dp.toPx())
            )
        }

        val icon = when (mode) {
            BroMode.OFF -> Icons.Rounded.MicOff
            BroMode.SPEAKING -> Icons.Rounded.Stop
            BroMode.COMMAND_LISTENING, BroMode.THINKING -> Icons.Rounded.GraphicEq
            BroMode.WAKE_LISTENING, BroMode.ERROR -> Icons.Rounded.Mic
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (mode == BroMode.OFF) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onBackground
            },
            modifier = Modifier.size(34.dp)
        )
    }
}
