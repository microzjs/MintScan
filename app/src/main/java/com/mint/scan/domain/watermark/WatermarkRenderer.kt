package com.mint.scan.domain.watermark

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.mint.scan.domain.model.WatermarkConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.max

/**
 * 全屏斜向平铺防盗用水印渲染器（带轻描边防纯白/纯黑底色失效）。
 */
object WatermarkRenderer {

    val presets: List<String> = listOf(
        "仅限办理银行业务使用，他用无效",
        "仅限实名认证使用 · 复印无效",
        "仅限政务/社保办理使用，他用无效",
        "内部合同资料 · 严禁外传"
    )

    fun withTodayDate(baseText: String): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(Date())
        return if (baseText.contains(dateStr)) baseText else "$baseText · $dateStr"
    }

    fun applyWatermark(source: Bitmap, config: WatermarkConfig): Bitmap {
        if (!config.enabled || config.text.isBlank()) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }

        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val w = out.width.toFloat()
        val h = out.height.toFloat()
        val textSize = (minOf(w, h) * config.textSizeRatio).coerceIn(22f, 88f)
        val alphaInt = (config.alpha.coerceIn(0.08f, 0.75f) * 255f).toInt()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = config.colorArgb
            alpha = alphaInt
            this.textSize = textSize
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val strokePaint = Paint(fillPaint).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2f, textSize * 0.06f)
            color = Color.WHITE
            alpha = (alphaInt * 0.72f).toInt()
        }

        val text = config.text.trim()
        val textWidth = fillPaint.measureText(text)
        val stepX = textWidth + textSize * 3.0f
        val stepY = textSize * 5.2f
        val diag = hypot(w.toDouble(), h.toDouble()).toFloat()

        canvas.save()
        canvas.translate(w / 2f, h / 2f)
        canvas.rotate(config.angleDegrees)

        var row = 0
        var y = -diag
        while (y <= diag) {
            val offsetX = if (row % 2 == 0) 0f else stepX / 2f
            var x = -diag - offsetX
            while (x <= diag) {
                canvas.drawText(text, x, y, strokePaint)
                canvas.drawText(text, x, y, fillPaint)
                x += stepX
            }
            y += stepY
            row++
        }
        canvas.restore()
        return out
    }
}
