package com.mlmvpn.scanner

import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mlmvpn.scanner.openvpn.*
import com.mlmvpn.scanner.quick.*

import com.mlmvpn.scanner.R

internal val Bg @Composable get() = LocalAppPalette.current.screenBg
internal val CardBg @Composable get() = LocalAppPalette.current.cardSurface
internal val Card2 @Composable get() = LocalAppPalette.current.elevatedSurface
internal val SubCardBg @Composable get() = LocalAppPalette.current.elevatedSurface
internal val CardBorder @Composable get() = LocalAppPalette.current.subtleBorder
internal val Amber = CyberColors.TacticalAmber
internal val Cyan @Composable get() = LocalAppPalette.current.primaryAccent
internal val Teal @Composable get() = LocalAppPalette.current.secondaryAccent
internal val ElectricBlue @Composable get() = LocalAppPalette.current.primaryAccent

internal val Good @Composable get() = LocalAppPalette.current.connectedGreen
internal val Bad @Composable get() = LocalAppPalette.current.disconnectedRed
internal val Muted @Composable get() = LocalAppPalette.current.textSecondary
internal val TextPrimary @Composable get() = LocalAppPalette.current.textPrimary
internal val TextSecondary @Composable get() = LocalAppPalette.current.textSecondary

@Composable
internal fun CyberHomeBackground(modifier: Modifier = Modifier) {
    val palette = LocalAppPalette.current
    val primaryAccent = palette.primaryAccent
    val secondaryAccent = palette.secondaryAccent
    val radialColor1 = palette.radialGlow
    val radialColor2 = secondaryAccent.copy(alpha = 0.16f)

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height

        // 1. Multi-layer atmospheric cyber nebula glows
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(radialColor1, primaryAccent.copy(alpha = 0.06f), Color.Transparent),
                center = Offset(w * 0.5f, h * 0.30f),
                radius = w * 0.92f
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(radialColor2, Color.Transparent),
                center = Offset(w * 0.84f, h * 0.18f),
                radius = w * 0.65f
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(radialColor2, Color.Transparent),
                center = Offset(w * 0.20f, h * 0.86f),
                radius = w * 0.78f
            )
        )

        // 2. Subtle Orbital Security Rings around top-center focal point
        val focal = Offset(w * 0.5f, h * 0.36f)
        val ringStroke = 1.dp.toPx()
        listOf(0.32f, 0.48f, 0.66f).forEachIndexed { idx, factor ->
            drawCircle(
                color = (if (idx % 2 == 0) primaryAccent else secondaryAccent).copy(alpha = 0.07f - idx * 0.014f),
                center = focal,
                radius = w * factor,
                style = Stroke(width = ringStroke)
            )
        }

        // 3. 3D Perspective Horizon Grid Lines receding to center horizon
        val vpX = w * 0.5f
        val vpH = h * 0.42f
        val strokePx = 1.dp.toPx()

        val rays = 14
        for (i in 0..rays) {
            val bottomX = (w / rays) * i
            drawLine(
                color = primaryAccent.copy(alpha = 0.07f),
                start = Offset(vpX, vpH),
                end = Offset(bottomX, h),
                strokeWidth = strokePx
            )
        }

        val numHorizontals = 12
        for (i in 1..numHorizontals) {
            val progress = (i.toFloat() / numHorizontals)
            val y = vpH + (progress * progress * (h - vpH))
            val currentAlpha = 0.09f * progress
            drawLine(
                color = primaryAccent.copy(alpha = currentAlpha),
                start = Offset(0f, y),
                end = Offset(w, y),
                strokeWidth = strokePx
            )
        }
    }
}

@Composable
internal fun TunnelBearBackground(
    connected: Boolean = false,
    modifier: Modifier = Modifier
) {
    val palette = LocalAppPalette.current
    val primary = palette.primaryAccent
    val secondary = palette.secondaryAccent
    val good = palette.connectedGreen
    val bearAmber = Color(0xFFF59E0B)

    val inf = rememberInfiniteTransition(label = "tb_bg_flow")
    val dashOffset by inf.animateFloat(
        initialValue = 0f,
        targetValue = 36f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "tb_dash_offset"
    )
    val glowPulse by inf.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "tb_glow_pulse"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val focal = Offset(w * 0.5f, h * 0.37f)

        // 1. Subterranean & Honey-Amber TunnelBear Aurora Glows
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    (if (connected) good else primary).copy(alpha = if (connected) 0.24f else 0.19f),
                    secondary.copy(alpha = 0.09f),
                    Color.Transparent
                ),
                center = focal,
                radius = w * 0.80f * glowPulse
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    bearAmber.copy(alpha = 0.14f),
                    primary.copy(alpha = 0.05f),
                    Color.Transparent
                ),
                center = Offset(w * 0.14f, h * 0.20f),
                radius = w * 0.72f
            )
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    secondary.copy(alpha = 0.15f),
                    Color.Transparent
                ),
                center = Offset(w * 0.86f, h * 0.76f),
                radius = w * 0.82f
            )
        )

        // 2. Topographic Map Contours (TunnelBear World Map Aesthetic)
        val contourStroke = Stroke(width = 1.15.dp.toPx(), cap = StrokeCap.Round)
        listOf(0.24f, 0.36f, 0.48f, 0.60f).forEachIndexed { idx, scaleFactor ->
            val pLeft = Path().apply {
                moveTo(-w * 0.08f, h * (0.10f + idx * 0.04f))
                cubicTo(
                    w * (0.14f * scaleFactor + 0.08f), h * (0.05f + idx * 0.05f),
                    w * (0.28f * scaleFactor + 0.12f), h * (0.25f + idx * 0.03f),
                    -w * 0.04f, h * (0.34f + idx * 0.05f)
                )
            }
            drawPath(
                path = pLeft,
                color = bearAmber.copy(alpha = (0.13f - idx * 0.025f).coerceAtLeast(0.03f)),
                style = contourStroke
            )

            val pRight = Path().apply {
                moveTo(w * 1.08f, h * (0.12f + idx * 0.04f))
                cubicTo(
                    w * (0.86f - 0.14f * scaleFactor), h * (0.07f + idx * 0.05f),
                    w * (0.72f - 0.12f * scaleFactor), h * (0.28f + idx * 0.03f),
                    w * 1.04f, h * (0.38f + idx * 0.05f)
                )
            }
            drawPath(
                path = pRight,
                color = primary.copy(alpha = (0.14f - idx * 0.025f).coerceAtLeast(0.03f)),
                style = contourStroke
            )
        }

        // 3. Encrypted Underground Tunnel Conduits (Animated Burrow Paths)
        val dash = PathEffect.dashPathEffect(
            intervals = floatArrayOf(9.dp.toPx(), 9.dp.toPx()),
            phase = -dashOffset.dp.toPx()
        )
        val tunnelColor = if (connected) good else primary
        val conduitTop = Path().apply {
            moveTo(-w * 0.05f, h * 0.49f)
            cubicTo(w * 0.25f, h * 0.19f, w * 0.75f, h * 0.55f, w * 1.05f, h * 0.26f)
        }
        drawPath(
            path = conduitTop,
            brush = Brush.horizontalGradient(
                listOf(bearAmber.copy(alpha = 0.08f), tunnelColor.copy(alpha = 0.10f), secondary.copy(alpha = 0.08f))
            ),
            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round)
        )
        drawPath(
            path = conduitTop,
            brush = Brush.horizontalGradient(
                listOf(bearAmber.copy(alpha = 0.24f), tunnelColor.copy(alpha = 0.28f), secondary.copy(alpha = 0.20f))
            ),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, pathEffect = dash)
        )

        val conduitBottom = Path().apply {
            moveTo(-w * 0.05f, h * 0.63f)
            cubicTo(w * 0.28f, h * 0.77f, w * 0.72f, h * 0.43f, w * 1.05f, h * 0.67f)
        }
        drawPath(
            path = conduitBottom,
            brush = Brush.horizontalGradient(
                listOf(secondary.copy(alpha = 0.16f), tunnelColor.copy(alpha = 0.20f), bearAmber.copy(alpha = 0.16f))
            ),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        )

        // 4. Concentric Tunnel Radar Rings + Compass Ticks around Hero Dial
        val staticDash = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 8.dp.toPx()), 0f)
        listOf(0.30f to 0.16f, 0.42f to 0.10f, 0.56f to 0.06f).forEachIndexed { idx, (rMul, alpha) ->
            drawCircle(
                color = (if (idx == 1) bearAmber else tunnelColor).copy(alpha = alpha),
                center = focal,
                radius = w * rMul,
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = if (idx == 1) staticDash else null
                )
            )
        }

        // Compass crosshair ticks on outer radar ring
        val compassR = w * 0.42f
        for (deg in 0 until 360 step 30) {
            val rad = Math.toRadians(deg.toDouble())
            val inner = compassR - if (deg % 90 == 0) 6.dp.toPx() else 3.dp.toPx()
            val outer = compassR + if (deg % 90 == 0) 6.dp.toPx() else 3.dp.toPx()
            drawLine(
                color = (if (deg % 90 == 0) bearAmber else primary).copy(alpha = 0.18f),
                start = Offset(
                    focal.x + (inner * kotlin.math.cos(rad)).toFloat(),
                    focal.y + (inner * kotlin.math.sin(rad)).toFloat()
                ),
                end = Offset(
                    focal.x + (outer * kotlin.math.cos(rad)).toFloat(),
                    focal.y + (outer * kotlin.math.sin(rad)).toFloat()
                ),
                strokeWidth = 1.1.dp.toPx()
            )
        }

        // 5. Geo Relay Waypoint Nodes along the Tunnel Map
        val nodes = listOf(
            Offset(w * 0.15f, h * 0.18f) to bearAmber,
            Offset(w * 0.84f, h * 0.16f) to primary,
            Offset(w * 0.12f, h * 0.55f) to secondary,
            Offset(w * 0.89f, h * 0.52f) to good,
            Offset(w * 0.25f, h * 0.70f) to bearAmber,
            Offset(w * 0.75f, h * 0.72f) to primary
        )
        nodes.forEach { (pt, col) ->
            drawCircle(color = col.copy(alpha = 0.18f), radius = 9.dp.toPx(), center = pt)
            drawCircle(color = col.copy(alpha = 0.65f), radius = 2.8.dp.toPx(), center = pt)
        }
    }
}

internal class ThousandSeparatorTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val original = text.text
        if (original.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val clean = original.toEnglishDigitsAndFilter()
        if (clean.isEmpty()) return TransformedText(text, OffsetMapping.Identity)

        val formatted = try {
            val num = clean.toLongOrNull() ?: return TransformedText(text, OffsetMapping.Identity)
            java.text.DecimalFormat("#,###").format(num)
        } catch (e: Exception) {
            original
        }

        if (formatted == original) return TransformedText(text, OffsetMapping.Identity)

        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                val safeOffset = offset.coerceIn(0, original.length)
                var originalCount = 0
                var formattedIdx = 0
                while (formattedIdx < formatted.length && originalCount < safeOffset) {
                    if (formatted[formattedIdx] != ',') {
                        originalCount++
                    }
                    formattedIdx++
                }
                return formattedIdx.coerceIn(0, formatted.length)
            }

            override fun transformedToOriginal(offset: Int): Int {
                val safeOffset = offset.coerceIn(0, formatted.length)
                val commasBefore = formatted.take(safeOffset).count { it == ',' }
                return (safeOffset - commasBefore).coerceIn(0, original.length)
            }
        }

        return TransformedText(AnnotatedString(formatted), offsetMapping)
    }
}

internal fun String.toEnglishDigitsAndFilter(): String {
    val builder = StringBuilder()
    for (char in this) {
        when (char) {
            in '0'..'9' -> builder.append(char)
            in '۰'..'۹' -> builder.append((char - '۰' + '0'.code).toChar())
            in '٠'..'٩' -> builder.append((char - '٠' + '0'.code).toChar())
        }
    }
    return builder.toString()
}

internal fun formatTrafficSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f KB", safe / 1024.0)
        safe < 1024L * 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
        else -> {
            val gb = safe / (1024.0 * 1024.0 * 1024.0)
            if (kotlin.math.abs(gb - kotlin.math.round(gb)) < 0.005) {
                "${kotlin.math.round(gb).toLong()} GB"
            } else {
                String.format(java.util.Locale.US, "%.2f GB", gb)
            }
        }
    }
}

@Composable
internal fun SpeedGraph(
    rxSamples: List<Float>,
    txSamples: List<Float>,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (rxSamples.size < 2) return@Canvas
        val w = size.width
        val h = size.height
        val maxVal = (rxSamples.maxOrNull() ?: 1f).coerceAtLeast(txSamples.maxOrNull() ?: 1f).coerceAtLeast(10f)

        val rxPath = Path()
        val txPath = Path()
        val stepX = w / (rxSamples.size - 1)

        rxSamples.forEachIndexed { i, sample ->
            val x = i * stepX
            val y = h - (sample / maxVal) * h * 0.82f
            if (i == 0) rxPath.moveTo(x, y) else rxPath.lineTo(x, y)
        }

        txSamples.forEachIndexed { i, sample ->
            val x = i * stepX
            val y = h - (sample / maxVal) * h * 0.82f
            if (i == 0) txPath.moveTo(x, y) else txPath.lineTo(x, y)
        }

        drawPath(
            path = rxPath,
            color = Color(0xFF39F59B),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
        drawPath(
            path = txPath,
            color = Color(0xFFFFB84D),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
internal fun TelemetryDial(
    phase: ConnectionPhase,
    durationStr: String,
    lastPing: String,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    var isPressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.95f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy),
        label = "button_scale"
    )

    val connected = phase == ConnectionPhase.CONNECTED
    val isDisconnecting = phase == ConnectionPhase.DISCONNECTING
    val active = phase != ConnectionPhase.DISCONNECTED && phase != ConnectionPhase.ERROR
    val isConnecting = active && !connected && !isDisconnecting

    val infiniteTransition = rememberInfiniteTransition(label = "orb_rot")
    val animatedAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(2500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_rot_angle"
    )
    val breatheScale by infiniteTransition.animateFloat(
        initialValue = 0.98f,
        targetValue = 1.02f,
        animationSpec = infiniteRepeatable(
            animation = tween(2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_breathe"
    )

    val currentScale = if (connected) scale * breatheScale else scale
    val currentAngle = if (isConnecting || isDisconnecting) animatedAngle else 0f
    
    val primaryColor = LocalAppPalette.current.primaryAccent
    val secondaryColor = LocalAppPalette.current.secondaryAccent
    val connectedColor = LocalAppPalette.current.connectedGreen
    val bearAmber = Color(0xFFF59E0B)
    val slowOrbitAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(14000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "tb_orb_slow"
    )

    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(androidx.compose.ui.platform.LocalContext.current) == "fa"

    Box(
        modifier = Modifier
            .size(226.dp)
            .scale(currentScale)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        isPressed = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        tryAwaitRelease()
                        isPressed = false
                    },
                    onTap = { onClick() }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerRadius = size.minDimension / 2f
            val coreRadius = outerRadius - 20.dp.toPx()
            val ringRadius = outerRadius - 14.dp.toPx()

            // 0. Harmonized TunnelBear Aurora Halo
            val haloTint = if (connected) connectedColor else primaryColor
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        haloTint.copy(alpha = if (connected) 0.30f else 0.18f),
                        bearAmber.copy(alpha = 0.10f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = outerRadius + 14.dp.toPx()
                ),
                center = center,
                radius = outerRadius + 14.dp.toPx()
            )

            // Outer orbital bezel + precision degree ticks
            val orbitalR = outerRadius - 3.dp.toPx()
            drawCircle(
                color = primaryColor.copy(alpha = 0.18f),
                center = center,
                radius = orbitalR,
                style = Stroke(width = 1.dp.toPx())
            )
            for (deg in 0 until 360 step 15) {
                val rad = Math.toRadians(deg.toDouble())
                val major = deg % 45 == 0
                val rIn = orbitalR - if (major) 4.dp.toPx() else 2.dp.toPx()
                drawLine(
                    color = (if (major) bearAmber else primaryColor).copy(alpha = if (major) 0.40f else 0.18f),
                    start = Offset(center.x + (rIn * kotlin.math.cos(rad)).toFloat(), center.y + (rIn * kotlin.math.sin(rad)).toFloat()),
                    end = Offset(center.x + (orbitalR * kotlin.math.cos(rad)).toFloat(), center.y + (orbitalR * kotlin.math.sin(rad)).toFloat()),
                    strokeWidth = if (major) 1.3.dp.toPx() else 0.9.dp.toPx()
                )
            }
            withTransform({ rotate(if (isConnecting) currentAngle else slowOrbitAngle, center) }) {
                drawCircle(
                    color = (if (connected) connectedColor else bearAmber).copy(alpha = 0.28f),
                    radius = 6.dp.toPx(),
                    center = Offset(center.x, center.y - orbitalR)
                )
                drawCircle(
                    color = if (connected) connectedColor else bearAmber,
                    radius = 3.2.dp.toPx(),
                    center = Offset(center.x, center.y - orbitalR)
                )
            }

            // 1. Glassy Deep Core Background + Specular Top Sheen
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF17253D), Color(0xFF0A101E)),
                    center = Offset(center.x - coreRadius * 0.2f, center.y - coreRadius * 0.25f),
                    radius = coreRadius * 1.25f
                ),
                center = center,
                radius = coreRadius
            )
            drawCircle(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.10f), Color.Transparent, Color.Transparent),
                    startY = center.y - coreRadius,
                    endY = center.y + coreRadius * 0.3f
                ),
                center = center,
                radius = coreRadius
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.09f),
                center = center,
                radius = coreRadius,
                style = Stroke(width = 1.dp.toPx())
            )

            // 2. Animated Glowing Ring
            val arcStroke = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
            if (isConnecting || isDisconnecting) {
                val spinColor = if (isDisconnecting) Color(0xFFEF4444) else primaryColor
                val sweepGradient = Brush.sweepGradient(
                    colors = listOf(Color.Transparent, bearAmber, spinColor, Color.Transparent),
                    center = center
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.05f),
                    center = center,
                    radius = ringRadius,
                    style = arcStroke
                )
                withTransform({
                    rotate(currentAngle, center)
                }) {
                    drawCircle(
                        brush = sweepGradient,
                        center = center,
                        radius = ringRadius,
                        style = arcStroke
                    )
                }
            } else if (connected) {
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(connectedColor, primaryColor, connectedColor, secondaryColor, connectedColor),
                        center = center
                    ),
                    center = center,
                    radius = ringRadius,
                    style = arcStroke
                )
                drawCircle(
                    color = connectedColor.copy(alpha = 0.20f),
                    center = center,
                    radius = ringRadius + 5.dp.toPx(),
                    style = Stroke(width = 10.dp.toPx())
                )
            } else {
                drawCircle(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            bearAmber.copy(alpha = 0.55f),
                            primaryColor.copy(alpha = 0.48f),
                            secondaryColor.copy(alpha = 0.40f),
                            bearAmber.copy(alpha = 0.55f)
                        ),
                        center = center
                    ),
                    center = center,
                    radius = ringRadius,
                    style = Stroke(width = 4.dp.toPx())
                )
            }
        }

        // 3. Core Information Overlay
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        (if (connected) connectedColor else bearAmber).copy(alpha = 0.14f)
                    )
                    .border(
                        1.dp,
                        (if (connected) connectedColor else bearAmber).copy(alpha = 0.35f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(if (connected) "🛡️" else "🐻", fontSize = 21.sp)
            }

            Text(
                text = if (connected) durationStr else "00:00:00",
                color = Color.White,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
            )

            val statusText = when {
                phase == ConnectionPhase.CONNECTED -> if (isFa) "تونل امن فعال" else "Tunnel Protected"
                phase == ConnectionPhase.DISCONNECTING -> if (isFa) "در حال قطع..." else "Disconnecting..."
                phase == ConnectionPhase.RECONNECTING -> if (isFa) "اتصال مجدد..." else "Reconnecting..."
                isConnecting -> if (isFa) "در حال حفر تونل..." else "Tunneling..."
                else -> if (isFa) "آماده اتصال" else "Ready to Connect"
            }
            Text(
                text = statusText,
                color = if (connected) connectedColor else primaryColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp)
            )

            val showPingValue = connected || (isConnecting && lastPing != "--" && lastPing != "—")
            val pVal = if (showPingValue) lastPing.toLongOrNull() else null
            val pColor = when {
                pVal == null -> Muted
                pVal > 170L -> Bad
                pVal in 90L..170L -> Amber
                else -> Good
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = Card2.copy(alpha = 0.78f),
                border = BorderStroke(1.dp, pColor.copy(alpha = 0.40f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(Modifier.size(6.dp).background(pColor, CircleShape))
                    CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                        Text("Ping: ${if (showPingValue) lastPing else "--"} ms", color = pColor, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun Modifier.themeBreathingBorder(
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(16.dp),
    strokeWidth: androidx.compose.ui.unit.Dp = 1.dp
): Modifier {
    val palette = LocalAppPalette.current
    val transition = rememberInfiniteTransition(label = "theme_halo")
    val alpha by transition.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "theme_halo_alpha"
    )
    return this.border(
        width = strokeWidth,
        color = palette.primaryAccent.copy(alpha = alpha),
        shape = shape
    )
}

@Composable
internal fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().themeBreathingBorder(RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        color = CardBg
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Card2,
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Row(Modifier.padding(4.dp)) {
            options.forEachIndexed { i, t ->
                val on = i == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .background(if (on) Cyan else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable { onSelect(i) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = t,
                        color = if (on) Bg else Muted,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}


@Composable
internal fun Badge(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
internal fun Chip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (selected) Cyan else Card2,
        border = BorderStroke(1.dp, if (selected) Cyan else CardBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) Bg else Color.White,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

@Composable
internal fun pingColor(ms: Long?): Color = when {
    ms == null -> Bad
    ms < 150 -> Good
    ms < 300 -> Cyan
    else -> Bad
}

/** The last few live ping samples as bars; a red short bar is a lost sample. */
@Composable
internal fun PingBars(samples: List<Long?>) {
    val max = (samples.filterNotNull().maxOrNull() ?: 100L).coerceAtLeast(100L)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(36.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        samples.forEach { s ->
            val frac = if (s == null) 0.12f else (s.toFloat() / max).coerceIn(0.12f, 1f)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(frac)
                    .background(pingColor(s), RoundedCornerShape(4.dp))
            )
        }
    }
}

/** Collapsible group of accounts in the drawer, so many accounts stay tidy. */
@Composable
internal fun AccountSection(title: String, count: Int, onAdd: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(true) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = Card2.copy(alpha = 0.6f),
        border = BorderStroke(1.dp, CardBorder)
    ) {
        Column(Modifier.padding(6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { open = !open }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (open) "▾" else "◂", color = Muted, fontSize = 14.sp, modifier = Modifier.padding(end = 8.dp))
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Color.White, modifier = Modifier.weight(1f))
                Badge("$count", Muted)
                TextButton(onClick = onAdd, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("＋", color = Cyan, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            }
            if (open) Column(verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
        }
    }
}

/** One compact line per account: dot · name / username · status · ⋮ menu (retry / delete). */
@Composable
internal fun AccountRow(
    a: Account,
    active: Boolean,
    locked: Boolean,
    onSelect: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    onDelete: () -> Unit,
    onEditQuota: () -> Unit,
    onResetQuota: () -> Unit,
    onSyncWeb: (() -> Unit)? = null,
    syncing: Boolean = false
) {
    var menu by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    val now = System.currentTimeMillis()
    val remDays = a.remainingDays(now)
    val resetDays = if (remDays == null) a.resetRemainingDays(now) else null
    val failed = a.auth == AuthState.FAILED
    val usage = a.normalizedUsage(now)
    val exhausted = !a.isUnlimited && usage != null && usage.total > 0L && usage.remaining <= 0L
    val warning = !a.isUnlimited && usage != null && usage.total > 0L && usage.used >= (usage.total * 0.8) && !exhausted

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = if (active) Color(0xFF1B364A) else Color.Transparent,
        border = if (active) BorderStroke(1.dp, Cyan.copy(alpha = 0.5f)) else null
    ) {
        Column(modifier = Modifier
            .clickable(enabled = onSelect != null && !locked) { onSelect?.invoke() }
            .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(if (active) "●" else "○", color = if (failed) Bad else if (active) Good else Muted, fontSize = 12.sp)
                Column(Modifier.weight(1f)) {
                    Text(a.displayName, color = Color.White, fontSize = 13.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subInfo = buildList<String> {
                        if (a.label.isNotBlank() && a.username != a.displayName) add(a.username)
                        if (a.webSynced) add(if (isFa) "🌐 همگام با سایت" else "🌐 Web Synced")
                        val pLabel: String? = a.planLabel
                        if (!pLabel.isNullOrBlank()) add(pLabel)
                    }.joinToString(" • ")
                    if (subInfo.isNotBlank()) {
                        Text(text = subInfo, color = if (a.webSynced) Cyan.copy(alpha = 0.85f) else Muted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (syncing) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Cyan, strokeWidth = 1.6.dp)
                }
                if (remDays != null) {
                    val daysColor = when {
                        remDays <= 0 -> Bad
                        remDays <= 3 -> Amber
                        else -> Cyan
                    }
                    val daysLabel = when {
                        remDays <= 0 -> if (isFa) "📅 منقضی" else "📅 Exp"
                        else -> if (isFa) "📅 $remDays روز" else "📅 ${remDays}d"
                    }
                    Badge(daysLabel, daysColor)
                } else if (resetDays != null) {
                    val resetColor = if (resetDays <= 3) Amber else Cyan
                    val resetLabel = if (isFa) "🔄 $resetDays روز" else "🔄 ${resetDays}d"
                    Badge(resetLabel, resetColor)
                }
                when {
                    failed -> Badge(stringResource(R.string.invalid_badge), Bad)
                    exhausted -> Badge(stringResource(R.string.quota_exhausted), Bad)
                    a.isUnlimited -> Badge(if (isFa) "∞ نامحدود" else "∞ Unlim", Good)
                    active -> Badge(stringResource(R.string.active_badge), Good)
                }
                Box {
                    Text("⋮", color = Muted, fontSize = 20.sp,
                        modifier = Modifier.clickable(enabled = !locked) { menu = true }.padding(horizontal = 8.dp, vertical = 4.dp))
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (onSyncWeb != null) DropdownMenuItem(
                            text = { Text(if (isFa) "🔄 بروزرسانی از سایت" else "🔄 Sync from Website") },
                            onClick = { menu = false; onSyncWeb() }
                        )
                        if (failed && onRetry != null) DropdownMenuItem(text = { Text(stringResource(R.string.retry)) }, onClick = { menu = false; onRetry() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.quota_edit)) }, onClick = { menu = false; onEditQuota() })
                        if (usage != null) DropdownMenuItem(text = { Text(stringResource(R.string.quota_reset)) }, onClick = { menu = false; onResetQuota() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete), color = Bad) }, onClick = { menu = false; onDelete() })
                    }
                }
            }

            if (usage != null) {
                Spacer(Modifier.height(6.dp))
                val usedStr = formatTrafficSize(usage.used)

                if (!a.isUnlimited && usage.total > 0L) {
                    val remainingBytes = (usage.total - usage.used).coerceAtLeast(0L)
                    val remainingStr = formatTrafficSize(remainingBytes)
                    val progress = (usage.used.toFloat() / usage.total.toFloat()).coerceIn(0f, 1f)
                    
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(text = if (isFa) "مصرف‌شده:" else "Used:", fontSize = 12.sp, color = Color(0xFF94A3B8))
                            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                                Text(text = usedStr, fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                                Text(text = remainingStr, fontSize = 12.sp, color = if (exhausted) Bad else if (warning) Amber else Good, fontWeight = FontWeight.Bold)
                            }
                            Text(text = if (isFa) "باقی‌مانده" else "remaining", fontSize = 12.sp, color = Color(0xFF94A3B8))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = progress,
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = if (exhausted) Bad else if (warning) Amber else Cyan,
                        trackColor = CardBorder
                    )
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(text = if (isFa) "مصرف‌شده:" else "Used:", fontSize = 12.sp, color = Color(0xFF94A3B8))
                            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                                Text(text = usedStr, fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (a.isUnlimited) {
                            Text(
                                text = if (isFa) "∞ نامحدود" else "∞ Unlimited",
                                fontSize = 11.sp,
                                color = Good,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FeatureInfoButton(title: String, description: String, modifier: Modifier = Modifier) {
    var showDialog by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"

    val titleAcc = stringResource(R.string.help_title_accounts)
    val isTbAccounts = title == titleAcc
    val displayTitle = if (isTbAccounts) {
        if (isFa) "راهنمای دریافت ۱۰۰ گیگابایت اکانت رایگان" else "How to Get 100GB Free TunnelBear Account"
    } else title
    val displayDesc = if (isTbAccounts) {
        if (isFa) {
            "۱. ابتدا وارد سایت اصلی تانل‌بر (TunnelBear) شوید و با جیمیل و رمز عبور یک حساب کاربری بسازید (دارای ۲ گیگابایت تست).\n\n۲. پس از ساخت حساب، به یک وی‌پی‌ان با آی‌پی کشور روسیه (Russia) متصل شوید.\n\n۳. در حالی که به آی‌پی روسیه متصل هستید، دوباره وارد سایت اصلی تانل‌بر و اکانت خود شوید و صفحه را یک‌بار رفرش (Refresh) کنید.\n\n۴. حجم حساب شما از ۲ گیگابایت به ۱۰۰ گیگابایت (یک‌ماهه) تبدیل می‌شود و هر ماه با همین روش قابل شارژ مجدد است."
        } else {
            "1. Visit the official TunnelBear website and sign up for an account using your email and password (starts with a 2GB trial).\n\n2. Connect to any VPN with a Russian IP address (Russia).\n\n3. While connected to the Russian IP, log back into your account on the main TunnelBear website and refresh the page once.\n\n4. Your account data allowance will upgrade from 2GB to 100GB for 1 month, and you can repeat this method monthly to recharge 100GB."
        }
    } else description

    if (isTbAccounts) {
        Surface(
            onClick = { showDialog = true },
            shape = RoundedCornerShape(10.dp),
            color = Color(0xFF0EA5E9).copy(alpha = 0.18f),
            border = BorderStroke(1.dp, Color(0xFF38BDF8)),
            modifier = modifier
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "Info",
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (isFa) "راهنمای ساخت اکانت" else "Create Account Guide",
                    color = Color(0xFF38BDF8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    } else {
        IconButton(
            onClick = { showDialog = true },
            modifier = modifier.requiredSize(30.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .background(Color(0xFF0EA5E9).copy(alpha = 0.14f), RoundedCornerShape(50)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = "Info",
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = {
                Text(
                    text = displayTitle,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = displayDesc,
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        lineHeight = 20.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0EA5E9), contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (isFa) "متوجه شدم" else "Got it",
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            containerColor = Color(0xFF101726),
            tonalElevation = 6.dp
        )
    }
}

@Composable
internal fun PingCacheControlCard(
    modifier: Modifier = Modifier,
    workspaceId: String? = null,
    onClearAndReping: (() -> Unit)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val isFa = com.mlmvpn.scanner.utils.LocaleHelper.getLanguage(context) == "fa"
    var showDialog by remember { mutableStateOf(false) }

    val cleanWs = workspaceId?.takeIf { it.isNotBlank() }
    val prefsReady by VpnPrefs.prefsLoaded.collectAsState()
    val customApps by CustomVpnStore.apps.collectAsState()
    val wsApp = remember(customApps, cleanWs) { cleanWs?.let { id -> customApps.firstOrNull { it.id == id } } }
    val globalLastScanTime by VpnPrefs.lastPingScanTimeMs.collectAsState()
    val globalPingCacheMins by VpnPrefs.pingCacheMinutes.collectAsState()
    val lastScanTime = wsApp?.lastPingScanTimeMs ?: globalLastScanTime
    val pingCacheMins = wsApp?.pingCacheMinutes ?: globalPingCacheMins
    val netInfo by NetworkWatch.info.collectAsState()

    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }

    // Tick every second for a smooth live countdown
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(1_000)
        }
    }

    val cacheDurationMs = pingCacheMins * 60_000L
    // Only evaluate cache status after prefs are loaded from disk
    val cacheActive = prefsReady && lastScanTime > 0L && nowMs >= lastScanTime && (nowMs - lastScanTime) < cacheDurationMs
    val remainingMs = if (cacheActive) ((lastScanTime + cacheDurationMs) - nowMs).coerceAtLeast(0L) else 0L
    val remainingMin = (remainingMs / 60_000L).toInt()
    val remainingSec = ((remainingMs % 60_000L) / 1000L).toInt()
    val progressFraction = if (cacheActive) {
        (remainingMs.toFloat() / cacheDurationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Surface(
        onClick = { showDialog = true },
        shape = RoundedCornerShape(14.dp),
        color = Card2,
        border = BorderStroke(1.dp, if (cacheActive) Good.copy(alpha = 0.5f) else CardBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                    Text("⏱\uFE0F", fontSize = 16.sp)
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (isFa) "کش پینگ هوشمند: $pingCacheMins دقیقه" else "Smart Ping Cache: ${pingCacheMins}m",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            val netLabel = netInfo?.let { it.operator ?: it.kind }
                            if (cacheActive && !netLabel.isNullOrBlank()) {
                                Text(
                                    text = "• $netLabel",
                                    color = Cyan,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Text(
                            text = when {
                                !prefsReady -> if (isFa) "در حال بارگذاری..." else "Loading..."
                                !cacheActive -> if (isFa) "نیازمند تست پینگ (تغییر شبکه یا اتمام زمان)" else "Expired or network changed (Tap to edit)"
                                remainingMin > 0 -> if (isFa) "فعال • $remainingMin دقیقه و $remainingSec ثانیه مانده" else "Active • ${remainingMin}m ${remainingSec}s remaining"
                                else -> if (isFa) "فعال • $remainingSec ثانیه مانده" else "Active • ${remainingSec}s remaining"
                            },
                            color = if (cacheActive) Good else Muted,
                            fontSize = 11.sp
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FeatureInfoButton(
                        title = if (isFa) "کش پینگ هوشمند" else "Smart Ping Cache",
                        description = if (isFa)
                            "این قابلیت نتایج تست پینگ سرورها را روی شبکه فعلی برای مدت مشخصی ذخیره می‌کند تا هنگام اتصال مجدد نیاز به اسکن مجدد همه سرورها نباشد.\n\nچگونه کار می‌کند؟\nتا زمانی که زمان کش به پایان نرسیده و شبکه شما (Wi‑Fi یا دیتای موبایل) تغییر نکرده باشد، برنامه از همین نتایج ذخیره استفاده می‌کند و اتصال سریع‌تر انجام می‌شود.\n\nچه زمانی استفاده شود؟\nروی اینترنت‌های پرسرعت می‌توانید زمان کش را بیشتر کنید (مثلاً ۳۰ تا ۶۰ دقیقه) و در شبکه‌های ناپایدار عدد کمتر یا دکمه پاک‌سازی کش را انتخاب کنید."
                        else
                            "Smart Ping Cache stores server latency measurements for your current network so quick-connect doesn't re-scan every server each time.\n\nHow it works:\nAs long as the timer hasn't expired and your active network (Wi-Fi or Mobile Data) hasn't changed, cached latencies are reused for instant server selection.\n\nWhen to adjust:\nIncrease cache duration (30-60m) on stable networks for faster connects, or shorten/clear it when network conditions fluctuate."
                    )
                    Badge(if (isFa) "ویرایش ⚙\uFE0F" else "Edit ⚙\uFE0F", Cyan)
                }
            }
            // Animated progress bar showing time remaining
            if (cacheActive) {
                LinearProgressIndicator(
                    progress = progressFraction,
                    modifier = Modifier.fillMaxWidth().height(3.dp),
                    color = Good,
                    trackColor = CardBorder,
                )
            }
        }
    }

    if (showDialog) {
        var textInput by remember { mutableStateOf(pingCacheMins.toString()) }
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(if (isFa) "تنظیم مدت زمان کش پینگ هوشمند" else "Configure Smart Ping Cache", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = if (isFa) "نتایج پینگ روی همین شبکه تا پایان این زمان معتبر می‌ماند (حتی با بستن برنامه) و با تغییر شبکه خودکار منقضی می‌شود:" else "Ping results stay valid for this duration on the same network (even after closing the app) and auto-reset on network switch:",
                        color = Muted,
                        fontSize = 12.sp
                    )
                    OutlinedTextField(
                        value = textInput,
                        onValueChange = { textInput = it.toEnglishDigitsAndFilter() },
                        singleLine = true,
                        label = { Text(if (isFa) "دقایق (۱ تا ۱۸۰)" else "Minutes (1 - 180)") },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        listOf(5, 15, 30, 60, 120).forEach { preset ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (textInput.toIntOrNull() == preset) Cyan else Card2)
                                    .border(1.dp, if (textInput.toIntOrNull() == preset) Cyan else CardBorder, RoundedCornerShape(10.dp))
                                    .clickable { textInput = preset.toString() }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${preset}m",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (textInput.toIntOrNull() == preset) Color.Black else Color.White,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        SmartConnector.invalidatePingCache(context, cleanWs)
                        showDialog = false
                        onClearAndReping?.invoke()
                    }) {
                        Text(if (isFa) "پاک‌سازی کش و تست" else "Clear & Re-Ping", color = Bad, fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            val m = textInput.toIntOrNull()?.coerceIn(1, 180) ?: 15
                            if (cleanWs != null) CustomVpnStore.setPingCacheMinutes(context, cleanWs, m)
                            else VpnPrefs.setPingCacheMinutes(context, m)
                            showDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Cyan, contentColor = Bg)
                    ) {
                        Text(if (isFa) "ذخیره" else "Save", fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text(if (isFa) "انصراف" else "Cancel", color = Muted)
                }
            },
            containerColor = CardBg
        )
    }
}
