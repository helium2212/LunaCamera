package com.lunacamera.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.R
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.camera.CaptureMode
import com.lunacamera.app.camera.HdrMode
import com.lunacamera.app.ui.theme.LumiaColors

@Composable
fun LumiaViewfinderOverlay(
    uiState: CameraUiState,
    onOpenSettings: () -> Unit,
    onResetManual: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dialsOpen = uiState.activeDial != null || uiState.allDialsExpanded
    val shutterFlashAlpha = remember { Animatable(0f) }

    LaunchedEffect(uiState.shutterFlashTick) {
        if (uiState.shutterFlashTick > 0L) {
            shutterFlashAlpha.snapTo(0.42f)
            shutterFlashAlpha.animateTo(0f, animationSpec = tween(durationMillis = 150))
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Classic Lumia Rule-of-Thirds Grid & Segmented AF Reticle
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (uiState.settings.showGridLines) {
                val stroke = 0.75.dp.toPx()
                val gridColor = Color.White.copy(alpha = 0.20f)
                val x1 = size.width / 3f
                val x2 = size.width * 2f / 3f
                val y1 = size.height / 3f
                val y2 = size.height * 2f / 3f
                drawLine(gridColor, Offset(x1, 0f), Offset(x1, size.height), stroke)
                drawLine(gridColor, Offset(x2, 0f), Offset(x2, size.height), stroke)
                drawLine(gridColor, Offset(0f, y1), Offset(size.width, y1), stroke)
                drawLine(gridColor, Offset(0f, y2), Offset(size.width, y2), stroke)
            }

            if (uiState.focusReticle.visible) {
                val fx = uiState.focusReticle.normalizedX * size.width
                val fy = uiState.focusReticle.normalizedY * size.height
                val half = 34.dp.toPx()
                val corner = 12.dp.toPx()
                val color = if (uiState.focusReticle.locked) LumiaColors.LumiaCyan else Color.White
                val sw = 2.dp.toPx()

                drawLine(color, Offset(fx - half, fy - half), Offset(fx - half + corner, fy - half), sw)
                drawLine(color, Offset(fx - half, fy - half), Offset(fx - half, fy - half + corner), sw)
                drawLine(color, Offset(fx + half, fy - half), Offset(fx + half - corner, fy - half), sw)
                drawLine(color, Offset(fx + half, fy - half), Offset(fx + half, fy - half + corner), sw)
                drawLine(color, Offset(fx - half, fy + half), Offset(fx - half + corner, fy + half), sw)
                drawLine(color, Offset(fx - half, fy + half), Offset(fx - half, fy + half - corner), sw)
                drawLine(color, Offset(fx + half, fy + half), Offset(fx + half - corner, fy + half), sw)
                drawLine(color, Offset(fx + half, fy + half), Offset(fx + half, fy + half - corner), sw)
                drawCircle(color, 2.5.dp.toPx(), Offset(fx, fy))
            }
        }

        // Instant shutter flash feedback for Zero-Shutter-Lag feel
        if (shutterFlashAlpha.value > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = shutterFlashAlpha.value))
            )
        }

        // 2. Clean Sub-Header Row (Hidden smoothly when Dial HUD is open so NOTHING overlaps!)
        AnimatedVisibility(
            visible = !dialsOpen,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 74.dp)
        ) {
            val badgeText = if (uiState.currentMode == CaptureMode.VIDEO) {
                uiState.settings.videoColorStyle.badge
            } else if (uiState.currentMode == CaptureMode.PORTRAIT) {
                "CANON PORTRAIT"
            } else {
                uiState.settings.photoColorStyle.badge
            }
            val badgeAccent = if (uiState.currentMode == CaptureMode.VIDEO) LumiaColors.LumiaCyan else LumiaColors.CanonRed

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Left side: Color Science Badge + HDR / Zoom telemetry
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                            .border(1.dp, badgeAccent.copy(alpha = 0.85f), RoundedCornerShape(2.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(badgeAccent, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = badgeText,
                            color = Color.White,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.7.sp
                        )
                    }

                    if (uiState.manualControls.hdrMode != HdrMode.OFF) {
                        Box(
                            modifier = Modifier
                                .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                                .border(
                                    1.dp,
                                    if (uiState.manualControls.hdrMode == HdrMode.ON) LumiaColors.LumiaAmber else LumiaColors.SubtleStroke,
                                    RoundedCornerShape(2.dp)
                                )
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (uiState.manualControls.hdrMode == HdrMode.ON) "HDR" else "HDR A",
                                color = if (uiState.manualControls.hdrMode == HdrMode.ON) LumiaColors.LumiaAmber else Color.White,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (uiState.zoomRatio != 1.0f) {
                        Box(
                            modifier = Modifier
                                .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                                .border(1.dp, LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "${"%.1f".format(uiState.zoomRatio)}x",
                                color = LumiaColors.LumiaAmber,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // Right side: Recording Timer OR (Reset Auto + Dedicated Settings Button)
                if (uiState.isRecording) {
                    val mins = uiState.recordingDurationSec / 60
                    val secs = uiState.recordingDurationSec % 60
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .background(LumiaColors.MetroGlassHeavy, RoundedCornerShape(2.dp))
                            .border(1.dp, LumiaColors.CanonRed, RoundedCornerShape(2.dp))
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(LumiaColors.CanonRed, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "%02d:%02d".format(mins, secs),
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .width(30.dp)
                                .height(5.dp)
                                .background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(1.dp))
                        ) {
                            Box(
                                modifier = Modifier
                                    .width((30f * uiState.audioLevelNormalized.coerceIn(0.08f, 1f)).dp)
                                    .height(5.dp)
                                    .background(LumiaColors.LumiaCyan, RoundedCornerShape(1.dp))
                            )
                        }
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (uiState.manualControls.isAnyManualActive) {
                            Box(
                                modifier = Modifier
                                    .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                                    .border(1.dp, LumiaColors.LumiaAmber, RoundedCornerShape(2.dp))
                                    .clickable { onResetManual() }
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "AUTO",
                                    color = LumiaColors.LumiaAmber,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                                .border(1.dp, LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
                                .clickable { onOpenSettings() }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_lumia_settings),
                                contentDescription = "Cài đặt",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "CÀI ĐẶT",
                                color = Color.White,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // 3. Floating Metro Status Toast positioned safely below sub-header / Dial HUD
        AnimatedVisibility(
            visible = uiState.statusBanner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = if (dialsOpen) 164.dp else 112.dp)
        ) {
            uiState.statusBanner?.let { banner ->
                Box(
                    modifier = Modifier
                        .background(LumiaColors.MetroGlassHeavy, RoundedCornerShape(2.dp))
                        .border(1.dp, LumiaColors.LumiaCyan.copy(alpha = 0.65f), RoundedCornerShape(2.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = banner,
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Light
                    )
                }
            }
        }
    }
}
