package com.mint.scan.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mint.scan.MintScanApp
import com.mint.scan.data.local.DocumentEntity
import com.mint.scan.data.local.PageEntity
import com.mint.scan.data.local.PrivacySettings
import com.mint.scan.data.local.PrivateStorageManager
import com.mint.scan.domain.export.LongImageStitcher
import com.mint.scan.domain.export.PdfComposer
import com.mint.scan.domain.export.ShareDispatcher
import com.mint.scan.domain.model.A4LayoutMode
import com.mint.scan.domain.model.DocumentCategory
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.PdfPageSizeMode
import com.mint.scan.domain.model.PdfQualityPreset
import com.mint.scan.domain.model.ScanFilter
import com.mint.scan.domain.model.WatermarkConfig
import com.mint.scan.domain.vision.BitmapUtils
import com.mint.scan.domain.vision.GoogleModuleState
import com.mint.scan.domain.watermark.WatermarkRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class AppRoute {
    HOME,
    CAMERA,
    REVIEW,
    COMPLETE,
    SETTINGS
}

enum class CaptureMode {
    DOCUMENT,
    ID_CARD_FRONT,
    ID_CARD_BACK
}

enum class ScanBatchMode(val label: String) {
    SINGLE("单页"),
    CONTINUOUS("连续")
}

enum class ExportFormatOption(val title: String, val subtitle: String) {
    PDF("转成 PDF", "多页合成一份标准 PDF，支持压缩与加密"),
    IMAGES_MULTI("多图批量", "不转 PDF，逐页原图批量发送（邮箱/蓝牙/QQ/飞书/TG）"),
    IMAGES_LONG("拼接长图", "不转 PDF，合为单张高清长图（微信好友直发利器）"),
    IMAGE_SINGLE("当前单页", "不转 PDF，仅发送当前预览页高清 JPG")
}

enum class OutboundChannel {
    SYSTEM_APPS,
    EMAIL_DIRECT,
    BLUETOOTH_UNIVERSAL,
    SAF_SAVE
}

data class PendingSafExport(
    val sourceFile: File,
    val suggestedName: String,
    val mimeType: String
)

data class MintUiState(
    val route: AppRoute = AppRoute.HOME,
    val captureMode: CaptureMode = CaptureMode.DOCUMENT,
    val scanBatchMode: ScanBatchMode = ScanBatchMode.SINGLE,
    val activeDocumentId: String? = null,
    val activeDocumentTitle: String = "",
    val selectedPageId: String? = null,
    val searchQuery: String = "",
    val selectedCategory: DocumentCategory = DocumentCategory.ALL,
    val idCardFrontTempPath: String? = null,
    val busyMessage: String? = null,
    val statusBanner: String? = null,
    val showExportSheet: Boolean = false,
    val showWatermarkDialog: Boolean = false,
    val showOcrSheet: Boolean = false,
    val showCornerEditorOnReview: Boolean = false,
    val ocrRunning: Boolean = false,
    val ocrElapsedMs: Long = 0L,
    val ocrAllPagesText: String? = null,
    val watermarkConfig: WatermarkConfig = WatermarkConfig(),
    val pendingSafExport: PendingSafExport? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class MintScanViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as MintScanApp
    private val repo = app.documentRepository
    private val privacyRepo = app.privacyPreferences
    val googleScannerManager = app.googleScannerManager

    val googleModuleState: StateFlow<GoogleModuleState> = googleScannerManager.moduleState

    private val _uiState = MutableStateFlow(MintUiState())
    val uiState: StateFlow<MintUiState> = _uiState.asStateFlow()

    val privacySettings: StateFlow<PrivacySettings> = privacyRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, PrivacySettings())

    val documents: StateFlow<List<DocumentEntity>> = _uiState
        .map { it.selectedCategory.name to it.searchQuery }
        .distinctUntilChanged()
        .flatMapLatest { (category, query) -> repo.observeDocuments(category, query) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activePages: StateFlow<List<PageEntity>> = _uiState
        .map { it.activeDocumentId }
        .distinctUntilChanged()
        .flatMapLatest { docId ->
            if (docId.isNullOrBlank()) flowOf(emptyList()) else repo.observePages(docId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        googleScannerManager.checkAndPreloadModule()
        viewModelScope.launch {
            privacySettings.collect { settings ->
                _uiState.update { current ->
                    current.copy(
                        watermarkConfig = current.watermarkConfig.copy(
                            enabled = settings.defaultWatermarkEnabled,
                            text = settings.defaultWatermarkText
                        )
                    )
                }
            }
        }
    }

    fun retryGoogleModulePreload() {
        googleScannerManager.checkAndPreloadModule()
    }

    /**
     * 接收 Google ML Kit Document Scanner（SCANNER_MODE_FULL）返回的高清页面，自动复原为标准 300DPI 竖版 A4。
     */
    fun onGoogleScanResults(uris: List<Uri>, appendToActiveDoc: Boolean = false) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在复原为标准 300DPI 竖版 A4（共 ${uris.size} 页）…") }
            try {
                val docId = if (appendToActiveDoc && !_uiState.value.activeDocumentId.isNullOrBlank()) {
                    _uiState.value.activeDocumentId!!
                } else {
                    val doc = repo.createDocument(
                        title = PrivateStorageManager.defaultDocumentTitle("AI扫描"),
                        category = "GENERAL"
                    )
                    _uiState.update {
                        it.copy(activeDocumentId = doc.id, activeDocumentTitle = doc.title)
                    }
                    doc.id
                }
                val added = repo.importGoogleScannedUris(docId, uris, A4LayoutMode.SMART_A4)
                _uiState.update {
                    it.copy(
                        route = AppRoute.REVIEW,
                        selectedPageId = added.firstOrNull()?.id ?: it.selectedPageId,
                        showCornerEditorOnReview = false,
                        busyMessage = null,
                        statusBanner = "已完成 AI 扫描并复原为竖版 A4（共 ${added.size} 页）"
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(busyMessage = null, statusBanner = "导入扫描结果失败：${t.message}")
                }
            }
        }
    }

    /**
     * 接收小米系统原生徕卡相机（ACTION_IMAGE_CAPTURE）拍摄的高清原图：
     * 立即运行 DocAligner 4.55MB 神经网络识别四角，并打开带放大镜的绿框确认页，裁剪后自动复原竖版 A4。
     */
    fun onSystemNativeCameraCaptured(file: File) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "AI 神经网络正在精准定位纸张四角…") }
            try {
                val docId = _uiState.value.activeDocumentId ?: repo.createDocument(
                    title = PrivateStorageManager.defaultDocumentTitle("原生精拍"),
                    category = "GENERAL"
                ).also { d ->
                    _uiState.update { it.copy(activeDocumentId = d.id, activeDocumentTitle = d.title) }
                }.id

                val page = repo.enqueueRawImageFile(docId, file)
                repo.processNewPage(page.id)
                _uiState.update {
                    it.copy(
                        route = AppRoute.REVIEW,
                        selectedPageId = page.id,
                        showCornerEditorOnReview = true,
                        busyMessage = null
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(busyMessage = null, statusBanner = "原生相机照片处理失败：${t.message}")
                }
            }
        }
    }

    fun changePageA4Mode(pageId: String, mode: A4LayoutMode) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在切换为「${mode.displayName}」…") }
            repo.reprocessPage(pageId, newA4Mode = mode)
            _uiState.update { it.copy(busyMessage = null) }
        }
    }

    fun togglePageTrimBorders(page: PageEntity) {
        val next = !page.trimBorders
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = if (next) "正在智能去黑边并复原 A4…" else "正在恢复完整边缘…") }
            repo.reprocessPage(page.id, newTrimBorders = next)
            _uiState.update { it.copy(busyMessage = null) }
        }
    }

    fun applyFilterToAllPages(filter: ScanFilter) {
        val docId = _uiState.value.activeDocumentId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在将「${filter.displayName}」应用到全部页面…") }
            repo.applyFilterToAllPages(docId, filter)
            _uiState.update { it.copy(busyMessage = null, statusBanner = "已将「${filter.displayName}」应用到全部页面") }
        }
    }

    fun runOcrOnAllPages() {
        val docId = _uiState.value.activeDocumentId ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(showOcrSheet = true, ocrRunning = true, ocrAllPagesText = null) }
            try {
                val (combined, elapsed) = repo.runOfflineOcrAllPages(docId)
                _uiState.update {
                    it.copy(
                        ocrRunning = false,
                        ocrElapsedMs = elapsed,
                        ocrAllPagesText = combined,
                        statusBanner = if (combined.isBlank()) "整份文档未检测到明显文字" else null
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(ocrRunning = false, statusBanner = "整份 OCR 异常：${t.message}")
                }
            }
        }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectCategory(category: DocumentCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun setScanBatchMode(mode: ScanBatchMode) {
        _uiState.update {
            it.copy(
                scanBatchMode = mode,
                captureMode = CaptureMode.DOCUMENT
            )
        }
    }

    fun navigateToHome() {
        repo.storage.clearShareStagingCache()
        _uiState.update {
            it.copy(
                route = AppRoute.HOME,
                showExportSheet = false,
                showOcrSheet = false,
                showWatermarkDialog = false
            )
        }
    }

    fun navigateToSettings() {
        _uiState.update { it.copy(route = AppRoute.SETTINGS) }
    }

    /**
     * 进入拍摄页时不再提前创建空文档，而是在真正拍下第一张时按需创建，避免返回后在主页留下 0 页空文档。
     */
    fun startNewDocumentScan(batchMode: ScanBatchMode = _uiState.value.scanBatchMode) {
        _uiState.update {
            it.copy(
                route = AppRoute.CAMERA,
                captureMode = CaptureMode.DOCUMENT,
                scanBatchMode = batchMode,
                activeDocumentId = null,
                activeDocumentTitle = "",
                selectedPageId = null,
                idCardFrontTempPath = null
            )
        }
    }

    fun startIdCardCollageScan() {
        _uiState.update {
            it.copy(
                route = AppRoute.CAMERA,
                captureMode = CaptureMode.ID_CARD_FRONT,
                activeDocumentId = null,
                activeDocumentTitle = "",
                idCardFrontTempPath = null,
                statusBanner = "第 1 步：请拍摄证件正面"
            )
        }
    }

    fun continueAddingPagesToActiveDoc() {
        val docId = _uiState.value.activeDocumentId
        if (docId.isNullOrBlank()) {
            startNewDocumentScan(ScanBatchMode.CONTINUOUS)
        } else {
            _uiState.update {
                it.copy(
                    route = AppRoute.CAMERA,
                    captureMode = CaptureMode.DOCUMENT,
                    scanBatchMode = ScanBatchMode.CONTINUOUS
                )
            }
        }
    }

    fun openDocumentForReview(doc: DocumentEntity) {
        viewModelScope.launch {
            val pages = repo.getPages(doc.id)
            if (pages.isEmpty()) {
                // 自动清理历史上损坏的 0 页空文档记录
                repo.deleteDocument(doc.id)
                _uiState.update { it.copy(statusBanner = "该空记录已自动清理，请重新扫描") }
                return@launch
            }
            _uiState.update {
                it.copy(
                    route = AppRoute.REVIEW,
                    activeDocumentId = doc.id,
                    activeDocumentTitle = doc.title,
                    selectedPageId = pages.firstOrNull()?.id
                )
            }
        }
    }

    fun openReviewForActiveDoc(pageId: String? = null) {
        val pages = activePages.value
        val targetId = pageId ?: _uiState.value.selectedPageId ?: pages.firstOrNull()?.id
        if (pages.isEmpty() && _uiState.value.activeDocumentId == null) {
            navigateToHome()
            return
        }
        _uiState.update {
            it.copy(route = AppRoute.REVIEW, selectedPageId = targetId)
        }
    }

    fun finishDocumentToCompleteScreen() {
        if (activePages.value.isEmpty()) {
            navigateToHome()
            return
        }
        _uiState.update {
            it.copy(
                route = AppRoute.COMPLETE,
                showExportSheet = false
            )
        }
    }

    fun setShowCornerEditorOnReview(visible: Boolean) {
        _uiState.update { it.copy(showCornerEditorOnReview = visible) }
    }

    fun onPhotoCaptured(file: File, liveHintQuad: DocumentQuad? = null) {
        val state = _uiState.value
        when (state.captureMode) {
            CaptureMode.DOCUMENT -> {
                val isSingleMode = state.scanBatchMode == ScanBatchMode.SINGLE
                viewModelScope.launch {
                    if (isSingleMode) {
                        _uiState.update { it.copy(busyMessage = "正在识别边缘与裁剪增强…") }
                    }
                    try {
                        val docId = state.activeDocumentId ?: repo.createDocument(
                            title = PrivateStorageManager.defaultDocumentTitle("扫描文档"),
                            category = "GENERAL"
                        ).also { d ->
                            _uiState.update {
                                it.copy(activeDocumentId = d.id, activeDocumentTitle = d.title)
                            }
                        }.id

                        val page = repo.enqueueRawImageFile(docId, file)
                        _uiState.update { it.copy(selectedPageId = page.id) }

                        if (isSingleMode) {
                            // 单页模式：沿实时绿框/三路检测裁剪，并自动打开四角确认界面（类似扫描全能王）
                            repo.processNewPage(page.id, hintQuad = liveHintQuad)
                            _uiState.update {
                                it.copy(
                                    route = AppRoute.REVIEW,
                                    selectedPageId = page.id,
                                    showCornerEditorOnReview = true,
                                    busyMessage = null
                                )
                            }
                        } else {
                            // 连续模式：后台直接沿实时绿框/三路检测异步裁剪，不阻塞连拍
                            launch {
                                repo.processNewPage(page.id, hintQuad = liveHintQuad)
                            }
                        }
                    } catch (t: Throwable) {
                        _uiState.update {
                            it.copy(busyMessage = null, statusBanner = "拍照处理失败：${t.message}")
                        }
                    }
                }
            }
            CaptureMode.ID_CARD_FRONT -> {
                _uiState.update {
                    it.copy(
                        idCardFrontTempPath = file.absolutePath,
                        captureMode = CaptureMode.ID_CARD_BACK,
                        statusBanner = "正面已拍摄！第 2 步：请翻面拍摄证件反面"
                    )
                }
            }
            CaptureMode.ID_CARD_BACK -> {
                val frontPath = state.idCardFrontTempPath
                if (frontPath == null) {
                    _uiState.update { it.copy(captureMode = CaptureMode.ID_CARD_FRONT) }
                    return
                }
                viewModelScope.launch {
                    _uiState.update { it.copy(busyMessage = "正在按 300DPI A4 1:1 比例拼合证件…") }
                    try {
                        val doc = repo.createIdCardCollageDocument(
                            frontPath = frontPath,
                            backPath = file.absolutePath,
                            watermarkConfig = _uiState.value.watermarkConfig
                        )
                        File(frontPath).delete()
                        file.delete()
                        if (doc != null) {
                            val pages = repo.getPages(doc.id)
                            _uiState.update {
                                it.copy(
                                    route = AppRoute.REVIEW,
                                    captureMode = CaptureMode.DOCUMENT,
                                    activeDocumentId = doc.id,
                                    activeDocumentTitle = doc.title,
                                    selectedPageId = pages.firstOrNull()?.id,
                                    idCardFrontTempPath = null,
                                    busyMessage = null,
                                    statusBanner = "身份证 A4 1:1 拼图已生成，可直接加防盗水印并外发"
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(busyMessage = null, statusBanner = "证件拼图失败，请重试")
                            }
                        }
                    } catch (t: Throwable) {
                        _uiState.update {
                            it.copy(busyMessage = null, statusBanner = "拼图异常：${t.message}")
                        }
                    }
                }
            }
        }
    }

    fun importImagesFromPicker(uris: List<Uri>, createNewDoc: Boolean) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在本地导入并校正 ${uris.size} 张图片…") }
            val docId = if (createNewDoc || _uiState.value.activeDocumentId == null) {
                val doc = repo.createDocument(PrivateStorageManager.defaultDocumentTitle("导入文档"))
                _uiState.update { it.copy(activeDocumentId = doc.id, activeDocumentTitle = doc.title) }
                doc.id
            } else {
                _uiState.value.activeDocumentId!!
            }

            var firstPageId: String? = null
            for (uri in uris) {
                val page = repo.enqueueImportedUri(docId, uri)
                if (page != null) {
                    if (firstPageId == null) firstPageId = page.id
                    repo.processNewPage(page.id)
                }
            }
            _uiState.update {
                it.copy(
                    route = AppRoute.REVIEW,
                    selectedPageId = firstPageId ?: it.selectedPageId,
                    busyMessage = null,
                    statusBanner = "已本地导入 ${uris.size} 页"
                )
            }
        }
    }

    fun selectPage(pageId: String) {
        _uiState.update { it.copy(selectedPageId = pageId) }
    }

    fun renameActiveDocument(newTitle: String, category: DocumentCategory? = null) {
        val docId = _uiState.value.activeDocumentId ?: return
        viewModelScope.launch {
            repo.renameDocument(docId, newTitle, category?.name)
            _uiState.update { it.copy(activeDocumentTitle = newTitle.trim().ifEmpty { it.activeDocumentTitle }) }
        }
    }

    fun deleteDocument(documentId: String) {
        viewModelScope.launch {
            repo.deleteDocument(documentId)
            if (_uiState.value.activeDocumentId == documentId) {
                _uiState.update {
                    it.copy(route = AppRoute.HOME, activeDocumentId = null, selectedPageId = null)
                }
            }
        }
    }

    fun changePageFilter(pageId: String, filter: ScanFilter) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在应用「${filter.displayName}」滤镜…") }
            repo.reprocessPage(pageId, newFilter = filter)
            _uiState.update { it.copy(busyMessage = null) }
        }
    }

    fun rotatePage90(page: PageEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在旋转页面…") }
            repo.reprocessPage(page.id, newRotationDegrees = (page.rotationDegrees + 90) % 360)
            _uiState.update { it.copy(busyMessage = null) }
        }
    }

    fun applyManualQuad(pageId: String, quad: DocumentQuad) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在重新透视校正…") }
            repo.reprocessPage(pageId, newQuad = quad)
            _uiState.update { it.copy(busyMessage = null) }
        }
    }

    fun movePage(pageId: String, direction: Int) {
        val docId = _uiState.value.activeDocumentId ?: return
        viewModelScope.launch {
            repo.movePage(docId, pageId, direction)
        }
    }

    fun deletePage(pageId: String) {
        viewModelScope.launch {
            val currentPages = activePages.value
            val idx = currentPages.indexOfFirst { it.id == pageId }
            repo.deletePage(pageId)
            val remaining = currentPages.filterNot { it.id == pageId }
            if (remaining.isEmpty()) {
                _uiState.update {
                    it.copy(route = AppRoute.HOME, activeDocumentId = null, selectedPageId = null)
                }
            } else {
                val nextSelected = remaining[idx.coerceIn(0, remaining.lastIndex)]
                _uiState.update { it.copy(selectedPageId = nextSelected.id) }
            }
        }
    }

    fun updateWatermarkConfig(config: WatermarkConfig) {
        _uiState.update { it.copy(watermarkConfig = config) }
    }

    fun setShowWatermarkDialog(visible: Boolean) {
        _uiState.update { it.copy(showWatermarkDialog = visible) }
    }

    fun setShowExportSheet(visible: Boolean) {
        _uiState.update { it.copy(showExportSheet = visible) }
    }

    fun setShowOcrSheet(visible: Boolean) {
        _uiState.update { it.copy(showOcrSheet = visible) }
    }

    fun runOcrOnPage(pageId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(showOcrSheet = true, ocrRunning = true, ocrAllPagesText = null) }
            try {
                val res = repo.runOfflineOcr(pageId)
                _uiState.update {
                    it.copy(
                        ocrRunning = false,
                        ocrElapsedMs = res?.elapsedMs ?: 0L,
                        ocrAllPagesText = null,
                        statusBanner = if (res == null || res.fullText.isBlank()) "未检测到明显文字" else null
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(ocrRunning = false, statusBanner = "离线 OCR 异常：${t.message}")
                }
            }
        }
    }

    fun quickShareSinglePage(context: Context, page: PageEntity) {
        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在准备高清图片…") }
            try {
                val file = withContext(Dispatchers.IO) {
                    prepareSingleStagedImage(
                        sourcePath = page.processedPath ?: page.originalPath,
                        baseName = "${_uiState.value.activeDocumentTitle.ifBlank { "扫描页" }}_P${page.pageIndex + 1}",
                        watermarkConfig = _uiState.value.watermarkConfig
                    )
                }
                _uiState.update { it.copy(busyMessage = null) }
                ShareDispatcher.shareSingleImage(context, file, file.nameWithoutExtension)
            } catch (t: Throwable) {
                _uiState.update { it.copy(busyMessage = null, statusBanner = "准备分享失败：${t.message}") }
            }
        }
    }

    fun executeExportOrShare(
        context: Context,
        format: ExportFormatOption,
        channel: OutboundChannel,
        filename: String,
        pdfQuality: PdfQualityPreset,
        pdfPageSize: PdfPageSizeMode,
        pdfPassword: String,
        watermarkConfig: WatermarkConfig
    ) {
        val pages = activePages.value.filter { (it.processedPath ?: it.originalPath).isNotBlank() }
        if (pages.isEmpty()) {
            _uiState.update { it.copy(statusBanner = "暂无可导出的扫描页") }
            return
        }
        val safeTitle = PrivateStorageManager.sanitizeFilename(filename.ifBlank { _uiState.value.activeDocumentTitle })
        val selectedPage = pages.firstOrNull { it.id == _uiState.value.selectedPageId } ?: pages.first()
        val allPaths = pages.map { it.processedPath ?: it.originalPath }
        val ocrSummary = pages.map { it.ocrText.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n").take(1200)

        viewModelScope.launch {
            _uiState.update { it.copy(busyMessage = "正在本地合成「${format.title}」…") }
            try {
                val (files, mimeType, allImages) = withContext(Dispatchers.IO) {
                    repo.storage.clearShareStagingCache()
                    when (format) {
                        ExportFormatOption.PDF -> {
                            val pdfFile = repo.storage.createStagingFile(safeTitle, "pdf")
                            PdfComposer.buildPdf(
                                imagePaths = allPaths,
                                destination = pdfFile,
                                qualityPreset = pdfQuality,
                                pageSizeMode = pdfPageSize,
                                watermarkConfig = watermarkConfig,
                                openPassword = pdfPassword
                            )
                            Triple(listOf(pdfFile), "application/pdf", false)
                        }
                        ExportFormatOption.IMAGES_MULTI -> {
                            val staged = allPaths.mapIndexed { idx, path ->
                                prepareSingleStagedImage(
                                    sourcePath = path,
                                    baseName = "${safeTitle}_P${idx + 1}",
                                    watermarkConfig = watermarkConfig
                                )
                            }
                            Triple(staged, "image/jpeg", true)
                        }
                        ExportFormatOption.IMAGES_LONG -> {
                            val longFile = repo.storage.createStagingFile("${safeTitle}_长图", "jpg")
                            LongImageStitcher.stitchVerticalLongImage(
                                imagePaths = allPaths,
                                destination = longFile,
                                watermarkConfig = watermarkConfig
                            )
                            Triple(listOf(longFile), "image/jpeg", true)
                        }
                        ExportFormatOption.IMAGE_SINGLE -> {
                            val singleFile = prepareSingleStagedImage(
                                sourcePath = selectedPage.processedPath ?: selectedPage.originalPath,
                                baseName = "${safeTitle}_P${selectedPage.pageIndex + 1}",
                                watermarkConfig = watermarkConfig
                            )
                            Triple(listOf(singleFile), "image/jpeg", true)
                        }
                    }
                }

                _uiState.update { it.copy(busyMessage = null) }

                when (channel) {
                    OutboundChannel.SYSTEM_APPS -> {
                        val ok = when {
                            !allImages -> ShareDispatcher.sharePdf(context, files.first(), safeTitle)
                            files.size == 1 -> ShareDispatcher.shareSingleImage(context, files.first(), safeTitle)
                            else -> ShareDispatcher.shareMultipleImages(context, files, safeTitle)
                        }
                        if (!ok) {
                            _uiState.update { it.copy(statusBanner = "未找到可接收该文件的应用") }
                        }
                    }
                    OutboundChannel.EMAIL_DIRECT -> {
                        val mailBody = buildString {
                            append("附件为离线扫描件「$safeTitle」（共 ${pages.size} 页）。")
                            if (ocrSummary.isNotBlank()) {
                                append("\n\n--- 离线 OCR 提取摘要 ---\n")
                                append(ocrSummary)
                            }
                        }
                        val ok = ShareDispatcher.shareViaEmail(
                            context = context,
                            files = files,
                            mimeType = mimeType,
                            subject = "扫描文档：$safeTitle",
                            bodyText = mailBody
                        )
                        if (!ok) {
                            _uiState.update { it.copy(statusBanner = "未检测到邮箱应用，请使用通用分享") }
                        }
                    }
                    OutboundChannel.BLUETOOTH_UNIVERSAL -> {
                        val ok = ShareDispatcher.shareViaBluetoothOrUniversal(
                            context = context,
                            files = files,
                            allImages = allImages,
                            subject = safeTitle
                        )
                        if (!ok) {
                            _uiState.update { it.copy(statusBanner = "无法打开蓝牙/通用分享通道") }
                        }
                    }
                    OutboundChannel.SAF_SAVE -> {
                        val targetFile = files.first()
                        _uiState.update {
                            it.copy(
                                pendingSafExport = PendingSafExport(
                                    sourceFile = targetFile,
                                    suggestedName = targetFile.name,
                                    mimeType = mimeType
                                )
                            )
                        }
                    }
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(busyMessage = null, statusBanner = "合成或发送失败：${t.message}")
                }
            }
        }
    }

    fun completeSafSave(context: Context, targetUri: Uri?) {
        val pending = _uiState.value.pendingSafExport
        _uiState.update { it.copy(pendingSafExport = null) }
        if (pending == null || targetUri == null) return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                ShareDispatcher.copyFileToSafUri(context, pending.sourceFile, targetUri)
            }
            _uiState.update {
                it.copy(statusBanner = if (ok) "已安全保存：${pending.suggestedName}" else "保存失败，请重试")
            }
        }
    }

    fun updateFlagSecure(enabled: Boolean) {
        viewModelScope.launch { privacyRepo.setFlagSecure(enabled) }
    }

    fun updateBiometricLock(enabled: Boolean) {
        viewModelScope.launch { privacyRepo.setBiometricLock(enabled) }
    }

    fun updateDefaultWatermark(enabled: Boolean, text: String) {
        viewModelScope.launch { privacyRepo.setDefaultWatermark(enabled, text) }
    }

    fun updateAutoShutter(enabled: Boolean) {
        viewModelScope.launch { privacyRepo.setAutoShutter(enabled) }
    }

    fun clearAllTempCaches(): Long {
        val reclaimed = repo.storage.clearShareStagingCache()
        BitmapUtils.evictAllThumbnails()
        _uiState.update { it.copy(statusBanner = "已彻底清空临时外发缓存") }
        return reclaimed
    }

    fun storageStats(): Pair<Long, Long> =
        repo.storage.calculateVaultSizeBytes() to repo.storage.calculateCacheSizeBytes()

    private fun prepareSingleStagedImage(
        sourcePath: String,
        baseName: String,
        watermarkConfig: WatermarkConfig
    ): File {
        val dest = repo.storage.createStagingFile(baseName, "jpg")
        val bmp = BitmapUtils.decodeFileSampled(sourcePath, maxLongEdge = 2480)
            ?: error("无法读取扫描图片")
        try {
            val finalBmp = if (watermarkConfig.enabled && watermarkConfig.text.isNotBlank()) {
                WatermarkRenderer.applyWatermark(bmp, watermarkConfig)
            } else {
                bmp
            }
            try {
                return BitmapUtils.saveJpeg(finalBmp, dest, quality = 92)
            } finally {
                if (finalBmp !== bmp) finalBmp.recycle()
            }
        } finally {
            bmp.recycle()
        }
    }
}
