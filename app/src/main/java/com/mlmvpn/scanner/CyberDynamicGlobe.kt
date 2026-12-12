package com.mlmvpn.scanner

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.*

data class ServerLocation(
    val name: String,
    val lat: Float,
    val lng: Float
)

@Composable
fun CyberDynamicGlobe(
    targetServer: ServerLocation?,
    isConnected: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "globe_rotation")
    val rotationAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )
    val pulseAnim by infiniteTransition.animateFloat(
        initialValue = 0.6f,
        targetValue = 1.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val mainColor = if (isConnected) CyberColors.ConnectedGreen else CyberColors.CyberCyan

    Canvas(modifier = modifier.fillMaxSize()) {
        val width = size.width
        val height = size.height
        val center = Offset(width / 2f, height / 2f)
        val radius = min(width, height) / 2.6f

        // Draw outer glow / ring
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    mainColor.copy(alpha = 0.25f),
                    CyberColors.ElectricPurple.copy(alpha = 0.08f),
                    Color.Transparent
                ),
                center = center,
                radius = radius * 1.35f
            ),
            center = center,
            radius = radius * 1.35f
        )

        // Outer Cyber Ring
        rotate(degrees = -rotationAngle * 0.5f, pivot = center) {
            drawCircle(
                color = mainColor.copy(alpha = 0.3f),
                center = center,
                radius = radius * 1.15f,
                style = Stroke(width = 2f)
            )
            // Ring accent ticks
            for (i in 0 until 12) {
                val angleRad = Math.toRadians(i * 30.0)
                val startX = center.x + (radius * 1.12f) * cos(angleRad).toFloat()
                val startY = center.y + (radius * 1.12f) * sin(angleRad).toFloat()
                val endX = center.x + (radius * 1.18f) * cos(angleRad).toFloat()
                val endY = center.y + (radius * 1.18f) * sin(angleRad).toFloat()
                drawLine(
                    color = mainColor.copy(alpha = 0.5f),
                    start = Offset(startX, startY),
                    end = Offset(endX, endY),
                    strokeWidth = 2f
                )
            }
        }

        // Inner Globe Sphere outline
        drawCircle(
            color = CyberColors.BorderPurple,
            center = center,
            radius = radius,
            style = Stroke(width = 1.5f)
        )

        // Latitude lines
        val latCount = 5
        for (i in 1..latCount) {
            val latY = center.y + radius * cos(i * PI / (latCount + 1)).toFloat()
            val rLat = sqrt(max(0f, radius * radius - (latY - center.y) * (latY - center.y)))
            val latPath = Path().apply {
                addOval(
                    androidx.compose.ui.geometry.Rect(
                        center.x - rLat,
                        latY - rLat * 0.25f,
                        center.x + rLat,
                        latY + rLat * 0.25f
                    )
                )
            }
            drawPath(
                path = latPath,
                color = CyberColors.BorderPurple.copy(alpha = 0.4f),
                style = Stroke(width = 1f)
            )
        }

        // Longitude curves (rotating)
        rotate(degrees = rotationAngle, pivot = center) {
            val lonCount = 8
            for (i in 0 until lonCount) {
                val angle = i * (180f / lonCount)
                val widthFactor = cos(Math.toRadians(angle.toDouble())).toFloat()
                val lonPath = Path().apply {
                    addOval(
                        androidx.compose.ui.geometry.Rect(
                            center.x - radius * abs(widthFactor),
                            center.y - radius,
                            center.x + radius * abs(widthFactor),
                            center.y + radius
                        )
                    )
                }
                drawPath(
                    path = lonPath,
                    color = mainColor.copy(alpha = 0.25f),
                    style = Stroke(width = 1f)
                )
            }

            // Dot grid / globe nodes on surface
            val dots = 32
            for (i in 0 until dots) {
                val phi = acos(1f - 2f * (i + 0.5f) / dots)
                val theta = sqrt(dots * PI) * phi
                val dx = radius * sin(phi) * cos(theta)
                val dy = radius * sin(phi) * sin(theta)
                val dz = radius * cos(phi)

                if (dz > 0) { // Front hemisphere only
                    val dotPos = Offset(center.x + dx.toFloat(), center.y + dy.toFloat())
                    drawCircle(
                        color = if (i % 3 == 0) mainColor.copy(alpha = 0.7f) else CyberColors.TextSecondary.copy(alpha = 0.4f),
                        center = dotPos,
                        radius = if (i % 3 == 0) 2.5f else 1.5f
                    )
                }
            }
        }

        // Center / Target connection visual
        if (isConnected && targetServer != null) {
            // Glowing core
            drawCircle(
                color = CyberColors.ConnectedGreen.copy(alpha = 0.8f),
                center = center,
                radius = 6f * pulseAnim
            )
            drawCircle(
                color = CyberColors.ConnectedGreen.copy(alpha = 0.3f),
                center = center,
                radius = 16f * pulseAnim,
                style = Stroke(width = 2f)
            )

            // Connection pulse ray
            val targetOffset = Offset(
                center.x + radius * 0.45f * cos(Math.toRadians(rotationAngle.toDouble())).toFloat(),
                center.y + radius * 0.35f * sin(Math.toRadians(rotationAngle.toDouble())).toFloat()
            )

            drawLine(
                color = CyberColors.ConnectedGreen,
                start = center,
                end = targetOffset,
                strokeWidth = 3f
            )

            drawCircle(
                color = CyberColors.ElectricPurple,
                center = targetOffset,
                radius = 5f * pulseAnim
            )
        } else {
            // Disconnected core
            drawCircle(
                color = CyberColors.DisconnectedRed.copy(alpha = 0.6f),
                center = center,
                radius = 4f
            )
        }
    }
}
