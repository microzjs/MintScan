package com.mint.scan.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.mint.scan.data.local.DocumentDao
import com.mint.scan.data.local.DocumentEntity
import com.mint.scan.data.local.PageEntity
import com.mint.scan.data.local.PrivateStorageManager
import com.mint.scan.domain.collage.IdCardCollageEngine
import com.mint.scan.domain.model.A4LayoutMode
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.PageStatus
import com.mint.scan.domain.model.ScanFilter
import com.mint.scan.domain.model.WatermarkConfig
import com.mint.scan.domain.ocr.OcrResult
import com.mint.scan.domain.ocr.OfflineOcrEngine
import com.mint.scan.domain.vision.A4Restorer
import com.mint.scan.domain.vision.BitmapUtils
import com.mint.scan.domain.vision.DocumentVisionEngine
import com.mint.scan.domain.vision.ImageEnhancer
import com.mint.scan.domain.vision.NeuralDocumentDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class DocumentRepository(
    private val context: Context,
    private val dao: DocumentDao,
    val storage: PrivateStorageManager,
    private val ocrEngine: OfflineOcrEngine,
    private val neuralDetector: NeuralDocumentDetector
) {

    fun observeDocuments(category: String, query: String): Flow<List<DocumentEntity>> =
        dao.observeFilteredDocuments(category, query)

    fun observePages(documentId: String): Flow<List<PageEntity>> =
        dao.observePages(documentId)

    suspend fun getDocument(documentId: String): DocumentEntity? =
        dao.getDocumentById(documentId)

    suspend fun getPages(documentId: String): List<PageEntity> =
        dao.getPages(documentId)

    suspend fun createDocument(
        title: String = PrivateStorageManager.defaultDocumentTitle(),
        category: String = "GENERAL"
    ): DocumentEntity = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val doc = DocumentEntity(
            id = PrivateStorageManager.newId(),
            title = title,
            category = category,
            createdAt = now,
            updatedAt = now
        )
        dao.upsertDocument(doc)
        doc
    }

    suspend fun renameDocument(documentId: String, newTitle: String, category: String? = null) =
        withContext(Dispatchers.IO) {
            val doc = dao.getDocumentById(documentId) ?: return@withContext
            val clean = newTitle.trim().ifEmpty { doc.title }
            dao.updateDocument(
                doc.copy(
                    title = clean,
                    category = category ?: doc.category,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

    suspend fun deleteDocument(documentId: String) = withContext(Dispatchers.IO) {
        dao.deleteDocumentById(documentId)
        storage.deleteDocumentFiles(documentId)
        BitmapUtils.evictAllThumbnails()
    }

    /**
     * 接收 Google ML Kit Document Scanner（SCANNER_MODE_FULL）返回的高清已裁边图片：
     * 1. 保存至应用私有沙箱
     * 2. 自动通过 A4Restorer 复原为标准 300 DPI 竖版 A4（2480 x 3508）
     * 3. 保留原始扫描件作为非破坏性底图，后续在编辑页仍可切换智能增亮/黑白/铺满A4/加防盗水印/离线OCR
     */
    suspend fun importGoogleScannedUris(
        documentId: String,
        uris: List<Uri>,
        a4Mode: A4LayoutMode = A4LayoutMode.SMART_A4
    ): List<PageEntity> = withContext(Dispatchers.Default) {
        val existingCount = dao.getPages(documentId).size
        val created = ArrayList<PageEntity>(uris.size)

        uris.forEachIndexed { idx, uri ->
            val pageId = PrivateStorageManager.newId()
            val origFile = storage.createOriginalFile(documentId, pageId)
            val copied = storage.copyUriToFile(uri, origFile)
            if (!copied) return@forEachIndexed

            val (origW, origH) = BitmapUtils.readImageDimensions(origFile.absolutePath)
            val decoded = BitmapUtils.decodeFileSampled(origFile.absolutePath, maxLongEdge = 2800)
            val procFile = storage.createProcessedFile(documentId, pageId)

            var outW = origW.coerceAtLeast(1)
            var outH = origH.coerceAtLeast(1)
            if (decoded != null) {
                try {
                    val a4Bitmap = A4Restorer.restoreToPortraitA4(
                        croppedPage = decoded,
                        mode = a4Mode,
                        trimDarkBorders = true
                    )
                    try {
                        BitmapUtils.saveJpeg(a4Bitmap, procFile, quality = 93)
                        outW = a4Bitmap.width
                        outH = a4Bitmap.height
                    } finally {
                        if (a4Bitmap !== decoded) a4Bitmap.recycle()
                    }
                } finally {
                    decoded.recycle()
                }
            } else {
                origFile.copyTo(procFile, overwrite = true)
            }

            val page = PageEntity(
                id = pageId,
                documentId = documentId,
                pageIndex = existingCount + created.size,
                originalPath = origFile.absolutePath,
                processedPath = procFile.absolutePath,
                originalWidth = origW.coerceAtLeast(1),
                originalHeight = origH.coerceAtLeast(1),
                processedWidth = outW,
                processedHeight = outH,
                quadSerialized = DocumentQuad.fullFrame().serialize(),
                filterName = ScanFilter.ORIGINAL.name,
                a4LayoutMode = a4Mode.name,
                trimBorders = true,
                rotationDegrees = 0,
                detectionConfidence = 1.0f,
                status = PageStatus.READY.name
            )
            dao.upsertPage(page)
            created.add(page)
        }

        dao.refreshDocumentSummary(documentId, System.currentTimeMillis())
        created
    }

    suspend fun enqueueRawImageFile(
        documentId: String,
        sourceFile: File,
        defaultFilter: ScanFilter = ScanFilter.COLOR_ENHANCED,
        defaultA4Mode: A4LayoutMode = A4LayoutMode.SMART_A4
    ): PageEntity = withContext(Dispatchers.IO) {
        val pageId = PrivateStorageManager.newId()
        val origDest = storage.createOriginalFile(documentId, pageId)
        if (sourceFile.absolutePath != origDest.absolutePath) {
            sourceFile.copyTo(origDest, overwrite = true)
            sourceFile.delete()
        }
        val (origW, origH) = BitmapUtils.readImageDimensions(origDest.absolutePath)
        val existingPages = dao.getPages(documentId)
        val entity = PageEntity(
            id = pageId,
            documentId = documentId,
            pageIndex = existingPages.size,
            originalPath = origDest.absolutePath,
            processedPath = null,
            originalWidth = origW.coerceAtLeast(1),
            originalHeight = origH.coerceAtLeast(1),
            quadSerialized = DocumentQuad.fullFrame().serialize(),
            filterName = defaultFilter.name,
            a4LayoutMode = defaultA4Mode.name,
            status = PageStatus.PROCESSING.name
        )
        dao.upsertPage(entity)
        dao.refreshDocumentSummary(documentId, System.currentTimeMillis())
        entity
    }

    suspend fun enqueueImportedUri(
        documentId: String,
        uri: Uri,
        defaultFilter: ScanFilter = ScanFilter.COLOR_ENHANCED,
        defaultA4Mode: A4LayoutMode = A4LayoutMode.SMART_A4
    ): PageEntity? = withContext(Dispatchers.IO) {
        val pageId = PrivateStorageManager.newId()
        val origDest = storage.createOriginalFile(documentId, pageId)
        val copied = storage.copyUriToFile(uri, origDest)
        if (!copied) return@withContext null
        val (origW, origH) = BitmapUtils.readImageDimensions(origDest.absolutePath)
        val existingPages = dao.getPages(documentId)
        val entity = PageEntity(
            id = pageId,
            documentId = documentId,
            pageIndex = existingPages.size,
            originalPath = origDest.absolutePath,
            processedPath = null,
            originalWidth = origW.coerceAtLeast(1),
            originalHeight = origH.coerceAtLeast(1),
            quadSerialized = DocumentQuad.fullFrame().serialize(),
            filterName = defaultFilter.name,
            a4LayoutMode = defaultA4Mode.name,
            status = PageStatus.PROCESSING.name
        )
        dao.upsertPage(entity)
        dao.refreshDocumentSummary(documentId, System.currentTimeMillis())
        entity
    }

    /**
     * 原生徕卡相机 / 变焦相机 / 相册导入的智能处理管线：
     * 1. 优先使用 DocAligner-LCNet100 (4.55MB) 神经网络回归纸张四角
     * 2. 若取景时已有实时神经网络绿框(hintQuad)则结合兜底
     * 3. 透视拉直 -> 扫描全能王级去阴影增强 -> 自动复原为标准 300DPI 竖版 A4
     */
    suspend fun processNewPage(
        pageId: String,
        hintQuad: DocumentQuad? = null
    ): PageEntity? = withContext(Dispatchers.Default) {
        val current = dao.getPageById(pageId) ?: return@withContext null
        val decoded = BitmapUtils.decodeFileSampled(current.originalPath, maxLongEdge = 2800)
            ?: return@withContext markPageError(current)

        try {
            val neuralDet = neuralDetector.detect(decoded)
            val fallbackOpenCv = if (neuralDet == null || neuralDet.confidence < 0.35f) {
                DocumentVisionEngine.detectDocumentQuad(decoded)
            } else null

            val useQuad = when {
                neuralDet != null && neuralDet.quad.isConvexAndValid() -> neuralDet.quad
                hintQuad != null && hintQuad.isConvexAndValid() -> hintQuad
                fallbackOpenCv != null && !fallbackOpenCv.usedFallback -> fallbackOpenCv.quad
                else -> DocumentVisionEngine.defaultPortraitA4Quad(decoded.width, decoded.height)
            }
            val finalConfidence = neuralDet?.confidence
                ?: if (hintQuad != null) 0.80f else (fallbackOpenCv?.confidence ?: 0.25f)

            return@withContext renderAndSavePage(
                current = current,
                decodedOriginal = decoded,
                quad = useQuad,
                filter = ScanFilter.fromName(current.filterName),
                a4Mode = A4LayoutMode.fromName(current.a4LayoutMode),
                trimBorders = current.trimBorders,
                rotation = current.rotationDegrees,
                confidence = finalConfidence
            )
        } catch (_: Throwable) {
            markPageError(current)
        } finally {
            decoded.recycle()
        }
    }

    /**
     * 非破坏性重渲染：基于原图重新应用用户拖拽后的四角、滤镜、旋转角度或竖版 A4 复原模式。
     */
    suspend fun reprocessPage(
        pageId: String,
        newQuad: DocumentQuad? = null,
        newFilter: ScanFilter? = null,
        newA4Mode: A4LayoutMode? = null,
        newTrimBorders: Boolean? = null,
        newRotationDegrees: Int? = null
    ): PageEntity? = withContext(Dispatchers.Default) {
        val current = dao.getPageById(pageId) ?: return@withContext null
        val quad = newQuad ?: DocumentQuad.deserialize(current.quadSerialized)
        val filter = newFilter ?: ScanFilter.fromName(current.filterName)
        val a4Mode = newA4Mode ?: A4LayoutMode.fromName(current.a4LayoutMode)
        val trimBorders = newTrimBorders ?: current.trimBorders
        val rotation = ((newRotationDegrees ?: current.rotationDegrees) % 360 + 360) % 360

        val decoded = BitmapUtils.decodeFileSampled(current.originalPath, maxLongEdge = 2800)
            ?: return@withContext current

        try {
            return@withContext renderAndSavePage(
                current = current,
                decodedOriginal = decoded,
                quad = quad,
                filter = filter,
                a4Mode = a4Mode,
                trimBorders = trimBorders,
                rotation = rotation,
                confidence = if (newQuad != null) 1.0f else current.detectionConfidence
            )
        } finally {
            decoded.recycle()
        }
    }

    /**
     * 扫描全能王高频批量工具：一键将当前滤镜同步应用到整份文档的每一页。
     */
    suspend fun applyFilterToAllPages(documentId: String, filter: ScanFilter) =
        withContext(Dispatchers.Default) {
            val pages = dao.getPages(documentId)
            for (page in pages) {
                reprocessPage(page.id, newFilter = filter)
            }
        }

    /**
     * 整份多页文档一键离线 OCR，自动按页码合并输出并写入本地搜索索引。
     */
    suspend fun runOfflineOcrAllPages(documentId: String): Pair<String, Long> =
        withContext(Dispatchers.Default) {
            val start = System.currentTimeMillis()
            val pages = dao.getPages(documentId)
            val sb = StringBuilder()
            pages.forEachIndexed { idx, page ->
                val res = runOfflineOcr(page.id)
                val text = res?.fullText?.trim().orEmpty()
                if (text.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append("\n\n")
                    if (pages.size > 1) sb.append("—— 第 ${idx + 1} 页 ——\n")
                    sb.append(text)
                }
            }
            sb.toString() to (System.currentTimeMillis() - start)
        }

    private suspend fun renderAndSavePage(
        current: PageEntity,
        decodedOriginal: Bitmap,
        quad: DocumentQuad,
        filter: ScanFilter,
        a4Mode: A4LayoutMode,
        trimBorders: Boolean,
        rotation: Int,
        confidence: Float
    ): PageEntity {
        val warped = DocumentVisionEngine.warpPerspective(
            source = decodedOriginal,
            quad = quad,
            rotationDegrees = rotation,
            normalizeA4Ratio = false,
            maxLongEdge = 2600
        )
        val enhanced = ImageEnhancer.enhance(warped, filter)
        if (enhanced !== warped) warped.recycle()

        val finalA4 = A4Restorer.restoreToPortraitA4(
            croppedPage = enhanced,
            mode = a4Mode,
            trimDarkBorders = trimBorders
        )
        if (finalA4 !== enhanced) enhanced.recycle()

        val procFile = storage.createProcessedFile(current.documentId, current.id)
        BitmapUtils.saveJpeg(finalA4, procFile, quality = 92)
        val outW = finalA4.width
        val outH = finalA4.height
        finalA4.recycle()

        val oldProc = current.processedPath
        val updated = current.copy(
            processedPath = procFile.absolutePath,
            processedWidth = outW,
            processedHeight = outH,
            quadSerialized = quad.serialize(),
            filterName = filter.name,
            a4LayoutMode = a4Mode.name,
            trimBorders = trimBorders,
            rotationDegrees = rotation,
            detectionConfidence = confidence,
            status = PageStatus.READY.name
        )
        dao.updatePage(updated)
        if (oldProc != null && oldProc != procFile.absolutePath) {
            storage.deleteFileQuietly(oldProc)
        }
        dao.refreshDocumentSummary(current.documentId, System.currentTimeMillis())
        return updated
    }

    suspend fun deletePage(pageId: String) = withContext(Dispatchers.IO) {
        val page = dao.getPageById(pageId) ?: return@withContext
        dao.deletePageById(pageId)
        storage.deleteFileQuietly(page.originalPath)
        storage.deleteFileQuietly(page.processedPath)

        val remaining = dao.getPages(page.documentId)
        val reindexed = remaining.mapIndexed { idx, p -> p.copy(pageIndex = idx) }
        if (reindexed.isNotEmpty()) {
            dao.upsertPages(reindexed)
            dao.refreshDocumentSummary(page.documentId, System.currentTimeMillis())
        } else {
            dao.deleteDocumentById(page.documentId)
            storage.deleteDocumentFiles(page.documentId)
        }
    }

    suspend fun movePage(documentId: String, pageId: String, direction: Int) =
        withContext(Dispatchers.IO) {
            val pages = dao.getPages(documentId).toMutableList()
            val idx = pages.indexOfFirst { it.id == pageId }
            val dst = idx + direction
            if (idx < 0 || dst !in pages.indices) return@withContext
            val item = pages.removeAt(idx)
            pages.add(dst, item)
            val updated = pages.mapIndexed { index, p -> p.copy(pageIndex = index) }
            dao.upsertPages(updated)
            dao.refreshDocumentSummary(documentId, System.currentTimeMillis())
        }

    suspend fun runOfflineOcr(pageId: String): OcrResult? = withContext(Dispatchers.Default) {
        val page = dao.getPageById(pageId) ?: return@withContext null
        val path = page.processedPath ?: page.originalPath
        val bmp = BitmapUtils.decodeFileSampled(path, maxLongEdge = 2200) ?: return@withContext null
        try {
            val result = ocrEngine.recognize(bmp)
            dao.updatePage(page.copy(ocrText = result.fullText))
            dao.refreshDocumentSummary(page.documentId, System.currentTimeMillis())
            result
        } finally {
            bmp.recycle()
        }
    }

    suspend fun createIdCardCollageDocument(
        frontPath: String,
        backPath: String,
        watermarkConfig: WatermarkConfig
    ): DocumentEntity? = withContext(Dispatchers.Default) {
        val frontRaw = BitmapUtils.decodeFileSampled(frontPath, maxLongEdge = 2400) ?: return@withContext null
        val backRaw = BitmapUtils.decodeFileSampled(backPath, maxLongEdge = 2400) ?: run {
            frontRaw.recycle()
            return@withContext null
        }

        val frontDet = neuralDetector.detect(frontRaw) ?: DocumentVisionEngine.detectDocumentQuad(frontRaw)
        val backDet = neuralDetector.detect(backRaw) ?: DocumentVisionEngine.detectDocumentQuad(backRaw)

        // 证件裁剪时向外温和留出 1.2% 安全余量，防止圆角卡片边缘或文字被裁切过度
        val frontCard = if (!frontDet.usedFallback && frontDet.quad.isConvexAndValid()) {
            val safeQuad = expandQuadSlightly(frontDet.quad, 1.024f)
            DocumentVisionEngine.warpPerspective(frontRaw, safeQuad, normalizeA4Ratio = false, maxLongEdge = 1800)
        } else {
            cropCenterIdCardFallback(frontRaw)
        }
        val backCard = if (!backDet.usedFallback && backDet.quad.isConvexAndValid()) {
            val safeQuad = expandQuadSlightly(backDet.quad, 1.024f)
            DocumentVisionEngine.warpPerspective(backRaw, safeQuad, normalizeA4Ratio = false, maxLongEdge = 1800)
        } else {
            cropCenterIdCardFallback(backRaw)
        }
        frontRaw.recycle()
        backRaw.recycle()

        // 证件专用高保真自然还原（绝不使用白纸漂白滤镜，完整保留人像、国徽与淡蓝底纹细节！）
        val frontEnhanced = ImageEnhancer.enhanceIdCard(frontCard)
        val backEnhanced = ImageEnhancer.enhanceIdCard(backCard)
        frontCard.recycle()
        backCard.recycle()

        val a4Bitmap = IdCardCollageEngine.composeA4IdCardSheet(
            frontCard = frontEnhanced,
            backCard = backEnhanced,
            watermarkConfig = watermarkConfig
        )
        frontEnhanced.recycle()
        backEnhanced.recycle()

        val doc = createDocument(
            title = PrivateStorageManager.defaultDocumentTitle("证件A4拼图"),
            category = "ID_CARD"
        )
        val pageId = PrivateStorageManager.newId()
        val origFile = storage.createOriginalFile(doc.id, pageId)
        val procFile = storage.createProcessedFile(doc.id, pageId)
        BitmapUtils.saveJpeg(a4Bitmap, origFile, quality = 95)
        origFile.copyTo(procFile, overwrite = true)
        val w = a4Bitmap.width
        val h = a4Bitmap.height
        a4Bitmap.recycle()

        val page = PageEntity(
            id = pageId,
            documentId = doc.id,
            pageIndex = 0,
            originalPath = origFile.absolutePath,
            processedPath = procFile.absolutePath,
            originalWidth = w,
            originalHeight = h,
            processedWidth = w,
            processedHeight = h,
            quadSerialized = DocumentQuad.fullFrame().serialize(),
            filterName = ScanFilter.ORIGINAL.name,
            a4LayoutMode = A4LayoutMode.FILL_A4.name,
            trimBorders = false,
            detectionConfidence = 1f,
            status = PageStatus.READY.name
        )
        dao.upsertPage(page)
        dao.refreshDocumentSummary(doc.id, System.currentTimeMillis())
        dao.getDocumentById(doc.id)
    }

    private fun expandQuadSlightly(quad: DocumentQuad, factor: Float): DocumentQuad {
        val pts = quad.points()
        val cx = pts.map { it.x }.average().toFloat()
        val cy = pts.map { it.y }.average().toFloat()
        fun expand(p: com.mint.scan.domain.model.NormalizedPoint) =
            com.mint.scan.domain.model.NormalizedPoint(
                x = (cx + (p.x - cx) * factor).coerceIn(0f, 1f),
                y = (cy + (p.y - cy) * factor).coerceIn(0f, 1f)
            )
        return DocumentQuad(
            topLeft = expand(quad.topLeft),
            topRight = expand(quad.topRight),
            bottomRight = expand(quad.bottomRight),
            bottomLeft = expand(quad.bottomLeft)
        )
    }

    private fun cropCenterIdCardFallback(source: Bitmap): Bitmap {
        val cardRatio = 85.6f / 54.0f
        val w = source.width
        val h = source.height
        val targetW = (w * 0.88f).toInt().coerceAtLeast(100)
        val targetH = (targetW / cardRatio).toInt().coerceAtMost((h * 0.60f).toInt()).coerceAtLeast(60)
        val left = ((w - targetW) / 2).coerceAtLeast(0)
        val top = ((h - targetH) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(source, left, top, targetW.coerceAtMost(w - left), targetH.coerceAtMost(h - top))
    }

    private suspend fun markPageError(page: PageEntity): PageEntity {
        val fallback = page.copy(
            processedPath = page.originalPath,
            processedWidth = page.originalWidth,
            processedHeight = page.originalHeight,
            status = PageStatus.READY.name
        )
        dao.updatePage(fallback)
        dao.refreshDocumentSummary(page.documentId, System.currentTimeMillis())
        return fallback
    }
}
