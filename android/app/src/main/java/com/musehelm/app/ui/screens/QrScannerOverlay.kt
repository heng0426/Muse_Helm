package com.musehelm.app.ui.screens

import android.annotation.SuppressLint
import android.util.Size
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.ZoomState
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt

internal object QrZoomLogic {
    const val MAX_SLIDER_ZOOM = 8f
    const val MAX_PINCH_ZOOM = 10f

    fun buildZoomPresets(minZoom: Float, maxZoom: Float): List<Float> {
        if (maxZoom <= 1.05f) return emptyList()
        val safeMin = minZoom.coerceAtLeast(0.5f)
        val candidates = listOf(1f, 2f, 3f, 5f)
        val presets = candidates
            .filter { it >= safeMin - 0.05f && it <= maxZoom + 0.05f }
            .map { it.coerceIn(safeMin, maxZoom) }
            .toMutableList()
        if (presets.size == 1 && maxZoom > 1.25f) {
            val top = ((maxZoom * 10f).roundToInt() / 10f).coerceIn(safeMin, maxZoom)
            if (abs(top - presets.first()) >= 0.2f) {
                presets.add(top)
            }
        }
        return presets.distinctBy { (it * 10f).roundToInt() }
    }

    fun clampPinchZoom(
        currentZoom: Float,
        scaleFactor: Float,
        minZoom: Float,
        maxZoom: Float,
    ): Float {
        val safeMin = minZoom.coerceAtLeast(0.5f)
        val safeMax = maxZoom.coerceAtMost(MAX_PINCH_ZOOM).coerceAtLeast(safeMin)
        return (currentZoom * scaleFactor).coerceIn(safeMin, safeMax)
    }

    fun nextDoubleTapZoom(currentZoom: Float, minZoom: Float, maxZoom: Float): Float {
        val safeMin = minZoom.coerceAtLeast(0.5f)
        val safeMax = maxZoom.coerceAtLeast(safeMin)
        val base = 1f.coerceIn(safeMin, safeMax)
        if (safeMax <= base + 0.1f) return base
        return if (currentZoom < 1.8f) {
            2f.coerceAtMost(safeMax)
        } else {
            base
        }
    }

    fun formatZoomLabel(ratio: Float): String {
        val roundedTenth = (ratio * 10f).roundToInt()
        return if (roundedTenth % 10 == 0) {
            "${roundedTenth / 10}×"
        } else {
            String.format(Locale.US, "%.1f×", roundedTenth / 10f)
        }
    }

    fun extractTightLumaPlane(
        src: ByteArray,
        width: Int,
        height: Int,
        rowStride: Int,
    ): ByteArray {
        val expected = width * height
        if (rowStride == width && src.size >= expected) {
            return if (src.size == expected) src else src.copyOf(expected)
        }
        val out = ByteArray(expected)
        for (row in 0 until height) {
            val srcOffset = row * rowStride
            if (srcOffset >= src.size) break
            val toCopy = minOf(width, src.size - srcOffset)
            System.arraycopy(src, srcOffset, out, row * width, toCopy)
        }
        return out
    }
}

/**
 * Pure offline CameraX + ZXing QR scanner with zero Google Play Services (GMS) dependency.
 * Supports pinch-to-zoom, quick zoom presets, fine slider, double-tap zoom toggle, and tap-to-focus.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun QrScannerOverlay(
    onScanned: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val executor = remember { Executors.newSingleThreadExecutor() }

    var handled by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var zoomRatio by remember { mutableFloatStateOf(1f) }
    var minZoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoomRatio by remember { mutableFloatStateOf(1f) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }
    var focusSeq by remember { mutableIntStateOf(0) }

    val latestCamera by rememberUpdatedState(boundCamera)
    val latestZoom by rememberUpdatedState(zoomRatio)
    val latestMinZoom by rememberUpdatedState(minZoomRatio)
    val latestMaxZoom by rememberUpdatedState(maxZoomRatio)

    LaunchedEffect(focusSeq) {
        if (focusPoint != null) {
            delay(850L)
            focusPoint = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { boundProvider?.unbindAll() }
            executor.shutdown()
        }
    }

    fun applyZoom(target: Float) {
        val cam = latestCamera ?: return
        val safeMin = latestMinZoom.coerceAtLeast(0.5f)
        val safeMax = latestMaxZoom.coerceAtLeast(safeMin)
        val clamped = target.coerceIn(safeMin, safeMax)
        zoomRatio = clamped
        cam.cameraControl.setZoomRatio(clamped)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        val finderSize = minOf(230.dp, maxHeight * 0.44f, maxWidth * 0.68f)

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val previewView = PreviewView(ctx)

                val scaleDetector = ScaleGestureDetector(
                    ctx,
                    object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        override fun onScale(detector: ScaleGestureDetector): Boolean {
                            val next = QrZoomLogic.clampPinchZoom(
                                currentZoom = latestZoom,
                                scaleFactor = detector.scaleFactor,
                                minZoom = latestMinZoom,
                                maxZoom = latestMaxZoom,
                            )
                            applyZoom(next)
                            return true
                        }
                    },
                )

                val tapDetector = GestureDetector(
                    ctx,
                    object : GestureDetector.SimpleOnGestureListener() {
                        override fun onDown(e: MotionEvent): Boolean = true

                        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                            val cam = latestCamera ?: return false
                            val point = previewView.meteringPointFactory.createPoint(e.x, e.y)
                            val action = FocusMeteringAction.Builder(
                                point,
                                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE,
                            )
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            cam.cameraControl.startFocusAndMetering(action)
                            focusPoint = Offset(e.x, e.y)
                            focusSeq += 1
                            return true
                        }

                        override fun onDoubleTap(e: MotionEvent): Boolean {
                            val next = QrZoomLogic.nextDoubleTapZoom(
                                currentZoom = latestZoom,
                                minZoom = latestMinZoom,
                                maxZoom = latestMaxZoom,
                            )
                            applyZoom(next)
                            return true
                        }
                    },
                )

                previewView.setOnTouchListener { _, event ->
                    val scaled = scaleDetector.onTouchEvent(event)
                    val tapped = if (!scaleDetector.isInProgress) tapDetector.onTouchEvent(event) else false
                    scaled || tapped
                }

                val future = ProcessCameraProvider.getInstance(ctx)
                future.addListener({
                    val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                    boundProvider = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val reader = MultiFormatReader().apply {
                        setHints(
                            mapOf(
                                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                                DecodeHintType.TRY_HARDER to true,
                            ),
                        )
                    }
                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 720),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build()
                    val analysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                        .also { ia ->
                            ia.setAnalyzer(executor) { imageProxy ->
                                if (!handled) {
                                    val plane = imageProxy.planes.firstOrNull()
                                    if (plane != null) {
                                        val buf = plane.buffer
                                        val raw = ByteArray(buf.remaining())
                                        buf.get(raw)
                                        val tight = QrZoomLogic.extractTightLumaPlane(
                                            src = raw,
                                            width = imageProxy.width,
                                            height = imageProxy.height,
                                            rowStride = plane.rowStride,
                                        )
                                        val source = PlanarYUVLuminanceSource(
                                            tight,
                                            imageProxy.width,
                                            imageProxy.height,
                                            0,
                                            0,
                                            imageProxy.width,
                                            imageProxy.height,
                                            false,
                                        )
                                        val bitmap = BinaryBitmap(HybridBinarizer(source))
                                        val result = runCatching { reader.decodeWithState(bitmap) }.getOrNull()
                                        if (result != null && result.text.isNotBlank()) {
                                            handled = true
                                            ContextCompat.getMainExecutor(ctx).execute {
                                                onScanned(result.text)
                                            }
                                        }
                                        reader.reset()
                                    }
                                }
                                imageProxy.close()
                            }
                        }

                    runCatching {
                        provider.unbindAll()
                        val cam = provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            analysis,
                        )
                        boundCamera = cam
                        val zoomObserver = Observer<ZoomState> { zs ->
                            if (zs != null) {
                                minZoomRatio = zs.minZoomRatio
                                maxZoomRatio = zs.maxZoomRatio
                                zoomRatio = zs.zoomRatio
                            }
                        }
                        cam.cameraInfo.zoomState.observe(lifecycleOwner, zoomObserver)
                        cam.cameraInfo.zoomState.value?.let { initState ->
                            val initial = 1f.coerceIn(initState.minZoomRatio, initState.maxZoomRatio)
                            cam.cameraControl.setZoomRatio(initial)
                        }
                    }
                }, ContextCompat.getMainExecutor(ctx))
                previewView
            },
        )

        // Tap-to-focus transient ring
        val fp = focusPoint
        AnimatedVisibility(
            visible = fp != null,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            if (fp != null) {
                val ringPx = with(density) { 64.dp.roundToPx() }
                Box(
                    modifier = Modifier
                        .offset { IntOffset((fp.x - ringPx / 2f).roundToInt(), (fp.y - ringPx / 2f).roundToInt()) }
                        .size(64.dp)
                        .border(2.dp, Color(0xFF818CF8), CircleShape),
                )
            }
        }

        // Centered Finder Frame
        Box(
            modifier = Modifier
                .size(finderSize)
                .align(Alignment.Center)
                .clip(RoundedCornerShape(28.dp))
                .border(3.dp, Color(0xFF818CF8), RoundedCornerShape(28.dp)),
        )

        val presets = remember(minZoomRatio, maxZoomRatio) {
            QrZoomLogic.buildZoomPresets(minZoomRatio, maxZoomRatio)
        }
        val sliderMin = minZoomRatio.coerceAtLeast(0.5f)
        val sliderMax = maxZoomRatio.coerceAtMost(QrZoomLogic.MAX_SLIDER_ZOOM).coerceAtLeast(sliderMin)

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (presets.isNotEmpty() && sliderMax > sliderMin + 0.05f) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 340.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        presets.forEach { preset ->
                            val selected = abs(zoomRatio - preset) < 0.16f
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) Color(0xFF818CF8) else Color.White.copy(alpha = 0.14f),
                                    )
                                    .clickable { applyZoom(preset) }
                                    .padding(horizontal = 13.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = QrZoomLogic.formatZoomLabel(preset),
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(
                            onClick = { applyZoom(zoomRatio - 0.5f) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Remove,
                                contentDescription = "缩小",
                                tint = Color.White.copy(alpha = 0.9f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Slider(
                            value = zoomRatio.coerceIn(sliderMin, sliderMax),
                            onValueChange = { applyZoom(it) },
                            valueRange = sliderMin..sliderMax,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color(0xFF818CF8),
                                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                            ),
                        )
                        IconButton(
                            onClick = { applyZoom(zoomRatio + 0.5f) },
                            modifier = Modifier.size(30.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "放大",
                                tint = Color.White.copy(alpha = 0.9f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = QrZoomLogic.formatZoomLabel(zoomRatio),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.widthIn(min = 34.dp),
                        )
                    }
                }
            }

            Text(
                text = "对准 Windows 端 Muse Helm 配对二维码",
                color = Color.White,
                fontSize = 13.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }

        IconButton(
            onClick = onClose,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(16.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.Black.copy(alpha = 0.55f)),
        ) {
            Icon(Icons.Rounded.Close, contentDescription = "关闭扫码", tint = Color.White)
        }
    }
}
