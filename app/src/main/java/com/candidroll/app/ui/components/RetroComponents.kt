package com.candidroll.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.candidroll.app.data.model.CameraFamily
import com.candidroll.app.data.model.FilmStock
import com.candidroll.app.ui.theme.CandidColors

/**
 * Interactive top camera & film body switcher pill (opens the Camera Bag sheet).
 */
@Composable
fun CameraBodySwitcherPill(
    filmStock: FilmStock,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(filmStock.accentColorHex)
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(CandidColors.CardSurface, Color(0xFF25252F))
                )
            )
            .border(1.dp, CandidColors.BrushedMetalLight, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MiniCameraBodyIcon(
            filmStock = filmStock,
            modifier = Modifier.size(width = 24.dp, height = 16.dp)
        )
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = filmStock.displayName.uppercase(),
                color = CandidColors.IvoryText,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${filmStock.family.badgeLabel} • ${filmStock.isoLabel}",
                color = accent,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp,
                maxLines = 1
            )
        }
        Icon(
            imageVector = Icons.Default.KeyboardArrowDown,
            contentDescription = "Open Camera Bag",
            tint = CandidColors.MutedSilver,
            modifier = Modifier.size(16.dp)
        )
    }
}

/**
 * Realistic miniature vector camera body silhouette for Film, Polaroid, or Digital CCD.
 */
@Composable
fun MiniCameraBodyIcon(
    filmStock: FilmStock,
    modifier: Modifier = Modifier
) {
    val bodyColor = Color(filmStock.bodyColorHex)
    val accent = Color(filmStock.accentColorHex)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        when (filmStock.family) {
            CameraFamily.FILM_35MM -> {
                // Disposable / 35mm compact body
                drawRoundRect(
                    color = bodyColor,
                    cornerRadius = CornerRadius(4f, 4f),
                    size = Size(w, h)
                )
                drawRoundRect(
                    color = Color(0xFF141418),
                    topLeft = Offset(w * 0.14f, h * 0.18f),
                    size = Size(w * 0.72f, h * 0.64f),
                    cornerRadius = CornerRadius(2f, 2f)
                )
                drawCircle(
                    color = Color(0xFF2B2B32),
                    radius = h * 0.28f,
                    center = Offset(w * 0.52f, h * 0.52f)
                )
                drawCircle(
                    color = Color(0xFF0A0A0D),
                    radius = h * 0.16f,
                    center = Offset(w * 0.52f, h * 0.52f)
                )
                // Flash window
                drawRect(
                    color = Color(0xFFDCD8CE),
                    topLeft = Offset(w * 0.72f, h * 0.14f),
                    size = Size(w * 0.18f, h * 0.22f)
                )
            }

            CameraFamily.POLAROID -> {
                // Classic instant square body with rainbow stripe
                drawRoundRect(
                    color = Color(0xFFE9E4D8),
                    cornerRadius = CornerRadius(4f, 4f),
                    size = Size(w, h)
                )
                drawRect(
                    color = Color(0xFF1F1F26),
                    topLeft = Offset(0f, h * 0.55f),
                    size = Size(w, h * 0.45f)
                )
                drawRect(
                    color = accent,
                    topLeft = Offset(w * 0.46f, h * 0.55f),
                    size = Size(w * 0.08f, h * 0.45f)
                )
                drawCircle(
                    color = Color(0xFF17171D),
                    radius = h * 0.25f,
                    center = Offset(w * 0.50f, h * 0.40f)
                )
                drawCircle(
                    color = Color(0xFF42424F),
                    radius = h * 0.13f,
                    center = Offset(w * 0.50f, h * 0.40f)
                )
            }

            CameraFamily.DIGITAL_CCD -> {
                // Brushed silver/gunmetal 2000s Cyber-shot digicam
                drawRoundRect(
                    color = Color(0xFF8C939E),
                    cornerRadius = CornerRadius(4f, 4f),
                    size = Size(w, h)
                )
                drawRect(
                    color = bodyColor,
                    topLeft = Offset(0f, h * 0.14f),
                    size = Size(w * 0.26f, h * 0.72f)
                )
                drawCircle(
                    color = Color(0xFF282D36),
                    radius = h * 0.30f,
                    center = Offset(w * 0.60f, h * 0.54f)
                )
                drawCircle(
                    color = accent.copy(alpha = 0.85f),
                    radius = h * 0.13f,
                    center = Offset(w * 0.60f, h * 0.54f)
                )
            }
        }
    }
}

/**
 * Tactile circular hardware dial button for camera controls (flash, grid, flip, date).
 */
@Composable
fun HardwareDialButton(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (active) CandidColors.AmberQuartz else CandidColors.BrushedMetalLight
    val iconTint = if (active) CandidColors.AmberQuartz else CandidColors.IvoryText

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF292932), Color(0xFF141419))
                    )
                )
                .border(1.2.dp, borderColor, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }
        Text(
            text = label,
            color = if (active) CandidColors.AmberGlow else CandidColors.MutedSilver,
            fontFamily = FontFamily.Monospace,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * Multi-layered metallic mechanical shutter release with realistic press-down scale animation.
 */
@Composable
fun TactileShutterButton(
    enabled: Boolean,
    isCapturing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val animatedScale by animateFloatAsState(
        targetValue = if (isPressed && enabled) 0.90f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 600f),
        label = "shutterScale"
    )

    Box(
        modifier = modifier
            .size(82.dp)
            .scale(animatedScale)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFF595966), Color(0xFF1F1F26), Color(0xFF42424D))
                )
            )
            .border(
                width = 2.dp,
                color = if (enabled) Color(0xFF727282) else Color(0xFF2B2B33),
                shape = CircleShape
            )
            .padding(5.dp)
            .clip(CircleShape)
            .background(Color(0xFF0B0B0E))
            .clickable(
                enabled = enabled && !isCapturing,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp)
                .clip(CircleShape)
                .background(
                    if (enabled) {
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFFF0ECE4), Color(0xFFBDB7AC))
                        )
                    } else {
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF33333C), Color(0xFF222229))
                        )
                    }
                )
                .border(1.5.dp, Color(0xFF141418), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(
                        if (enabled) CandidColors.ShutterCrimson else Color(0xFF494954)
                    )
                    .border(1.dp, Color(0x55000000), CircleShape)
            )
        }
    }
}

/**
 * Subtle procedural dark leatherette background pattern canvas for the camera chassis.
 */
@Composable
fun LeatheretteChassisBackground(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.background(CandidColors.LeatheretteDark)) {
        val step = 18.dp.toPx()
        val dotColor = Color(0x0DFFFFFF)
        val shadowColor = Color(0x28000000)
        var row = 0
        var y = 0f
        while (y < size.height) {
            val offsetX = if (row % 2 == 0) 0f else step * 0.5f
            var x = offsetX
            while (x < size.width) {
                drawCircle(dotColor, radius = 1.2f, center = Offset(x, y))
                drawCircle(shadowColor, radius = 1.4f, center = Offset(x + 2f, y + 2f))
                x += step
            }
            y += step * 0.85f
            row++
        }
    }
}
