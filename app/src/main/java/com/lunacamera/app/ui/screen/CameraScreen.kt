package com.lunacamera.app.ui.screen

import android.content.Intent
import android.view.SurfaceHolder
import android.view.SurfaceView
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

        // 2. Viewfinder Grid, Reticle, Color Badge, Recording Timer & Audio Meter
        LumiaViewfinderOverlay(uiState = uiState)

        // 3. Lumia Camera 8.1 Concentric Semicircular Radial Dials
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

        // 4. Lumia Camera 8.1 Top Control Strip
        LumiaTopControlBar(
            uiState = uiState,
            onCycleFlash = viewModel::cycleFlashMode,
            onSelectDial = viewModel::toggleSingleDial,
            onResetManual = viewModel::resetAllManualToAuto,
            onOpenSettings = { viewModel.setShowSettingsSheet(true) },
            modifier = Modifier.align(Alignment.TopCenter)
        )

        // 5. Bottom Deck: Modes + Lumia Pull-to-Pro Shutter Bar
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

            Spacer(modifier = Modifier.height(4.dp))

            // Tappable & draggable Lumia Pro Fan Handle
            Box(
                modifier = Modifier
                    .clickable { viewModel.setAllDialsExpanded(!uiState.allDialsExpanded) }
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text(
                    text = if (uiState.allDialsExpanded) "▼ CHẠM HOẶC KÉO XUỐNG ĐỂ THU GỌN VÒNG PRO" else "▲ KÉO NÚT CHỤP LÊN (HOẶC CHẠM ĐÂY) MỞ 5 VÒNG PRO",
                    color = if (uiState.allDialsExpanded) LumiaColors.LumiaCyan else LumiaColors.MutedText.copy(alpha = 0.88f),
                    fontSize = 9.sp,
                    letterSpacing = 0.9.sp,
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
                        modifier = Modifier.size(22.dp)
                    )
                }

                // Unified Conflict-Free Lumia Shutter Button (Tap -> Capture, Drag Up -> 5 Pro Dials, Drag Down -> Close)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(74.dp)
                        .clip(CircleShape)
                        .border(
                            width = 3.dp,
                            color = if (uiState.currentMode == CaptureMode.VIDEO) LumiaColors.CanonRed else Color.White,
                            shape = CircleShape
                        )
                        .pointerInput(uiState.allDialsExpanded) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val startY = down.position.y
                                var dragTriggered = false
                                var maxDeltaY = 0f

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
                                    if (!dragTriggered && deltaY < -36f) {
                                        dragTriggered = true
                                        viewModel.setAllDialsExpanded(true)
                                        change.consume()
                                    } else if (!dragTriggered && deltaY > 36f && uiState.allDialsExpanded) {
                                        dragTriggered = true
                                        viewModel.setAllDialsExpanded(false)
                                        change.consume()
                                    }
                                }
                            }
                        }
                ) {
                    if (uiState.isCapturing) {
                        CircularProgressIndicator(
                            color = LumiaColors.LumiaCyan,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(34.dp)
                        )
                    } else if (uiState.currentMode == CaptureMode.VIDEO) {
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
                                .background(Color.White.copy(alpha = 0.92f), CircleShape)
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_lumia_photo),
                                contentDescription = "Chụp ảnh",
                                tint = LumiaColors.PureBlack,
                                modifier = Modifier.size(24.dp)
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
                        modifier = Modifier.size(22.dp)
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
