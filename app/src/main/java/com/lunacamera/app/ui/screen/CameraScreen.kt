package com.lunacamera.app.ui.screen

import android.content.Intent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.lunacamera.app.R
import com.lunacamera.app.camera.CameraViewModel
import com.lunacamera.app.camera.CaptureMode
import com.lunacamera.app.ui.components.LumiaModeControlsPanel
import com.lunacamera.app.ui.components.LumiaRadialDialsOverlay
import com.lunacamera.app.ui.components.LumiaSettingsSheet
import com.lunacamera.app.ui.components.LumiaTopControlBar
import com.lunacamera.app.ui.components.LumiaViewfinderOverlay
import com.lunacamera.app.ui.theme.LumiaColors
import kotlin.math.abs

@Composable
fun CameraScreen(
    viewModel: CameraViewModel
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    var shutterPressed by remember { mutableStateOf(false) }
    val shutterScale by animateFloatAsState(
        targetValue = if (shutterPressed) 0.90f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = "ShutterScale"
    )

    val targetIconAngle = when (uiState.deviceOrientationDeg) {
        90 -> -90f
        270 -> 90f
        180 -> 180f
        else -> 0f
    }
    val iconRotation by animateFloatAsState(
        targetValue = targetIconAngle,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "BottomIconRotation"
    )

    DisposableEffect(Unit) {
        onDispose {
            viewModel.releaseCamera()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LumiaColors.PureBlack)
    ) {
        // 1. Hardware-Accelerated OpenGL ES 3.0 Camera Viewfinder SurfaceView
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            viewModel.attachSurface(holder.surface, width.coerceAtLeast(1), height.coerceAtLeast(1))
                        }

                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                            viewModel.onSurfaceSizeChanged(w, h)
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            viewModel.releaseCamera()
                        }
                    })
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (size.width > 0 && size.height > 0) {
                            viewModel.tapToFocus(offset.x / size.width, offset.y / size.height)
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        if (zoom != 1.0f) {
                            viewModel.updateZoom(zoom)
                        }
                    }
                }
        )

        // 2. Viewfinder Grid, Reticle, Color/HDR Badge, Settings & Reset Pills, Shutter Flash
        LumiaViewfinderOverlay(
            uiState = uiState,
            onOpenSettings = { viewModel.setShowSettingsSheet(true) },
            onResetManual = viewModel::resetAllManualToAuto
        )

        // 3. Lumia Camera 8.1 Concentric Semicircular Radial Dials (Zero overlap!)
        LumiaRadialDialsOverlay(
            uiState = uiState,
            onSetWb = viewModel::setWhiteBalance,
            onSetFocus = viewModel::setManualFocus,
            onSetIso = viewModel::setManualIso,
            onSetShutter = viewModel::setManualShutterNs,
            onSetEv = viewModel::setEvSteps,
            onResetAll = viewModel::resetAllManualToAuto,
            onDismiss = { viewModel.dismissAllDials() }
        )

        // 4. Lumia Camera 8.1 Top Control Strip (Flash | HDR | WB | MF | ISO | S | EV)
        LumiaTopControlBar(
            uiState = uiState,
            onCycleFlash = viewModel::cycleFlashMode,
            onCycleHdr = viewModel::cycleHdrMode,
            onSelectDial = viewModel::toggleSingleDial,
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // 5. Bottom Deck: Modes (auto-hides when Pro dials open) + Pull-to-Pro Shutter Bar
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(LumiaColors.MetroGlass)
                .navigationBarsPadding()
                .padding(top = 6.dp, bottom = 14.dp)
        ) {
            LumiaModeControlsPanel(
                uiState = uiState,
                onSelectMode = viewModel::selectMode,
                onSelectVideoQuality = viewModel::selectVideoQuality,
                onApertureChange = viewModel::setBokehAperture
            )

            Spacer(modifier = Modifier.height(3.dp))

            // Tappable Pro Fan Handle
            Box(
                modifier = Modifier
                    .clickable {
                        if (uiState.allDialsExpanded || uiState.activeDial != null) {
                            viewModel.dismissAllDials()
                        } else {
                            viewModel.setAllDialsExpanded(true)
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 3.dp)
            ) {
                val isAnyDialOpen = uiState.allDialsExpanded || uiState.activeDial != null
                Text(
                    text = if (isAnyDialOpen) "▼ CHẠM HOẶC KÉO XUỐNG ĐỂ THU GỌN VÒNG PRO" else "▲ KÉO NÚT CHỤP LÊN (HOẶC CHẠM) MỞ 5 VÒNG PRO",
                    color = if (isAnyDialOpen) LumiaColors.LumiaCyan else LumiaColors.MutedText.copy(alpha = 0.88f),
                    fontSize = 9.sp,
                    letterSpacing = 0.8.sp,
                    fontWeight = FontWeight.Light
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                // Gallery Launcher Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(LumiaColors.MetroSurface)
                        .border(1.5.dp, LumiaColors.BrightStroke, CircleShape)
                        .clickable {
                            val intent = if (uiState.lastCapturedUri != null) {
                                Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uiState.lastCapturedUri, "*/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                            } else {
                                Intent(Intent.ACTION_VIEW).apply { type = "image/*" }
                            }
                            runCatching { context.startActivity(intent) }
                        }
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_lumia_gallery),
                        contentDescription = "Thư viện",
                        tint = Color.White,
                        modifier = Modifier
                            .size(22.dp)
                            .rotate(iconRotation)
                    )
                }

                // Zero-Shutter-Lag Lumia Shutter Button (Bounce scale + Pull Up for Pro Dials)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(74.dp)
                        .scale(shutterScale)
                        .clip(CircleShape)
                        .border(
                            width = 3.dp,
                            color = if (uiState.currentMode == CaptureMode.VIDEO) LumiaColors.CanonRed else Color.White,
                            shape = CircleShape
                        )
                        .pointerInput(uiState.allDialsExpanded, uiState.activeDial) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                shutterPressed = true
                                val startY = down.position.y
                                var dragTriggered = false
                                var maxDeltaY = 0f

                                try {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) {
                                            if (!dragTriggered && abs(maxDeltaY) < 28f) {
                                                viewModel.onShutterPressed()
                                            }
                                            break
                                        }
                                        val deltaY = change.position.y - startY
                                        if (abs(deltaY) > abs(maxDeltaY)) {
                                            maxDeltaY = deltaY
                                        }
                                        if (!dragTriggered && deltaY < -34f) {
                                            dragTriggered = true
                                            viewModel.setAllDialsExpanded(true)
                                            change.consume()
                                        } else if (!dragTriggered && deltaY > 34f && (uiState.allDialsExpanded || uiState.activeDial != null)) {
                                            dragTriggered = true
                                            viewModel.dismissAllDials()
                                            change.consume()
                                        }
                                    }
                                } finally {
                                    shutterPressed = false
                                }
                            }
                        }
                ) {
                    if (uiState.currentMode == CaptureMode.VIDEO) {
                        Box(
                            modifier = Modifier
                                .size(if (uiState.isRecording) 26.dp else 54.dp)
                                .background(
                                    LumiaColors.CanonRed,
                                    if (uiState.isRecording) RoundedCornerShape(4.dp) else CircleShape
                                )
                        )
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(58.dp)
                                .background(Color.White.copy(alpha = 0.94f), CircleShape)
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_lumia_photo),
                                contentDescription = "Chụp ảnh",
                                tint = LumiaColors.PureBlack,
                                modifier = Modifier
                                    .size(24.dp)
                                    .rotate(iconRotation)
                            )
                        }
                    }
                }

                // Front / Rear Camera Switch Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (uiState.isFrontCamera) LumiaColors.LumiaCyan.copy(alpha = 0.25f)
                            else LumiaColors.MetroSurface
                        )
                        .border(
                            1.5.dp,
                            if (uiState.isFrontCamera) LumiaColors.LumiaCyan else LumiaColors.BrightStroke,
                            CircleShape
                        )
                        .clickable(enabled = !uiState.isRecording) {
                            viewModel.toggleFrontRearCamera()
                        }
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_lumia_camera_switch),
                        contentDescription = "Đổi camera trước/sau",
                        tint = if (uiState.isFrontCamera) LumiaColors.LumiaCyan else Color.White,
                        modifier = Modifier
                            .size(22.dp)
                            .rotate(iconRotation)
                    )
                }
            }
        }

        // 6. Metro Full-Screen Settings & Hardware Diagnostics Overlay
        if (uiState.showSettingsSheet) {
            LumiaSettingsSheet(
                uiState = uiState,
                onSelectPhotoColor = viewModel::updatePhotoColorStyle,
                onSelectVideoColor = viewModel::updateVideoColorStyle,
                onSelectAudioBitrate = viewModel::updateAudioBitrate,
                onToggleHevc = viewModel::toggleHevc,
                onToggleGrid = viewModel::toggleGridLines,
                onToggleMirrorFront = viewModel::toggleMirrorFront,
                onToggleStabilization = viewModel::toggleStabilization,
                onClose = { viewModel.setShowSettingsSheet(false) }
            )
        }
    }
}
