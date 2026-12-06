package com.lunacamera.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.camera.CaptureMode
import com.lunacamera.app.camera.HdrMode
import com.lunacamera.app.camera.LunaVideoSubMode
import com.lunacamera.app.camera.WhiteBalanceOption
import com.lunacamera.app.ui.theme.PixelColors
import kotlin.math.roundToInt

@Composable
fun PixelViewfinderOverlay(
    uiState: CameraUiState,
    onToggleLiveSliders: () -> Unit,
    onEvChange: (Int) -> Unit,
    onShadowBiasChange: (Float) -> Unit,
    onWbChange: (WhiteBalanceOption) -> Unit,
    onResetManual: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shutterFlashAlpha = remember { Animatable(0f) }

    LaunchedEffect(uiState.shutterFlashTick) {
        if (uiState.shutterFlashTick > 0L) {
            shutterFlashAlpha.snapTo(0.38f)
            shutterFlashAlpha.animateTo(0f, animationSpec = tween(durationMillis = 140))
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 1. Subtle 3x3 Composition Grid + Pixel Circular Focus Ring
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (uiState.settings.showGridLines) {
                val stroke = 0.7.dp.toPx()
                val gridColor = Color.White.copy(alpha = 0.18f)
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
                val radius = 32.dp.toPx()
                val color = if (uiState.focusReticle.locked) PixelColors.PixelAmber else Color.White
                drawCircle(
                    color = color.copy(alpha = 0.92f),
                    radius = radius,
                    center = Offset(fx, fy),
                    style = Stroke(width = 1.8.dp.toPx())
                )
                drawCircle(
                    color = color,
                    radius = 3.dp.toPx(),
                    center = Offset(fx, fy)
                )
            }
        }

        // Instant shutter flash
        if (shutterFlashAlpha.value > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White.copy(alpha = shutterFlashAlpha.value))
            )
        }

        // 2. Minimalist Google Pixel Top Floating Telemetry Row
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left: Color Science & HDR+ Fusion Pill
            val colorBadge = when {
                uiState.currentMode == CaptureMode.VIDEO && uiState.videoSubMode != LunaVideoSubMode.STANDARD ->
                    uiState.videoSubMode.badgeLabel
                uiState.currentMode == CaptureMode.VIDEO ->
                    uiState.settings.videoColorStyle.badge
                uiState.currentMode == CaptureMode.PORTRAIT ->
                    "CANON PORTRAIT"
                else ->
                    uiState.settings.photoColorStyle.badge
            }
            val dotColor = if (uiState.currentMode == CaptureMode.VIDEO) PixelColors.PixelBlue else PixelColors.CanonRed

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(PixelColors.PillGlass)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(dotColor, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = colorBadge,
                        color = PixelColors.OnSurface,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.4.sp
                    )
                }

                if (uiState.currentMode != CaptureMode.VIDEO && uiState.manualControls.hdrMode != HdrMode.OFF) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(PixelColors.PillGlass)
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = if (uiState.manualControls.hdrMode == HdrMode.ON) "HDR+" else "HDR+ A",
                            color = if (uiState.manualControls.hdrMode == HdrMode.ON) PixelColors.PixelAmber else PixelColors.OnSurface,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Right: Recording Timer + Stereo Audio Meter OR Pixel Live Sliders Toggle Pill
            if (uiState.isRecording) {
                val mins = uiState.recordingDurationSec / 60
                val secs = uiState.recordingDurationSec % 60
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(PixelColors.CanonRed.copy(alpha = 0.90f))
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(Color.White, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "%02d:%02d".format(mins, secs),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.width(7.dp))
                    Box(
                        modifier = Modifier
                            .width(28.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color.White.copy(alpha = 0.25f))
                    ) {
                        Box(
                            modifier = Modifier
                                .width((28f * uiState.audioLevelNormalized.coerceIn(0.10f, 1f)).dp)
                                .height(5.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White)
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
                                .clip(RoundedCornerShape(20.dp))
                                .background(PixelColors.PixelAmber.copy(alpha = 0.22f))
                                .border(1.dp, PixelColors.PixelAmber, RoundedCornerShape(20.dp))
                                .clickable { onResetManual() }
                                .padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = "Đặt lại",
                                color = PixelColors.PixelAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (uiState.showLiveSliders) PixelColors.PixelBlue
                                else PixelColors.PillGlass
                            )
                            .clickable { onToggleLiveSliders() }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "Sáng / Tối",
                            color = if (uiState.showLiveSliders) Color(0xFF062E6F) else PixelColors.OnSurface,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 3. Signature Google Pixel Live Dual Sliders Panel (Brightness + Shadows + WB)
        AnimatedVisibility(
            visible = uiState.showLiveSliders && !uiState.isRecording,
            enter = fadeIn() + slideInHorizontally { it / 2 },
            exit = fadeOut() + slideOutHorizontally { it / 2 },
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp)
        ) {
            val evRange = uiState.topology?.evRange
            val evMin = (evRange?.lower ?: -8).coerceAtLeast(-8).toFloat()
            val evMax = (evRange?.upper ?: 8).coerceAtMost(8).toFloat()
            val evStep = uiState.topology?.evStep ?: 0.25f

            Column(
                modifier = Modifier
                    .width(210.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(PixelColors.PillGlassHeavy)
                    .border(1.dp, PixelColors.OutlineSubtle, RoundedCornerShape(22.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Brightness (EV)
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Độ sáng (EV)", color = PixelColors.OnSurface, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        val evVal = uiState.manualControls.evCompensationSteps * evStep
                        Text(
                            text = if (uiState.manualControls.evCompensationSteps == 0) "0.0" else "%+.1f".format(evVal),
                            color = PixelColors.PixelBlue,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Slider(
                        value = uiState.manualControls.evCompensationSteps.toFloat().coerceIn(evMin, evMax),
                        onValueChange = { onEvChange(it.roundToInt()) },
                        valueRange = evMin..evMax,
                        colors = SliderDefaults.colors(
                            thumbColor = PixelColors.PixelBlue,
                            activeTrackColor = PixelColors.PixelBlue,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        ),
                        modifier = Modifier.height(26.dp)
                    )
                }

                // Pixel Live Shadows Slider
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Vùng tối (HDR)", color = PixelColors.OnSurface, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        val pct = (uiState.manualControls.shadowSliderBias * 200f).roundToInt()
                        Text(
                            text = if (pct == 0) "0%" else "%+d%%".format(pct),
                            color = PixelColors.PixelAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Slider(
                        value = uiState.manualControls.shadowSliderBias,
                        onValueChange = onShadowBiasChange,
                        valueRange = -0.5f..0.5f,
                        colors = SliderDefaults.colors(
                            thumbColor = PixelColors.PixelAmber,
                            activeTrackColor = PixelColors.PixelAmber,
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f)
                        ),
                        modifier = Modifier.height(26.dp)
                    )
                }

                // White Balance quick pills
                Column {
                    Text("Nhiệt độ màu", color = PixelColors.OnSurface, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Spacer(modifier = Modifier.height(5.dp))
                    val wbOptions = listOf(
                        WhiteBalanceOption.TUNGSTEN to "Lạnh",
                        WhiteBalanceOption.AUTO to "Tự động",
                        WhiteBalanceOption.CLOUDY to "Ấm"
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        wbOptions.forEach { (opt, lbl) ->
                            val selected = uiState.manualControls.whiteBalance == opt
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) PixelColors.PixelBlue else PixelColors.SurfaceContainerHigh)
                                    .clickable { onWbChange(opt) }
                                    .padding(vertical = 5.dp)
                            ) {
                                Text(
                                    text = lbl,
                                    color = if (selected) Color(0xFF062E6F) else PixelColors.OnSurface,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Subtle Floating Status Toast Pill
        AnimatedVisibility(
            visible = uiState.statusBanner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 52.dp)
        ) {
            uiState.statusBanner?.let { banner ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(PixelColors.PillGlassHeavy)
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = banner,
                        color = PixelColors.OnSurface,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Normal
                    )
                }
            }
        }
    }
}
