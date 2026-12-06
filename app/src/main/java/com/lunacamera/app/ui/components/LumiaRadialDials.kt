package com.lunacamera.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lunacamera.app.camera.CameraUiState
import com.lunacamera.app.camera.LumiaDialType
import com.lunacamera.app.camera.WhiteBalanceOption
import com.lunacamera.app.ui.theme.LumiaColors
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private val ISO_STEPS = listOf<Int?>(null, 50, 100, 200, 400, 800, 1600, 3200)
private val SHUTTER_STEPS_NS = listOf<Long?>(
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
    2_000_000_000L,
    4_000_000_000L
)
private val FOCUS_STEPS = listOf<Float?>(null, 0.0f, 0.15f, 0.30f, 0.45f, 0.60f, 0.75f, 0.90f, 1.0f)
private val EV_STEPS = listOf(-8, -6, -4, -2, 0, 2, 4, 6, 8)
private val WB_STEPS = WhiteBalanceOption.entries

@Composable
fun LumiaRadialDialsOverlay(
    uiState: CameraUiState,
    onSetWb: (WhiteBalanceOption) -> Unit,
    onSetFocus: (Float?) -> Unit,
    onSetIso: (Int?) -> Unit,
    onSetShutter: (Long?) -> Unit,
    onSetEv: (Int) -> Unit,
    onResetAll: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val visible = uiState.activeDial != null || uiState.allDialsExpanded
    val haptics = LocalHapticFeedback.current
    val latestUiState by rememberUpdatedState(uiState)

    var focusedConcentricDial by remember(uiState.activeDial, uiState.allDialsExpanded) {
        mutableStateOf(uiState.activeDial ?: LumiaDialType.ISO)
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + scaleIn(
            initialScale = 0.94f,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
        ),
        exit = fadeOut() + scaleOut(targetScale = 0.95f),
        modifier = modifier
    ) {
        val dialsToShow = remember(uiState.allDialsExpanded, uiState.activeDial) {
            if (uiState.allDialsExpanded) {
                listOf(
                    LumiaDialType.EV,
                    LumiaDialType.SHUTTER,
                    LumiaDialType.ISO,
                    LumiaDialType.FOCUS,
                    LumiaDialType.WB
                )
            } else {
                listOfNotNull(uiState.activeDial)
            }
        }

        val activeForReadout = if (uiState.allDialsExpanded) {
            focusedConcentricDial
        } else {
            uiState.activeDial ?: LumiaDialType.ISO
        }

        Box(modifier = Modifier.fillMaxSize()) {
            // Sweeping Lumia Radial Arcs anchored cleanly ABOVE the shutter bar (zero overlap!)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(dialsToShow) {
                        var activeDragDial: LumiaDialType? = null
                        var lastStepIndex = -1

                        val updateFromTouch = { pos: Offset, isStart: Boolean ->
                            val cx = size.width * 0.5f
                            // Anchor center right below the shutter button so arcs sit cleanly in the open middle-lower canvas
                            val cy = size.height * 0.89f
                            val dx = pos.x - cx
                            val dy = pos.y - cy
                            val dist = hypot(dx, dy)
                            val angleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()

                            val clampedDeg = angleDeg.coerceIn(-158f, -22f)
                            val norm = ((clampedDeg + 158f) / 136f).coerceIn(0f, 1f)

                            val baseRadius = size.width * 0.28f
                            val stepRadius = size.width * 0.095f

                            val chosenDial = if (dialsToShow.size == 1) {
                                dialsToShow.first()
                            } else if (isStart || activeDragDial == null) {
                                val idx = ((dist - baseRadius) / stepRadius).roundToInt()
                                    .coerceIn(0, dialsToShow.lastIndex)
                                dialsToShow[idx].also {
                                    activeDragDial = it
                                    focusedConcentricDial = it
                                }
                            } else {
                                activeDragDial!!
                            }

                            val newIdx = applyNormalizedToDial(
                                dial = chosenDial,
                                norm = norm,
                                uiState = latestUiState,
                                onSetWb = onSetWb,
                                onSetFocus = onSetFocus,
                                onSetIso = onSetIso,
                                onSetShutter = onSetShutter,
                                onSetEv = onSetEv
                            )
                            if (newIdx != lastStepIndex) {
                                lastStepIndex = newIdx
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        }

                        detectDragGestures(
                            onDragStart = { offset ->
                                lastStepIndex = -1
                                updateFromTouch(offset, true)
                            },
                            onDragEnd = { activeDragDial = null },
                            onDragCancel = { activeDragDial = null },
                            onDrag = { change, _ ->
                                change.consume()
                                updateFromTouch(change.position, false)
                            }
                        )
                    }
                    .pointerInput(dialsToShow) {
                        detectTapGestures { pos ->
                            val cx = size.width * 0.5f
                            val cy = size.height * 0.89f
                            val dist = hypot(pos.x - cx, pos.y - cy)
                            val maxArcR = size.width * 0.28f + dialsToShow.size * size.width * 0.10f
                            if (dist > maxArcR + 54f) {
                                onDismiss()
                            }
                        }
                    }
            ) {
                val cx = size.width * 0.5f
                val cy = size.height * 0.89f
                val baseRadius = size.width * 0.28f
                val ringGap = size.width * 0.095f

                dialsToShow.forEachIndexed { index, dial ->
                    val radius = if (dialsToShow.size == 1) {
                        size.width * 0.44f
                    } else {
                        baseRadius + index * ringGap
                    }
                    val isFocusedRing = (dial == activeForReadout)
                    val normValue = currentNormalizedForDial(dial, uiState)
                    val tickCount = tickCountForDial(dial)

                    drawArc(
                        color = LumiaColors.MetroGlass.copy(alpha = if (isFocusedRing) 0.78f else 0.48f),
                        startAngle = 202f,
                        sweepAngle = 136f,
                        useCenter = false,
                        topLeft = Offset(cx - radius, cy - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = if (dialsToShow.size == 1) 42.dp.toPx() else 28.dp.toPx(), cap = StrokeCap.Butt)
                    )

                    drawArc(
                        color = if (isFocusedRing) LumiaColors.LumiaCyan.copy(alpha = 0.90f) else LumiaColors.SubtleStroke,
                        startAngle = 202f,
                        sweepAngle = 136f,
                        useCenter = false,
                        topLeft = Offset(cx - radius, cy - radius),
                        size = Size(radius * 2f, radius * 2f),
                        style = Stroke(width = 1.4.dp.toPx())
                    )

                    for (t in 0 until tickCount) {
                        val frac = t.toFloat() / (tickCount - 1).coerceAtLeast(1)
                        val deg = 202f + frac * 136f
                        val rad = deg * PI / 180.0
                        val tickLen = if (t == 0 || t == tickCount - 1 || t == tickCount / 2) 9.dp.toPx() else 5.5.dp.toPx()
                        val innerR = radius - tickLen
                        val outerR = radius + tickLen * 0.35f
                        drawLine(
                            color = if (t == 0) LumiaColors.LumiaAmber else Color.White.copy(alpha = 0.78f),
                            start = Offset(cx + (innerR * cos(rad)).toFloat(), cy + (innerR * sin(rad)).toFloat()),
                            end = Offset(cx + (outerR * cos(rad)).toFloat(), cy + (outerR * sin(rad)).toFloat()),
                            strokeWidth = if (t == 0) 2.dp.toPx() else 1.2.dp.toPx()
                        )
                    }

                    val selDeg = 202f + normValue * 136f
                    val selRad = selDeg * PI / 180.0
                    val thumbCenter = Offset(
                        cx + (radius * cos(selRad)).toFloat(),
                        cy + (radius * sin(selRad)).toFloat()
                    )
                    drawCircle(
                        color = LumiaColors.PureBlack,
                        radius = if (isFocusedRing) 10.5.dp.toPx() else 7.5.dp.toPx(),
                        center = thumbCenter
                    )
                    drawCircle(
                        color = if (isFocusedRing) LumiaColors.LumiaCyan else Color.White,
                        radius = if (isFocusedRing) 10.5.dp.toPx() else 7.5.dp.toPx(),
                        center = thumbCenter,
                        style = Stroke(width = 2.3.dp.toPx())
                    )
                    drawCircle(
                        color = if (isFocusedRing) LumiaColors.LumiaCyan else Color.White,
                        radius = 3.2.dp.toPx(),
                        center = thumbCenter
                    )
                }
            }

            // Crisp Metro Readout HUD positioned cleanly BELOW the top bar (zero collision with Color Badge!)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 74.dp)
                    .background(LumiaColors.MetroGlassHeavy, RoundedCornerShape(2.dp))
                    .border(1.dp, LumiaColors.LumiaCyan.copy(alpha = 0.85f), RoundedCornerShape(2.dp))
                    .padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Text(
                    text = activeForReadout.fullName.uppercase(),
                    color = LumiaColors.LumiaCyan,
                    fontSize = 10.sp,
                    letterSpacing = 1.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = currentLabelForDial(activeForReadout, uiState),
                    color = Color.White,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.Light
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.padding(top = 5.dp)
                ) {
                    Text(
                        text = "ĐẶT LẠI AUTO",
                        color = LumiaColors.LumiaAmber,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onResetAll() }
                    )
                    Text(
                        text = "ĐÓNG",
                        color = LumiaColors.MutedText,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.clickable { onDismiss() }
                    )
                }
            }
        }
    }
}

private fun tickCountForDial(dial: LumiaDialType): Int = when (dial) {
    LumiaDialType.WB -> WB_STEPS.size
    LumiaDialType.FOCUS -> FOCUS_STEPS.size
    LumiaDialType.ISO -> ISO_STEPS.size
    LumiaDialType.SHUTTER -> SHUTTER_STEPS_NS.size
    LumiaDialType.EV -> EV_STEPS.size
}

private fun currentNormalizedForDial(dial: LumiaDialType, uiState: CameraUiState): Float {
    val m = uiState.manualControls
    return when (dial) {
        LumiaDialType.WB -> WB_STEPS.indexOf(m.whiteBalance).coerceAtLeast(0).toFloat() / WB_STEPS.lastIndex
        LumiaDialType.FOCUS -> {
            val f = m.focusNormalized
            if (f == null) 0f else (0.125f + f * 0.875f).coerceIn(0f, 1f)
        }
        LumiaDialType.ISO -> {
            val idx = ISO_STEPS.indexOf(m.isoValue).takeIf { it >= 0 } ?: 0
            idx.toFloat() / ISO_STEPS.lastIndex
        }
        LumiaDialType.SHUTTER -> {
            val idx = SHUTTER_STEPS_NS.indexOf(m.shutterSpeedNs).takeIf { it >= 0 } ?: 0
            idx.toFloat() / SHUTTER_STEPS_NS.lastIndex
        }
        LumiaDialType.EV -> {
            val idx = EV_STEPS.indexOfFirst { it >= m.evCompensationSteps }.takeIf { it >= 0 } ?: (EV_STEPS.size / 2)
            idx.toFloat() / EV_STEPS.lastIndex
        }
    }
}

private fun applyNormalizedToDial(
    dial: LumiaDialType,
    norm: Float,
    uiState: CameraUiState,
    onSetWb: (WhiteBalanceOption) -> Unit,
    onSetFocus: (Float?) -> Unit,
    onSetIso: (Int?) -> Unit,
    onSetShutter: (Long?) -> Unit,
    onSetEv: (Int) -> Unit
): Int {
    return when (dial) {
        LumiaDialType.WB -> {
            val idx = (norm * WB_STEPS.lastIndex).roundToInt().coerceIn(0, WB_STEPS.lastIndex)
            onSetWb(WB_STEPS[idx])
            idx
        }
        LumiaDialType.FOCUS -> {
            val idx = (norm * FOCUS_STEPS.lastIndex).roundToInt().coerceIn(0, FOCUS_STEPS.lastIndex)
            onSetFocus(FOCUS_STEPS[idx])
            idx
        }
        LumiaDialType.ISO -> {
            val idx = (norm * ISO_STEPS.lastIndex).roundToInt().coerceIn(0, ISO_STEPS.lastIndex)
            val chosen = ISO_STEPS[idx]
            val range = uiState.topology?.isoRange
            val clamped = if (chosen != null && range != null) chosen.coerceIn(range.lower, range.upper) else chosen
            onSetIso(clamped)
            idx
        }
        LumiaDialType.SHUTTER -> {
            val idx = (norm * SHUTTER_STEPS_NS.lastIndex).roundToInt().coerceIn(0, SHUTTER_STEPS_NS.lastIndex)
            onSetShutter(SHUTTER_STEPS_NS[idx])
            idx
        }
        LumiaDialType.EV -> {
            val idx = (norm * EV_STEPS.lastIndex).roundToInt().coerceIn(0, EV_STEPS.lastIndex)
            onSetEv(EV_STEPS[idx])
            idx
        }
    }
}

private fun currentLabelForDial(dial: LumiaDialType, uiState: CameraUiState): String {
    val m = uiState.manualControls
    val evStep = uiState.topology?.evStep ?: 0.25f
    return when (dial) {
        LumiaDialType.WB -> m.whiteBalance.label
        LumiaDialType.FOCUS -> m.focusNormalized?.let {
            if (it <= 0.05f) "Vô cực (∞)" else "Thủ công ${(it * 100).toInt()}%"
        } ?: "Tự động (AF)"
        LumiaDialType.ISO -> m.isoValue?.let { "ISO $it" } ?: "ISO Tự động"
        LumiaDialType.SHUTTER -> if (m.shutterSpeedNs == null) "Tốc độ Tự động" else formatShutterShort(m.shutterSpeedNs)
        LumiaDialType.EV -> {
            val v = m.evCompensationSteps * evStep
            if (m.evCompensationSteps == 0) "0.0 EV" else "%+.1f EV".format(v)
        }
    }
}
