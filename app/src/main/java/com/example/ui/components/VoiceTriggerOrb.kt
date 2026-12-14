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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.ChampagneGold

/**
 * Minimalist letter-free animated Voice Core button for the Home screen:
 * rotating orbital energy rings, audio-RMS harmonic glow, and center Microphone icon.
 */
@Composable
fun VoiceTriggerOrb(
    isListening: Boolean,
    isLocked: Boolean,
    rmsLevel: Float,
    onClick: () -> Unit,
    size: Dp = 176.dp,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val error = MaterialTheme.colorScheme.error
    val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer

    val activeColor = when {
        isLocked -> error
        isListening -> primary
        else -> ChampagneGold
    }

    val infinite = rememberInfiniteTransition(label = "voice_orb")
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isListening) 2600 else 9000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_spin"
    )

    val pulse by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_pulse"
    )

    val smoothRms by animateFloatAsState(
        targetValue = if (isListening) rmsLevel.coerceIn(0f, 1f) else 0f,
        animationSpec = spring(stiffness = 450f),
        label = "orb_rms"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = size / 2),
                role = Role.Button,
                onClick = onClick
            )
            .testTag("voice_trigger_orb")
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val center = Offset(cx, cy)
            val baseR = (this.size.minDimension * 0.30f) * pulse + (smoothRms * 16.dp.toPx())

            // Ambient radial energy halo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        activeColor.copy(alpha = if (isListening) 0.32f else 0.18f),
                        primary.copy(alpha = 0.07f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = this.size.minDimension * 0.49f
                ),
                radius = this.size.minDimension * 0.49f,
                center = center
            )

            // Outer rotating kinetic arc
            val outerR = baseR + 20.dp.toPx() + (smoothRms * 8.dp.toPx())
            // Precision bezel tick marks around outer orbit
            val tickCount = 24
            for (i in 0 until tickCount) {
                val angleDeg = i * (360f / tickCount) + (orbitAngle * 0.25f)
                val rad = Math.toRadians(angleDeg.toDouble())
                val isMajor = i % 6 == 0
                val innerTickR = outerR - if (isMajor) 5.dp.toPx() else 2.5.dp.toPx()
                val outerTickR = outerR + if (isMajor) 2.dp.toPx() else 0.5.dp.toPx()
                drawLine(
                    color = activeColor.copy(
                        alpha = if (isListening) (if (isMajor) 0.55f else 0.24f) else (if (isMajor) 0.32f else 0.14f)
                    ),
                    start = Offset(
                        cx + (kotlin.math.cos(rad) * innerTickR).toFloat(),
                        cy + (kotlin.math.sin(rad) * innerTickR).toFloat()
                    ),
                    end = Offset(
                        cx + (kotlin.math.cos(rad) * outerTickR).toFloat(),
                        cy + (kotlin.math.sin(rad) * outerTickR).toFloat()
                    ),
                    strokeWidth = if (isMajor) 1.6.dp.toPx() else 1.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            rotate(degrees = orbitAngle, pivot = center) {
                drawArc(
                    brush = Brush.sweepGradient(
                        listOf(
                            Color.Transparent,
                            activeColor.copy(alpha = 0.92f),
                            primary.copy(alpha = 0.72f),
                            Color.Transparent
                        )
                    ),
                    startAngle = 0f,
                    sweepAngle = 210f,
                    useCenter = false,
                    topLeft = Offset(cx - outerR, cy - outerR),
                    size = Size(outerR * 2f, outerR * 2f),
                    style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Inner counter-rotating arc
            val midR = baseR + 10.dp.toPx()
            rotate(degrees = -orbitAngle * 1.4f, pivot = center) {
                drawArc(
                    color = primary.copy(alpha = if (isListening) 0.78f else 0.45f),
                    startAngle = 40f,
                    sweepAngle = 130f,
                    useCenter = false,
                    topLeft = Offset(cx - midR, cy - midR),
                    size = Size(midR * 2f, midR * 2f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            // Crisp button ring
            drawCircle(
                color = activeColor.copy(alpha = if (isListening) 0.95f else 0.68f),
                radius = baseR,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            surfaceContainer.copy(alpha = 0.98f),
                            MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                        )
                    )
                )
        ) {
            Canvas(modifier = Modifier.size(78.dp)) {
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            activeColor.copy(alpha = 0.45f),
                            Color.Transparent,
                            primary.copy(alpha = 0.25f)
                        )
                    ),
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }
            Icon(
                imageVector = when {
                    isLocked -> Icons.Rounded.Lock
                    isListening -> Icons.Rounded.GraphicEq
                    else -> Icons.Rounded.Mic
                },
                contentDescription = stringResource(R.string.cd_nexus_orb),
                tint = activeColor,
                modifier = Modifier.size(32.dp)
            )
        }
    }
}
