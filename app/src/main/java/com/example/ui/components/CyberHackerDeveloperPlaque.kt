package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.ChampagneGold
import com.example.ui.theme.ChampagneGoldSoft
import com.example.ui.theme.CinzelFamily
import com.example.ui.theme.CrimsonAlert
import com.example.ui.theme.CrimsonContainer
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldVerified
import com.example.ui.theme.IceCyan
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianVoid
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Fearful dark cyber-hacker developer plaque exclusively for the bottom of Privacy & Security.
 * Combines interlocking mechanical gears, drifting matrix dots, a ghostly hooded phantom skull,
 * laser scanlines, and periodic chromatic glitch flashes while keeping the rest of the app unchanged.
 */
@Composable
fun CyberHackerDeveloperPlaque(
    modifier: Modifier = Modifier
) {
    val infinite = rememberInfiniteTransition(label = "cyber_hacker_plaque")

    val gearAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "gear_spin"
    )

    val fastGearAngle by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "fast_gear_spin"
    )

    val dotDrift by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "matrix_dot_drift"
    )

    val scanProgress by infinite.animateFloat(
        initialValue = -0.15f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "crt_scanline"
    )

    val ghostPulse by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ghost_pulse"
    )

    val glitchPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "cyber_glitch"
    )

    val glitchActive = (glitchPhase in 0.16f..0.21f) || (glitchPhase in 0.68f..0.72f)
    val glitchJitterX = when {
        glitchPhase in 0.16f..0.185f -> -4
        glitchPhase in 0.185f..0.21f -> 5
        glitchPhase in 0.68f..0.70f -> 4
        glitchPhase in 0.70f..0.72f -> -3
        else -> 0
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = Color.Transparent),
        border = BorderStroke(
            width = 1.2.dp,
            brush = Brush.linearGradient(
                colors = if (glitchActive) {
                    listOf(CrimsonAlert, IceCyan, EmeraldVerified, CrimsonAlert)
                } else {
                    listOf(
                        CrimsonAlert.copy(alpha = 0.55f),
                        EmeraldVerified.copy(alpha = 0.45f),
                        ChampagneGold.copy(alpha = 0.75f),
                        CrimsonAlert.copy(alpha = 0.55f)
                    )
                }
            )
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            ObsidianVoid,
                            CrimsonContainer.copy(alpha = 0.36f),
                            EmeraldContainer.copy(alpha = 0.25f),
                            ObsidianVoid
                        )
                    )
                )
                .drawBehind {
                    val w = size.width
                    val h = size.height

                    // 1. Eerie spectral radial glow behind phantom entity
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                CrimsonAlert.copy(alpha = 0.16f * ghostPulse),
                                EmeraldVerified.copy(alpha = 0.09f),
                                Color.Transparent
                            ),
                            center = Offset(w / 2f, h * 0.42f),
                            radius = w * 0.55f
                        ),
                        center = Offset(w / 2f, h * 0.42f),
                        radius = w * 0.55f
                    )

                    // 2. Interlocking mechanical gears (left, right, and counter-rotating satellite gear)
                    drawMechanicalGear(
                        center = Offset(w * 0.10f, h * 0.26f),
                        outerRadius = 40.dp.toPx(),
                        innerRadius = 29.dp.toPx(),
                        teethCount = 14,
                        angleDeg = gearAngle,
                        strokeColor = EmeraldVerified.copy(alpha = 0.28f),
                        hubColor = IceCyan.copy(alpha = 0.22f)
                    )
                    drawMechanicalGear(
                        center = Offset(w * 0.23f, h * 0.72f),
                        outerRadius = 24.dp.toPx(),
                        innerRadius = 17.dp.toPx(),
                        teethCount = 10,
                        angleDeg = fastGearAngle + 15f,
                        strokeColor = IceCyan.copy(alpha = 0.24f),
                        hubColor = EmeraldVerified.copy(alpha = 0.25f)
                    )
                    drawMechanicalGear(
                        center = Offset(w * 0.89f, h * 0.68f),
                        outerRadius = 44.dp.toPx(),
                        innerRadius = 32.dp.toPx(),
                        teethCount = 16,
                        angleDeg = fastGearAngle,
                        strokeColor = CrimsonAlert.copy(alpha = 0.26f),
                        hubColor = ChampagneGold.copy(alpha = 0.24f)
                    )
                    drawMechanicalGear(
                        center = Offset(w * 0.78f, h * 0.22f),
                        outerRadius = 22.dp.toPx(),
                        innerRadius = 15.dp.toPx(),
                        teethCount = 10,
                        angleDeg = gearAngle * 1.4f,
                        strokeColor = ChampagneGold.copy(alpha = 0.22f),
                        hubColor = CrimsonAlert.copy(alpha = 0.26f)
                    )

                    // 3. Drifting cyber matrix dots & connected hacker telemetry nodes
                    val cols = 14
                    val rows = 6
                    val colStep = w / (cols + 1)
                    val rowStep = h / (rows + 1)
                    for (c in 1..cols) {
                        val columnSpeed = 1f + ((c % 3) * 0.35f)
                        val columnPhase = ((dotDrift * columnSpeed) + (c * 0.19f)) % 1f
                        for (r in 1..rows) {
                            val x = c * colStep
                            val y = ((r * rowStep) + (dotDrift * h * 0.55f)) % h
                            val distFromHead = kotlin.math.abs((y / h) - columnPhase)
                            val intensity = (1f - (distFromHead * 3.2f)).coerceIn(0.08f, 1f)
                            val dotColor = when {
                                (c + r) % 7 == 0 -> CrimsonAlert
                                (c * 3 + r) % 5 == 0 -> IceCyan
                                else -> EmeraldVerified
                            }
                            drawCircle(
                                color = dotColor.copy(alpha = 0.14f + intensity * 0.58f),
                                radius = if (intensity > 0.75f) 2.2.dp.toPx() else 1.3.dp.toPx(),
                                center = Offset(x, y)
                            )
                        }
                    }

                    // 4. Ghostly hooded cyber-hacker skull silhouette pulsing in background center
                    drawGhostlyHackerSpecter(
                        center = Offset(w / 2f + glitchJitterX * 1.5f, h * 0.44f),
                        scaleRadius = 52.dp.toPx(),
                        pulse = ghostPulse,
                        glitchActive = glitchActive
                    )

                    // 5. Subtle CRT scanline grid + traveling crimson hacker scan laser
                    val scanStep = 4.dp.toPx()
                    var sy = 0f
                    while (sy < h) {
                        drawLine(
                            color = ObsidianVoid.copy(alpha = 0.24f),
                            start = Offset(0f, sy),
                            end = Offset(w, sy),
                            strokeWidth = 1.dp.toPx()
                        )
                        sy += scanStep
                    }

                    val laserY = h * scanProgress
                    if (laserY in -12f..(h + 12f)) {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    CrimsonAlert.copy(alpha = 0.22f),
                                    EmeraldVerified.copy(alpha = 0.55f),
                                    Color.Transparent
                                ),
                                startY = laserY - 14.dp.toPx(),
                                endY = laserY + 6.dp.toPx()
                            ),
                            topLeft = Offset(0f, laserY - 14.dp.toPx()),
                            size = Size(w, 20.dp.toPx())
                        )
                    }

                    // 6. Sharp glitch tear slices during glitch frames
                    if (glitchActive) {
                        drawRect(
                            color = CrimsonAlert.copy(alpha = 0.22f),
                            topLeft = Offset(0f, h * 0.34f),
                            size = Size(w * 0.72f, 2.5.dp.toPx())
                        )
                        drawRect(
                            color = IceCyan.copy(alpha = 0.25f),
                            topLeft = Offset(w * 0.28f, h * 0.67f),
                            size = Size(w * 0.68f, 2.dp.toPx())
                        )
                    }

                    // 7. Precision cyber corner brackets
                    val inset = 10.dp.toPx()
                    val arm = 13.dp.toPx()
                    val bStroke = 1.4.dp.toPx()
                    val bColor = if (glitchActive) CrimsonAlert else ChampagneGold.copy(alpha = 0.75f)
                    drawLine(bColor, Offset(inset, inset), Offset(inset + arm, inset), bStroke, StrokeCap.Round)
                    drawLine(bColor, Offset(inset, inset), Offset(inset, inset + arm), bStroke, StrokeCap.Round)
                    drawLine(bColor, Offset(w - inset, inset), Offset(w - inset - arm, inset), bStroke, StrokeCap.Round)
                    drawLine(bColor, Offset(w - inset, inset), Offset(w - inset, inset + arm), bStroke, StrokeCap.Round)
                    drawLine(bColor, Offset(inset, h - inset), Offset(inset + arm, h - inset), bStroke, StrokeCap.Round)
                    drawLine(bColor, Offset(inset, h - inset), Offset(inset, h - inset - arm), bStroke, StrokeCap.Round)
                    drawLine(bColor, Offset(w - inset, h - inset), Offset(w - inset - arm, h - inset), bStroke, StrokeCap.Round)
                    drawLine(bColor, Offset(w - inset, h - inset), Offset(w - inset, h - inset - arm), bStroke, StrokeCap.Round)
                }
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                // Top terminal breach tag with pulsing crimson dot
                Surface(
                    color = ObsidianVoid.copy(alpha = 0.85f),
                    border = BorderStroke(
                        1.dp,
                        if (glitchActive) CrimsonAlert.copy(alpha = 0.8f) else EmeraldVerified.copy(alpha = 0.45f)
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(CrimsonAlert.copy(alpha = ghostPulse))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (glitchActive) "SYS.OVERRIDE // PHANTOM_MODE" else "GHOST_PROTOCOL // ROOT_CORE",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            letterSpacing = 1.4.sp,
                            color = if (glitchActive) CrimsonAlert else EmeraldVerified
                        )
                    }
                }

                // Mechanical Hex Crest with spinning outer teeth & pulsing dots
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CyberDotTrack(phase = dotDrift, mirror = false, modifier = Modifier.weight(1f))

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .padding(horizontal = 10.dp)
                            .size(50.dp)
                    ) {
                        Canvas(modifier = Modifier.size(50.dp)) {
                            val cx = size.width / 2f
                            val cy = size.height / 2f
                            val center = Offset(cx, cy)

                            // Spinning outer mechanical reticle teeth
                            rotate(degrees = gearAngle * 1.5f, pivot = center) {
                                val r = size.minDimension * 0.46f
                                for (i in 0 until 12) {
                                    val rad = i * (2.0 * PI / 12.0)
                                    val inner = r - 3.5.dp.toPx()
                                    drawLine(
                                        color = if (i % 3 == 0) CrimsonAlert.copy(alpha = 0.78f)
                                        else EmeraldVerified.copy(alpha = 0.55f),
                                        start = Offset(cx + (cos(rad) * inner).toFloat(), cy + (sin(rad) * inner).toFloat()),
                                        end = Offset(cx + (cos(rad) * r).toFloat(), cy + (sin(rad) * r).toFloat()),
                                        strokeWidth = 1.6.dp.toPx(),
                                        cap = StrokeCap.Round
                                    )
                                }
                            }

                            // Inner counter-rotating hex armor frame
                            rotate(degrees = fastGearAngle * 0.5f, pivot = center) {
                                val hexR = size.minDimension * 0.34f
                                val hex = Path().apply {
                                    for (i in 0 until 6) {
                                        val rad = Math.toRadians((i * 60 - 90).toDouble())
                                        val px = cx + (cos(rad) * hexR).toFloat()
                                        val py = cy + (sin(rad) * hexR).toFloat()
                                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                                    }
                                    close()
                                }
                                drawPath(
                                    path = hex,
                                    brush = Brush.linearGradient(
                                        listOf(ChampagneGoldSoft, CrimsonAlert.copy(alpha = 0.8f), IceCyan)
                                    ),
                                    style = Stroke(width = 1.4.dp.toPx())
                                )
                            }
                        }

                        Text(
                            text = "S",
                            fontFamily = CinzelFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = if (glitchActive) CrimsonAlert else ChampagneGoldSoft,
                            modifier = Modifier.offset { IntOffset(glitchJitterX / 2, 0) }
                        )
                    }

                    CyberDotTrack(phase = dotDrift, mirror = true, modifier = Modifier.weight(1f))
                }

                // Glitch-capable main "DEVELOPED BY SURAJ" mark
                Box(contentAlignment = Alignment.Center) {
                    if (glitchActive) {
                        Text(
                            text = stringResource(R.string.developed_by_suraj).uppercase(),
                            fontFamily = CinzelFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            letterSpacing = 2.8.sp,
                            color = IceCyan.copy(alpha = 0.78f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.offset { IntOffset(-glitchJitterX - 2, -1) }
                        )
                        Text(
                            text = stringResource(R.string.developed_by_suraj).uppercase(),
                            fontFamily = CinzelFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            letterSpacing = 2.8.sp,
                            color = CrimsonAlert.copy(alpha = 0.82f),
                            textAlign = TextAlign.Center,
                            modifier = Modifier.offset { IntOffset(glitchJitterX + 2, 1) }
                        )
                    }
                    Text(
                        text = stringResource(R.string.developed_by_suraj).uppercase(),
                        fontFamily = CinzelFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        letterSpacing = 2.8.sp,
                        color = ChampagneGold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.offset { IntOffset(glitchJitterX, 0) }
                    )
                }

                Text(
                    text = "0x535552414A // BLACK-BOX ENCRYPTED ARCHITECT",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    letterSpacing = 1.2.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun CyberDotTrack(
    phase: Float,
    mirror: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.height(10.dp)) {
        val w = size.width
        val cy = size.height / 2f
        val dotCount = 7
        for (i in 0 until dotCount) {
            val t = i.toFloat() / (dotCount - 1)
            val x = if (mirror) w * (1f - t) else w * t
            val pulseWave = sin(((phase * 2.0 * PI) - (t * PI)).toFloat()).coerceIn(0f, 1f)
            val color = when {
                i == dotCount - 1 -> CrimsonAlert
                i % 2 == 0 -> EmeraldVerified
                else -> IceCyan
            }
            drawCircle(
                color = color.copy(alpha = 0.25f + pulseWave * 0.68f),
                radius = (1.3f + pulseWave * 1.4f).dp.toPx(),
                center = Offset(x, cy)
            )
        }
    }
}

private fun DrawScope.drawMechanicalGear(
    center: Offset,
    outerRadius: Float,
    innerRadius: Float,
    teethCount: Int,
    angleDeg: Float,
    strokeColor: Color,
    hubColor: Color
) {
    rotate(degrees = angleDeg, pivot = center) {
        val gearPath = Path()
        val totalSteps = teethCount * 4
        for (step in 0 until totalSteps) {
            val a = (step.toDouble() / totalSteps) * 2.0 * PI
            val mod = step % 4
            val r = if (mod == 0 || mod == 1) outerRadius else innerRadius
            val px = center.x + (cos(a) * r).toFloat()
            val py = center.y + (sin(a) * r).toFloat()
            if (step == 0) gearPath.moveTo(px, py) else gearPath.lineTo(px, py)
        }
        gearPath.close()

        drawPath(
            path = gearPath,
            color = strokeColor,
            style = Stroke(width = 1.2.dp.toPx())
        )

        val midRingR = innerRadius * 0.68f
        drawCircle(
            color = hubColor,
            radius = midRingR,
            center = center,
            style = Stroke(width = 1.dp.toPx())
        )

        // Mechanical cross spokes
        for (s in 0 until 4) {
            val a = s * (PI / 2.0)
            drawLine(
                color = strokeColor.copy(alpha = strokeColor.alpha * 0.9f),
                start = center,
                end = Offset(
                    center.x + (cos(a) * innerRadius * 0.9f).toFloat(),
                    center.y + (sin(a) * innerRadius * 0.9f).toFloat()
                ),
                strokeWidth = 1.dp.toPx()
            )
        }

        drawCircle(
            color = hubColor,
            radius = innerRadius * 0.22f,
            center = center
        )
    }
}

private fun DrawScope.drawGhostlyHackerSpecter(
    center: Offset,
    scaleRadius: Float,
    pulse: Float,
    glitchActive: Boolean
) {
    val cx = center.x
    val cy = center.y
    val cowlAlpha = (0.14f + 0.16f * pulse)

    // Hooded phantom cowl outline
    val hoodPath = Path().apply {
        moveTo(cx, cy - scaleRadius * 1.05f)
        cubicTo(
            cx + scaleRadius * 0.88f, cy - scaleRadius * 0.65f,
            cx + scaleRadius * 0.95f, cy + scaleRadius * 0.25f,
            cx + scaleRadius * 0.56f, cy + scaleRadius * 0.92f
        )
        lineTo(cx + scaleRadius * 0.25f, cy + scaleRadius * 0.68f)
        lineTo(cx, cy + scaleRadius * 0.96f)
        lineTo(cx - scaleRadius * 0.25f, cy + scaleRadius * 0.68f)
        lineTo(cx - scaleRadius * 0.56f, cy + scaleRadius * 0.92f)
        cubicTo(
            cx - scaleRadius * 0.95f, cy + scaleRadius * 0.25f,
            cx - scaleRadius * 0.88f, cy - scaleRadius * 0.65f,
            cx, cy - scaleRadius * 1.05f
        )
        close()
    }

    drawPath(
        path = hoodPath,
        brush = Brush.verticalGradient(
            colors = listOf(
                IceCyan.copy(alpha = cowlAlpha),
                CrimsonAlert.copy(alpha = cowlAlpha * 0.75f),
                Color.Transparent
            ),
            startY = cy - scaleRadius,
            endY = cy + scaleRadius
        ),
        style = Stroke(width = 1.4.dp.toPx())
    )

    // Inner dark void face mask
    val maskPath = Path().apply {
        moveTo(cx, cy - scaleRadius * 0.62f)
        cubicTo(
            cx + scaleRadius * 0.48f, cy - scaleRadius * 0.44f,
            cx + scaleRadius * 0.44f, cy + scaleRadius * 0.15f,
            cx, cy + scaleRadius * 0.55f
        )
        cubicTo(
            cx - scaleRadius * 0.44f, cy + scaleRadius * 0.15f,
            cx - scaleRadius * 0.48f, cy - scaleRadius * 0.44f,
            cx, cy - scaleRadius * 0.62f
        )
        close()
    }
    drawPath(
        path = maskPath,
        color = ObsidianVoid.copy(alpha = 0.55f)
    )

    // Menacing glowing slanted cyber eyes
    val eyeY = cy - scaleRadius * 0.12f
    val eyeOffsetX = scaleRadius * 0.22f
    val eyeW = scaleRadius * 0.16f
    val eyeH = scaleRadius * 0.08f
    val eyeColor = if (glitchActive) IceCyan else CrimsonAlert

    val leftEye = Path().apply {
        moveTo(cx - eyeOffsetX - eyeW, eyeY - eyeH * 0.6f)
        lineTo(cx - eyeOffsetX + eyeW * 0.6f, eyeY + eyeH * 0.25f)
        lineTo(cx - eyeOffsetX - eyeW * 0.2f, eyeY + eyeH)
        close()
    }
    val rightEye = Path().apply {
        moveTo(cx + eyeOffsetX + eyeW, eyeY - eyeH * 0.6f)
        lineTo(cx + eyeOffsetX - eyeW * 0.6f, eyeY + eyeH * 0.25f)
        lineTo(cx + eyeOffsetX + eyeW * 0.2f, eyeY + eyeH)
        close()
    }
    drawPath(leftEye, color = eyeColor.copy(alpha = (0.38f + 0.45f * pulse).coerceAtMost(0.9f)))
    drawPath(rightEye, color = eyeColor.copy(alpha = (0.38f + 0.45f * pulse).coerceAtMost(0.9f)))

    // Glowing pinpoints inside eyes
    val eyeDotAlpha = (0.55f + 0.4f * pulse).coerceAtMost(0.95f)
    drawCircle(
        color = ChampagneGoldSoft.copy(alpha = eyeDotAlpha),
        radius = 1.6.dp.toPx(),
        center = Offset(cx - eyeOffsetX - eyeW * 0.1f, eyeY + eyeH * 0.1f)
    )
    drawCircle(
        color = ChampagneGoldSoft.copy(alpha = eyeDotAlpha),
        radius = 1.6.dp.toPx(),
        center = Offset(cx + eyeOffsetX + eyeW * 0.1f, eyeY + eyeH * 0.1f)
    )
}
