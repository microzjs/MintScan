package com.mint.scan.domain.vision

import android.graphics.Bitmap
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.NormalizedPoint
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class QuadDetectionResult(
    val quad: DocumentQuad,
    val confidence: Float,
    val usedFallback: Boolean
)

/**
 * 100% 端侧内置 OpenCV 4.11 文档寻边与透视拉直引擎（零 GMS、零联网）。
 * 三路融合检测：
 * 1. Lab 多通道彩色边缘融合 + 闭运算轮廓提取（擅长纸张与桌面/叠纸色差边缘）
 * 2. HoughLinesP 直线聚类四边交点重建（擅长翻开的书页、阴影断边、杂乱桌面）
 * 3. 明度+低饱和度纸张区域分割（擅长深色桌面上的浅色纸张）
 */
object DocumentVisionEngine {

    @Volatile
    private var openCvReady = false

    fun ensureInitialized(): Boolean {
        if (openCvReady) return true
        synchronized(this) {
            if (!openCvReady) {
                openCvReady = OpenCVLoader.initLocal()
            }
        }
        return openCvReady
    }

    /**
     * 标准竖向 A4 居中安全裁剪框（当完全无法自动检出四边时的合理初始框，而非盲目全图）。
     */
    fun defaultPortraitA4Quad(imageWidth: Int, imageHeight: Int): DocumentQuad {
        val w = imageWidth.coerceAtLeast(1).toFloat()
        val h = imageHeight.coerceAtLeast(1).toFloat()
        val a4Ratio = 1f / sqrt(2f) // width / height ≈ 0.7071
        val targetH = h * 0.84f
        val targetW = min(w * 0.86f, targetH * a4Ratio)
        val actualH = min(h * 0.88f, targetW / a4Ratio)
        val dx = ((w - targetW) / 2f) / w
        val dy = ((h - actualH) / 2f) / h
        return DocumentQuad(
            topLeft = NormalizedPoint(dx, dy).clamped(),
            topRight = NormalizedPoint(1f - dx, dy).clamped(),
            bottomRight = NormalizedPoint(1f - dx, 1f - dy).clamped(),
            bottomLeft = NormalizedPoint(dx, 1f - dy).clamped()
        )
    }

    fun detectDocumentQuad(source: Bitmap): QuadDetectionResult {
        if (!ensureInitialized()) {
            return QuadDetectionResult(
                defaultPortraitA4Quad(source.width, source.height),
                0f,
                usedFallback = true
            )
        }

        val srcMat = Mat()
        val resized = Mat()
        val grayForScore = Mat()
        try {
            Utils.bitmapToMat(source, srcMat)
            val analysisShortEdge = 480.0
            val scale = min(1.0, analysisShortEdge / min(srcMat.cols(), srcMat.rows()).coerceAtLeast(1))
            val targetW = (srcMat.cols() * scale).roundToInt().coerceAtLeast(64)
            val targetH = (srcMat.rows() * scale).roundToInt().coerceAtLeast(64)
            Imgproc.resize(srcMat, resized, Size(targetW.toDouble(), targetH.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.cvtColor(resized, grayForScore, Imgproc.COLOR_RGBA2GRAY)

            val candidates = ArrayList<Pair<DocumentQuad, Float>>(4)

            detectByLabMultiChannelEdges(resized, grayForScore)?.let { candidates.add(it) }
            detectByHoughFourLines(resized, grayForScore)?.let { candidates.add(it) }
            detectByPaperRegion(resized, grayForScore)?.let { candidates.add(it) }

            val best = candidates
                .filter { it.first.isConvexAndValid() }
                .maxByOrNull { it.second }

            if (best != null && best.second >= 0.42f) {
                return QuadDetectionResult(
                    quad = best.first,
                    confidence = best.second.coerceIn(0f, 1f),
                    usedFallback = false
                )
            }
        } catch (_: Throwable) {
        } finally {
            srcMat.release()
            resized.release()
            grayForScore.release()
        }

        return QuadDetectionResult(
            quad = defaultPortraitA4Quad(source.width, source.height),
            confidence = 0f,
            usedFallback = true
        )
    }

    fun warpPerspective(
        source: Bitmap,
        quad: DocumentQuad,
        rotationDegrees: Int = 0,
        normalizeA4Ratio: Boolean = true,
        maxLongEdge: Int = 2480
    ): Bitmap {
        if (!ensureInitialized() || !quad.isConvexAndValid()) {
            val copy = source.copy(Bitmap.Config.ARGB_8888, false)
            return BitmapUtils.rotateBitmap(copy, rotationDegrees)
        }

        val w = source.width.toDouble()
        val h = source.height.toDouble()
        val tl = Point(quad.topLeft.x * (w - 1), quad.topLeft.y * (h - 1))
        val tr = Point(quad.topRight.x * (w - 1), quad.topRight.y * (h - 1))
        val br = Point(quad.bottomRight.x * (w - 1), quad.bottomRight.y * (h - 1))
        val bl = Point(quad.bottomLeft.x * (w - 1), quad.bottomLeft.y * (h - 1))

        val avgWidth = (dist(tl, tr) + dist(bl, br)) / 2.0
        val avgHeight = (dist(tl, bl) + dist(tr, br)) / 2.0
        val safeW = max(64.0, avgWidth)
        val safeH = max(64.0, avgHeight)

        val portrait = safeH >= safeW
        val rawRatio = min(safeW, safeH) / max(safeW, safeH)
        val aSeriesRatio = 1.0 / sqrt(2.0)
        val effectiveRatio = if (normalizeA4Ratio && portrait && rawRatio in 0.58..0.82) {
            aSeriesRatio
        } else {
            rawRatio
        }

        var outShort = min(safeW, safeH).coerceAtLeast(960.0)
        var outLong = outShort / effectiveRatio
        if (outLong > maxLongEdge) {
            outLong = maxLongEdge.toDouble()
            outShort = outLong * effectiveRatio
        }
        val outW = (if (portrait) outShort else outLong).roundToInt().coerceAtLeast(320)
        val outH = (if (portrait) outLong else outShort).roundToInt().coerceAtLeast(320)

        val srcMat = Mat()
        val dstMat = Mat()
        val srcPts = MatOfPoint2f(tl, tr, br, bl)
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0),
            Point((outW - 1).toDouble(), 0.0),
            Point((outW - 1).toDouble(), (outH - 1).toDouble()),
            Point(0.0, (outH - 1).toDouble())
        )
        val transform = Imgproc.getPerspectiveTransform(srcPts, dstPts)
        try {
            Utils.bitmapToMat(source, srcMat)
            Imgproc.warpPerspective(
                srcMat,
                dstMat,
                transform,
                Size(outW.toDouble(), outH.toDouble()),
                Imgproc.INTER_CUBIC,
                Core.BORDER_REPLICATE
            )
            val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(dstMat, result)
            return if (rotationDegrees % 360 != 0) {
                val rotated = BitmapUtils.rotateBitmap(result, rotationDegrees)
                if (rotated !== result) result.recycle()
                rotated
            } else {
                result
            }
        } finally {
            srcMat.release()
            dstMat.release()
            srcPts.release()
            dstPts.release()
            transform.release()
        }
    }

    /**
     * Pass 1: Lab 三通道联合边缘（同时捕捉亮度差与色温差，例如米黄书页 vs 浅白底纸/木桌）
     */
    private fun detectByLabMultiChannelEdges(rgba: Mat, gray: Mat): Pair<DocumentQuad, Float>? {
        val rgb = Mat()
        val lab = Mat()
        val channels = ArrayList<Mat>(3)
        val mergedEdges = Mat.zeros(rgba.rows(), rgba.cols(), CvType.CV_8UC1)
        val morphKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0))
        val closeKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
        try {
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            Core.split(lab, channels)

            val thresholds = arrayOf(35.0 to 105.0, 18.0 to 55.0, 18.0 to 55.0)
            channels.forEachIndexed { idx, ch ->
                val closed = Mat()
                val blurred = Mat()
                val edge = Mat()
                try {
                    // 闭运算抹去页内文字，保留整张纸的外边缘
                    Imgproc.morphologyEx(ch, closed, Imgproc.MORPH_CLOSE, morphKernel, Point(-1.0, -1.0), 2)
                    Imgproc.GaussianBlur(closed, blurred, Size(5.0, 5.0), 0.0)
                    val (lo, hi) = thresholds[idx]
                    Imgproc.Canny(blurred, edge, lo, hi)
                    Core.max(mergedEdges, edge, mergedEdges)
                } finally {
                    closed.release()
                    blurred.release()
                    edge.release()
                }
            }

            Imgproc.morphologyEx(mergedEdges, mergedEdges, Imgproc.MORPH_CLOSE, closeKernel, Point(-1.0, -1.0), 1)
            Imgproc.dilate(mergedEdges, mergedEdges, closeKernel)
            return extractBestQuadFromBinary(mergedEdges, gray)
        } finally {
            rgb.release()
            lab.release()
            channels.forEach { it.release() }
            mergedEdges.release()
            morphKernel.release()
            closeKernel.release()
        }
    }

    /**
     * Pass 2: HoughLinesP 直线聚类四边交点重建（攻克翻开书页中缝、边角局部遮挡/断边场景）
     */
    private fun detectByHoughFourLines(rgba: Mat, gray: Mat): Pair<DocumentQuad, Float>? {
        val rgb = Mat()
        val lab = Mat()
        val channels = ArrayList<Mat>(3)
        val edges = Mat.zeros(rgba.rows(), rgba.cols(), CvType.CV_8UC1)
        val linesMat = Mat()
        val morphKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
        try {
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            Core.split(lab, channels)

            for (i in 0..2) {
                val closed = Mat()
                val blur = Mat()
                val e = Mat()
                try {
                    Imgproc.morphologyEx(channels[i], closed, Imgproc.MORPH_CLOSE, morphKernel, Point(-1.0, -1.0), 2)
                    Imgproc.GaussianBlur(closed, blur, Size(5.0, 5.0), 0.0)
                    val lo = if (i == 0) 30.0 else 16.0
                    val hi = if (i == 0) 90.0 else 48.0
                    Imgproc.Canny(blur, e, lo, hi)
                    Core.max(edges, e, edges)
                } finally {
                    closed.release()
                    blur.release()
                    e.release()
                }
            }

            val w = rgba.cols().toDouble()
            val h = rgba.rows().toDouble()
            val minLen = min(w, h) * 0.18
            val maxGap = min(w, h) * 0.08
            Imgproc.HoughLinesP(edges, linesMat, 1.0, Math.PI / 180.0, 42, minLen, maxGap)

            if (linesMat.rows() < 4) return null

            data class Seg(val p1: Point, val p2: Point, val len: Double, val midX: Double, val midY: Double)

            val topSegs = ArrayList<Seg>()
            val botSegs = ArrayList<Seg>()
            val leftSegs = ArrayList<Seg>()
            val rightSegs = ArrayList<Seg>()

            for (r in 0 until linesMat.rows()) {
                val v = linesMat.get(r, 0) ?: continue
                val p1 = Point(v[0], v[1])
                val p2 = Point(v[2], v[3])
                val dx = p2.x - p1.x
                val dy = p2.y - p1.y
                val len = hypot(dx, dy)
                if (len < minLen) continue
                val angleDeg = abs(Math.toDegrees(atan2(dy, dx)))
                val midX = (p1.x + p2.x) / 2.0
                val midY = (p1.y + p2.y) / 2.0
                val seg = Seg(p1, p2, len, midX, midY)

                val isHoriz = angleDeg < 28.0 || angleDeg > 152.0
                val isVert = angleDeg in 62.0..118.0
                if (isHoriz) {
                    if (midY < h * 0.48) topSegs.add(seg)
                    else if (midY > h * 0.52) botSegs.add(seg)
                } else if (isVert) {
                    if (midX < w * 0.48) leftSegs.add(seg)
                    else if (midX > w * 0.52) rightSegs.add(seg)
                }
            }

            val topLine = topSegs.maxByOrNull { it.len * (1.0 - abs(it.midY / h - 0.16) * 0.5) } ?: return null
            val botLine = botSegs.maxByOrNull { it.len * (1.0 - abs(it.midY / h - 0.84) * 0.5) } ?: return null
            val leftLine = leftSegs.maxByOrNull { it.len * (1.0 - abs(it.midX / w - 0.16) * 0.5) } ?: return null
            val rightLine = rightSegs.maxByOrNull { it.len * (1.0 - abs(it.midX / w - 0.84) * 0.5) } ?: return null

            val tl = intersect(topLine.p1, topLine.p2, leftLine.p1, leftLine.p2) ?: return null
            val tr = intersect(topLine.p1, topLine.p2, rightLine.p1, rightLine.p2) ?: return null
            val br = intersect(botLine.p1, botLine.p2, rightLine.p1, rightLine.p2) ?: return null
            val bl = intersect(botLine.p1, botLine.p2, leftLine.p1, leftLine.p2) ?: return null

            val pts = listOf(tl, tr, br, bl)
            // 允许交点轻微贴边，但不能大幅跑出画面外
            if (pts.any { it.x < -w * 0.08 || it.x > w * 1.08 || it.y < -h * 0.08 || it.y > h * 1.08 }) {
                return null
            }

            val quad = DocumentQuad(
                topLeft = NormalizedPoint((tl.x / w).toFloat(), (tl.y / h).toFloat()).clamped(),
                topRight = NormalizedPoint((tr.x / w).toFloat(), (tr.y / h).toFloat()).clamped(),
                bottomRight = NormalizedPoint((br.x / w).toFloat(), (br.y / h).toFloat()).clamped(),
                bottomLeft = NormalizedPoint((bl.x / w).toFloat(), (bl.y / h).toFloat()).clamped()
            )
            if (!quad.isConvexAndValid()) return null

            val score = scoreQuadWithEdgeContrast(quad, pts, gray)
            return quad to score
        } finally {
            rgb.release()
            lab.release()
            channels.forEach { it.release() }
            edges.release()
            linesMat.release()
            morphKernel.release()
        }
    }

    /**
     * Pass 3: 高明度 + 低饱和度纸张区域分割（排除高饱和度木桌/零食袋等背景干扰）
     */
    private fun detectByPaperRegion(rgba: Mat, gray: Mat): Pair<DocumentQuad, Float>? {
        val rgb = Mat()
        val hsv = Mat()
        val channels = ArrayList<Mat>(3)
        val brightMask = Mat()
        val lowSatMask = Mat()
        val paperMask = Mat()
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(9.0, 9.0))
        try {
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV)
            Core.split(hsv, channels)
            val sCh = channels[1]
            val vCh = channels[2]

            Imgproc.GaussianBlur(vCh, vCh, Size(5.0, 5.0), 0.0)
            Imgproc.threshold(vCh, brightMask, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
            // 纸张通常饱和度较低（< 95），过滤掉木桌和彩色杂物
            Imgproc.threshold(sCh, lowSatMask, 95.0, 255.0, Imgproc.THRESH_BINARY_INV)
            Core.bitwise_and(brightMask, lowSatMask, paperMask)
            Imgproc.morphologyEx(paperMask, paperMask, Imgproc.MORPH_CLOSE, kernel, Point(-1.0, -1.0), 2)
            Imgproc.morphologyEx(paperMask, paperMask, Imgproc.MORPH_OPEN, kernel, Point(-1.0, -1.0), 1)
            return extractBestQuadFromBinary(paperMask, gray)
        } finally {
            rgb.release()
            hsv.release()
            channels.forEach { it.release() }
            brightMask.release()
            lowSatMask.release()
            paperMask.release()
            kernel.release()
        }
    }

    private fun extractBestQuadFromBinary(binary: Mat, gray: Mat): Pair<DocumentQuad, Float>? {
        val width = binary.cols()
        val height = binary.rows()
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        val imageArea = (width * height).toDouble().coerceAtLeast(1.0)
        var bestQuad: DocumentQuad? = null
        var bestScore = 0f

        try {
            Imgproc.findContours(binary, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            val topContours = contours
                .sortedByDescending { Imgproc.contourArea(it) }
                .take(12)

            for (contour in topContours) {
                val area = Imgproc.contourArea(contour)
                val areaRatio = (area / imageArea).toFloat()
                if (areaRatio < 0.09f || areaRatio > 0.94f) continue

                val contour2f = MatOfPoint2f(*contour.toArray())
                val approx = MatOfPoint2f()
                val peri = Imgproc.arcLength(contour2f, true)
                var foundQuadPts: Array<Point>? = null

                for (eps in doubleArrayOf(0.02, 0.035, 0.05, 0.07)) {
                    Imgproc.approxPolyDP(contour2f, approx, eps * peri, true)
                    val pts = approx.toArray()
                    if (pts.size == 4) {
                        val poly = MatOfPoint(*pts)
                        val isConvex = Imgproc.isContourConvex(poly)
                        poly.release()
                        if (isConvex) {
                            foundQuadPts = pts
                            break
                        }
                    }
                }
                contour2f.release()
                approx.release()

                if (foundQuadPts != null) {
                    val ordered = orderCorners(foundQuadPts)
                    val normalized = DocumentQuad(
                        topLeft = NormalizedPoint((ordered[0].x / width).toFloat(), (ordered[0].y / height).toFloat()).clamped(),
                        topRight = NormalizedPoint((ordered[1].x / width).toFloat(), (ordered[1].y / height).toFloat()).clamped(),
                        bottomRight = NormalizedPoint((ordered[2].x / width).toFloat(), (ordered[2].y / height).toFloat()).clamped(),
                        bottomLeft = NormalizedPoint((ordered[3].x / width).toFloat(), (ordered[3].y / height).toFloat()).clamped()
                    )
                    if (!normalized.isConvexAndValid()) continue

                    val score = scoreQuadWithEdgeContrast(normalized, ordered, gray)
                    if (score > bestScore) {
                        bestScore = score
                        bestQuad = normalized
                    }
                }
            }
        } finally {
            contours.forEach { it.release() }
            hierarchy.release()
        }

        return bestQuad?.let { it to bestScore }
    }

    private fun scoreQuadWithEdgeContrast(quad: DocumentQuad, pts: List<Point>, gray: Mat): Float {
        val area = quad.area()
        if (area < 0.09f || area > 0.94f) return 0f
        val areaScore = min(area / 0.55f, 1f)
        val cx = quad.points().map { it.x }.average().toFloat()
        val cy = quad.points().map { it.y }.average().toFloat()
        val centerDist = hypot((cx - 0.5f).toDouble(), (cy - 0.5f).toDouble()).toFloat()
        val centrality = max(0f, 1f - centerDist / 0.72f)

        val maxCos = (0 until 4).maxOf { i ->
            angleCos(pts[i], pts[(i + 2) % 4], pts[(i + 1) % 4])
        }.toFloat()
        if (maxCos > 0.58f) return 0f
        val rectScore = max(0f, 1f - maxCos / 0.58f)

        // 借鉴「拾序」：沿四条边向内/向外采样验证真实边缘亮度跳变
        val contrastScore = computeBoundaryContrast(pts, gray)

        return (areaScore * 0.30f + centrality * 0.16f + rectScore * 0.30f + contrastScore * 0.24f)
            .coerceIn(0f, 1f)
    }

    private fun computeBoundaryContrast(pts: List<Point>, gray: Mat): Float {
        val w = gray.cols()
        val h = gray.rows()
        if (w <= 2 || h <= 2) return 0.5f
        val cx = pts.map { it.x }.average()
        val cy = pts.map { it.y }.average()
        var diffSum = 0.0
        var count = 0
        for (e in 0 until 4) {
            val a = pts[e]
            val b = pts[(e + 1) % 4]
            for (step in 2..8) {
                val t = step / 10.0
                val px = a.x + (b.x - a.x) * t
                val py = a.y + (b.y - a.y) * t
                val inX = (px + (cx - px) * 0.05).roundToInt().coerceIn(0, w - 1)
                val inY = (py + (cy - py) * 0.05).roundToInt().coerceIn(0, h - 1)
                val outX = (px - (cx - px) * 0.04).roundToInt().coerceIn(0, w - 1)
                val outY = (py - (cy - py) * 0.04).roundToInt().coerceIn(0, h - 1)
                val vIn = gray.get(inY, inX)?.get(0) ?: continue
                val vOut = gray.get(outY, outX)?.get(0) ?: continue
                diffSum += abs(vIn - vOut)
                count++
            }
        }
        val avgDiff = if (count > 0) diffSum / count else 0.0
        return (avgDiff / 45.0).toFloat().coerceIn(0f, 1f)
    }

    private fun intersect(p1: Point, p2: Point, p3: Point, p4: Point): Point? {
        val a1 = p2.y - p1.y
        val b1 = p1.x - p2.x
        val c1 = a1 * p1.x + b1 * p1.y
        val a2 = p4.y - p3.y
        val b2 = p3.x - p4.x
        val c2 = a2 * p3.x + b2 * p3.y
        val det = a1 * b2 - a2 * b1
        if (abs(det) < 1e-6) return null
        return Point((b2 * c1 - b1 * c2) / det, (a1 * c2 - a2 * c1) / det)
    }

    private fun orderCorners(points: Array<Point>): List<Point> {
        val tl = points.minBy { it.x + it.y }
        val br = points.maxBy { it.x + it.y }
        val tr = points.maxBy { it.x - it.y }
        val bl = points.minBy { it.x - it.y }
        return listOf(tl, tr, br, bl)
    }

    private fun angleCos(pt1: Point, pt2: Point, vertex: Point): Double {
        val dx1 = pt1.x - vertex.x
        val dy1 = pt1.y - vertex.y
        val dx2 = pt2.x - vertex.x
        val dy2 = pt2.y - vertex.y
        val denom = sqrt((dx1 * dx1 + dy1 * dy1) * (dx2 * dx2 + dy2 * dy2) + 1e-9)
        return abs((dx1 * dx2 + dy1 * dy2) / denom)
    }

    private fun dist(a: Point, b: Point): Double = hypot(a.x - b.x, a.y - b.y)
}
