package com.lunacamera.app.ui.components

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.color.PhotoColorStyle
import com.lunacamera.app.color.VideoColorStyle
import com.lunacamera.app.ui.theme.LumiaColors

@Composable
fun LumiaSettingsSheet(
    uiState: CameraUiState,
    onSelectPhotoColor: (PhotoColorStyle) -> Unit,
    onSelectVideoColor: (VideoColorStyle) -> Unit,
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
            .background(LumiaColors.PureBlack.copy(alpha = 0.94f))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "LUNA CAMERA",
                        color = LumiaColors.LumiaCyan,
                        fontSize = 11.sp,
                        letterSpacing = 2.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "cài đặt & phần cứng",
                        color = Color.White,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraLight
                    )
                }
                Text(
                    text = "ĐÓNG",
                    color = LumiaColors.LumiaCyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .border(1.dp, LumiaColors.LumiaCyan, RoundedCornerShape(2.dp))
                        .clickable { onClose() }
                        .padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Hardware Profile Diagnostic Box
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LumiaColors.MetroSurface, RoundedCornerShape(2.dp))
                    .border(1.dp, LumiaColors.LumiaCyan.copy(alpha = 0.55f), RoundedCornerShape(2.dp))
                    .padding(14.dp)
            ) {
                Text(
                    text = "TỐI ƯU PHẦN CỨNG ĐANG KÍCH HOẠT",
                    color = LumiaColors.LumiaCyan,
                    fontSize = 10.sp,
                    letterSpacing = 1.2.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(text = profile.displayName, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Text(text = "SoC: ${profile.socName}", color = LumiaColors.MutedText, fontSize = 12.sp)
                Text(text = "Cảm biến: ${profile.mainSensorName}", color = LumiaColors.MutedText, fontSize = 12.sp)
                Text(
                    text = "Góc siêu rộng (0.5x): ${if (topo?.effectiveHasUltraWide == true) "Có (Đã kích hoạt)" else "Không có phần cứng (Đã ẩn tự động)"}",
                    color = if (topo?.effectiveHasUltraWide == true) LumiaColors.LumiaCyan else LumiaColors.LumiaAmber,
                    fontSize = 12.sp
                )
                topo?.let {
                    Text(
                        text = "Độ phân giải MAX không crop: ${it.mainFullResSize.width} × ${it.mainFullResSize.height}",
                        color = LumiaColors.MutedText,
                        fontSize = 12.sp
                    )
                    Text(
                        text = "Ảnh thường 12MP: ${it.mainStandard12MpSize.width} × ${it.mainStandard12MpSize.height}",
                        color = LumiaColors.MutedText,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // Canon Photo Color Science Selector
            SectionTitle("MÀU ẢNH CHỤP (CANON COLOR SCIENCE)")
            PhotoColorStyle.entries.forEach { style ->
                MetroSelectableRow(
                    title = style.label,
                    selected = settings.photoColorStyle == style,
                    accent = LumiaColors.CanonRed,
                    onClick = { onSelectPhotoColor(style) }
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Insta360 Luna Ultra Video Color Science Selector
            SectionTitle("MÀU VIDEO (INSTA360 LUNA ULTRA)")
            VideoColorStyle.entries.forEach { style ->
                MetroSelectableRow(
                    title = style.label,
                    selected = settings.videoColorStyle == style,
                    accent = LumiaColors.LumiaCyan,
                    onClick = { onSelectVideoColor(style) }
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // High-Quality Audio Bitrate Selector
            SectionTitle("CHẤT LƯỢNG GHI ÂM STEREO 48KHZ")
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf(192, 256, 320).forEach { kbps ->
                    val selected = settings.audioBitrateKbps == kbps
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .background(if (selected) LumiaColors.LumiaCyan else Color.Transparent, RoundedCornerShape(2.dp))
                            .border(1.dp, if (selected) LumiaColors.LumiaCyan else LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
                            .clickable { onSelectAudioBitrate(kbps) }
                            .padding(vertical = 10.dp)
                    ) {
                        Text(
                            text = "$kbps kbps",
                            color = if (selected) Color.Black else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider(color = LumiaColors.SubtleStroke)
            Spacer(modifier = Modifier.height(10.dp))

            MetroSwitchRow("Mã hóa video HEVC (H.265)", settings.preferHevcVideo, onToggleHevc)
            MetroSwitchRow("Chống rung phần cứng (OIS + EIS)", settings.enableStabilization, onToggleStabilization)
            MetroSwitchRow("Lưới bố cục Lumia 3×3", settings.showGridLines, onToggleGrid)
            MetroSwitchRow("Lật gương ảnh camera trước", settings.mirrorFrontPhoto, onToggleMirrorFront)

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        color = LumiaColors.MutedText,
        fontSize = 11.sp,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 8.dp)
    )
}

@Composable
private fun MetroSelectableRow(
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
            .background(if (selected) accent.copy(alpha = 0.16f) else LumiaColors.MetroSurface, RoundedCornerShape(2.dp))
            .border(1.dp, if (selected) accent else LumiaColors.SubtleStroke, RoundedCornerShape(2.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(
            text = title,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Light
        )
        if (selected) {
            Text(text = "ĐANG DÙNG", color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun MetroSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Text(text = label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Light)
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = LumiaColors.LumiaCyan,
                uncheckedThumbColor = LumiaColors.MutedText,
                uncheckedTrackColor = LumiaColors.MetroSurface
            )
        )
    }
}
