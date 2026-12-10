package com.mint.scan.domain.collage

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import com.mint.scan.domain.model.WatermarkConfig
import com.mint.scan.domain.vision.BitmapUtils
import com.mint.scan.domain.watermark.WatermarkRenderer

/**
 * 身份证 / 银行卡双面 A4 1:1 真实物理比例拼图引擎。
 * - A4 @ 300 DPI = 2480 x 3508 px (210mm x 297mm)
 * - 二代身份证 / 标准银行卡物理尺寸 = 85.6mm x 54.0mm => 1011 x 638 px @ 300 DPI
 */
object IdCardCollageEngine {

    const val A4_WIDTH_300DPI = 2480
    const val A4_HEIGHT_300DPI = 3508
    const val CARD_WIDTH_300DPI = 1011
    const val CARD_HEIGHT_300DPI = 638

    fun composeA4IdCardSheet(
        frontCard: Bitmap,
        backCard: Bitmap,
        watermarkConfig: WatermarkConfig = WatermarkConfig(enabled = false),
        drawCutBorder: Boolean = true
    ): Bitmap {
        val canvasBitmap = Bitmap.createBitmap(
            A4_WIDTH_300DPI,
            A4_HEIGHT_300DPI,
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.WHITE)

        val frontLandscape = ensureLandscape(frontCard)
        val backLandscape = ensureLandscape(backCard)

        val left = (A4_WIDTH_300DPI - CARD_WIDTH_300DPI) / 2f
        val topFront = 720f
        val topBack = topFront + CARD_HEIGHT_300DPI + 420f

        val frontRect = RectF(left, topFront, left + CARD_WIDTH_300DPI, topFront + CARD_HEIGHT_300DPI)
        val backRect = RectF(left, topBack, left + CARD_WIDTH_300DPI, topBack + CARD_HEIGHT_300DPI)

        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(frontLandscape, null, frontRect, bitmapPaint)
        canvas.drawBitmap(backLandscape, null, backRect, bitmapPaint)

        if (drawCutBorder) {
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(90, 120, 120, 120)
                style = Paint.Style.STROKE
                strokeWidth = 3f
                pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
            }
            canvas.drawRect(frontRect, borderPaint)
            canvas.drawRect(backRect, borderPaint)
        }

        if (frontLandscape !== frontCard) frontLandscape.recycle()
        if (backLandscape !== backCard) backLandscape.recycle()

        return if (watermarkConfig.enabled && watermarkConfig.text.isNotBlank()) {
            val watermarked = WatermarkRenderer.applyWatermark(canvasBitmap, watermarkConfig)
            canvasBitmap.recycle()
            watermarked
        } else {
            canvasBitmap
        }
    }

    private fun ensureLandscape(source: Bitmap): Bitmap {
        return if (source.height > source.width) {
            BitmapUtils.rotateBitmap(source, 90)
        } else {
            source
        }
    }
}
