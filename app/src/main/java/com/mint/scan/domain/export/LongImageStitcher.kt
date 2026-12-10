package com.mint.scan.domain.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.mint.scan.domain.model.WatermarkConfig
import com.mint.scan.domain.vision.BitmapUtils
import com.mint.scan.domain.watermark.WatermarkRenderer
import java.io.File
import kotlin.math.roundToInt

/**
 * 多页纵向高清长图拼接器：
 * 专门解决「不想转 PDF，但想把多页文档通过微信好友聊天一次性发出去」的国内高频刚需
 * （微信 Android 端限制 ACTION_SEND_MULTIPLE 多图直发聊天好友，单张长图可完美直发）。
 */
object LongImageStitcher {

    private const val MAX_TOTAL_HEIGHT = 16_000
    private const val SEPARATOR_HEIGHT = 20

    fun stitchVerticalLongImage(
        imagePaths: List<String>,
        destination: File,
        watermarkConfig: WatermarkConfig = WatermarkConfig(enabled = false),
        quality: Int = 90
    ): File {
        require(imagePaths.isNotEmpty()) { "至少需要一页图片" }

        // 1. 读取每页宽高比，动态计算安全统一宽度防止 OOM
        val dims = imagePaths.map { BitmapUtils.readImageDimensions(it) }
            .filter { it.first > 0 && it.second > 0 }
        require(dims.isNotEmpty()) { "无法读取扫描图片尺寸" }

        var targetWidth = 1280
        val estimatedTotalHeightAtTarget = { w: Int ->
            dims.sumOf { (origW, origH) ->
                (w.toFloat() * origH / origW.coerceAtLeast(1)).roundToInt()
            } + SEPARATOR_HEIGHT * (dims.size - 1)
        }

        var totalHeight = estimatedTotalHeightAtTarget(targetWidth)
        if (totalHeight > MAX_TOTAL_HEIGHT) {
            val shrink = MAX_TOTAL_HEIGHT.toFloat() / totalHeight.toFloat()
            targetWidth = (targetWidth * shrink).roundToInt().coerceAtLeast(640)
            totalHeight = estimatedTotalHeightAtTarget(targetWidth)
        }

        val canvasBitmap = Bitmap.createBitmap(targetWidth, totalHeight.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.parseColor("#EFECE6"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        var currentY = 0f
        imagePaths.forEachIndexed { index, path ->
            val raw = BitmapUtils.decodeFileSampled(path, maxLongEdge = 2200) ?: return@forEachIndexed
            val pageBmp = if (watermarkConfig.enabled && watermarkConfig.text.isNotBlank()) {
                val wm = WatermarkRenderer.applyWatermark(raw, watermarkConfig)
                raw.recycle()
                wm
            } else {
                raw
            }
            try {
                val scaledH = (targetWidth.toFloat() * pageBmp.height / pageBmp.width.coerceAtLeast(1))
                val destRect = RectF(0f, currentY, targetWidth.toFloat(), currentY + scaledH)
                canvas.drawBitmap(pageBmp, null, destRect, paint)
                currentY += scaledH + if (index < imagePaths.lastIndex) SEPARATOR_HEIGHT else 0
            } finally {
                pageBmp.recycle()
            }
        }

        try {
            return BitmapUtils.saveJpeg(canvasBitmap, destination, quality = quality)
        } finally {
            canvasBitmap.recycle()
        }
    }
}
