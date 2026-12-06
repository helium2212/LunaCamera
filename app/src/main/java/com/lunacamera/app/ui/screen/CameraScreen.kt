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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import com.lunacamera.app.camera.LunaVideoSubMode
import com.lunacamera.app.camera.VideoQuality
import com.lunacamera.app.ui.components.PixelProControlsTray
import com.lunacamera.app.ui.components.PixelQuickSettingsSheet
import com.lunacamera.app.ui.components.PixelSettingsSheet
import com.lunacamera.app.ui.components.PixelViewfinderOverlay
import com.lunacamera.app.ui.components.PixelZoomBar
import com.lunacamera.app.ui.theme.PixelColors
import kotlin.math.round

@Composable
fun CameraScreen(
    viewModel: CameraViewModel
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val isVideoCategory = uiState.currentMode == CaptureMode.VIDEO

    var shutterPressed by remember { mutableStateOf(false) }
    val shutterScale by animateFloatAsState(
        targetValue = if (shutterPressed) 0.90f else 1.0f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessHigh),
        label = "PixelShutterScale"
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
        label = "PixelIconRotation"
    )

    DisposableEffect(Unit) {
        onDispose {
            viewModel.releaseCamera()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(PixelColors.PureBlack)
    ) {
        // 1. Google Pixel Camera Rounded Viewfinder Container
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
                .background(PixelColors.PureBlack)
        ) {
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

            // Minimal Pixel Top Pills + Circular AF Reticle + Live Brightness/Shadows/WB Sliders
            PixelViewfinderOverlay(
                uiState = uiState,
                onToggleLiveSliders = viewModel::toggleLiveSliders,
                onEvChange = viewModel::setEvSteps,
                onShadowBiasChange = viewModel::setShadowSliderBias,
                onWbChange = viewModel::setWhiteBalance,
                onResetManual = viewModel::resetAllManualToAuto
            )

            // Floating bottom viewfinder controls: Contextual pill + Pixel Zoom Pill + Pro Tray
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                // Portrait/Bokeh Optical Aperture Control (Quick f-stop presets + smooth slider)
                if ((uiState.currentMode == CaptureMode.BOKEH || uiState.currentMode == CaptureMode.PORTRAIT) && !uiState.showProTray) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .padding(horizontal = 24.dp, vertical = 6.dp)
                            .clip(RoundedCornerShape(22.dp))
                            .background(PixelColors.PillGlass)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(1.4f, 2.0f, 2.8f, 4.0f).forEach { fStop ->
                                val active = kotlin.math.abs(uiState.bokehApertureValue - fStop) < 0.2f
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (active) PixelColors.PixelAmber else PixelColors.SurfaceContainerHigh)
                                        .clickable { viewModel.setBokehAperture(fStop) }
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = "f/${"%.1f".format(fStop)}",
                                        color = if (active) Color.Black else PixelColors.OnSurface,
                                        fontSize = 10.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "f/${"%.1f".format(uiState.bokehApertureValue)}",
                                color = PixelColors.PixelAmber,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Slider(
                                value = uiState.bokehApertureValue,
                                onValueChange = viewModel::setBokehAperture,
                                valueRange = 1.4f..5.6f,
                                colors = SliderDefaults.colors(
                                    thumbColor = PixelColors.PixelAmber,
                                    activeTrackColor = PixelColors.PixelAmber,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(26.dp)
                                    .padding(start = 8.dp)
                            )
                        }
                    }
                }

                // Video Resolution/FPS quick pill
                if (isVideoCategory && !uiState.showProTray) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(PixelColors.PillGlass)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        VideoQuality.entries.forEach { q ->
                            val supported = uiState.supportedVideoQualities.contains(q)
                            val sel = uiState.videoQuality == q
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (sel) PixelColors.PixelBlue else Color.Transparent)
                                    .clickable(enabled = supported && !uiState.isRecording) {
                                        viewModel.selectVideoQuality(q)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = q.label,
                                    color = when {
                                        sel -> Color(0xFF062E6F)
                                        supported -> PixelColors.OnSurface
                                        else -> PixelColors.MutedText.copy(alpha = 0.35f)
                                    },
                                    fontSize = 10.sp,
                                    fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // Pixel 8 Pro / 9 Pro Compact Pro Controls Tray
                PixelProControlsTray(
                    uiState = uiState,
                    onSelectTab = viewModel::selectProTab,
                    onSetIso = viewModel::setManualIso,
                    onSetShutter = viewModel::setManualShutterNs,
                    onSetFocus = viewModel::setManualFocus,
                    onSetWb = viewModel::setWhiteBalance,
                    onSetEv = viewModel::setEvSteps,
                    onResetAll = viewModel::resetAllManualToAuto
                )

                // Iconic Google Pixel Floating Zoom Pill
                PixelZoomBar(
                    uiState = uiState,
                    onSelectZoomPreset = viewModel::setZoomPreset
                )
            }
        }

        // 2. Authentic Google Pixel Camera 9.x Bottom Control Deck
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .background(PixelColors.DeckBackground)
                .navigationBarsPadding()
                .padding(top = 14.dp, bottom = 12.dp)
        ) {
            // Row A: Gallery | Big Pixel Shutter Button | Switch Camera
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
            ) {
                // Circular Gallery Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(PixelColors.SurfaceContainerHigh)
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
                        tint = PixelColors.OnSurface,
                        modifier = Modifier
                            .size(22.dp)
                            .rotate(iconRotation)
                    )
                }

                // Iconic Google Pixel Large Circular Shutter Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(76.dp)
                        .scale(shutterScale)
                        .clip(CircleShape)
                        .background(PixelColors.SurfaceContainerHigh)
                        .border(
                            width = 3.dp,
                            color = Color.White,
                            shape = CircleShape
                        )
                        .clickable {
                            shutterPressed = true
                            viewModel.onShutterPressed()
                            shutterPressed = false
                        }
                ) {
                    if (isVideoCategory) {
                        Box(
                            modifier = Modifier
                                .size(if (uiState.isRecording) 26.dp else 60.dp)
                                .clip(if (uiState.isRecording) RoundedCornerShape(6.dp) else CircleShape)
                                .background(PixelColors.CanonRed)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(62.dp)
                                .clip(CircleShape)
                                .background(Color.White)
                        )
                    }
                }

                // Circular Switch Front/Rear Camera Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(
                            if (uiState.isFrontCamera) PixelColors.PixelBlueContainer
                            else PixelColors.SurfaceContainerHigh
                        )
                        .clickable(enabled = !uiState.isRecording) {
                            viewModel.toggleFrontRearCamera()
                        }
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_lumia_camera_switch),
                        contentDescription = "Đổi camera",
                        tint = if (uiState.isFrontCamera) PixelColors.PixelBlue else PixelColors.OnSurface,
                        modifier = Modifier
                            .size(22.dp)
                            .rotate(iconRotation)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Row B: Pixel Mode Carousel (Photo modes when Ảnh active, Luna Ultra Video modes when Video active)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            ) {
                if (!isVideoCategory) {
                    val actualMaxMp = uiState.topology?.mainFullResSize?.let { sz ->
                        val mp = (sz.width.toLong() * sz.height.toLong()) / 1_000_000.0
                        if (mp >= 10.0) "${round(mp).toInt()}MP MAX" else "${"%.1f".format(mp)}MP MAX"
                    } ?: "${uiState.deviceProfile.maxFullResMegapixels}MP MAX"

                    uiState.availablePhotoModes.forEach { mode ->
                        val selected = (mode == uiState.currentMode) ||
                            (uiState.currentMode == CaptureMode.ULTRAWIDE && mode == CaptureMode.PHOTO_12MP)
                        val label = when (mode) {
                            CaptureMode.FULL_RES_UNCROPPED -> actualMaxMp
                            else -> mode.shortLabel
                        }
                        PixelModeChip(
                            label = label,
                            selected = selected,
                            onClick = { viewModel.selectMode(mode) }
                        )
                    }
                } else {
                    LunaVideoSubMode.entries.forEach { sub ->
                        PixelModeChip(
                            label = sub.shortLabel,
                            selected = uiState.videoSubMode == sub,
                            onClick = { viewModel.selectVideoSubMode(sub) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Row C: Signature Pixel Camera 9.x Bottom Bar: [ Quick Settings | (Ảnh / Video) Pill | PRO ]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                // Bottom-Left: Quick Settings Circle Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (uiState.showQuickSettings) PixelColors.PixelBlue
                            else PixelColors.SurfaceContainerHigh
                        )
                        .clickable { viewModel.setShowQuickSettings(!uiState.showQuickSettings) }
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_lumia_settings),
                        contentDescription = "Cài đặt nhanh",
                        tint = if (uiState.showQuickSettings) Color(0xFF062E6F) else PixelColors.OnSurface,
                        modifier = Modifier.size(19.dp)
                    )
                }

                // Bottom-Center: Iconic Pixel [ Ảnh | Video ] Segmented Pill Toggle
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(24.dp))
                        .background(PixelColors.SurfaceContainer)
                        .padding(3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (!isVideoCategory) PixelColors.SurfaceContainerHigh else Color.Transparent)
                            .clickable(enabled = !uiState.isRecording) {
                                viewModel.switchMainCategory(toVideo = false)
                            }
                            .padding(horizontal = 18.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "Ảnh",
                            color = if (!isVideoCategory) PixelColors.OnSurface else PixelColors.MutedText,
                            fontSize = 12.5.sp,
                            fontWeight = if (!isVideoCategory) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (isVideoCategory) PixelColors.SurfaceContainerHigh else Color.Transparent)
                            .clickable(enabled = !uiState.isRecording) {
                                viewModel.switchMainCategory(toVideo = true)
                            }
                            .padding(horizontal = 18.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "Video",
                            color = if (isVideoCategory) PixelColors.OnSurface else PixelColors.MutedText,
                            fontSize = 12.5.sp,
                            fontWeight = if (isVideoCategory) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }

                // Bottom-Right: Pixel Pro Controls Circle Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            if (uiState.showProTray) PixelColors.PixelBlue
                            else PixelColors.SurfaceContainerHigh
                        )
                        .clickable { viewModel.setShowProTray(!uiState.showProTray) }
                ) {
                    Text(
                        text = "PRO",
                        color = if (uiState.showProTray) Color(0xFF062E6F) else PixelColors.OnSurface,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    // Floating Pixel Quick Settings Sheet Overlay
    Box(modifier = Modifier.fillMaxSize()) {
        PixelQuickSettingsSheet(
            uiState = uiState,
            onSetFlash = viewModel::setFlashMode,
            onSetHdr = viewModel::setHdrMode,
            onSelectPhotoColor = viewModel::updatePhotoColorStyle,
            onSelectVideoColor = viewModel::updateVideoColorStyle,
            onSelectVideoQuality = viewModel::selectVideoQuality,
            onSelectVideoAspectRatio = viewModel::updateVideoAspectRatio,
            onToggleGrid = viewModel::toggleGridLines,
            onOpenFullSettings = { viewModel.setShowSettingsSheet(true) },
            onDismiss = { viewModel.setShowQuickSettings(false) },
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }

    // Full Material You Settings & Hardware Diagnostics Screen
    if (uiState.showSettingsSheet) {
        PixelSettingsSheet(
            uiState = uiState,
            onSelectPhotoColor = viewModel::updatePhotoColorStyle,
            onSelectVideoColor = viewModel::updateVideoColorStyle,
            onSelectVideoAspectRatio = viewModel::updateVideoAspectRatio,
            onSelectVideoAudioMode = viewModel::updateVideoAudioMode,
            onSelectAudioBitrate = viewModel::updateAudioBitrate,
            onToggleHevc = viewModel::toggleHevc,
            onToggleGrid = viewModel::toggleGridLines,
            onToggleMirrorFront = viewModel::toggleMirrorFront,
            onToggleStabilization = viewModel::toggleStabilization,
            onClose = { viewModel.setShowSettingsSheet(false) }
        )
    }
}

@Composable
private fun PixelModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) PixelColors.SurfaceContainerHigh else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = if (selected) PixelColors.OnSurface else PixelColors.MutedText,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}
