package com.mint.scan

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.mint.scan.ui.AppRoute
import com.mint.scan.ui.MintScanViewModel
import com.mint.scan.ui.ScanBatchMode
import com.mint.scan.ui.camera.CameraScannerScreen
import com.mint.scan.ui.complete.ScanCompleteScreen
import com.mint.scan.ui.export.ExportShareSheet
import com.mint.scan.ui.home.HomeScreen
import com.mint.scan.ui.review.ReviewWorkspaceScreen
import com.mint.scan.ui.settings.SettingsScreen
import com.mint.scan.ui.theme.MintColors
import com.mint.scan.ui.theme.MintScanTheme
import java.io.File

class MainActivity : FragmentActivity() {

    private val viewModel: MintScanViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            MintScanTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val privacySettings by viewModel.privacySettings.collectAsStateWithLifecycle()
                val googleModuleState by viewModel.googleModuleState.collectAsStateWithLifecycle()
                val documents by viewModel.documents.collectAsStateWithLifecycle()
                val activePages by viewModel.activePages.collectAsStateWithLifecycle()
                val context = LocalContext.current

                var unlocked by remember { mutableStateOf(false) }
                var googleAppendMode by remember { mutableStateOf(false) }
                var pendingNativeCameraFile by remember { mutableStateOf<File?>(null) }

                // Google ML Kit Document Scanner（SCANNER_MODE_FULL）结果接收器
                val googleScanLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartIntentSenderForResult()
                ) { result ->
                    if (result.resultCode == Activity.RESULT_OK) {
                        val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                        val uris = scanResult?.pages?.map { it.imageUri }.orEmpty()
                        if (uris.isNotEmpty()) {
                            viewModel.onGoogleScanResults(uris, appendToActiveDoc = googleAppendMode)
                        }
                    }
                }

                // 小米系统原生徕卡相机（ACTION_IMAGE_CAPTURE）启动器：满血硬件变焦与画质
                val systemCameraLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.TakePicture()
                ) { success ->
                    val file = pendingNativeCameraFile
                    pendingNativeCameraFile = null
                    if (success && file != null && file.exists() && file.length() > 0) {
                        viewModel.onSystemNativeCameraCaptured(file)
                    } else {
                        file?.delete()
                    }
                }

                fun launchGoogleAiScanner(batchMode: ScanBatchMode, appendToActive: Boolean = false) {
                    googleAppendMode = appendToActive
                    viewModel.googleScannerManager.requestScanIntent(
                        activity = this@MainActivity,
                        singlePage = batchMode == ScanBatchMode.SINGLE,
                        onReady = { intentSender ->
                            googleScanLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                        },
                        onError = { errMsg ->
                            Toast.makeText(
                                context,
                                "$errMsg，已自动切换为内置变焦神经网络相机",
                                Toast.LENGTH_LONG
                            ).show()
                            viewModel.startNewDocumentScan(batchMode)
                        }
                    )
                }

                fun launchSystemLeicaCamera() {
                    try {
                        val app = context.applicationContext as MintScanApp
                        val outFile = File(app.storage.exportsDir, "leica_cap_${System.currentTimeMillis()}.jpg")
                        pendingNativeCameraFile = outFile
                        val uri = FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.fileprovider",
                            outFile
                        )
                        systemCameraLauncher.launch(uri)
                    } catch (t: Throwable) {
                        Toast.makeText(context, "唤起系统相机失败：${t.message}", Toast.LENGTH_SHORT).show()
                    }
                }

                // 动态绑定 FLAG_SECURE（防截屏与多任务后台缩略图泄露）
                LaunchedEffect(privacySettings.flagSecureEnabled) {
                    if (privacySettings.flagSecureEnabled) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }

                LaunchedEffect(uiState.statusBanner) {
                    uiState.statusBanner?.let { msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        viewModel.clearBanner()
                    }
                }

                val pendingSaf = uiState.pendingSafExport
                val safLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument(pendingSaf?.mimeType ?: "*/*")
                ) { uri ->
                    viewModel.completeSafSave(context, uri)
                }
                LaunchedEffect(pendingSaf) {
                    if (pendingSaf != null) {
                        safLauncher.launch(pendingSaf.suggestedName)
                    }
                }

                val locked = privacySettings.biometricLockEnabled && !unlocked
                LaunchedEffect(locked) {
                    if (locked) {
                        promptBiometricUnlock { success ->
                            if (success) unlocked = true
                        }
                    }
                }

                if (locked) {
                    BiometricLockOverlay(
                        onRetry = {
                            promptBiometricUnlock { success ->
                                if (success) unlocked = true
                            }
                        }
                    )
                    return@MintScanTheme
                }

                BackHandler(enabled = uiState.route != AppRoute.HOME) {
                    when (uiState.route) {
                        AppRoute.CAMERA -> {
                            if (activePages.isNotEmpty() && uiState.activeDocumentId != null) {
                                viewModel.openReviewForActiveDoc()
                            } else {
                                viewModel.navigateToHome()
                            }
                        }
                        AppRoute.REVIEW, AppRoute.COMPLETE, AppRoute.SETTINGS -> viewModel.navigateToHome()
                        AppRoute.HOME -> Unit
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    when (uiState.route) {
                        AppRoute.HOME -> HomeScreen(
                            documents = documents,
                            searchQuery = uiState.searchQuery,
                            selectedCategory = uiState.selectedCategory,
                            scanBatchMode = uiState.scanBatchMode,
                            googleModuleState = googleModuleState,
                            onRetryGooglePreload = viewModel::retryGoogleModulePreload,
                            onSearchQueryChange = viewModel::updateSearchQuery,
                            onCategorySelected = viewModel::selectCategory,
                            onSelectBatchMode = viewModel::setScanBatchMode,
                            onStartGoogleAiScan = { mode -> launchGoogleAiScanner(mode, appendToActive = false) },
                            onStartZoomCameraScan = { mode -> viewModel.startNewDocumentScan(mode) },
                            onLaunchSystemLeicaCamera = { launchSystemLeicaCamera() },
                            onStartIdCardScan = viewModel::startIdCardCollageScan,
                            onImportPhotos = { uris -> viewModel.importImagesFromPicker(uris, createNewDoc = true) },
                            onOpenDocument = viewModel::openDocumentForReview,
                            onDeleteDocument = viewModel::deleteDocument,
                            onOpenSettings = viewModel::navigateToSettings
                        )

                        AppRoute.CAMERA -> CameraScannerScreen(
                            captureMode = uiState.captureMode,
                            scanBatchMode = uiState.scanBatchMode,
                            pages = activePages,
                            autoShutterEnabled = privacySettings.autoShutterEnabled,
                            onSelectBatchMode = viewModel::setScanBatchMode,
                            onSwitchToIdCardMode = viewModel::startIdCardCollageScan,
                            onLaunchSystemLeicaCamera = { launchSystemLeicaCamera() },
                            onToggleAutoShutter = viewModel::updateAutoShutter,
                            onCapturedFile = { file, liveQuad -> viewModel.onPhotoCaptured(file, liveQuad) },
                            onImportUris = { uris -> viewModel.importImagesFromPicker(uris, createNewDoc = false) },
                            onOpenReview = { viewModel.openReviewForActiveDoc() },
                            onBack = {
                                if (activePages.isNotEmpty()) viewModel.openReviewForActiveDoc()
                                else viewModel.navigateToHome()
                            }
                        )

                        AppRoute.REVIEW -> ReviewWorkspaceScreen(
                            documentTitle = uiState.activeDocumentTitle,
                            pages = activePages,
                            selectedPageId = uiState.selectedPageId,
                            watermarkConfig = uiState.watermarkConfig,
                            showCornerEditor = uiState.showCornerEditorOnReview,
                            showWatermarkDialog = uiState.showWatermarkDialog,
                            showOcrSheet = uiState.showOcrSheet,
                            ocrRunning = uiState.ocrRunning,
                            ocrElapsedMs = uiState.ocrElapsedMs,
                            ocrAllPagesText = uiState.ocrAllPagesText,
                            onBackHome = viewModel::navigateToHome,
                            onRenameDocument = { title -> viewModel.renameActiveDocument(title) },
                            onAddMorePages = { viewModel.continueAddingPagesToActiveDoc() },
                            onSelectPage = viewModel::selectPage,
                            onChangeFilter = viewModel::changePageFilter,
                            onApplyFilterToAll = viewModel::applyFilterToAllPages,
                            onChangeA4Mode = viewModel::changePageA4Mode,
                            onToggleTrimBorders = viewModel::togglePageTrimBorders,
                            onRotatePage = viewModel::rotatePage90,
                            onToggleCornerEditor = viewModel::setShowCornerEditorOnReview,
                            onApplyCorners = viewModel::applyManualQuad,
                            onMovePage = viewModel::movePage,
                            onDeletePage = viewModel::deletePage,
                            onQuickSharePage = { page -> viewModel.quickShareSinglePage(context, page) },
                            onOpenExportSheet = { viewModel.setShowExportSheet(true) },
                            onFinishDocument = viewModel::finishDocumentToCompleteScreen,
                            onToggleWatermarkDialog = viewModel::setShowWatermarkDialog,
                            onUpdateWatermark = viewModel::updateWatermarkConfig,
                            onRunOcr = viewModel::runOcrOnPage,
                            onRunOcrAllPages = viewModel::runOcrOnAllPages,
                            onDismissOcrSheet = { viewModel.setShowOcrSheet(false) }
                        )

                        AppRoute.COMPLETE -> ScanCompleteScreen(
                            documentTitle = uiState.activeDocumentTitle,
                            pages = activePages,
                            onExportOrShare = { viewModel.setShowExportSheet(true) },
                            onContinueEdit = { viewModel.openReviewForActiveDoc() },
                            onStartNewScan = { viewModel.startNewDocumentScan(uiState.scanBatchMode) },
                            onOpenVaultHome = viewModel::navigateToHome
                        )

                        AppRoute.SETTINGS -> {
                            val (vaultBytes, cacheBytes) = remember(uiState.statusBanner) {
                                viewModel.storageStats()
                            }
                            SettingsScreen(
                                settings = privacySettings,
                                vaultSizeBytes = vaultBytes,
                                cacheSizeBytes = cacheBytes,
                                onToggleFlagSecure = viewModel::updateFlagSecure,
                                onToggleBiometric = viewModel::updateBiometricLock,
                                onToggleAutoShutter = viewModel::updateAutoShutter,
                                onSaveDefaultWatermark = viewModel::updateDefaultWatermark,
                                onClearCaches = { viewModel.clearAllTempCaches() },
                                onBack = viewModel::navigateToHome
                            )
                        }
                    }

                    if (uiState.showExportSheet) {
                        ExportShareSheet(
                            defaultFilename = uiState.activeDocumentTitle.ifBlank { "薄荷扫描文档" },
                            pageCount = activePages.size,
                            watermarkConfig = uiState.watermarkConfig,
                            onDismiss = { viewModel.setShowExportSheet(false) },
                            onUpdateWatermark = viewModel::updateWatermarkConfig,
                            onExecute = { format, channel, filename, quality, pageSize, password, wm ->
                                viewModel.executeExportOrShare(
                                    context = context,
                                    format = format,
                                    channel = channel,
                                    filename = filename,
                                    pdfQuality = quality,
                                    pdfPageSize = pageSize,
                                    pdfPassword = password,
                                    watermarkConfig = wm
                                )
                            }
                        )
                    }

                    uiState.busyMessage?.let { msg ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.56f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Surface(
                                color = Color.White,
                                shape = RoundedCornerShape(20.dp),
                                shadowElevation = 10.dp
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    CircularProgressIndicator(color = MintColors.MintPrimary)
                                    Text(msg, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MintColors.Ink)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun promptBiometricUnlock(onResult: (Boolean) -> Unit) {
        val manager = BiometricManager.from(this)
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            onResult(true)
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onResult(true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onResult(false)
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("解锁薄荷扫描文档库")
            .setSubtitle("保护你的证件与私密扫描件")
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(info)
    }
}

@Composable
private fun BiometricLockOverlay(onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MintColors.PaperBg)
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Default.Fingerprint,
            contentDescription = null,
            tint = MintColors.MintPrimary,
            modifier = Modifier.size(64.dp)
        )
        Spacer(Modifier.height(16.dp))
        Text("薄荷扫描已锁定", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = MintColors.Ink)
        Spacer(Modifier.height(8.dp))
        Text("请通过本机指纹、面容或锁屏密码解锁", fontSize = 13.sp, color = MintColors.Muted)
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = onRetry,
            colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("立即解锁")
        }
    }
}
