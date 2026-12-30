package com.mint.scan.ui.camera

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mint.scan.MintScanApp
import com.mint.scan.data.local.PageEntity
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.NormalizedPoint
import com.mint.scan.domain.vision.BitmapUtils
import com.mint.scan.ui.CaptureMode
import com.mint.scan.ui.ScanBatchMode
import com.mint.scan.ui.components.LocalFileImage
import com.mint.scan.ui.theme.MintColors
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private data class LiveQuadOverlay(
    val quad: DocumentQuad,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val confidence: Float
)

/**
 * 光学变焦神经网络扫描相机（专为 Xiaomi 14 影像优化）：
 * - 支持双指捏合无级变焦 + 0.6x / 1x / 2x / 3.2x 快捷硬件焦段切换（拉远 2x 拍书页彻底告别手机阴影！）
 * - 支持点击屏幕对焦测光 + 实时对焦框反馈
 * - 实时运行 4.55MB DocAligner-LCNet100 深度学习模型锁定纸张四角
 * - 顶部/底部支持一键切换单页/连续/证件，以及一键唤起小米系统原生徕卡相机
 */
@Composable
fun CameraScannerScreen(
    captureMode: CaptureMode,
    scanBatchMode: ScanBatchMode,
    pages: List<PageEntity>,
    autoShutterEnabled: Boolean,
    onSelectBatchMode: (ScanBatchMode) -> Unit,
    onSwitchToIdCardMode: () -> Unit,
    onLaunchSystemLeicaCamera: () -> Unit,
    onToggleAutoShutter: (Boolean) -> Unit,
    onCapturedFile: (File, DocumentQuad?) -> Unit,
    onImportUris: (List<android.net.Uri>) -> Unit,
    onOpenReview: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val neuralDetector = remember { (context.applicationContext as MintScanApp).neuralDetector }

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        if (uris.isNotEmpty()) onImportUris(uris)
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var torchOn by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    var liveOverlay by remember { mutableStateOf<LiveQuadOverlay?>(null) }
    var stableCount by remember { mutableStateOf(0) }
    var lastAutoShotMs by remember { mutableLongStateOf(0L) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }

    // 硬件变焦状态（自动适配小米 14 0.6x 超广 / 1x 主摄 / 2x / 3.2x 徕卡长焦）
    var currentZoomRatio by remember { mutableFloatStateOf(1f) }
    var minZoomRatio by remember { mutableFloatStateOf(1f) }
    var maxZoomRatio by remember { mutableFloatStateOf(4f) }
    var focusRingOffset by remember { mutableStateOf<Offset?>(null) }

    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }

    LaunchedEffect(focusRingOffset) {
        if (focusRingOffset != null) {
            delay(900)
            focusRingOffset = null
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            analysisExecutor.shutdown()
        }
    }

    fun applyZoom(target: Float) {
        val cam = boundCamera ?: return
        val clamped = target.coerceIn(minZoomRatio, maxZoomRatio)
        currentZoomRatio = clamped
        cam.cameraControl.setZoomRatio(clamped)
    }

    fun triggerCapture() {
        val capture = imageCapture ?: return
        if (isCapturing) return
        isCapturing = true
        val snapshotLiveQuad = liveOverlay?.quad
        val tmpFile = File(context.cacheDir, "raw_cap_${System.currentTimeMillis()}.jpg")
        val outputOptions = ImageCapture.OutputFileOptions.Builder(tmpFile).build()
        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    isCapturing = false
                    stableCount = 0
                    onCapturedFile(tmpFile, snapshotLiveQuad)
                }

                override fun onError(exception: ImageCaptureException) {
                    isCapturing = false
                    tmpFile.delete()
                }
            }
        )
    }

    LaunchedEffect(torchOn, boundCamera) {
        boundCamera?.cameraControl?.enableTorch(torchOn)
    }

    val isIdMode = captureMode == CaptureMode.ID_CARD_FRONT || captureMode == CaptureMode.ID_CARD_BACK

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MintColors.CameraBg)
    ) {
        if (hasPermission) {
            val previewView = remember {
                PreviewView(context).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            }
            val lastAnalyzeMs = remember { longArrayOf(0L) }
            val analyzing = remember { AtomicBoolean(false) }

            DisposableEffect(lifecycleOwner) {
                val providerFuture = ProcessCameraProvider.getInstance(context)
                val mainExecutor = ContextCompat.getMainExecutor(context)
                providerFuture.addListener({
                    try {
                        val provider = providerFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val capture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                            .build()
                        val resolutionSelector = ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(640, 480),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                )
                            ).build()
                        val analysis = ImageAnalysis.Builder()
                            .setResolutionSelector(resolutionSelector)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build()

                        analysis.setAnalyzer(analysisExecutor) { imageProxy ->
                            val now = System.currentTimeMillis()
                            if (now - lastAnalyzeMs[0] < 160L || !analyzing.compareAndSet(false, true)) {
                                imageProxy.close()
                                return@setAnalyzer
                            }
                            lastAnalyzeMs[0] = now
                            try {
                                val bmp = imageProxyToSmallBitmap(imageProxy)
                                if (bmp != null) {
                                    val srcW = bmp.width
                                    val srcH = bmp.height
                                    // 改用 DocAligner 神经网络直接推理四角，对书页与杂乱桌面极度稳定
                                    val det = neuralDetector.detect(bmp)
                                    bmp.recycle()
                                    mainExecutor.execute {
                                        if (det != null && det.confidence >= 0.35f) {
                                            val prev = liveOverlay
                                            val smoothedQuad = if (prev != null && isQuadClose(prev.quad, det.quad)) {
                                                lerpQuad(prev.quad, det.quad, 0.38f)
                                            } else {
                                                det.quad
                                            }
                                            val isSteady = prev != null && isQuadClose(prev.quad, det.quad)
                                            liveOverlay = LiveQuadOverlay(smoothedQuad, srcW, srcH, det.confidence)
                                            if (isSteady && det.confidence >= 0.52f) {
                                                stableCount++
                                                if (autoShutterEnabled &&
                                                    stableCount >= 4 &&
                                                    System.currentTimeMillis() - lastAutoShotMs > 2200L &&
                                                    !isCapturing
                                                ) {
                                                    lastAutoShotMs = System.currentTimeMillis()
                                                    triggerCapture()
                                                }
                                            } else {
                                                stableCount = 0
                                            }
                                        } else {
                                            liveOverlay = null
                                            stableCount = 0
                                        }
                                    }
                                }
                            } catch (_: Throwable) {
                            } finally {
                                analyzing.set(false)
                                imageProxy.close()
                            }
                        }

                        provider.unbindAll()
                        val cam = provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            preview,
                            capture,
                            analysis
                        )
                        boundCamera = cam
                        imageCapture = capture
                        cam.cameraInfo.zoomState.value?.let { zs ->
                            minZoomRatio = zs.minZoomRatio
                            maxZoomRatio = zs.maxZoomRatio.coerceAtMost(10f)
                            currentZoomRatio = zs.zoomRatio
                        }
                    } catch (_: Throwable) {
                    }
                }, mainExecutor)

                onDispose {
                    try {
                        providerFuture.get().unbindAll()
                    } catch (_: Throwable) {
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, _, zoomChange, _ ->
                            if (abs(zoomChange - 1f) > 0.005f) {
                                applyZoom(currentZoomRatio * zoomChange)
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            focusRingOffset = offset
                            val cam = boundCamera ?: return@detectTapGestures
                            val point = previewView.meteringPointFactory.createPoint(offset.x, offset.y)
                            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            cam.cameraControl.startFocusAndMetering(action)
                        }
                    }
            ) {
                AndroidView(
                    factory = { previewView },
                    modifier = Modifier.fillMaxSize()
                )

                // 单一清爽取景框设计（彻底消除双框重叠困惑）：
                // - 证件模式：仅展示单一居中横向 85.6:54 证件对准框（AI 检测到卡片时四角变薄荷绿确认）
                // - 文档模式：AI 锁定纸张后仅展示单一绿色 AI 识别框；未锁定时仅展示四角极简对准角标
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val topSafe = 104.dp.toPx()
                    val bottomSafe = 232.dp.toPx()
                    val availW = (size.width - 40.dp.toPx()).coerceAtLeast(100f)
                    val availH = (size.height - topSafe - bottomSafe).coerceAtLeast(100f)
                    val overlay = liveOverlay

                    if (isIdMode) {
                        val cardRatio = 85.6f / 54.0f
                        val w = min(availW * 0.92f, availH * 0.54f * cardRatio)
                        val h = w / cardRatio
                        val left = (size.width - w) / 2f
                        val top = topSafe + (availH - h) / 2f
                        val cardRect = ComposeRect(left, top, left + w, top + h)

                        val fullPath = Path().apply { addRect(ComposeRect(0f, 0f, size.width, size.height)) }
                        val holePath = Path().apply { addRect(cardRect) }
                        val scrimPath = Path().apply { op(fullPath, holePath, PathOperation.Difference) }
                        drawPath(scrimPath, color = Color.Black.copy(alpha = 0.44f))

                        val cardLocked = overlay != null
                        val frameColor = if (cardLocked) MintColors.MintBright else Color.White
                        drawRect(
                            color = frameColor.copy(alpha = 0.55f),
                            topLeft = Offset(cardRect.left, cardRect.top),
                            size = cardRect.size,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                        val arm = 24.dp.toPx()
                        val stroke = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round)
                        val brackets = Path().apply {
                            moveTo(cardRect.left, cardRect.top + arm)
                            lineTo(cardRect.left, cardRect.top)
                            lineTo(cardRect.left + arm, cardRect.top)
                            moveTo(cardRect.right - arm, cardRect.top)
                            lineTo(cardRect.right, cardRect.top)
                            lineTo(cardRect.right, cardRect.top + arm)
                            moveTo(cardRect.right, cardRect.bottom - arm)
                            lineTo(cardRect.right, cardRect.bottom)
                            lineTo(cardRect.right - arm, cardRect.bottom)
                            moveTo(cardRect.left + arm, cardRect.bottom)
                            lineTo(cardRect.left, cardRect.bottom)
                            lineTo(cardRect.left, cardRect.bottom - arm)
                        }
                        drawPath(brackets, color = frameColor, style = stroke)
                    } else if (overlay != null && overlay.sourceWidth > 0 && overlay.sourceHeight > 0) {
                        // AI 已识别出纸张：只显示这唯一一个贴合纸张的薄荷绿识别框
                        val srcW = overlay.sourceWidth.toFloat()
                        val srcH = overlay.sourceHeight.toFloat()
                        val fillScale = max(size.width / srcW, size.height / srcH)
                        val scaledW = srcW * fillScale
                        val scaledH = srcH * fillScale
                        val dx = (size.width - scaledW) / 2f
                        val dy = (size.height - scaledH) / 2f

                        fun mapPt(pt: NormalizedPoint): Offset =
                            Offset(dx + pt.x * scaledW, dy + pt.y * scaledH)

                        val tl = mapPt(overlay.quad.topLeft)
                        val tr = mapPt(overlay.quad.topRight)
                        val br = mapPt(overlay.quad.bottomRight)
                        val bl = mapPt(overlay.quad.bottomLeft)

                        val quadPath = Path().apply {
                            moveTo(tl.x, tl.y)
                            lineTo(tr.x, tr.y)
                            lineTo(br.x, br.y)
                            lineTo(bl.x, bl.y)
                            close()
                        }
                        drawPath(quadPath, color = MintColors.MintBright.copy(alpha = 0.14f))
                        drawPath(quadPath, color = MintColors.MintBright, style = Stroke(width = 3.dp.toPx()))
                        listOf(tl, tr, br, bl).forEach { pt ->
                            drawCircle(Color.White, radius = 6.dp.toPx(), center = pt)
                            drawCircle(MintColors.MintPrimary, radius = 3.5.dp.toPx(), center = pt)
                        }
                    } else {
                        // 未检测到纸张时：仅显示极简竖向 A4 四角虚引角标（不画遮罩不画死框）
                        val a4Ratio = 1f / sqrt(2f)
                        val h = min(availH * 0.90f, (availW * 0.90f) / a4Ratio)
                        val w = h * a4Ratio
                        val left = (size.width - w) / 2f
                        val top = topSafe + (availH - h) / 2f
                        val hintRect = ComposeRect(left, top, left + w, top + h)

                        val arm = 22.dp.toPx()
                        val stroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                        val ticks = Path().apply {
                            moveTo(hintRect.left, hintRect.top + arm)
                            lineTo(hintRect.left, hintRect.top)
                            lineTo(hintRect.left + arm, hintRect.top)
                            moveTo(hintRect.right - arm, hintRect.top)
                            lineTo(hintRect.right, hintRect.top)
                            lineTo(hintRect.right, hintRect.top + arm)
                            moveTo(hintRect.right, hintRect.bottom - arm)
                            lineTo(hintRect.right, hintRect.bottom)
                            lineTo(hintRect.right - arm, hintRect.bottom)
                            moveTo(hintRect.left + arm, hintRect.bottom)
                            lineTo(hintRect.left, hintRect.bottom)
                            lineTo(hintRect.left, hintRect.bottom - arm)
                        }
                        drawPath(ticks, color = Color.White.copy(alpha = 0.58f), style = stroke)
                    }

                    // 点击对焦环反馈
                    focusRingOffset?.let { pt ->
                        drawCircle(
                            color = MintColors.MintBright,
                            radius = 30.dp.toPx(),
                            center = pt,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("需要相机权限以启用变焦扫描", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                    colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
                ) {
                    Text("授予相机权限")
                }
            }
        }

        // 顶部状态控制栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.48f))
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }

            Surface(
                color = Color.Black.copy(alpha = 0.56f),
                shape = RoundedCornerShape(999.dp)
            ) {
                val statusText = when (captureMode) {
                    CaptureMode.ID_CARD_FRONT -> "证件正面（人像面）· 放入框内点击拍照"
                    CaptureMode.ID_CARD_BACK -> "证件反面（国徽面）· 放入框内点击拍照"
                    CaptureMode.DOCUMENT -> when {
                        liveOverlay != null -> "已锁定文档边缘 · ${"%.1f".format(currentZoomRatio)}x"
                        else -> "对准文档自动识别 · 双指可缩放"
                    }
                }
                Text(
                    text = statusText,
                    color = if (liveOverlay != null) MintColors.MintBright else Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                IconButton(
                    onClick = onLaunchSystemLeicaCamera,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.48f))
                ) {
                    Icon(Icons.Default.Camera, contentDescription = "调用系统原生相机", tint = MintColors.MintBright)
                }
                IconButton(
                    onClick = { onToggleAutoShutter(!autoShutterEnabled) },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(
                            if (autoShutterEnabled) MintColors.MintPrimary
                            else Color.Black.copy(alpha = 0.48f)
                        )
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = "自动快拍", tint = Color.White)
                }
                IconButton(
                    onClick = { torchOn = !torchOn },
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(
                            if (torchOn) MintColors.WarmAccent
                            else Color.Black.copy(alpha = 0.48f)
                        )
                ) {
                    Icon(
                        if (torchOn) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = "补光灯",
                        tint = Color.White
                    )
                }
            }
        }

        // 底部控制面板：光学焦段胶囊（0.6x / 1x / 2x / 3.2x） + 单页/连续切换 + 快门
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.74f))
                .navigationBarsPadding()
                .padding(top = 10.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 硬件变焦焦段切换条（拉远用 2x/3.2x 拍书页文件，彻底消除手部和手机阴影）
            val zoomPresets = remember(minZoomRatio, maxZoomRatio) {
                buildList {
                    if (minZoomRatio <= 0.7f) add(0.6f)
                    add(1.0f)
                    if (maxZoomRatio >= 2.0f) add(2.0f)
                    if (maxZoomRatio >= 3.2f) add(3.2f) else if (maxZoomRatio >= 3.0f) add(3.0f)
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                zoomPresets.forEach { preset ->
                    val isNear = abs(currentZoomRatio - preset) < 0.25f
                    Surface(
                        color = if (isNear) MintColors.MintPrimary else Color.White.copy(alpha = 0.14f),
                        shape = CircleShape,
                        modifier = Modifier.clickable { applyZoom(preset) }
                    ) {
                        val label = if (preset == preset.toInt().toFloat()) "${preset.toInt()}x" else "${preset}x"
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = if (isNear) FontWeight.ExtraBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 单页（默认） / 连续多页 / 证件拼图 模式切换
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.White.copy(alpha = 0.12f))
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ModePillTab(
                    label = "单页扫描",
                    selected = !isIdMode && scanBatchMode == ScanBatchMode.SINGLE,
                    onClick = { onSelectBatchMode(ScanBatchMode.SINGLE) }
                )
                ModePillTab(
                    label = "连续多页",
                    selected = !isIdMode && scanBatchMode == ScanBatchMode.CONTINUOUS,
                    onClick = { onSelectBatchMode(ScanBatchMode.CONTINUOUS) }
                )
                ModePillTab(
                    label = "证件 1:1",
                    selected = isIdMode,
                    onClick = onSwitchToIdCardMode
                )
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.clickable {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = "导入图片", tint = Color.White)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("相册导入", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
                }

                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .border(4.dp, Color.White, CircleShape)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(if (isCapturing) MintColors.MintBright else Color.White)
                        .clickable(enabled = hasPermission && !isCapturing) { triggerCapture() }
                )

                if (!isIdMode && pages.isNotEmpty()) {
                    val latest = pages.last()
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable { onOpenReview() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .border(2.dp, MintColors.MintBright, RoundedCornerShape(12.dp))
                            ) {
                                LocalFileImage(
                                    path = latest.processedPath ?: latest.originalPath,
                                    contentDescription = "已拍页面",
                                    maxLongEdge = 240,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            Surface(
                                color = MintColors.MintPrimary,
                                shape = CircleShape,
                                modifier = Modifier.align(Alignment.TopEnd)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text("${pages.size}", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.width(2.dp))
                                    Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(11.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("完成(${pages.size}页)", color = MintColors.MintBright, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.clickable { onLaunchSystemLeicaCamera() }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.Camera, contentDescription = "原生相机", tint = MintColors.MintBright)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text("原生相机", color = MintColors.MintBright, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModePillTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) MintColors.MintPrimary else Color.Transparent,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.78f),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

private fun isQuadClose(a: DocumentQuad, b: DocumentQuad): Boolean {
    val pa = a.points()
    val pb = b.points()
    return pa.indices.all { i ->
        abs(pa[i].x - pb[i].x) < 0.05f && abs(pa[i].y - pb[i].y) < 0.05f
    }
}

private fun lerpQuad(a: DocumentQuad, b: DocumentQuad, t: Float): DocumentQuad {
    fun lerpPt(p1: NormalizedPoint, p2: NormalizedPoint) = NormalizedPoint(
        x = p1.x + (p2.x - p1.x) * t,
        y = p1.y + (p2.y - p1.y) * t
    )
    return DocumentQuad(
        topLeft = lerpPt(a.topLeft, b.topLeft),
        topRight = lerpPt(a.topRight, b.topRight),
        bottomRight = lerpPt(a.bottomRight, b.bottomRight),
        bottomLeft = lerpPt(a.bottomLeft, b.bottomLeft)
    )
}

private fun imageProxyToSmallBitmap(image: ImageProxy): Bitmap? {
    if (image.format != ImageFormat.YUV_420_888) return null
    val yBuffer = image.planes[0].buffer
    val uBuffer = image.planes[1].buffer
    val vBuffer = image.planes[2].buffer
    val ySize = yBuffer.remaining()
    val uSize = uBuffer.remaining()
    val vSize = vBuffer.remaining()
    val nv21 = ByteArray(ySize + uSize + vSize)
    yBuffer.get(nv21, 0, ySize)
    vBuffer.get(nv21, ySize, vSize)
    uBuffer.get(nv21, ySize + vSize, uSize)

    val yuv = YuvImage(nv21, ImageFormat.NV21, image.width, image.height, null)
    val out = ByteArrayOutputStream()
    yuv.compressToJpeg(Rect(0, 0, image.width, image.height), 72, out)
    val bytes = out.toByteArray()
    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val rot = image.imageInfo.rotationDegrees
    return if (rot != 0) {
        val rotated = BitmapUtils.rotateBitmap(raw, rot)
        if (rotated !== raw) raw.recycle()
        rotated
    } else {
        raw
    }
}
