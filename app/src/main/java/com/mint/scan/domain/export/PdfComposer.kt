package com.mint.scan.domain.export

import android.graphics.Bitmap
import com.mint.scan.domain.model.PdfPageSizeMode
import com.mint.scan.domain.model.PdfQualityPreset
import com.mint.scan.domain.model.WatermarkConfig
import com.mint.scan.domain.vision.BitmapUtils
import com.mint.scan.domain.watermark.WatermarkRenderer
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File
import kotlin.math.min

data class PdfBuildResult(
    val file: File,
    val pageCount: Int,
    val sizeBytes: Long,
    val encrypted: Boolean
)

/**
 * 100% 离线 PDF 合成器（基于 PDFBox-Android）：
 * - 支持 A4 标准排版（595 x 842 pt）与自适应原比例排版
 * - 支持高清 / 均衡 / 小于 2MB（政务网站上传）自适应迭代压缩
 * - 支持可选防盗水印与可选 PDF 打开密码加密（AES-128）
 */
object PdfComposer {

    fun buildPdf(
        imagePaths: List<String>,
        destination: File,
        qualityPreset: PdfQualityPreset = PdfQualityPreset.BALANCED,
        pageSizeMode: PdfPageSizeMode = PdfPageSizeMode.A4_STANDARD,
        watermarkConfig: WatermarkConfig = WatermarkConfig(enabled = false),
        openPassword: String = "",
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> }
    ): PdfBuildResult {
        require(imagePaths.isNotEmpty()) { "至少需要一页扫描图片才能生成 PDF" }
        destination.parentFile?.mkdirs()

        val targetLimit = qualityPreset.targetMaxBytes
        var currentLongEdge = qualityPreset.maxLongEdgePx
        var currentJpegQuality = qualityPreset.jpegQuality
        val maxAttempts = if (targetLimit != null) 4 else 1

        var attempt = 0
        while (attempt < maxAttempts) {
            attempt++
            renderPdfOnce(
                imagePaths = imagePaths,
                destination = destination,
                maxLongEdge = currentLongEdge,
                jpegQuality = currentJpegQuality,
                pageSizeMode = pageSizeMode,
                watermarkConfig = watermarkConfig,
                openPassword = openPassword,
                onProgress = onProgress
            )
            if (targetLimit == null || destination.length() <= targetLimit) {
                break
            }
            // 自适应降档直到落入 2MB 以内
            currentJpegQuality = (currentJpegQuality - 16).coerceAtLeast(38)
            currentLongEdge = (currentLongEdge * 0.78f).toInt().coerceAtLeast(960)
        }

        return PdfBuildResult(
            file = destination,
            pageCount = imagePaths.size,
            sizeBytes = destination.length(),
            encrypted = openPassword.isNotBlank()
        )
    }

    private fun renderPdfOnce(
        imagePaths: List<String>,
        destination: File,
        maxLongEdge: Int,
        jpegQuality: Int,
        pageSizeMode: PdfPageSizeMode,
        watermarkConfig: WatermarkConfig,
        openPassword: String,
        onProgress: (Int, Int) -> Unit
    ) {
        PDDocument().use { document ->
            imagePaths.forEachIndexed { index, path ->
                onProgress(index + 1, imagePaths.size)
                val raw = BitmapUtils.decodeFileSampled(path, maxLongEdge)
                    ?: return@forEachIndexed
                val finalBmp = if (watermarkConfig.enabled && watermarkConfig.text.isNotBlank()) {
                    val wm = WatermarkRenderer.applyWatermark(raw, watermarkConfig)
                    raw.recycle()
                    wm
                } else {
                    raw
                }

                try {
                    val pdImage = JPEGFactory.createFromImage(
                        document,
                        finalBmp,
                        jpegQuality.coerceIn(35, 98) / 100f
                    )
                    val pageRect = when (pageSizeMode) {
                        PdfPageSizeMode.A4_STANDARD -> {
                            if (finalBmp.width > finalBmp.height) {
                                PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width)
                            } else {
                                PDRectangle.A4
                            }
                        }
                        PdfPageSizeMode.FIT_IMAGE -> {
                            val ptW = 595f
                            val ptH = ptW * finalBmp.height.toFloat() / finalBmp.width.coerceAtLeast(1)
                            PDRectangle(ptW, ptH)
                        }
                    }

                    val page = PDPage(pageRect)
                    document.addPage(page)

                    PDPageContentStream(document, page).use { stream ->
                        val pageW = pageRect.width
                        val pageH = pageRect.height
                        val scale = min(pageW / finalBmp.width.toFloat(), pageH / finalBmp.height.toFloat())
                        val drawW = finalBmp.width * scale
                        val drawH = finalBmp.height * scale
                        val offsetX = (pageW - drawW) / 2f
                        val offsetY = (pageH - drawH) / 2f
                        stream.drawImage(pdImage, offsetX, offsetY, drawW, drawH)
                    }
                } finally {
                    finalBmp.recycle()
                }
            }

            if (openPassword.isNotBlank()) {
                val accessPermission = AccessPermission()
                val policy = StandardProtectionPolicy(
                    openPassword.trim(),
                    openPassword.trim(),
                    accessPermission
                ).apply {
                    encryptionKeyLength = 128
                }
                document.protect(policy)
            }

            document.save(destination)
        }
    }
}
