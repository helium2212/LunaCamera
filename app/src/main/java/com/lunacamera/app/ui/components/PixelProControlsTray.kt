package com.lunacamera.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import com.lunacamera.app.camera.ProControlTab
import com.lunacamera.app.camera.WhiteBalanceOption
import com.lunacamera.app.ui.theme.PixelColors
import kotlin.math.roundToInt

private val PRO_ISO_STEPS = listOf<Int?>(null, 50, 100, 200, 400, 800, 1600, 3200)
private val PRO_SHUTTER_STEPS_NS = listOf<Long?>(
    null,
    250_000L,
    500_000L,
    1_000_000L,
    2_000_000L,
    4_000_000L,
    8_000_000L,
    16_666_666L,
    33_333_333L,
    66_666_666L,
    125_000_000L,
    250_000_000L,
    500_000_000L,
    1_000_000_000L,
    2_000_000_000L
)

@Composable
fun PixelProControlsTray(
    uiState: CameraUiState,
    onSelectTab: (ProControlTab) -> Unit,
    onSetIso: (Int?) -> Unit,
    onSetShutter: (Long?) -> Unit,
    onSetFocus: (Float?) -> Unit,
    onSetWb: (WhiteBalanceOption) -> Unit,
    onSetEv: (Int) -> Unit,
    onResetAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = uiState.showProTray,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier
    ) {
        val m = uiState.manualControls
        val active = uiState.activeProTab

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(PixelColors.PillGlassHeavy)
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            // Active parameter slider / step strip
            when (active) {
                ProControlTab.ISO -> {
                    val idx = PRO_ISO_STEPS.indexOf(m.isoValue).takeIf { it >= 0 } ?: 0
                    ProSliderHeader("ISO", m.isoValue?.toString() ?: "Tự động")
                    Slider(
                        value = idx.toFloat(),
                        onValueChange = { v ->
                            val chosen = PRO_ISO_STEPS[v.roundToInt().coerceIn(0, PRO_ISO_STEPS.lastIndex)]
                            val range = uiState.topology?.isoRange
                            val clamped = if (chosen != null && range != null) chosen.coerceIn(range.lower, range.upper) else chosen
                            onSetIso(clamped)
                        },
                        valueRange = 0f..PRO_ISO_STEPS.lastIndex.toFloat(),
                        steps = PRO_ISO_STEPS.size - 2,
                        colors = pixelSliderColors(),
                        modifier = Modifier.height(28.dp)
                    )
                }

                ProControlTab.SHUTTER -> {
                    val idx = PRO_SHUTTER_STEPS_NS.indexOf(m.shutterSpeedNs).takeIf { it >= 0 } ?: 0
                    ProSliderHeader("Tốc độ màn trập", formatShutterLabel(m.shutterSpeedNs))
                    Slider(
                        value = idx.toFloat(),
                        onValueChange = { v ->
                            onSetShutter(PRO_SHUTTER_STEPS_NS[v.roundToInt().coerceIn(0, PRO_SHUTTER_STEPS_NS.lastIndex)])
                        },
                        valueRange = 0f..PRO_SHUTTER_STEPS_NS.lastIndex.toFloat(),
                        steps = PRO_SHUTTER_STEPS_NS.size - 2,
                        colors = pixelSliderColors(),
                        modifier = Modifier.height(28.dp)
                    )
                }

                ProControlTab.FOCUS -> {
                    val fVal = m.focusNormalized?.let { 0.05f + it * 0.95f } ?: 0f
                    val label = m.focusNormalized?.let { if (it < 0.06f) "Vô cực (∞)" else "${(it * 100).toInt()}%" } ?: "Tự động (AF)"
                    ProSliderHeader("Lấy nét thủ công", label)
                    Slider(
                        value = fVal,
                        onValueChange = { v ->
                            if (v < 0.04f) onSetFocus(null) else onSetFocus(((v - 0.05f) / 0.95f).coerceIn(0f, 1f))
                        },
                        valueRange = 0f..1f,
                        colors = pixelSliderColors(),
                        modifier = Modifier.height(28.dp)
                    )
                }

                ProControlTab.EV -> {
                    val evStep = uiState.topology?.evStep ?: 0.25f
                    val evFloat = m.evCompensationSteps * evStep
                    ProSliderHeader("Bù sáng (EV)", if (m.evCompensationSteps == 0) "0.0 EV" else "%+.1f EV".format(evFloat))
                    Slider(
                        value = m.evCompensationSteps.toFloat().coerceIn(-8f, 8f),
                        onValueChange = { onSetEv(it.roundToInt()) },
                        valueRange = -8f..8f,
                        colors = pixelSliderColors(),
                        modifier = Modifier.height(28.dp)
                    )
                }

                ProControlTab.WB -> {
                    ProSliderHeader("Cân bằng trắng", m.whiteBalance.label)
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        WhiteBalanceOption.entries.forEach { opt ->
                            val sel = m.whiteBalance == opt
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (sel) PixelColors.PixelBlue else PixelColors.SurfaceContainerHigh)
                                    .clickable { onSetWb(opt) }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = opt.label,
                                    color = if (sel) Color(0xFF062E6F) else PixelColors.OnSurface,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Pixel Pro Tabs Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProControlTab.entries.forEach { tab ->
                    val isSel = tab == active
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isSel) PixelColors.PixelBlueContainer else Color.Transparent)
                            .clickable { onSelectTab(tab) }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = tab.shortCode,
                            color = if (isSel) PixelColors.PixelBlue else PixelColors.MutedText,
                            fontSize = 11.sp,
                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(PixelColors.SurfaceContainerHigh)
                        .clickable { onResetAll() }
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = "AUTO",
                        color = PixelColors.PixelAmber,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ProSliderHeader(title: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, color = PixelColors.MutedText, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(text = value, color = PixelColors.PixelBlue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun pixelSliderColors() = SliderDefaults.colors(
    thumbColor = PixelColors.PixelBlue,
    activeTrackColor = PixelColors.PixelBlue,
    inactiveTrackColor = Color.White.copy(alpha = 0.22f)
)

private fun formatShutterLabel(ns: Long?): String {
    if (ns == null) return "Tự động"
    val sec = ns / 1_000_000_000.0
    return if (sec >= 0.8) "${"%.1f".format(sec)}s" else "1/${(1.0 / sec).toInt().coerceAtLeast(1)}s"
}
