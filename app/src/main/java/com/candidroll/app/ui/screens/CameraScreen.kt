package com.candidroll.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.util.Range
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.candidroll.app.data.local.FilmRollEntity
import com.candidroll.app.data.model.CameraFamily
import com.candidroll.app.data.model.FilmStock
import com.candidroll.app.data.model.FlashModeOption
import com.candidroll.app.data.model.RollStatus
import com.candidroll.app.ui.components.CameraBodySwitcherPill
import com.candidroll.app.ui.components.HardwareDialButton
import com.candidroll.app.ui.components.LeatheretteChassisBackground
import com.candidroll.app.ui.components.MechanicalCounter
import com.candidroll.app.ui.components.TactileShutterButton
import com.candidroll.app.ui.theme.CandidColors
import com.candidroll.app.ui.viewmodel.BurstHudTelemetry
import com.candidroll.app.ui.viewmodel.CameraUiState
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    activeRoll: FilmRollEntity?,
    uiState: CameraUiState,
    dateStampEnabled: Boolean,
    shutterHapticsEnabled: Boolean,
    gridOverlayEnabled: Boolean,
    burstHudEnabled: Boolean,
    onCycleFlash: () -> Unit,
    onToggleLens: () -> Unit,
    onToggleGrid: () -> Unit,
    onToggleDateStamp: () -> Unit,
    onCaptureBurst: (ImageCapture) -> Unit,
    onCaptureError: (String) -> Unit,
    onOpenCameraBag: () -> Unit,
    onOpenSealEarlyDialog: () -> Unit,
    onOpenRollsTab: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    val remainingShots = activeRoll?.remainingShots ?: 0
    val shotCount = activeRoll?.shotCount ?: 0
    val maxShots = activeRoll?.maxShots ?: FilmRollEntity.MAX_ROLL_SHOTS
    val currentStock = activeRoll?.filmStock ?: FilmStock.WARM_DAYLIGHT_400
    val canShoot = activeRoll != null &&
        activeRoll.status == RollStatus.ACTIVE &&
        remainingShots > 0 &&
        hasCameraPermission

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }

    // CameraX lens state
    var minZoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoomRatio by remember { mutableFloatStateOf(4f) }
    var currentZoomRatio by remember { mutableFloatStateOf(1f) }
    var showZoomRuler by remember { mutableStateOf(false) }

    var evRange by remember { mutableStateOf(Range(0, 0)) }
    var currentEvIndex by remember { mutableIntStateOf(0) }
    var evStep by remember { mutableFloatStateOf(0.5f) }

    // Tap-to-focus state
    var focusTapOffset by remember { mutableStateOf<Offset?>(null) }
    var focusTriggerId by remember { mutableIntStateOf(0) }
    var focusStatusLabel by remember { mutableStateOf("AUTO") }

    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    val cameraXFlashMode = when (uiState.flashMode) {
        FlashModeOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashModeOption.ON -> ImageCapture.FLASH_MODE_ON
        FlashModeOption.OFF -> ImageCapture.FLASH_MODE_OFF
    }

    LaunchedEffect(cameraXFlashMode) {
        imageCapture?.flashMode = cameraXFlashMode
    }

    LaunchedEffect(showZoomRuler, currentZoomRatio) {
        if (showZoomRuler) {
            delay(1500L)
            showZoomRuler = false
        }
    }

    LaunchedEffect(focusTriggerId) {
        if (focusTriggerId > 0) {
            delay(3200L)
            focusTapOffset = null
            focusStatusLabel = "AUTO"
        }
    }

    if (hasCameraPermission && canShoot) {
        DisposableEffect(lifecycleOwner, uiState.isFrontCamera) {
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            val mainExecutor = ContextCompat.getMainExecutor(context)
            var providerRef: ProcessCameraProvider? = null

            cameraProviderFuture.addListener(
                {
                    try {
                        val provider = cameraProviderFuture.get()
                        providerRef = provider

                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val capture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .setFlashMode(cameraXFlashMode)
                            .build()

                        val selector = if (uiState.isFrontCamera) {
                            CameraSelector.DEFAULT_FRONT_CAMERA
                        } else {
                            CameraSelector.DEFAULT_BACK_CAMERA
                        }

                        provider.unbindAll()
                        val camera = provider.bindToLifecycle(
                            lifecycleOwner,
                            selector,
                            preview,
                            capture
                        )
                        imageCapture = capture
                        boundCamera = camera

                        val exposureState = camera.cameraInfo.exposureState
                        evRange = exposureState.exposureCompensationRange
                        currentEvIndex = exposureState.exposureCompensationIndex
                        evStep = exposureState.exposureCompensationStep.toFloat()
                    } catch (e: Exception) {
                        onCaptureError("Camera unavailable: ${e.message ?: "unknown error"}")
                    }
                },
                mainExecutor
            )

            onDispose {
                providerRef?.unbindAll()
                imageCapture = null
                boundCamera = null
            }
        }
    }

    DisposableEffect(boundCamera, lifecycleOwner) {
        val cam = boundCamera
        if (cam == null) {
            onDispose {}
        } else {
            val zoomObserver = Observer<ZoomState> { state ->
                minZoomRatio = state.minZoomRatio
                maxZoomRatio = state.maxZoomRatio
                currentZoomRatio = state.zoomRatio
            }
            cam.cameraInfo.zoomState.observe(lifecycleOwner, zoomObserver)
            onDispose {
                cam.cameraInfo.zoomState.removeObserver(zoomObserver)
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        LeatheretteChassisBackground(modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Camera Body & Film Switcher Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CameraBodySwitcherPill(
                    filmStock = currentStock,
                    onClick = onOpenCameraBag,
                    modifier = Modifier.weight(1f, fill = false)
                )

                Spacer(modifier = Modifier.width(8.dp))

                if (activeRoll != null && activeRoll.shotCount > 0) {
                    Text(
                        text = "DEVELOP",
                        color = Color.Black,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(CandidColors.AmberQuartz)
                            .clickable { onOpenSealEarlyDialog() }
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                } else {
                    Text(
                        text = "ROLL #${(activeRoll?.rollNumber ?: 1).toString().padStart(2, '0')}",
                        color = CandidColors.MutedSilver,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(CandidColors.CardSurface)
                            .border(1.dp, CandidColors.BorderSubtle, RoundedCornerShape(50))
                            .padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }
            }

            // Expanded Optical Viewfinder inside brushed metallic bezel
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                val aspectRatio = currentStock.viewfinderAspectRatio
                val containerRatio = if (maxHeight > 0.dp) maxWidth / maxHeight else aspectRatio
                val frameModifier = if (containerRatio > aspectRatio) {
                    Modifier
                        .height(maxHeight)
                        .aspectRatio(aspectRatio)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                }
                Box(
                    modifier = frameModifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF3E3E48),
                                    Color(0xFF1D1D23),
                                    Color(0xFF31313B)
                                )
                            )
                        )
                        .border(1.5.dp, CandidColors.BrushedMetalLight, RoundedCornerShape(20.dp))
                        .padding(8.dp)
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(13.dp))
                            .background(Color.Black)
                            .border(1.dp, Color(0xFF060608), RoundedCornerShape(13.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        val boxWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
                        val boxHeightPx = with(LocalDensity.current) { maxHeight.toPx() }

                        when {
                            !hasCameraPermission -> {
                                CameraPermissionPrompt(
                                    onGrantClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                                )
                            }

                            activeRoll == null || remainingShots <= 0 -> {
                                EmptyOrFinishedRollOverlay(
                                    hasFinishedRoll = activeRoll != null,
                                    onLoadNewRoll = onOpenCameraBag,
                                    onViewRolls = onOpenRollsTab
                                )
                            }

                            else -> {
                                // Live CameraX Preview with Pinch-to-Zoom & Tap-to-Focus
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .pointerInput(boundCamera) {
                                            detectTransformGestures { _, _, zoom, _ ->
                                                val cam = boundCamera ?: return@detectTransformGestures
                                                if (zoom != 1f) {
                                                    val target = (currentZoomRatio * zoom)
                                                        .coerceIn(minZoomRatio, maxZoomRatio)
                                                    cam.cameraControl.setZoomRatio(target)
                                                    showZoomRuler = true
                                                }
                                            }
                                        }
                                        .pointerInput(boundCamera) {
                                            detectTapGestures { tapOffset ->
                                                val cam = boundCamera ?: return@detectTapGestures
                                                val point = previewView.meteringPointFactory
                                                    .createPoint(tapOffset.x, tapOffset.y)
                                                val action = FocusMeteringAction.Builder(
                                                    point,
                                                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                                                )
                                                    .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                                    .build()

                                                focusTapOffset = tapOffset
                                                focusTriggerId++
                                                focusStatusLabel = "LOCKING"

                                                val future = cam.cameraControl.startFocusAndMetering(action)
                                                future.addListener(
                                                    {
                                                        focusStatusLabel = try {
                                                            if (future.get().isFocusSuccessful) "AF LOCKED" else "AF METERED"
                                                        } catch (_: Exception) {
                                                            "AF METERED"
                                                        }
                                                    },
                                                    ContextCompat.getMainExecutor(context)
                                                )
                                            }
                                        }
                                ) {
                                    AndroidView(
                                        factory = { previewView },
                                        modifier = Modifier.fillMaxSize()
                                    )

                                    OpticalViewfinderOverlay(
                                        showGrid = gridOverlayEnabled,
                                        modifier = Modifier.fillMaxSize()
                                    )

                                    // Top viewfinder live indicators (Flash / EV + Exposure counter)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .align(Alignment.TopCenter)
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            val flashIcon = when (uiState.flashMode) {
                                                FlashModeOption.AUTO -> Icons.Default.FlashAuto
                                                FlashModeOption.ON -> Icons.Default.FlashOn
                                                FlashModeOption.OFF -> Icons.Default.FlashOff
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(CircleShape)
                                                    .background(Color(0x88000000))
                                                    .border(1.dp, Color(0x44FFFFFF), CircleShape)
                                                    .padding(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = flashIcon,
                                                    contentDescription = null,
                                                    tint = if (uiState.flashMode == FlashModeOption.ON) {
                                                        CandidColors.AmberQuartz
                                                    } else {
                                                        Color.White
                                                    },
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }

                                            if (currentEvIndex != 0) {
                                                val evVal = currentEvIndex * evStep
                                                val evSign = if (evVal > 0f) "+" else ""
                                                Text(
                                                    text = "EV $evSign${String.format("%.1f", evVal)}",
                                                    color = CandidColors.AmberGlow,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(Color(0x88000000))
                                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                                )
                                            }
                                        }

                                        Text(
                                            text = "${shotCount.toString().padStart(2, '0')}/$maxShots",
                                            color = CandidColors.AmberGlow,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(Color(0x992A1405))
                                                .border(1.dp, Color(0x55FF6A1A), RoundedCornerShape(6.dp))
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }

                                    // Developer Mode Computational Burst & Focus HUD
                                    if (burstHudEnabled) {
                                        BurstTelemetryHudOverlay(
                                            zoomRatio = currentZoomRatio,
                                            focusStatus = focusStatusLabel,
                                            evIndex = currentEvIndex,
                                            telemetry = uiState.lastBurstHudTelemetry,
                                            modifier = Modifier
                                                .align(Alignment.TopCenter)
                                                .padding(top = 42.dp, start = 10.dp, end = 10.dp)
                                        )
                                    }

                                    // Tap-to-Focus animated reticle + vertical EV slider
                                    val tap = focusTapOffset
                                    if (tap != null) {
                                        FocusReticleAndEvControl(
                                            tapOffset = tap,
                                            triggerId = focusTriggerId,
                                            boxWidthPx = boxWidthPx,
                                            boxHeightPx = boxHeightPx,
                                            evRange = evRange,
                                            currentEvIndex = currentEvIndex,
                                            onEvChanged = { newIndex ->
                                                currentEvIndex = newIndex
                                                focusTriggerId++
                                                boundCamera?.cameraControl?.setExposureCompensationIndex(newIndex)
                                            }
                                        )
                                    }

                                    // Bottom-right quartz date preview + bottom-center focal pills / zoom ruler
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .align(Alignment.BottomCenter)
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (showZoomRuler) {
                                            ZoomRulerBadge(
                                                zoomRatio = currentZoomRatio,
                                                modifier = Modifier.align(Alignment.CenterHorizontally)
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            FocalLengthPillRow(
                                                minZoom = minZoomRatio,
                                                maxZoom = maxZoomRatio,
                                                currentZoom = currentZoomRatio,
                                                onSelectZoom = { target ->
                                                    boundCamera?.cameraControl?.setZoomRatio(
                                                        target.coerceIn(minZoomRatio, maxZoomRatio)
                                                    )
                                                    showZoomRuler = true
                                                }
                                            )

                                            if (dateStampEnabled && currentStock.family != CameraFamily.POLAROID) {
                                                val previewDate = remember {
                                                    LocalDate.now().format(DateTimeFormatter.ofPattern("''yy MM dd"))
                                                }
                                                Text(
                                                    text = previewDate,
                                                    color = CandidColors.AmberQuartz.copy(alpha = 0.9f),
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                    }

                                    // Mechanical shutter-blink curtain inside BoxScope via explicit top-level AnimatedVisibility
                                    ShutterBlinkOverlay(visible = uiState.showShutterBlink)
                                }
                            }
                        }
                    }
                }
            }

            // Lower Tactile Control Deck (Dials + Mechanical Drum + Metallic Shutter)
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val flashIcon = when (uiState.flashMode) {
                        FlashModeOption.AUTO -> Icons.Default.FlashAuto
                        FlashModeOption.ON -> Icons.Default.FlashOn
                        FlashModeOption.OFF -> Icons.Default.FlashOff
                    }
                    HardwareDialButton(
                        icon = flashIcon,
                        label = uiState.flashMode.label,
                        active = uiState.flashMode == FlashModeOption.ON,
                        onClick = onCycleFlash
                    )
                    HardwareDialButton(
                        icon = Icons.Default.GridOn,
                        label = "GRID",
                        active = gridOverlayEnabled,
                        onClick = onToggleGrid
                    )

                    MechanicalCounter(
                        remainingShots = remainingShots,
                        shotCount = shotCount,
                        maxShots = maxShots
                    )

                    HardwareDialButton(
                        icon = Icons.Default.CalendarToday,
                        label = "DATE",
                        active = dateStampEnabled,
                        onClick = onToggleDateStamp
                    )
                    HardwareDialButton(
                        icon = Icons.Default.Cameraswitch,
                        label = if (uiState.isFrontCamera) "FRONT" else "REAR",
                        active = uiState.isFrontCamera,
                        onClick = onToggleLens
                    )
                }

                if (canShoot) {
                    TactileShutterButton(
                        enabled = true,
                        isCapturing = uiState.isCapturing,
                        onClick = {
                            val capture = imageCapture ?: return@TactileShutterButton
                            if (uiState.isCapturing) return@TactileShutterButton
                            if (shutterHapticsEnabled) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                            onCaptureBurst(capture)
                        }
                    )
                } else {
                    Button(
                        onClick = onOpenCameraBag,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CandidColors.AmberQuartz,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.height(54.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = "LOAD NEW FILM ROLL",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShutterBlinkOverlay(visible: Boolean) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = 40)),
        exit = fadeOut(animationSpec = tween(durationMillis = 120))
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        )
    }
}

@Composable
private fun FocalLengthPillRow(
    minZoom: Float,
    maxZoom: Float,
    currentZoom: Float,
    onSelectZoom: (Float) -> Unit
) {
    val presets = remember(minZoom, maxZoom) {
        buildList {
            if (minZoom <= 0.72f) add(0.6f to "0.6x")
            add(1.0f to "1x")
            if (maxZoom >= 2.0f) add(2.0f to "2x")
            if (maxZoom >= 3.0f) add(3.0f to "3x")
        }
    }

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x99000000))
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(50))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        presets.forEach { (ratio, label) ->
            val selected = kotlin.math.abs(currentZoom - ratio) < 0.18f
            Text(
                text = label,
                color = if (selected) Color.Black else CandidColors.IvoryText,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) CandidColors.AmberQuartz else Color.Transparent)
                    .clickable { onSelectZoom(ratio) }
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun ZoomRulerBadge(
    zoomRatio: Float,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xBB0B0B0D))
            .border(1.dp, CandidColors.AmberQuartz.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "| | |  ${String.format("%.1f", zoomRatio)}x  | | |",
            color = CandidColors.AmberGlow,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp
        )
    }
}

@Composable
private fun FocusReticleAndEvControl(
    tapOffset: Offset,
    triggerId: Int,
    boxWidthPx: Float,
    boxHeightPx: Float,
    evRange: Range<Int>,
    currentEvIndex: Int,
    onEvChanged: (Int) -> Unit
) {
    val density = LocalDensity.current
    val reticleSizePx = with(density) { 64.dp.toPx() }
    var animTarget by remember(triggerId) { mutableFloatStateOf(1.32f) }
    LaunchedEffect(triggerId) {
        animTarget = 1.0f
    }
    val scale by animateFloatAsState(
        targetValue = animTarget,
        animationSpec = tween(durationMillis = 220),
        label = "focusReticleScale"
    )

    val clampedX = tapOffset.x.coerceIn(reticleSizePx / 2f, (boxWidthPx - reticleSizePx / 2f).coerceAtLeast(reticleSizePx / 2f))
    val clampedY = tapOffset.y.coerceIn(reticleSizePx / 2f, (boxHeightPx - reticleSizePx / 2f).coerceAtLeast(reticleSizePx / 2f))

    // Vintage amber focus bracket reticle
    Canvas(
        modifier = Modifier
            .offset {
                IntOffset(
                    (clampedX - reticleSizePx / 2f).roundToInt(),
                    (clampedY - reticleSizePx / 2f).roundToInt()
                )
            }
            .size(64.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        val w = size.width
        val h = size.height
        val len = w * 0.28f
        val stroke = 2.dp.toPx()
        val color = CandidColors.AmberQuartz

        drawLine(color, Offset(0f, 0f), Offset(len, 0f), stroke)
        drawLine(color, Offset(0f, 0f), Offset(0f, len), stroke)
        drawLine(color, Offset(w, 0f), Offset(w - len, 0f), stroke)
        drawLine(color, Offset(w, 0f), Offset(w, len), stroke)
        drawLine(color, Offset(0f, h), Offset(len, h), stroke)
        drawLine(color, Offset(0f, h), Offset(0f, h - len), stroke)
        drawLine(color, Offset(w, h), Offset(w - len, h), stroke)
        drawLine(color, Offset(w, h), Offset(w, h - len), stroke)
        drawCircle(color.copy(alpha = 0.8f), radius = 2.5.dp.toPx(), center = Offset(w / 2f, h / 2f))
    }

    // Vertical EV slider beside the focus reticle (placed on whichever side has room)
    if (evRange.upper > evRange.lower) {
        val sliderOffsetX = if (clampedX + reticleSizePx > boxWidthPx - with(density) { 46.dp.toPx() }) {
            clampedX - reticleSizePx / 2f - with(density) { 38.dp.toPx() }
        } else {
            clampedX + reticleSizePx / 2f + with(density) { 6.dp.toPx() }
        }
        val sliderHeightPx = with(density) { 120.dp.toPx() }
        val sliderOffsetY = (clampedY - sliderHeightPx / 2f)
            .coerceIn(12f, (boxHeightPx - sliderHeightPx - 12f).coerceAtLeast(12f))

        Column(
            modifier = Modifier
                .offset {
                    IntOffset(sliderOffsetX.roundToInt(), sliderOffsetY.roundToInt())
                }
                .width(34.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xAA0B0B0D))
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Default.WbSunny,
                contentDescription = "Exposure EV",
                tint = CandidColors.AmberQuartz,
                modifier = Modifier.size(13.dp)
            )
            Box(
                modifier = Modifier
                    .size(width = 30.dp, height = 96.dp),
                contentAlignment = Alignment.Center
            ) {
                Slider(
                    value = currentEvIndex.toFloat(),
                    onValueChange = { onEvChanged(it.roundToInt()) },
                    valueRange = evRange.lower.toFloat()..evRange.upper.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = CandidColors.AmberQuartz,
                        activeTrackColor = CandidColors.AmberQuartz,
                        inactiveTrackColor = Color(0x55FFFFFF)
                    ),
                    modifier = Modifier
                        .requiredWidth(96.dp)
                        .graphicsLayer {
                            rotationZ = -90f
                            transformOrigin = TransformOrigin.Center
                        }
                )
            }
        }
    }
}

@Composable
private fun BurstTelemetryHudOverlay(
    zoomRatio: Float,
    focusStatus: String,
    evIndex: Int,
    telemetry: BurstHudTelemetry?,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xAA07070A))
            .border(1.dp, CandidColors.AmberQuartz.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = "HUD • ZOOM ${String.format("%.1f", zoomRatio)}x • $focusStatus • EV $evIndex",
            color = CandidColors.AmberGlow,
            fontFamily = FontFamily.Monospace,
            fontSize = 9.sp,
            maxLines = 1
        )
        if (telemetry != null) {
            val scoreText = telemetry.frameScores.joinToString(" | ") { info ->
                val star = if (info.index == telemetry.bestFrameIndex) "*" else ""
                "${info.sharpnessScore.roundToInt()}$star"
            }
            Text(
                text = "BURST ${telemetry.captureLatencyMs}ms • LAP [$scoreText] • ${telemetry.mergeNote}",
                color = CandidColors.IvoryText,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp,
                maxLines = 1
            )
        } else {
            Text(
                text = "BURST READY (3-FRAME SHARPNESS + LUMA MERGE)",
                color = CandidColors.MutedSilver,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.sp,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun OpticalViewfinderOverlay(
    showGrid: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val margin = w * 0.08f
        val bracketLen = w * 0.08f
        val stroke = 1.6.dp.toPx()
        val lineColor = Color(0x99FFFFFF)

        // Corner frame brackets
        drawLine(lineColor, Offset(margin, margin), Offset(margin + bracketLen, margin), stroke)
        drawLine(lineColor, Offset(margin, margin), Offset(margin, margin + bracketLen), stroke)
        drawLine(lineColor, Offset(w - margin, margin), Offset(w - margin - bracketLen, margin), stroke)
        drawLine(lineColor, Offset(w - margin, margin), Offset(w - margin, margin + bracketLen), stroke)
        drawLine(lineColor, Offset(margin, h - margin), Offset(margin + bracketLen, h - margin), stroke)
        drawLine(lineColor, Offset(margin, h - margin), Offset(margin, h - margin - bracketLen), stroke)
        drawLine(lineColor, Offset(w - margin, h - margin), Offset(w - margin - bracketLen, h - margin), stroke)
        drawLine(lineColor, Offset(w - margin, h - margin), Offset(w - margin, h - margin - bracketLen), stroke)

        if (showGrid) {
            val gridColor = Color(0x44FFFFFF)
            val gridStroke = 1.dp.toPx()
            drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), gridStroke)
            drawLine(gridColor, Offset(w * 2f / 3f, 0f), Offset(w * 2f / 3f, h), gridStroke)
            drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), gridStroke)
            drawLine(gridColor, Offset(0f, h * 2f / 3f), Offset(w, h * 2f / 3f), gridStroke)
        }

        // Center optical crosshair
        val cx = w / 2f
        val cy = h / 2f
        val crossSize = 7.dp.toPx()
        val crossColor = Color(0x88FFFFFF)
        drawLine(crossColor, Offset(cx - crossSize, cy), Offset(cx + crossSize, cy), 1.3.dp.toPx())
        drawLine(crossColor, Offset(cx, cy - crossSize), Offset(cx, cy + crossSize), 1.3.dp.toPx())
    }
}

@Composable
private fun CameraPermissionPrompt(onGrantClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.PhotoCamera,
            contentDescription = null,
            tint = CandidColors.AmberQuartz,
            modifier = Modifier.size(38.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "CAMERA ACCESS REQUIRED",
            color = CandidColors.IvoryText,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Grant camera access to shoot through the optical viewfinder.",
            color = CandidColors.MutedSilver,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(16.dp))
        Button(
            onClick = onGrantClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = CandidColors.AmberQuartz,
                contentColor = Color.Black
            )
        ) {
            Text("ENABLE CAMERA", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun EmptyOrFinishedRollOverlay(
    hasFinishedRoll: Boolean,
    onLoadNewRoll: () -> Unit,
    onViewRolls: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E0E12))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.HourglassTop,
            contentDescription = null,
            tint = CandidColors.AmberQuartz,
            modifier = Modifier.size(36.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = if (hasFinishedRoll) "ROLL COMPLETE (0 / 24)" else "SHUTTER LOCKED",
            color = CandidColors.IvoryText,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Your roll is sealed in the darkroom until 9:00 AM. Load a fresh roll to keep shooting.",
            color = CandidColors.MutedSilver,
            textAlign = TextAlign.Center,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
        Spacer(modifier = Modifier.height(16.dp))
        OutlinedButton(onClick = onViewRolls) {
            Text(
                text = "VIEW ROLLS",
                color = CandidColors.IvoryText,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Button(
            onClick = onLoadNewRoll,
            colors = ButtonDefaults.buttonColors(
                containerColor = CandidColors.AmberQuartz,
                contentColor = Color.Black
            )
        ) {
            Text(
                text = "LOAD ROLL",
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
        }
    }
}
