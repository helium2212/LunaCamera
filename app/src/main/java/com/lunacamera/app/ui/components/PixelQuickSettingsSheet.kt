package com.lunacamera.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.camera.CaptureMode
import com.lunacamera.app.camera.FlashMode
import com.lunacamera.app.camera.HdrMode
import com.lunacamera.app.camera.VideoAspectRatio
import com.lunacamera.app.camera.VideoQuality
import com.lunacamera.app.color.PhotoColorStyle
import com.lunacamera.app.color.VideoColorStyle
import com.lunacamera.app.ui.theme.PixelColors

@Composable
fun PixelQuickSettingsSheet(
    uiState: CameraUiState,
    onSetFlash: (FlashMode) -> Unit,
    onSetHdr: (HdrMode) -> Unit,
    onSelectPhotoColor: (PhotoColorStyle) -> Unit,
    onSelectVideoColor: (VideoColorStyle) -> Unit,
    onSelectVideoQuality: (VideoQuality) -> Unit,
    onSelectVideoAspectRatio: (VideoAspectRatio) -> Unit,
    onToggleGrid: (Boolean) -> Unit,
    onOpenFullSettings: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isVideo = uiState.currentMode == CaptureMode.VIDEO

    AnimatedVisibility(
        visible = uiState.showQuickSettings,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(PixelColors.SurfaceContainer)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Drag handle pill
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Color.White.copy(alpha = 0.28f))
                    .clickable { onDismiss() }
            )

            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isVideo) "Cài đặt nhanh Video" else "Cài đặt nhanh Ảnh",
                    color = PixelColors.OnSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Cài đặt khác ↗",
                    color = PixelColors.PixelBlue,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(PixelColors.PixelBlueContainer.copy(alpha = 0.45f))
                        .clickable { onOpenFullSettings() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            // Flash Row
            QuickSettingRow("Đèn Flash") {
                FlashMode.entries.forEach { mode ->
                    QuickChip(
                        label = mode.label,
                        selected = uiState.manualControls.flashMode == mode,
                        onClick = { onSetFlash(mode) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (!isVideo) {
                // Pixel HDR+ Mode Row
                QuickSettingRow("Thuật toán Pixel HDR+") {
                    HdrMode.entries.forEach { mode ->
                        QuickChip(
                            label = when (mode) {
                                HdrMode.AUTO -> "Tự động"
                                HdrMode.ON -> "HDR+ Nâng cao"
                                HdrMode.OFF -> "Tắt"
                            },
                            selected = uiState.manualControls.hdrMode == mode,
                            onClick = { onSetHdr(mode) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 7 Photo Color Filters: Off (Native) + 3 Canon + 3 Sony Alpha
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Bộ lọc màu ảnh (Gốc • Canon • Sony)", color = PixelColors.MutedText, fontSize = 11.5.sp)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        PhotoColorStyle.entries.forEach { style ->
                            val chipAccent = when (style) {
                                PhotoColorStyle.SENSOR_NATIVE -> PixelColors.PixelBlue
                                PhotoColorStyle.SONY_CREATIVE_ST,
                                PhotoColorStyle.SONY_CREATIVE_FL,
                                PhotoColorStyle.SONY_S_CINETONE -> PixelColors.PixelAmber
                                else -> PixelColors.CanonRed
                            }
                            QuickChip(
                                label = style.badge,
                                selected = uiState.settings.photoColorStyle == style,
                                accent = chipAccent,
                                onClick = { onSelectPhotoColor(style) }
                            )
                        }
                    }
                }
            } else {
                // Video Resolution & FPS
                QuickSettingRow("Độ phân giải & FPS") {
                    VideoQuality.entries.forEach { q ->
                        val supported = uiState.supportedVideoQualities.contains(q)
                        QuickChip(
                            label = q.label,
                            selected = uiState.videoQuality == q,
                            enabled = supported && !uiState.isRecording,
                            onClick = { onSelectVideoQuality(q) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Insta360 Luna Ultra Video Colors
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Màu video Insta360 Luna Ultra", color = PixelColors.MutedText, fontSize = 11.5.sp)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        VideoColorStyle.entries.forEach { style ->
                            QuickChip(
                                label = style.badge,
                                selected = uiState.settings.videoColorStyle == style,
                                onClick = { onSelectVideoColor(style) }
                            )
                        }
                    }
                }

                // Video Aspect Ratio
                QuickSettingRow("Tỉ lệ khung hình") {
                    VideoAspectRatio.entries.forEach { ratio ->
                        QuickChip(
                            label = ratio.label,
                            selected = uiState.settings.videoAspectRatio == ratio,
                            onClick = { onSelectVideoAspectRatio(ratio) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Grid quick toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Lưới bố cục 3×3", color = PixelColors.MutedText, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickChip(
                        label = "Bật",
                        selected = uiState.settings.showGridLines,
                        onClick = { onToggleGrid(true) }
                    )
                    QuickChip(
                        label = "Tắt",
                        selected = !uiState.settings.showGridLines,
                        onClick = { onToggleGrid(false) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))
        }
    }
}

@Composable
private fun QuickSettingRow(
    label: String,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(text = label, color = PixelColors.MutedText, fontSize = 11.5.sp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content
        )
    }
}

@Composable
private fun QuickChip(
    label: String,
    selected: Boolean,
    enabled: Boolean = true,
    accent: Color = PixelColors.PixelBlue,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(
                when {
                    selected -> accent
                    enabled -> PixelColors.SurfaceContainerHigh
                    else -> PixelColors.SurfaceContainerHigh.copy(alpha = 0.35f)
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = when {
                selected && accent == PixelColors.PixelBlue -> Color(0xFF062E6F)
                selected -> Color.White
                enabled -> PixelColors.OnSurface
                else -> PixelColors.MutedText.copy(alpha = 0.45f)
            },
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}
