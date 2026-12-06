package com.lunacamera.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import com.lunacamera.app.camera.VideoAspectRatio
import com.lunacamera.app.camera.VideoAudioMode
import com.lunacamera.app.color.PhotoColorStyle
import com.lunacamera.app.color.VideoColorStyle
import com.lunacamera.app.ui.theme.PixelColors

@Composable
fun PixelSettingsSheet(
    uiState: CameraUiState,
    onSelectPhotoColor: (PhotoColorStyle) -> Unit,
    onSelectVideoColor: (VideoColorStyle) -> Unit,
    onSelectVideoAspectRatio: (VideoAspectRatio) -> Unit,
    onSelectVideoAudioMode: (VideoAudioMode) -> Unit,
    onSelectAudioBitrate: (Int) -> Unit,
    onToggleHevc: (Boolean) -> Unit,
    onToggleGrid: (Boolean) -> Unit,
    onToggleMirrorFront: (Boolean) -> Unit,
    onToggleStabilization: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    val profile = uiState.deviceProfile
    val topo = uiState.topology
    val settings = uiState.settings

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PixelColors.DeckBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "LUNA CAMERA • PIXEL × CANON",
                        color = PixelColors.PixelBlue,
                        fontSize = 11.sp,
                        letterSpacing = 1.2.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Cài đặt máy ảnh",
                        color = PixelColors.OnSurface,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Normal
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(PixelColors.SurfaceContainerHigh)
                        .clickable { onClose() }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("Xong", color = PixelColors.PixelBlue, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Hardware Profile Diagnostic Card (Material You rounded card)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(PixelColors.SurfaceContainer)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "TỐI ƯU PHẦN CỨNG & THUẬT TOÁN HỢP NHẤT",
                    color = PixelColors.PixelBlue,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(profile.displayName, color = PixelColors.OnSurface, fontSize = 15.5.sp, fontWeight = FontWeight.Medium)
                Text("SoC: ${profile.socName}", color = PixelColors.MutedText, fontSize = 12.sp)
                Text("Cảm biến: ${profile.mainSensorName}", color = PixelColors.MutedText, fontSize = 12.sp)
                Text(
                    text = "Góc siêu rộng (0.5x): ${if (topo?.effectiveHasUltraWide == true) "Có (Đã kích hoạt)" else "Không có phần cứng (Đã ẩn tự động)"}",
                    color = if (topo?.effectiveHasUltraWide == true) PixelColors.PixelBlue else PixelColors.PixelAmber,
                    fontSize = 12.sp
                )
                topo?.let {
                    Text(
                        text = "Độ phân giải MAX HAL: ${it.mainFullResSize.width} × ${it.mainFullResSize.height} • Khẩu độ gốc f/${"%.1f".format(it.widestPhysicalAperture)}",
                        color = PixelColors.MutedText,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Night & Depth: ${if (it.supportsRawSensor) "RAW10/12" else "YUV Direct"} • GPU 3DNR • ${if (it.depthAuxCameraId != null) "GC02M1 Depth HAL (#${it.depthAuxCameraId})" else "Hybrid AI-Depth"}",
                        color = PixelColors.PixelAmber,
                        fontSize = 11.5.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            SectionLabel("BỘ LỌC MÀU ẢNH (7 TÙY CHỌN: GỐC • CANON • SONY)")
            PhotoColorStyle.entries.forEach { style ->
                val rowAccent = when (style) {
                    PhotoColorStyle.SENSOR_NATIVE -> PixelColors.PixelBlue
                    PhotoColorStyle.SONY_CREATIVE_ST,
                    PhotoColorStyle.SONY_CREATIVE_FL,
                    PhotoColorStyle.SONY_S_CINETONE -> PixelColors.PixelAmber
                    else -> PixelColors.CanonRed
                }
                PixelSelectableRow(
                    title = style.label,
                    selected = settings.photoColorStyle == style,
                    accent = rowAccent,
                    onClick = { onSelectPhotoColor(style) }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            SectionLabel("MÀU VIDEO (INSTA360 LUNA ULTRA)")
            VideoColorStyle.entries.forEach { style ->
                PixelSelectableRow(
                    title = style.label,
                    selected = settings.videoColorStyle == style,
                    accent = PixelColors.PixelBlue,
                    onClick = { onSelectVideoColor(style) }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            SectionLabel("TỈ LỆ KHUNG HÌNH VIDEO (LUNA ULTRA)")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                VideoAspectRatio.entries.forEach { ratio ->
                    val sel = settings.videoAspectRatio == ratio
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (sel) PixelColors.PixelBlue else PixelColors.SurfaceContainer)
                            .clickable { onSelectVideoAspectRatio(ratio) }
                            .padding(vertical = 11.dp)
                    ) {
                        Text(
                            text = ratio.label,
                            color = if (sel) Color(0xFF062E6F) else PixelColors.OnSurface,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            SectionLabel("CHẾ ĐỘ THU ÂM (LUNA ULTRA AUDIO)")
            VideoAudioMode.entries.forEach { audioMode ->
                PixelSelectableRow(
                    title = audioMode.label,
                    selected = settings.videoAudioMode == audioMode,
                    accent = PixelColors.PixelBlue,
                    onClick = { onSelectVideoAudioMode(audioMode) }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            SectionLabel("CHẤT LƯỢNG GHI ÂM STEREO 48KHZ")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(192, 256, 320).forEach { kbps ->
                    val sel = settings.audioBitrateKbps == kbps
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (sel) PixelColors.PixelBlue else PixelColors.SurfaceContainer)
                            .clickable { onSelectAudioBitrate(kbps) }
                            .padding(vertical = 11.dp)
                    ) {
                        Text(
                            text = "$kbps kbps",
                            color = if (sel) Color(0xFF062E6F) else PixelColors.OnSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
            HorizontalDivider(color = PixelColors.OutlineSubtle)
            Spacer(modifier = Modifier.height(8.dp))

            PixelSwitchRow("Mã hóa video HEVC (H.265)", settings.preferHevcVideo, onToggleHevc)
            PixelSwitchRow("Chống rung phần cứng (OIS + EIS)", settings.enableStabilization, onToggleStabilization)
            PixelSwitchRow("Lưới bố cục 3×3", settings.showGridLines, onToggleGrid)
            PixelSwitchRow("Lật gương ảnh camera trước", settings.mirrorFrontPhoto, onToggleMirrorFront)

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        color = PixelColors.MutedText,
        fontSize = 11.sp,
        letterSpacing = 0.8.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun PixelSelectableRow(
    title: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) accent.copy(alpha = 0.18f) else PixelColors.SurfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp)
    ) {
        Text(
            text = title,
            color = PixelColors.OnSurface,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
        if (selected) {
            Text(text = "Đang dùng", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PixelSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
    ) {
        Text(text = label, color = PixelColors.OnSurface, fontSize = 14.sp)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF062E6F),
                checkedTrackColor = PixelColors.PixelBlue,
                uncheckedThumbColor = PixelColors.MutedText,
                uncheckedTrackColor = PixelColors.SurfaceContainerHigh
            )
        )
    }
}
