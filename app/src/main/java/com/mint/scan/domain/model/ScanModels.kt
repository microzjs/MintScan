package com.mint.scan.domain.model

import kotlin.math.abs
import kotlin.math.hypot

data class NormalizedPoint(
    val x: Float,
    val y: Float
) {
    fun clamped(): NormalizedPoint = NormalizedPoint(
        x = x.coerceIn(0f, 1f),
        y = y.coerceIn(0f, 1f)
    )
}

data class DocumentQuad(
    val topLeft: NormalizedPoint,
    val topRight: NormalizedPoint,
    val bottomRight: NormalizedPoint,
    val bottomLeft: NormalizedPoint
) {
    fun points(): List<NormalizedPoint> = listOf(topLeft, topRight, bottomRight, bottomLeft)

    fun area(): Float {
        val pts = points()
        var acc = 0f
        for (i in pts.indices) {
            val next = pts[(i + 1) % pts.size]
            acc += pts[i].x * next.y - next.x * pts[i].y
        }
        return abs(acc) / 2f
    }

    fun isConvexAndValid(): Boolean {
        val pts = points()
        if (pts.any { it.x !in 0f..1f || it.y !in 0f..1f || !it.x.isFinite() || !it.y.isFinite() }) {
            return false
        }
        val crosses = pts.indices.map { i ->
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            val c = pts[(i + 2) % 4]
            (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x)
        }
        val allPos = crosses.all { it > 0f }
        val allNeg = crosses.all { it < 0f }
        if (!allPos && !allNeg) return false

        val minEdge = pts.indices.minOf { i ->
            val a = pts[i]
            val b = pts[(i + 1) % 4]
            hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()
        }
        val quadArea = area()
        return minEdge >= 0.10f && quadArea in 0.06f..0.98f
    }

    fun serialize(): String =
        "${topLeft.x},${topLeft.y};${topRight.x},${topRight.y};${bottomRight.x},${bottomRight.y};${bottomLeft.x},${bottomLeft.y}"

    companion object {
        fun fullFrame(): DocumentQuad = DocumentQuad(
            topLeft = NormalizedPoint(0f, 0f),
            topRight = NormalizedPoint(1f, 0f),
            bottomRight = NormalizedPoint(1f, 1f),
            bottomLeft = NormalizedPoint(0f, 1f)
        )

        fun defaultInset(): DocumentQuad = DocumentQuad(
            topLeft = NormalizedPoint(0.06f, 0.06f),
            topRight = NormalizedPoint(0.94f, 0.06f),
            bottomRight = NormalizedPoint(0.94f, 0.94f),
            bottomLeft = NormalizedPoint(0.06f, 0.94f)
        )

        fun deserialize(raw: String?): DocumentQuad {
            if (raw.isNullOrBlank()) return fullFrame()
            return try {
                val parts = raw.split(";")
                if (parts.size != 4) return fullFrame()
                val pts = parts.map { pair ->
                    val xy = pair.split(",")
                    NormalizedPoint(xy[0].toFloat(), xy[1].toFloat()).clamped()
                }
                DocumentQuad(pts[0], pts[1], pts[2], pts[3])
            } catch (_: Throwable) {
                fullFrame()
            }
        }
    }
}

enum class ScanFilter(val displayName: String) {
    COLOR_ENHANCED("智能增亮"),
    BLACK_WHITE("高清黑白"),
    GRAYSCALE("清晰灰度"),
    ORIGINAL("原图");

    companion object {
        fun fromName(name: String?): ScanFilter =
            entries.firstOrNull { it.name == name } ?: COLOR_ENHANCED
    }
}

enum class A4LayoutMode(val displayName: String, val subtitle: String) {
    SMART_A4("智能竖版 A4", "接近 A4 自动铺满，异形纸张居中铺白底不变形"),
    FILL_A4("铺满竖版 A4", "整页严格拉伸复原为 2480×3508 竖版 A4"),
    ORIGINAL_RATIO("裁切原比例", "保持实际纸张裁切宽高比");

    companion object {
        fun fromName(name: String?): A4LayoutMode =
            entries.firstOrNull { it.name == name } ?: SMART_A4
    }
}

enum class PageStatus {
    PROCESSING,
    READY,
    ERROR
}

enum class PdfQualityPreset(
    val displayName: String,
    val description: String,
    val maxLongEdgePx: Int,
    val jpegQuality: Int,
    val targetMaxBytes: Long?
) {
    HD("高清打印", "适合合同归档与 300DPI 打印", 2480, 92, null),
    BALANCED("均衡清晰", "清晰度与体积均衡，日常外发推荐", 1800, 82, null),
    UNDER_2MB("政务 <2MB", "自动压缩至 2MB 以内，满足网站上传限制", 1600, 72, 1_900_000L)
}

enum class PdfPageSizeMode(val displayName: String) {
    A4_STANDARD("标准 A4 排版"),
    FIT_IMAGE("自适应原比例")
}

data class WatermarkConfig(
    val enabled: Boolean = false,
    val text: String = "仅限办理相关业务使用，他用无效",
    val alpha: Float = 0.24f,
    val angleDegrees: Float = -30f,
    val textSizeRatio: Float = 0.032f,
    val colorArgb: Int = 0xFF3A4A44.toInt()
)

enum class DocumentCategory(val label: String) {
    ALL("全部"),
    GENERAL("文档"),
    ID_CARD("证件"),
    CONTRACT("合同"),
    INVOICE("票据"),
    NOTES("笔记")
}
