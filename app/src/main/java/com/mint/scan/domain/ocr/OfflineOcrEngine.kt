package com.mint.scan.domain.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import com.mint.scan.domain.vision.DocumentVisionEngine
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.RotatedRect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class OcrTextLine(
    val text: String,
    val confidence: Float,
    val topY: Float,
    val leftX: Float
)

data class OcrResult(
    val fullText: String,
    val lines: List<OcrTextLine>,
    val elapsedMs: Long
)

/**
 * 100% 离线开源中英文 OCR 引擎（PP-OCRv4 Mobile + ONNX Runtime Android）。
 * - 零 GMS 依赖、零网络权限、国内 IP 100% 离线开箱即用
 * - 三阶段管线：DBNet 文本检测 -> 180° 方向分类 -> PP-OCRv4 CTC 文字识别
 */
class OfflineOcrEngine(private val context: Context) {

    private var env: OrtEnvironment? = null
    private var detSession: OrtSession? = null
    private var clsSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var dictionary: List<String> = emptyList()

    @Synchronized
    private fun ensureLoaded() {
        if (detSession != null && recSession != null && dictionary.isNotEmpty()) return
        DocumentVisionEngine.ensureInitialized()

        val ortEnv = OrtEnvironment.getEnvironment()
        env = ortEnv

        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(max(2, Runtime.getRuntime().availableProcessors() / 2))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }

        val detFile = ensureAssetCopied("ocr/ch_PP-OCRv4_det_mobile.onnx")
        val clsFile = ensureAssetCopied("ocr/ch_ppocr_mobile_v2.0_cls_mobile.onnx")
        val recFile = ensureAssetCopied("ocr/ch_PP-OCRv4_rec_mobile.onnx")

        detSession = ortEnv.createSession(detFile.absolutePath, opts)
        clsSession = ortEnv.createSession(clsFile.absolutePath, opts)
        recSession = ortEnv.createSession(recFile.absolutePath, opts)

        dictionary = loadDictionary(recSession!!)
    }

    private fun ensureAssetCopied(assetPath: String): File {
        val outFile = File(context.noBackupFilesDir, assetPath)
        if (outFile.exists() && outFile.length() > 1024) return outFile
        outFile.parentFile?.mkdirs()
        context.assets.open(assetPath).use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }

    private fun loadDictionary(session: OrtSession): List<String> {
        val embedded = session.metadata?.customMetadata?.get("character")
        val chars = if (!embedded.isNullOrBlank()) {
            embedded.split("\r\n", "\n").filter { it.isNotEmpty() }
        } else {
            context.assets.open("ocr/ppocr_keys_v1.txt").bufferedReader(Charsets.UTF_8).use { reader ->
                reader.readLines().filter { it.isNotEmpty() }
            }
        }
        // Index 0 = CTC blank token, 1..N = chars, N+1 = space
        return buildList(chars.size + 2) {
            add("")
            addAll(chars)
            add(" ")
        }
    }

    fun recognize(bitmap: Bitmap): OcrResult {
        val startMs = System.currentTimeMillis()
        ensureLoaded()

        val srcMat = Mat()
        val rgbMat = Mat()
        try {
            Utils.bitmapToMat(bitmap, srcMat)
            Imgproc.cvtColor(srcMat, rgbMat, Imgproc.COLOR_RGBA2RGB)

            val boxes = detectTextBoxes(rgbMat)
            if (boxes.isEmpty()) {
                return OcrResult("", emptyList(), System.currentTimeMillis() - startMs)
            }

            val sortedBoxes = sortBoxesReadingOrder(boxes)
            val recognizedLines = ArrayList<OcrTextLine>(sortedBoxes.size)

            for (box in sortedBoxes) {
                val cropped = cropTextBox(rgbMat, box) ?: continue
                try {
                    val oriented = orientCropIfUpsideDown(cropped)
                    try {
                        val (text, conf) = recognizeLine(oriented)
                        if (text.isNotBlank() && conf >= 0.35f) {
                            val topY = box.minOf { it.y }.toFloat()
                            val leftX = box.minOf { it.x }.toFloat()
                            recognizedLines.add(OcrTextLine(text.trim(), conf, topY, leftX))
                        }
                    } finally {
                        if (oriented !== cropped) oriented.release()
                    }
                } finally {
                    cropped.release()
                }
            }

            val fullText = formatReadingLines(recognizedLines)
            return OcrResult(
                fullText = fullText,
                lines = recognizedLines,
                elapsedMs = System.currentTimeMillis() - startMs
            )
        } finally {
            srcMat.release()
            rgbMat.release()
        }
    }

    private fun detectTextBoxes(rgbMat: Mat): List<Array<Point>> {
        val ortEnv = env ?: return emptyList()
        val session = detSession ?: return emptyList()

        val origW = rgbMat.cols()
        val origH = rgbMat.rows()
        val maxSide = 960.0
        val ratio = if (max(origW, origH) > maxSide) maxSide / max(origW, origH) else 1.0
        val resizeW = max(32, ((origW * ratio) / 32.0).roundToInt() * 32)
        val resizeH = max(32, ((origH * ratio) / 32.0).roundToInt() * 32)

        val resized = Mat()
        Imgproc.resize(rgbMat, resized, Size(resizeW.toDouble(), resizeH.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)

        val inputBuffer = FloatBuffer.allocate(3 * resizeH * resizeW)
        val bytes = ByteArray(resizeH * resizeW * 3)
        resized.get(0, 0, bytes)
        resized.release()

        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        val hw = resizeH * resizeW
        for (i in 0 until hw) {
            val r = (bytes[i * 3].toInt() and 0xFF) / 255f
            val g = (bytes[i * 3 + 1].toInt() and 0xFF) / 255f
            val b = (bytes[i * 3 + 2].toInt() and 0xFF) / 255f
            inputBuffer.put(i, (b - mean[0]) / std[0])
            inputBuffer.put(hw + i, (g - mean[1]) / std[1])
            inputBuffer.put(2 * hw + i, (r - mean[2]) / std[2])
        }
        inputBuffer.rewind()

        val inputName = session.inputNames.first()
        val tensor = OnnxTensor.createTensor(ortEnv, inputBuffer, longArrayOf(1, 3, resizeH.toLong(), resizeW.toLong()))
        val probMat = Mat(resizeH, resizeW, CvType.CV_32FC1)
        val binaryMat = Mat()
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        val resultBoxes = ArrayList<Array<Point>>()

        try {
            session.run(mapOf(inputName to tensor)).use { outputs ->
                val rawOut = outputs[0].value
                val probData = flatten4DFloat(rawOut, resizeH, resizeW)
                probMat.put(0, 0, probData)
            }

            Imgproc.threshold(probMat, binaryMat, 0.30, 255.0, Imgproc.THRESH_BINARY)
            binaryMat.convertTo(binaryMat, CvType.CV_8UC1)
            Imgproc.findContours(binaryMat, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)

            val scaleX = origW.toDouble() / resizeW.toDouble()
            val scaleY = origH.toDouble() / resizeH.toDouble()

            for (contour in contours.take(150)) {
                val contour2f = MatOfPoint2f(*contour.toArray())
                val minRect: RotatedRect = Imgproc.minAreaRect(contour2f)
                contour2f.release()

                val minEdge = min(minRect.size.width, minRect.size.height)
                if (minEdge < 3.0) continue

                val score = boxMeanScore(probMat, minRect)
                if (score < 0.52f) continue

                // Unclip DBNet 收缩框回扩至文字外沿
                val unclipped = unclipRotatedRect(minRect, unclipRatio = 1.65)
                val pts = Array(4) { Point() }
                unclipped.points(pts)
                val ordered = orderBoxPoints(pts).map { p ->
                    Point(
                        (p.x * scaleX).coerceIn(0.0, (origW - 1).toDouble()),
                        (p.y * scaleY).coerceIn(0.0, (origH - 1).toDouble())
                    )
                }.toTypedArray()

                val boxW = hypot(ordered[1].x - ordered[0].x, ordered[1].y - ordered[0].y)
                val boxH = hypot(ordered[3].x - ordered[0].x, ordered[3].y - ordered[0].y)
                if (boxW >= 6.0 && boxH >= 6.0) {
                    resultBoxes.add(ordered)
                }
            }
        } finally {
            tensor.close()
            probMat.release()
            binaryMat.release()
            contours.forEach { it.release() }
            hierarchy.release()
        }

        return resultBoxes
    }

    private fun orientCropIfUpsideDown(cropRgb: Mat): Mat {
        val ortEnv = env ?: return cropRgb
        val session = clsSession ?: return cropRgb
        val targetH = 48
        val targetW = 192
        val aspect = cropRgb.cols().toFloat() / cropRgb.rows().coerceAtLeast(1)
        val scaledW = min(targetW, max(16, ceil(targetH * aspect).toInt()))

        val resized = Mat()
        Imgproc.resize(cropRgb, resized, Size(scaledW.toDouble(), targetH.toDouble()))
        val bytes = ByteArray(targetH * scaledW * 3)
        resized.get(0, 0, bytes)
        resized.release()

        val hw = targetH * targetW
        val buf = FloatBuffer.allocate(3 * hw)
        for (y in 0 until targetH) {
            for (x in 0 until scaledW) {
                val srcIdx = (y * scaledW + x) * 3
                val dstIdx = y * targetW + x
                val r = ((bytes[srcIdx].toInt() and 0xFF) / 255f - 0.5f) / 0.5f
                val g = ((bytes[srcIdx + 1].toInt() and 0xFF) / 255f - 0.5f) / 0.5f
                val b = ((bytes[srcIdx + 2].toInt() and 0xFF) / 255f - 0.5f) / 0.5f
                buf.put(dstIdx, b)
                buf.put(hw + dstIdx, g)
                buf.put(2 * hw + dstIdx, r)
            }
        }
        buf.rewind()

        val tensor = OnnxTensor.createTensor(ortEnv, buf, longArrayOf(1, 3, targetH.toLong(), targetW.toLong()))
        return try {
            val shouldRotate = session.run(mapOf(session.inputNames.first() to tensor)).use { out ->
                @Suppress("UNCHECKED_CAST")
                val probs = (out[0].value as Array<FloatArray>)[0]
                probs.size >= 2 && probs[1] > 0.90f && probs[1] > probs[0]
            }
            if (shouldRotate) {
                val rotated = Mat()
                Core.rotate(cropRgb, rotated, Core.ROTATE_180)
                rotated
            } else {
                cropRgb
            }
        } catch (_: Throwable) {
            cropRgb
        } finally {
            tensor.close()
        }
    }

    private fun recognizeLine(cropRgb: Mat): Pair<String, Float> {
        val ortEnv = env ?: return "" to 0f
        val session = recSession ?: return "" to 0f

        val targetH = 48
        val aspect = cropRgb.cols().toFloat() / cropRgb.rows().coerceAtLeast(1)
        val targetW = ceil(targetH * aspect).toInt().coerceIn(32, 1280)

        val resized = Mat()
        Imgproc.resize(cropRgb, resized, Size(targetW.toDouble(), targetH.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        val bytes = ByteArray(targetH * targetW * 3)
        resized.get(0, 0, bytes)
        resized.release()

        val hw = targetH * targetW
        val buf = FloatBuffer.allocate(3 * hw)
        for (i in 0 until hw) {
            val r = ((bytes[i * 3].toInt() and 0xFF) / 255f - 0.5f) / 0.5f
            val g = ((bytes[i * 3 + 1].toInt() and 0xFF) / 255f - 0.5f) / 0.5f
            val b = ((bytes[i * 3 + 2].toInt() and 0xFF) / 255f - 0.5f) / 0.5f
            buf.put(i, b)
            buf.put(hw + i, g)
            buf.put(2 * hw + i, r)
        }
        buf.rewind()

        val tensor = OnnxTensor.createTensor(ortEnv, buf, longArrayOf(1, 3, targetH.toLong(), targetW.toLong()))
        return try {
            session.run(mapOf(session.inputNames.first() to tensor)).use { outputs ->
                @Suppress("UNCHECKED_CAST")
                val logits = (outputs[0].value as Array<Array<FloatArray>>)[0]
                decodeCtc(logits)
            }
        } finally {
            tensor.close()
        }
    }

    private fun decodeCtc(steps: Array<FloatArray>): Pair<String, Float> {
        val sb = StringBuilder()
        var prevIndex = 0
        var confSum = 0f
        var count = 0

        for (step in steps) {
            var bestIdx = 0
            var bestVal = step[0]
            for (c in 1 until step.size) {
                if (step[c] > bestVal) {
                    bestVal = step[c]
                    bestIdx = c
                }
            }
            if (bestIdx != 0 && bestIdx != prevIndex && bestIdx < dictionary.size) {
                sb.append(dictionary[bestIdx])
                confSum += bestVal
                count++
            }
            prevIndex = bestIdx
        }
        val avgConf = if (count > 0) confSum / count else 0f
        return sb.toString() to avgConf
    }

    private fun cropTextBox(rgbMat: Mat, pts: Array<Point>): Mat? {
        val wTop = hypot(pts[1].x - pts[0].x, pts[1].y - pts[0].y)
        val wBot = hypot(pts[2].x - pts[3].x, pts[2].y - pts[3].y)
        val hLeft = hypot(pts[3].x - pts[0].x, pts[3].y - pts[0].y)
        val hRight = hypot(pts[2].x - pts[1].x, pts[2].y - pts[1].y)
        val cropW = max(wTop, wBot).roundToInt().coerceAtLeast(8)
        val cropH = max(hLeft, hRight).roundToInt().coerceAtLeast(8)

        val srcPts = MatOfPoint2f(pts[0], pts[1], pts[2], pts[3])
        val dstPts = MatOfPoint2f(
            Point(0.0, 0.0),
            Point((cropW - 1).toDouble(), 0.0),
            Point((cropW - 1).toDouble(), (cropH - 1).toDouble()),
            Point(0.0, (cropH - 1).toDouble())
        )
        val m = Imgproc.getPerspectiveTransform(srcPts, dstPts)
        val dst = Mat()
        return try {
            Imgproc.warpPerspective(
                rgbMat,
                dst,
                m,
                Size(cropW.toDouble(), cropH.toDouble()),
                Imgproc.INTER_CUBIC,
                Core.BORDER_REPLICATE
            )
            if (cropH.toFloat() / cropW.toFloat() >= 1.5f) {
                val rotated = Mat()
                Core.rotate(dst, rotated, Core.ROTATE_90_COUNTERCLOCKWISE)
                dst.release()
                rotated
            } else {
                dst
            }
        } catch (_: Throwable) {
            dst.release()
            null
        } finally {
            srcPts.release()
            dstPts.release()
            m.release()
        }
    }

    private fun unclipRotatedRect(rect: RotatedRect, unclipRatio: Double): RotatedRect {
        val w = rect.size.width
        val h = rect.size.height
        val area = w * h
        val peri = 2.0 * (w + h)
        val distance = area * unclipRatio / max(1.0, peri)
        return RotatedRect(
            rect.center,
            Size(w + 2.0 * distance, h + 2.0 * distance),
            rect.angle
        )
    }

    private fun boxMeanScore(probMat: Mat, rect: RotatedRect): Float {
        val b = rect.boundingRect()
        val x0 = b.x.coerceIn(0, probMat.cols() - 1)
        val y0 = b.y.coerceIn(0, probMat.rows() - 1)
        val x1 = (b.x + b.width).coerceIn(x0 + 1, probMat.cols())
        val y1 = (b.y + b.height).coerceIn(y0 + 1, probMat.rows())
        val sub = probMat.submat(y0, y1, x0, x1)
        val meanVal = Core.mean(sub).`val`[0].toFloat()
        sub.release()
        return meanVal
    }

    private fun orderBoxPoints(pts: Array<Point>): List<Point> {
        val sortedByX = pts.sortedBy { it.x }
        val left = sortedByX.take(2).sortedBy { it.y }
        val right = sortedByX.takeLast(2).sortedBy { it.y }
        return listOf(left[0], right[0], right[1], left[1])
    }

    private fun sortBoxesReadingOrder(boxes: List<Array<Point>>): List<Array<Point>> {
        val sorted = boxes.sortedWith(compareBy<Array<Point>> { it[0].y }.thenBy { it[0].x }).toMutableList()
        for (i in 0 until sorted.size - 1) {
            for (j in i downTo 0) {
                if (abs(sorted[j + 1][0].y - sorted[j][0].y) < 16.0 &&
                    sorted[j + 1][0].x < sorted[j][0].x
                ) {
                    val tmp = sorted[j]
                    sorted[j] = sorted[j + 1]
                    sorted[j + 1] = tmp
                } else {
                    break
                }
            }
        }
        return sorted
    }

    private fun formatReadingLines(lines: List<OcrTextLine>): String {
        if (lines.isEmpty()) return ""
        val sb = StringBuilder()
        var lastY = lines.first().topY
        lines.forEachIndexed { idx, line ->
            if (idx > 0) {
                if (abs(line.topY - lastY) < 22f) {
                    sb.append("  ")
                } else {
                    sb.append("\n")
                }
            }
            sb.append(line.text)
            lastY = line.topY
        }
        return sb.toString()
    }

    @Suppress("UNCHECKED_CAST")
    private fun flatten4DFloat(raw: Any, h: Int, w: Int): FloatArray {
        val arr = raw as Array<Array<Array<FloatArray>>>
        val channel = arr[0][0]
        val out = FloatArray(h * w)
        for (y in 0 until h) {
            System.arraycopy(channel[y], 0, out, y * w, w)
        }
        return out
    }

    fun close() {
        detSession?.close()
        clsSession?.close()
        recSession?.close()
        detSession = null
        clsSession = null
        recSession = null
    }
}
