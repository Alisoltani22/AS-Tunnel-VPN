package com.mlmvpn.scanner

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * Custom cyber shield emblem for AS Tunnel VPN (splash screen, launcher header).
 */
@Composable
fun AsTunnelShieldIcon(
    modifier: Modifier = Modifier,
    primaryColor: Color = Color(0xFF22D3EE),
    secondaryColor: Color = Color(0xFF34D399)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f

        // Outer ambient halo
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryColor.copy(alpha = 0.28f), Color.Transparent),
                center = Offset(cx, h * 0.5f),
                radius = w * 0.55f
            )
        )

        val shield = Path().apply {
            moveTo(cx, h * 0.08f)
            lineTo(w * 0.87f, h * 0.22f)
            lineTo(w * 0.87f, h * 0.52f)
            cubicTo(w * 0.87f, h * 0.74f, w * 0.71f, h * 0.88f, cx, h * 0.94f)
            cubicTo(w * 0.29f, h * 0.88f, w * 0.13f, h * 0.74f, w * 0.13f, h * 0.52f)
            lineTo(w * 0.13f, h * 0.22f)
            close()
        }

        drawPath(
            path = shield,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF12365E), Color(0xFF0A1B36)),
                start = Offset(w * 0.15f, h * 0.10f),
                end = Offset(w * 0.85f, h * 0.90f)
            )
        )
        drawPath(
            path = shield,
            brush = Brush.linearGradient(
                colors = listOf(primaryColor, secondaryColor),
                start = Offset(0f, 0f),
                end = Offset(w, h)
            ),
            style = Stroke(width = w * 0.055f, join = StrokeJoin.Round)
        )

        // Inner lightning tunnel prism
        val bolt = Path().apply {
            moveTo(w * 0.55f, h * 0.26f)
            lineTo(w * 0.36f, h * 0.54f)
            lineTo(w * 0.49f, h * 0.54f)
            lineTo(w * 0.45f, h * 0.78f)
            lineTo(w * 0.64f, h * 0.48f)
            lineTo(w * 0.51f, h * 0.48f)
            close()
        }
        drawPath(
            path = bolt,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFFA5F3FC), primaryColor, secondaryColor),
                start = Offset(w * 0.4f, h * 0.26f),
                end = Offset(w * 0.6f, h * 0.78f)
            )
        )
    }
}

/**
 * Custom geometric TunnelBear-style crest icon (round bear ears, geometric head & amber/cyan snout).
 */
@Composable
fun TunnelBearBrandIcon(
    modifier: Modifier = Modifier,
    furColor: Color = Color(0xFFF59E0B),
    accentColor: Color = Color(0xFF22D3EE)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f

        // Subtle warm glow behind bear crest
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(furColor.copy(alpha = 0.26f), Color.Transparent),
                center = Offset(cx, h * 0.52f),
                radius = w * 0.54f
            )
        )

        // Left & Right Bear Ears
        val earR = w * 0.145f
        val leftEarCenter = Offset(w * 0.24f, h * 0.25f)
        val rightEarCenter = Offset(w * 0.76f, h * 0.25f)
        drawCircle(color = Color(0xFF92400E), radius = earR, center = leftEarCenter)
        drawCircle(color = Color(0xFF92400E), radius = earR, center = rightEarCenter)
        drawCircle(color = furColor, radius = earR, center = leftEarCenter, style = Stroke(width = w * 0.036f))
        drawCircle(color = furColor, radius = earR, center = rightEarCenter, style = Stroke(width = w * 0.036f))
        drawCircle(color = Color(0xFFFDE68A), radius = earR * 0.50f, center = leftEarCenter)
        drawCircle(color = Color(0xFFFDE68A), radius = earR * 0.50f, center = rightEarCenter)

        // Geometric Bear Head
        val head = Path().apply {
            moveTo(cx, h * 0.17f)
            cubicTo(w * 0.78f, h * 0.17f, w * 0.87f, h * 0.36f, w * 0.84f, h * 0.62f)
            cubicTo(w * 0.81f, h * 0.82f, w * 0.66f, h * 0.90f, cx, h * 0.90f)
            cubicTo(w * 0.34f, h * 0.90f, w * 0.19f, h * 0.82f, w * 0.16f, h * 0.62f)
            cubicTo(w * 0.13f, h * 0.36f, w * 0.22f, h * 0.17f, cx, h * 0.17f)
            close()
        }
        drawPath(
            path = head,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFFD97706), Color(0xFF78350F)),
                start = Offset(cx, h * 0.17f),
                end = Offset(cx, h * 0.90f)
            )
        )
        drawPath(
            path = head,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFFFCD34D), furColor, accentColor.copy(alpha = 0.7f)),
                start = Offset(0f, 0f),
                end = Offset(w, h)
            ),
            style = Stroke(width = w * 0.045f, join = StrokeJoin.Round)
        )

        // Snout / Muzzle
        drawOval(
            color = Color(0xFFFEF3C7),
            topLeft = Offset(w * 0.31f, h * 0.50f),
            size = Size(w * 0.38f, h * 0.29f)
        )

        // Tactical Visor / Eyes
        drawCircle(color = Color(0xFF0F172A), radius = w * 0.055f, center = Offset(w * 0.35f, h * 0.43f))
        drawCircle(color = Color(0xFF0F172A), radius = w * 0.055f, center = Offset(w * 0.65f, h * 0.43f))
        drawCircle(color = accentColor, radius = w * 0.024f, center = Offset(w * 0.36f, h * 0.42f))
        drawCircle(color = accentColor, radius = w * 0.024f, center = Offset(w * 0.66f, h * 0.42f))

        // Bear Nose Triangle
        val nose = Path().apply {
            moveTo(w * 0.42f, h * 0.55f)
            lineTo(w * 0.58f, h * 0.55f)
            lineTo(cx, h * 0.65f)
            close()
        }
        drawPath(path = nose, color = Color(0xFF1E293B))

        // Smile arc
        drawLine(
            color = Color(0xFF1E293B),
            start = Offset(cx, h * 0.64f),
            end = Offset(cx, h * 0.71f),
            strokeWidth = w * 0.032f,
            cap = StrokeCap.Round
        )
        drawArc(
            color = Color(0xFF1E293B),
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(w * 0.39f, h * 0.64f),
            size = Size(w * 0.22f, h * 0.09f),
            style = Stroke(width = w * 0.030f, cap = StrokeCap.Round)
        )
    }
}

/**
 * Custom Mozilla / Firefox VPN stylized globe-swirl & encrypted shield icon.
 */
@Composable
fun MozillaVpnBrandIcon(
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.52f

        val firefoxOrange = Color(0xFFFF7139)
        val firefoxAmber = Color(0xFFFFB347)
        val mozillaViolet = Color(0xFF7C3AED)
        val cyberBlue = Color(0xFF0EA5E9)

        // Ambient glow
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(firefoxOrange.copy(alpha = 0.26f), mozillaViolet.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(cx, cy),
                radius = w * 0.54f
            )
        )

        // Central Encrypted Globe
        val globeR = w * 0.30f
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(mozillaViolet, cyberBlue),
                start = Offset(w * 0.25f, h * 0.25f),
                end = Offset(w * 0.75f, h * 0.80f)
            ),
            radius = globeR,
            center = Offset(cx, cy)
        )
        // Meridian ring on globe
        drawOval(
            color = Color.White.copy(alpha = 0.25f),
            topLeft = Offset(cx - globeR * 0.45f, cy - globeR),
            size = Size(globeR * 0.90f, globeR * 2f),
            style = Stroke(width = w * 0.025f)
        )

        // Fiery Fox Flame Swirl wrapping bottom-left to top-right
        val swirl = Path().apply {
            moveTo(w * 0.84f, h * 0.28f)
            cubicTo(w * 0.95f, h * 0.55f, w * 0.82f, h * 0.88f, w * 0.50f, h * 0.90f)
            cubicTo(w * 0.20f, h * 0.90f, w * 0.08f, h * 0.64f, w * 0.14f, h * 0.36f)
            cubicTo(w * 0.17f, h * 0.22f, w * 0.28f, h * 0.13f, w * 0.40f, h * 0.13f)
            cubicTo(w * 0.30f, h * 0.25f, w * 0.27f, h * 0.42f, w * 0.33f, h * 0.58f)
            cubicTo(w * 0.42f, h * 0.78f, w * 0.68f, h * 0.76f, w * 0.78f, h * 0.56f)
            cubicTo(w * 0.83f, h * 0.46f, w * 0.83f, h * 0.36f, w * 0.84f, h * 0.28f)
            close()
        }
        drawPath(
            path = swirl,
            brush = Brush.linearGradient(
                colors = listOf(firefoxAmber, firefoxOrange, Color(0xFFE11D48)),
                start = Offset(w * 0.2f, h * 0.15f),
                end = Offset(w * 0.85f, h * 0.88f)
            )
        )

        // Top-right Fox Ear / Shield Accent Peak
        val earTip = Path().apply {
            moveTo(w * 0.64f, h * 0.15f)
            lineTo(w * 0.84f, h * 0.12f)
            lineTo(w * 0.80f, h * 0.33f)
            close()
        }
        drawPath(path = earTip, color = firefoxAmber)

        // Tiny Lock Badge at Globe Center
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(cx - w * 0.085f, cy - h * 0.01f),
            size = Size(w * 0.17f, h * 0.13f),
            cornerRadius = CornerRadius(w * 0.03f, w * 0.03f)
        )
        drawArc(
            color = Color.White,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(cx - w * 0.055f, cy - h * 0.095f),
            size = Size(w * 0.11f, h * 0.12f),
            style = Stroke(width = w * 0.032f, cap = StrokeCap.Round)
        )
    }
}

/**
 * Official URnetwork Brand Icon: stepped pixel-mosaic crest + glowing decentralized node core.
 */
@Composable
fun UrnetworkBrandIcon(
    modifier: Modifier = Modifier,
    tint: Color = Color(0xFF2A60FF),
    accent: Color = Color(0xFFED8FFF)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val s = minOf(w, h)
        val ox = (w - s) * 0.5f
        val oy = (h - s) * 0.5f
        val cx = w * 0.5f
        val cy = h * 0.5f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(tint.copy(alpha = 0.28f), accent.copy(alpha = 0.12f), Color.Transparent),
                center = Offset(cx, cy),
                radius = s * 0.54f
            )
        )

        // Dark obsidian circular badge backing (mirrors official ConnectButton dark dial)
        drawCircle(
            color = Color(0xFF0A0F1E),
            radius = s * 0.44f,
            center = Offset(cx, cy)
        )
        drawCircle(
            brush = Brush.sweepGradient(listOf(tint, accent, Color(0xFF87FB67), tint)),
            radius = s * 0.44f,
            center = Offset(cx, cy),
            style = Stroke(width = s * 0.045f)
        )

        // Official URnetwork stepped mosaic emblem (8x8 grid centered inside badge)
        val grid = s * 0.54f
        val gx = ox + (s - grid) * 0.5f
        val gy = oy + (s - grid) * 0.5f
        val step = grid / 8f

        fun px(ix: Int) = gx + ix * step
        fun py(iy: Int) = gy + iy * step

        val mosaicPath = Path().apply {
            // Outer stepped chamfered square
            moveTo(px(2), py(0)); lineTo(px(6), py(0)); lineTo(px(6), py(1))
            lineTo(px(7), py(1)); lineTo(px(7), py(2)); lineTo(px(8), py(2))
            lineTo(px(8), py(6)); lineTo(px(7), py(6)); lineTo(px(7), py(7))
            lineTo(px(6), py(7)); lineTo(px(6), py(8)); lineTo(px(2), py(8))
            lineTo(px(2), py(7)); lineTo(px(1), py(7)); lineTo(px(1), py(6))
            lineTo(px(0), py(6)); lineTo(px(0), py(2)); lineTo(px(1), py(2))
            lineTo(px(1), py(1)); lineTo(px(2), py(1)); close()

            // Inner stepped cutout (counter-clockwise for EvenOdd fillType or nonzero cutout)
            moveTo(px(3), py(2)); lineTo(px(2), py(2)); lineTo(px(2), py(3))
            lineTo(px(2), py(5)); lineTo(px(2), py(6)); lineTo(px(3), py(6))
            lineTo(px(5), py(6)); lineTo(px(6), py(6)); lineTo(px(6), py(5))
            lineTo(px(6), py(3)); lineTo(px(6), py(2)); lineTo(px(5), py(2))
            close()
        }
        mosaicPath.fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd
        drawPath(
            path = mosaicPath,
            brush = Brush.linearGradient(
                colors = listOf(Color.White, tint.copy(alpha = 0.95f), accent),
                start = Offset(gx, gy),
                end = Offset(gx + grid, gy + grid)
            )
        )

        // Glowing URnetwork center provider dot
        drawCircle(
            color = Color(0xFF87FB67),
            radius = step * 0.92f,
            center = Offset(cx, cy)
        )
    }
}

/**
 * Custom AmneziaVPN stylized crest icon (coral-rose hexagonal aperture + warm amber keyhole shield).
 */
@Composable
fun AmneziaBrandIcon(
    modifier: Modifier = Modifier,
    primaryColor: Color = Color(0xFFF43F5E),
    accentColor: Color = Color(0xFFFBBF24)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.5f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryColor.copy(alpha = 0.30f), accentColor.copy(alpha = 0.12f), Color.Transparent),
                center = Offset(cx, cy),
                radius = w * 0.54f
            )
        )

        // Hexagonal Amnezia outer body
        val hex = Path().apply {
            moveTo(cx, h * 0.09f)
            lineTo(w * 0.86f, h * 0.29f)
            lineTo(w * 0.86f, h * 0.71f)
            lineTo(cx, h * 0.91f)
            lineTo(w * 0.14f, h * 0.71f)
            lineTo(w * 0.14f, h * 0.29f)
            close()
        }
        drawPath(
            path = hex,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF3F1221), Color(0xFF1A0B14)),
                start = Offset(w * 0.14f, h * 0.10f),
                end = Offset(w * 0.86f, h * 0.90f)
            )
        )
        drawPath(
            path = hex,
            brush = Brush.linearGradient(
                colors = listOf(primaryColor, accentColor),
                start = Offset(0f, 0f),
                end = Offset(w, h)
            ),
            style = Stroke(width = w * 0.055f, join = StrokeJoin.Round)
        )

        // Broken Amnezia Aperture Arc
        drawArc(
            brush = Brush.sweepGradient(listOf(primaryColor, accentColor, Color(0xFFFB7185), primaryColor)),
            startAngle = -55f,
            sweepAngle = 290f,
            useCenter = false,
            topLeft = Offset(w * 0.25f, h * 0.25f),
            size = Size(w * 0.50f, h * 0.50f),
            style = Stroke(width = w * 0.085f, cap = StrokeCap.Round)
        )

        // Central Stealth Keyhole / AWG Core
        drawCircle(
            color = Color.White,
            radius = w * 0.105f,
            center = Offset(cx, h * 0.46f)
        )
        drawCircle(
            color = primaryColor,
            radius = w * 0.052f,
            center = Offset(cx, h * 0.46f)
        )
        val stem = Path().apply {
            moveTo(cx - w * 0.045f, h * 0.52f)
            lineTo(cx + w * 0.045f, h * 0.52f)
            lineTo(cx + w * 0.068f, h * 0.72f)
            lineTo(cx - w * 0.068f, h * 0.72f)
            close()
        }
        drawPath(
            path = stem,
            brush = Brush.verticalGradient(listOf(Color.White, accentColor))
        )
    }
}

/**
 * Custom Psiphon-style icon (vivid crimson disc, golden signal waves & stylized "P" tunnel emblem).
 */
@Composable
fun PsiphonBrandIcon(
    modifier: Modifier = Modifier,
    primaryColor: Color = Color(0xFFEF4444),
    accentColor: Color = Color(0xFFFDE047)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.5f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryColor.copy(alpha = 0.34f), accentColor.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(cx, cy),
                radius = w * 0.55f
            )
        )

        // Crimson Psiphon Medallion
        drawCircle(
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFFEF4444), Color(0xFF991B1B)),
                start = Offset(w * 0.15f, h * 0.12f),
                end = Offset(w * 0.85f, h * 0.88f)
            ),
            radius = w * 0.41f,
            center = Offset(cx, cy)
        )
        drawCircle(
            brush = Brush.linearGradient(listOf(Color(0xFFFCA5A5), accentColor)),
            radius = w * 0.41f,
            center = Offset(cx, cy),
            style = Stroke(width = w * 0.048f)
        )

        // Anti-Censorship Bypass Arcs (top-right signal)
        drawArc(
            color = accentColor.copy(alpha = 0.85f),
            startAngle = -65f,
            sweepAngle = 70f,
            useCenter = false,
            topLeft = Offset(w * 0.22f, h * 0.22f),
            size = Size(w * 0.56f, h * 0.56f),
            style = Stroke(width = w * 0.042f, cap = StrokeCap.Round)
        )

        // Bold Stylized "P" Stem & Loop
        drawLine(
            color = Color.White,
            start = Offset(w * 0.36f, h * 0.27f),
            end = Offset(w * 0.36f, h * 0.76f),
            strokeWidth = w * 0.11f,
            cap = StrokeCap.Round
        )
        drawArc(
            color = Color.White,
            startAngle = -90f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.28f, h * 0.27f),
            size = Size(w * 0.38f, h * 0.28f),
            style = Stroke(width = w * 0.10f, cap = StrokeCap.Round)
        )
        drawLine(
            color = Color.White,
            start = Offset(w * 0.36f, h * 0.27f),
            end = Offset(w * 0.49f, h * 0.27f),
            strokeWidth = w * 0.10f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = accentColor,
            start = Offset(w * 0.36f, h * 0.55f),
            end = Offset(w * 0.52f, h * 0.55f),
            strokeWidth = w * 0.09f,
            cap = StrokeCap.Round
        )
    }
}

/**
 * Custom Windscribe-style crest icon (deep ocean-blue shield + crisp geometric "W" wind-wing mark).
 */
@Composable
fun WindscribeBrandIcon(
    modifier: Modifier = Modifier,
    primaryColor: Color = Color(0xFF0EA5E9),
    accentColor: Color = Color(0xFF38BDF8)
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.5f

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(primaryColor.copy(alpha = 0.30f), accentColor.copy(alpha = 0.14f), Color.Transparent),
                center = Offset(cx, cy),
                radius = w * 0.54f
            )
        )

        // Windscribe Shield Emblem
        val shield = Path().apply {
            moveTo(cx, h * 0.10f)
            lineTo(w * 0.87f, h * 0.23f)
            lineTo(w * 0.84f, h * 0.58f)
            cubicTo(w * 0.80f, h * 0.77f, w * 0.65f, h * 0.88f, cx, h * 0.92f)
            cubicTo(w * 0.35f, h * 0.88f, w * 0.20f, h * 0.77f, w * 0.16f, h * 0.58f)
            lineTo(w * 0.13f, h * 0.23f)
            close()
        }
        drawPath(
            path = shield,
            brush = Brush.linearGradient(
                colors = listOf(Color(0xFF0369A1), Color(0xFF0C1D3A)),
                start = Offset(w * 0.15f, h * 0.12f),
                end = Offset(w * 0.85f, h * 0.90f)
            )
        )
        drawPath(
            path = shield,
            brush = Brush.linearGradient(listOf(Color(0xFF7DD3FC), primaryColor, Color(0xFF2563EB))),
            style = Stroke(width = w * 0.052f, join = StrokeJoin.Round)
        )

        // Iconic Geometric Windscribe "W" Wings
        val wMark = Path().apply {
            moveTo(w * 0.23f, h * 0.34f)
            lineTo(w * 0.36f, h * 0.68f)
            lineTo(cx, h * 0.44f)
            lineTo(w * 0.64f, h * 0.68f)
            lineTo(w * 0.77f, h * 0.34f)
        }
        drawPath(
            path = wMark,
            brush = Brush.horizontalGradient(listOf(Color.White, Color(0xFFBAE6FD), Color.White)),
            style = Stroke(width = w * 0.095f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Wind Speed Accent Streaks
        drawLine(
            color = accentColor,
            start = Offset(w * 0.34f, h * 0.27f),
            end = Offset(w * 0.66f, h * 0.27f),
            strokeWidth = w * 0.036f,
            cap = StrokeCap.Round
        )
    }
}

