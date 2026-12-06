package com.lunacamera.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.R
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.camera.CaptureMode
import com.lunacamera.app.camera.VideoQuality
import com.lunacamera.app.ui.theme.LumiaColors

@Composable
fun LumiaModeControlsPanel(
    uiState: CameraUiState,
    onSelectMode: (CaptureMode) -> Unit,
    onSelectVideoQuality: (VideoQuality) -> Unit,
    onApertureChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val dialsOpen = uiState.activeDial != null || uiState.allDialsExpanded

    // Smoothly collapse mode strip & f-stop slider when Lumia Pro Radial Dials are open -> ZERO OVERLAP!
    AnimatedVisibility(
        visible = !dialsOpen,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (uiState.currentMode == CaptureMode.VIDEO) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                        .border(1.dp, LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_lumia_audio_hq),
                        contentDescription = "Stereo HQ Audio",
                        tint = LumiaColors.LumiaCyan,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "${uiState.settings.audioBitrateKbps}k",
                        color = LumiaColors.LumiaCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    VideoQuality.entries.forEach { quality ->
                        val supported = uiState.supportedVideoQualities.contains(quality)
                        val selected = uiState.videoQuality == quality
                        Box(
                            modifier = Modifier
                                .background(
                                    when {
                                        selected -> LumiaColors.LumiaCyan
                                        supported -> Color.Transparent
                                        else -> Color.White.copy(alpha = 0.05f)
                                    },
                                    RoundedCornerShape(2.dp)
                                )
                                .border(
                                    1.dp,
                                    if (selected) LumiaColors.LumiaCyan else LumiaColors.SubtleStroke,
                                    RoundedCornerShape(2.dp)
                                )
                                .clickable(enabled = !uiState.isRecording) {
                                    onSelectVideoQuality(quality)
                                }
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = quality.label,
                                color = when {
                                    selected -> Color.Black
                                    supported -> Color.White
                                    else -> Color.White.copy(alpha = 0.35f)
                                },
                                fontSize = 10.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            } else if (uiState.currentMode == CaptureMode.BOKEH || uiState.currentMode == CaptureMode.PORTRAIT) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(horizontal = 24.dp, vertical = 3.dp)
                        .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                        .border(1.dp, LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
                        .padding(horizontal = 10.dp, vertical = 1.dp)
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_lumia_bokeh),
                        contentDescription = "Aperture",
                        tint = LumiaColors.LumiaAmber,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "f/${"%.1f".format(uiState.bokehApertureValue)}",
                        color = LumiaColors.LumiaAmber,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = uiState.bokehApertureValue,
                        onValueChange = onApertureChange,
                        valueRange = 1.4f..5.6f,
                        colors = SliderDefaults.colors(
                            thumbColor = LumiaColors.LumiaAmber,
                            activeTrackColor = LumiaColors.LumiaAmber,
                            inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .padding(start = 6.dp)
                    )
                }
            }

            // Compact, cleanly spaced Lumia mode strip so VIDEO & all modes fit comfortably!
            Row(
                horizontalArrangement = Arrangement.spacedBy(13.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                uiState.availableModes.forEach { mode ->
                    val selected = mode == uiState.currentMode
                    val actualMaxMp = uiState.topology?.mainFullResSize?.let { sz ->
                        ((sz.width.toLong() * sz.height.toLong()) / 1_000_000.0).let { mp ->
                            if (mp >= 10.0) "${kotlin.math.round(mp).toInt()}MP" else "${"%.1f".format(mp)}MP"
                        }
                    } ?: "${uiState.deviceProfile.maxFullResMegapixels}MP"
                    val label = when (mode) {
                        CaptureMode.PHOTO_12MP -> "12MP+"
                        CaptureMode.FULL_RES_UNCROPPED -> "$actualMaxMp MAX"
                        else -> mode.shortLabel
                    }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .clickable(enabled = !uiState.isRecording) { onSelectMode(mode) }
                            .padding(vertical = 2.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (selected) LumiaColors.LumiaCyan else Color.White.copy(alpha = 0.72f),
                            fontSize = if (selected) 12.sp else 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Light,
                            letterSpacing = 0.6.sp
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .width(if (selected) 20.dp else 0.dp)
                                .height(2.dp)
                                .background(if (selected) LumiaColors.LumiaCyan else Color.Transparent)
                        )
                    }
                }
            }
        }
    }
}
