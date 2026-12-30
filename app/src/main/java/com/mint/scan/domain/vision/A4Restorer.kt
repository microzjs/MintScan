package com.mint.scan.domain.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.mint.scan.domain.model.A4LayoutMode
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 竖版 A4 自动复原与精准黑边净化引擎（300 DPI 标准竖版 A4 = 2480 x 3508 px, 210mm x 297mm）。
 * 重新设计后的防过裁策略：
 * - 零盲目强制裁切：若外缘已经是干净白纸，1 像素都不多裁，彻底杜绝裁掉页眉/页码/边缘字！
 * - 仅精准切除真正的深色黑框或桌面暗条，且单边最大上限严控在 2.4% 以内，一旦抵达白纸边缘立刻停止。
 */
object A4Restorer {

    const val A4_PORTRAIT_WIDTH = 2480
    const val A4_PORTRAIT_HEIGHT = 3508

    fun restoreToPortraitA4(
        croppedPage: Bitmap,
        mode: A4LayoutMode = A4LayoutMode.SMART_A4,
        trimDarkBorders: Boolean = true
    ): Bitmap {
        val cleaned = if (trimDarkBorders) {
            trimDarkScanBorders(croppedPage)
        } else {
            croppedPage
        }

        if (mode == A4LayoutMode.ORIGINAL_RATIO) {
            return cleaned
        }

        val w = cleaned.width.coerceAtLeast(1)
        val h = cleaned.height.coerceAtLeast(1)
        val ratio = w.toFloat() / h.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            return when (mode) {
                A4LayoutMode.FILL_A4 -> {
                    val out = Bitmap.createBitmap(A4_PORTRAIT_WIDTH, A4_PORTRAIT_HEIGHT, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(out)
                    canvas.drawColor(Color.WHITE)
                    val pad = if (trimDarkBorders) 16f else 0f
                    canvas.drawBitmap(
                        cleaned,
                        null,
                        RectF(pad, pad, A4_PORTRAIT_WIDTH - pad, A4_PORTRAIT_HEIGHT - pad),
                        paint
                    )
                    out
                }

                A4LayoutMode.SMART_A4 -> {
                    val out = Bitmap.createBitmap(A4_PORTRAIT_WIDTH, A4_PORTRAIT_HEIGHT, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(out)
                    canvas.drawColor(Color.WHITE)

                    if (ratio in 0.58f..0.82f) {
                        val padX = if (trimDarkBorders) 28f else 0f
                        val padY = if (trimDarkBorders) 36f else 0f
                        canvas.drawBitmap(
                            cleaned,
                            null,
                            RectF(padX, padY, A4_PORTRAIT_WIDTH - padX, A4_PORTRAIT_HEIGHT - padY),
                            paint
                        )
                    } else {
                        val margin = 56f
                        val availW = A4_PORTRAIT_WIDTH - margin * 2
                        val availH = A4_PORTRAIT_HEIGHT - margin * 2
                        val scale = min(availW / w.toFloat(), availH / h.toFloat())
                        val drawW = w * scale
                        val drawH = h * scale
                        val left = (A4_PORTRAIT_WIDTH - drawW) / 2f
                        val top = (A4_PORTRAIT_HEIGHT - drawH) / 2f
                        canvas.drawBitmap(
                            cleaned,
                            null,
                            RectF(left, top, left + drawW, top + drawH),
                            paint
                        )
                    }
                    out
                }

                A4LayoutMode.ORIGINAL_RATIO -> cleaned
            }
        } finally {
            if (cleaned !== croppedPage) {
                cleaned.recycle()
            }
        }
    }

    /**
     * 保守型精准黑边切除（绝不过度裁切正文或卡片）：
     * - 仅当最外缘连续行/列呈现明显黑条/深色桌面（均亮 < 185 或深色像素占比 > 28%）时才向内轻裁；
     * - 每条边最多向内裁切 2.4%，且一旦触及正常纸面亮度立即停止；
     * - 若四周本来就是干净纸边，原样返回，不做任何裁剪。
     */
    fun trimDarkScanBorders(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 240 || h < 240) return source

        val sampleW = 320
        val sampleH = (h.toFloat() * sampleW / w).roundToInt().coerceAtLeast(160)
        val small = Bitmap.createScaledBitmap(source, sampleW, sampleH, true)
        val pixels = IntArray(sampleW * sampleH)
        small.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH)
        small.recycle()

        fun lumaAt(x: Int, y: Int): Int {
            val px = pixels[y * sampleW + x]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            return (r * 299 + g * 587 + b * 114) / 1000
        }

        fun isStrictDarkRimRow(y: Int): Boolean {
            var sum = 0
            var darkCount = 0
            val xStart = (sampleW * 0.06f).toInt()
            val xEnd = (sampleW * 0.94f).toInt()
            val count = (xEnd - xStart).coerceAtLeast(1)
            for (x in xStart until xEnd) {
                val l = lumaAt(x, y)
                sum += l
                if (l < 140) darkCount++
            }
            val mean = sum / count
            val darkRatio = darkCount.toFloat() / count
            return mean < 185 || darkRatio > 0.28f
        }

        fun isStrictDarkRimCol(x: Int): Boolean {
            var sum = 0
            var darkCount = 0
            val yStart = (sampleH * 0.06f).toInt()
            val yEnd = (sampleH * 0.94f).toInt()
            val count = (yEnd - yStart).coerceAtLeast(1)
            for (y in yStart until yEnd) {
                val l = lumaAt(x, y)
                sum += l
                if (l < 140) darkCount++
            }
            val mean = sum / count
            val darkRatio = darkCount.toFloat() / count
            return mean < 185 || darkRatio > 0.28f
        }

        val maxTopBottom = (sampleH * 0.024f).roundToInt().coerceAtLeast(2)
        val maxLeftRight = (sampleW * 0.024f).roundToInt().coerceAtLeast(2)

        var top = 0
        while (top < maxTopBottom && isStrictDarkRimRow(top)) top++
        if (top > 0) top = (top + 1).coerceAtMost(maxTopBottom)

        var bottom = 0
        while (bottom < maxTopBottom && isStrictDarkRimRow(sampleH - 1 - bottom)) bottom++
        if (bottom > 0) bottom = (bottom + 1).coerceAtMost(maxTopBottom)

        var left = 0
        while (left < maxLeftRight && isStrictDarkRimCol(left)) left++
        if (left > 0) left = (left + 1).coerceAtMost(maxLeftRight)

        var right = 0
        while (right < maxLeftRight && isStrictDarkRimCol(sampleW - 1 - right)) right++
        if (right > 0) right = (right + 1).coerceAtMost(maxLeftRight)

        // 若四周本来就是干净纸边，不裁切任何像素
        if (top == 0 && bottom == 0 && left == 0 && right == 0) {
            return source
        }

        val cropLeft = (left.toFloat() / sampleW * w).roundToInt().coerceIn(0, w / 20)
        val cropTop = (top.toFloat() / sampleH * h).roundToInt().coerceIn(0, h / 20)
        val cropRight = (w - (right.toFloat() / sampleW * w).roundToInt()).coerceIn(cropLeft + 120, w)
        val cropBottom = (h - (bottom.toFloat() / sampleH * h).roundToInt()).coerceIn(cropTop + 120, h)

        val rect = Rect(cropLeft, cropTop, cropRight, cropBottom)
        return Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height())
    }
}
