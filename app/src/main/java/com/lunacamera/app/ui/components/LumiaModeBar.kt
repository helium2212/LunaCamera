package com.lunacamera.app.ui.components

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
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth()
    ) {
        // Contextual sub-bar for Video Quality (1080p 30/60, 4K 30/60) or Bokeh/Portrait Aperture f/1.4-f/5.6
        if (uiState.currentMode == CaptureMode.VIDEO) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(bottom = 8.dp)
                    .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                    .border(1.dp, LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_lumia_audio_hq),
                    contentDescription = "Stereo HQ Audio",
                    tint = LumiaColors.LumiaCyan,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "${uiState.settings.audioBitrateKbps}k",
                    color = LumiaColors.LumiaCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.width(4.dp))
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
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = quality.label,
                            color = when {
                                selected -> Color.Black
                                supported -> Color.White
                                else -> Color.White.copy(alpha = 0.35f)
                            },
                            fontSize = 10.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }
        } else if (uiState.currentMode == CaptureMode.BOKEH || uiState.currentMode == CaptureMode.PORTRAIT) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 4.dp)
                    .background(LumiaColors.MetroGlass, RoundedCornerShape(2.dp))
                    .border(1.dp, LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
                    .padding(horizontal = 12.dp, vertical = 2.dp)
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_lumia_bokeh),
                    contentDescription = "Aperture",
                    tint = LumiaColors.LumiaAmber,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "f/${"%.1f".format(uiState.bokehApertureValue)}",
                    color = LumiaColors.LumiaAmber,
                    fontSize = 12.sp,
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
                        .height(30.dp)
                        .padding(start = 8.dp)
                )
            }
        }

        // Lumia Windows Mobile horizontal mode strip
        Row(
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp)
        ) {
            uiState.availableModes.forEach { mode ->
                val selected = mode == uiState.currentMode
                val label = when (mode) {
                    CaptureMode.FULL_RES_UNCROPPED -> "${uiState.deviceProfile.maxFullResMegapixels}MP MAX"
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
                        fontSize = if (selected) 13.sp else 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Light,
                        letterSpacing = 1.sp
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .width(if (selected) 24.dp else 0.dp)
                            .height(2.dp)
                            .background(if (selected) LumiaColors.LumiaCyan else Color.Transparent)
                    )
                }
            }
        }
    }
}
