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
 * 竖版 A4 自动复原与黑边净化引擎（300 DPI 标准竖版 A4 = 2480 x 3508 px, 210mm x 297mm）。
 * - 自动切除扫描边缘常见黑框、桌面杂边与书脊黑条（智能内缩，绝不伤及正文文字）
 * - 自动铺排到干净纯白的标准竖版 A4 画布，呈现真实打印级 A4 纸质感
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
                    // 极窄 24px 纯白安全边，彻底告别黑线毛刺
                    val pad = if (trimDarkBorders) 24f else 0f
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

                    // 接近标准竖版 A4 / B5 / 16K 书页比例（0.58 ~ 0.82）平滑对齐到标准竖版 A4，四周留干净纸边
                    if (ratio in 0.58f..0.82f) {
                        val padX = if (trimDarkBorders) 44f else 0f
                        val padY = if (trimDarkBorders) 56f else 0f
                        canvas.drawBitmap(
                            cleaned,
                            null,
                            RectF(padX, padY, A4_PORTRAIT_WIDTH - padX, A4_PORTRAIT_HEIGHT - padY),
                            paint
                        )
                    } else {
                        // 小票、半页笔记、横向卡片等异形纸张：等比居中排版到纯白竖版 A4，绝不拉变形
                        val margin = 64f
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
     * 智能边缘黑框/桌面杂边切除：
     * 1. 先做 1.6% 基础安全内缩，抹除紧贴纸边的一圈细黑线；
     * 2. 再分别从上/下/左/右向内扫描最多 4.5%（左右最多 3.5%），
     *    若某行/列处于外缘且明显偏暗或存在连续黑边噪点，则继续向内裁切，直到抵达纯白纸面。
     */
    fun trimDarkScanBorders(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 200 || h < 200) return source

        // 降采样到 ~320px 宽快速分析四边亮度分布（<3ms）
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

        fun isRowDarkEdge(y: Int): Boolean {
            var sum = 0
            var darkCount = 0
            val xStart = (sampleW * 0.04f).toInt()
            val xEnd = (sampleW * 0.96f).toInt()
            val count = (xEnd - xStart).coerceAtLeast(1)
            for (x in xStart until xEnd) {
                val l = lumaAt(x, y)
                sum += l
                if (l < 165) darkCount++
            }
            val mean = sum / count
            val darkRatio = darkCount.toFloat() / count
            return mean < 218 || darkRatio > 0.16f
        }

        fun isColDarkEdge(x: Int): Boolean {
            var sum = 0
            var darkCount = 0
            val yStart = (sampleH * 0.04f).toInt()
            val yEnd = (sampleH * 0.96f).toInt()
            val count = (yEnd - yStart).coerceAtLeast(1)
            for (y in yStart until yEnd) {
                val l = lumaAt(x, y)
                sum += l
                if (l < 165) darkCount++
            }
            val mean = sum / count
            val darkRatio = darkCount.toFloat() / count
            return mean < 218 || darkRatio > 0.16f
        }

        // 基础安全内缩（1.6% 削去细黑框） + 自适应向内探测上限（上下最多 5.5%，左右最多 4.0%）
        val baseTop = (sampleH * 0.016f).roundToInt()
        val maxTop = (sampleH * 0.055f).roundToInt()
        var top = baseTop
        while (top < maxTop && isRowDarkEdge(top)) top++
        if (top > baseTop) top = (top + 2).coerceAtMost(maxTop)

        val baseBottom = (sampleH * 0.016f).roundToInt()
        val maxBottom = (sampleH * 0.055f).roundToInt()
        var bottom = baseBottom
        while (bottom < maxBottom && isRowDarkEdge(sampleH - 1 - bottom)) bottom++
        if (bottom > baseBottom) bottom = (bottom + 2).coerceAtMost(maxBottom)

        val baseLeft = (sampleW * 0.016f).roundToInt()
        val maxLeft = (sampleW * 0.040f).roundToInt()
        var left = baseLeft
        while (left < maxLeft && isColDarkEdge(left)) left++
        if (left > baseLeft) left = (left + 2).coerceAtMost(maxLeft)

        val baseRight = (sampleW * 0.016f).roundToInt()
        val maxRight = (sampleW * 0.040f).roundToInt()
        var right = baseRight
        while (right < maxRight && isColDarkEdge(sampleW - 1 - right)) right++
        if (right > baseRight) right = (right + 2).coerceAtMost(maxRight)

        val cropLeft = (left.toFloat() / sampleW * w).roundToInt().coerceIn(0, w / 6)
        val cropTop = (top.toFloat() / sampleH * h).roundToInt().coerceIn(0, h / 6)
        val cropRight = (w - (right.toFloat() / sampleW * w).roundToInt()).coerceIn(cropLeft + 100, w)
        val cropBottom = (h - (bottom.toFloat() / sampleH * h).roundToInt()).coerceIn(cropTop + 100, h)

        val rect = Rect(cropLeft, cropTop, cropRight, cropBottom)
        return Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height())
    }
}
