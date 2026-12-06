package com.lunacamera.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.R
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.camera.FlashMode
import com.lunacamera.app.camera.HdrMode
import com.lunacamera.app.camera.LumiaDialType
import com.lunacamera.app.camera.WhiteBalanceOption
import com.lunacamera.app.ui.theme.LumiaColors

@Composable
fun LumiaTopControlBar(
    uiState: CameraUiState,
    onCycleFlash: () -> Unit,
    onCycleHdr: () -> Unit,
    onSelectDial: (LumiaDialType) -> Unit,
    modifier: Modifier = Modifier
) {
    val manual = uiState.manualControls
    val evStep = uiState.topology?.evStep ?: 0.25f

    val targetIconAngle = when (uiState.deviceOrientationDeg) {
        90 -> -90f
        270 -> 90f
        180 -> 180f
        else -> 0f
    }
    val iconRotation by animateFloatAsState(
        targetValue = targetIconAngle,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "TopBarIconRotation"
    )

    val flashIcon = when (manual.flashMode) {
        FlashMode.AUTO -> R.drawable.ic_lumia_flash_auto
        FlashMode.ON -> R.drawable.ic_lumia_flash_on
        FlashMode.OFF -> R.drawable.ic_lumia_flash_off
    }

    val wbValue = when (manual.whiteBalance) {
        WhiteBalanceOption.AUTO -> "A"
        WhiteBalanceOption.CLOUDY -> "6500K"
        WhiteBalanceOption.DAYLIGHT -> "5500K"
        WhiteBalanceOption.FLUORESCENT -> "4200K"
        WhiteBalanceOption.TUNGSTEN -> "3000K"
    }

    val mfValue = manual.focusNormalized?.let {
        if (it < 0.08f) "∞" else "${(it * 100).toInt()}%"
    } ?: "AF"

    val isoValue = manual.isoValue?.toString() ?: "A"
    val shutterValue = formatShutterShort(manual.shutterSpeedNs)
    val evFloat = manual.evCompensationSteps * evStep
    val evValue = if (manual.evCompensationSteps == 0) "0.0" else "%+.1f".format(evFloat)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(LumiaColors.MetroGlass)
            .statusBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LumiaDialBadgeButton(
                iconRes = flashIcon,
                valueLabel = manual.flashMode.label,
                isActive = manual.flashMode == FlashMode.ON,
                isSelected = false,
                iconRotation = iconRotation,
                onClick = onCycleFlash
            )

            LumiaDialBadgeButton(
                iconRes = R.drawable.ic_lumia_hdr,
                valueLabel = manual.hdrMode.label,
                isActive = manual.hdrMode == HdrMode.ON,
                isSelected = false,
                iconRotation = iconRotation,
                onClick = onCycleHdr
            )

            LumiaDialBadgeButton(
                iconRes = R.drawable.ic_lumia_wb,
                valueLabel = wbValue,
                isActive = manual.whiteBalance != WhiteBalanceOption.AUTO,
                isSelected = uiState.activeDial == LumiaDialType.WB || uiState.allDialsExpanded,
                iconRotation = iconRotation,
                onClick = { onSelectDial(LumiaDialType.WB) }
            )

            LumiaDialBadgeButton(
                iconRes = R.drawable.ic_lumia_focus,
                valueLabel = mfValue,
                isActive = manual.focusNormalized != null,
                isSelected = uiState.activeDial == LumiaDialType.FOCUS || uiState.allDialsExpanded,
                iconRotation = iconRotation,
                onClick = { onSelectDial(LumiaDialType.FOCUS) }
            )

            LumiaDialBadgeButton(
                iconRes = R.drawable.ic_lumia_iso,
                valueLabel = isoValue,
                isActive = manual.isoValue != null,
                isSelected = uiState.activeDial == LumiaDialType.ISO || uiState.allDialsExpanded,
                iconRotation = iconRotation,
                onClick = { onSelectDial(LumiaDialType.ISO) }
            )

            LumiaDialBadgeButton(
                iconRes = R.drawable.ic_lumia_shutter_speed,
                valueLabel = shutterValue,
                isActive = manual.shutterSpeedNs != null,
                isSelected = uiState.activeDial == LumiaDialType.SHUTTER || uiState.allDialsExpanded,
                iconRotation = iconRotation,
                onClick = { onSelectDial(LumiaDialType.SHUTTER) }
            )

            LumiaDialBadgeButton(
                iconRes = R.drawable.ic_lumia_ev,
                valueLabel = evValue,
                isActive = manual.evCompensationSteps != 0,
                isSelected = uiState.activeDial == LumiaDialType.EV || uiState.allDialsExpanded,
                iconRotation = iconRotation,
                onClick = { onSelectDial(LumiaDialType.EV) }
            )
        }
    }
}

@Composable
private fun LumiaDialBadgeButton(
    @DrawableRes iconRes: Int,
    valueLabel: String,
    isActive: Boolean,
    isSelected: Boolean,
    iconRotation: Float,
    onClick: () -> Unit
) {
    val ringColor = when {
        isSelected -> LumiaColors.LumiaCyan
        isActive -> LumiaColors.LumiaAmber
        else -> LumiaColors.SubtleStroke
    }
    val textColor = when {
        isSelected -> LumiaColors.LumiaCyan
        isActive -> LumiaColors.LumiaAmber
        else -> LumiaColors.LeicaWhite
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 2.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(if (isSelected) LumiaColors.LumiaCyan.copy(alpha = 0.22f) else Color.Transparent)
                .border(1.4.dp, ringColor, CircleShape)
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = valueLabel,
                tint = if (isSelected) LumiaColors.LumiaCyan else if (isActive) LumiaColors.LumiaAmber else Color.White,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(iconRotation)
            )
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = valueLabel,
            color = textColor,
            fontSize = 9.5.sp,
            fontWeight = if (isActive || isSelected) FontWeight.SemiBold else FontWeight.Light,
            maxLines = 1,
            overflow = TextOverflow.Clip
        )
    }
}

fun formatShutterShort(ns: Long?): String {
    if (ns == null) return "A"
    val sec = ns / 1_000_000_000.0
    return if (sec >= 0.8) {
        "${"%.1f".format(sec)}s"
    } else {
        val denom = (1.0 / sec).toInt().coerceAtLeast(1)
        "1/$denom"
    }
}
