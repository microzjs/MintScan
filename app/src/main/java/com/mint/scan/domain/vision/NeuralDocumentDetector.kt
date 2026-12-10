package com.mint.scan.domain.vision

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.NormalizedPoint
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max

/**
 * 端侧深度学习文档四角回归检测引擎（DocAligner-LCNet100, 4.55MB ONNX）：
 * - 直接预测纸张 4 个角点热力图（[1, 4, H, W]），对翻开书页、杂乱桌面、叠纸、阴影远胜传统 OpenCV 边缘检测
 * - 专为「小米 14 原生徕卡相机拍摄」与「内置 0.6x/1x/2x/3.2x 变焦相机」提供毫秒级精准寻边
 */
class NeuralDocumentDetector(private val context: Context) {

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    @Synchronized
    private fun ensureLoaded(): Boolean {
        if (session != null) return true
        return try {
            val ortEnv = OrtEnvironment.getEnvironment()
            env = ortEnv
            val modelFile = ensureAssetCopied("vision/docaligner_lcnet100.onnx")
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(max(2, Runtime.getRuntime().availableProcessors() / 2))
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            session = ortEnv.createSession(modelFile.absolutePath, opts)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun ensureAssetCopied(assetPath: String): File {
        val outFile = File(context.noBackupFilesDir, assetPath)
        if (outFile.exists() && outFile.length() > 1_000_000) return outFile
        outFile.parentFile?.mkdirs()
        context.assets.open(assetPath).use { input ->
            outFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }

    fun detect(bitmap: Bitmap): QuadDetectionResult? {
        if (!ensureLoaded()) return null
        val ortEnv = env ?: return null
        val ortSession = session ?: return null

        val inputSize = 256
        val resized = Bitmap.createScaledBitmap(bitmap, inputSize, inputSize, true)
        val pixels = IntArray(inputSize * inputSize)
        resized.getPixels(pixels, 0, inputSize, 0, 0, inputSize, inputSize)
        if (resized !== bitmap) resized.recycle()

        // DocAligner 预处理：BGR 顺序，归一化至 [0, 1]，CHW 格式 [1, 3, 256, 256]
        val hw = inputSize * inputSize
        val floatBuf = FloatBuffer.allocate(3 * hw)
        for (i in 0 until hw) {
            val px = pixels[i]
            val r = ((px shr 16) and 0xFF) / 255f
            val g = ((px shr 8) and 0xFF) / 255f
            val b = (px and 0xFF) / 255f
            floatBuf.put(i, b)
            floatBuf.put(hw + i, g)
            floatBuf.put(2 * hw + i, r)
        }
        floatBuf.rewind()

        val inputName = ortSession.inputNames.first()
        val tensor = OnnxTensor.createTensor(
            ortEnv,
            floatBuf,
            longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong())
        )
        return try {
            ortSession.run(mapOf(inputName to tensor)).use { outputs ->
                val raw = outputs[0].value
                decodeHeatmapQuad(raw)
            }
        } catch (_: Throwable) {
            null
        } finally {
            tensor.close()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeHeatmapQuad(rawOutput: Any): QuadDetectionResult? {
        val batch = rawOutput as? Array<Array<Array<FloatArray>>> ?: return null
        val heatmaps = batch.firstOrNull() ?: return null
        if (heatmaps.size < 4) return null

        val corners = ArrayList<NormalizedPoint>(4)
        var peakSum = 0f

        for (c in 0 until 4) {
            val map = heatmaps[c]
            val h = map.size
            val w = map.firstOrNull()?.size ?: return null

            var maxVal = 0f
            var maxX = 0
            var maxY = 0
            for (y in 0 until h) {
                val row = map[y]
                for (x in 0 until w) {
                    val v = row[x]
                    if (v > maxVal) {
                        maxVal = v
                        maxX = x
                        maxY = y
                    }
                }
            }
            if (maxVal < 0.22f) return null
            peakSum += maxVal

            // 在峰值附近计算热力图加权质心，亚像素级精准锁定角点
            val thresh = max(0.30f, maxVal * 0.55f)
            var sumW = 0.0
            var sumX = 0.0
            var sumY = 0.0
            val r = 10
            val y0 = (maxY - r).coerceAtLeast(0)
            val y1 = (maxY + r).coerceAtMost(h - 1)
            val x0 = (maxX - r).coerceAtLeast(0)
            val x1 = (maxX + r).coerceAtMost(w - 1)

            for (y in y0..y1) {
                val row = map[y]
                for (x in x0..x1) {
                    val v = row[x]
                    if (v >= thresh) {
                        sumW += v
                        sumX += x * v
                        sumY += y * v
                    }
                }
            }

            val cx = if (sumW > 0) (sumX / sumW).toFloat() else maxX.toFloat()
            val cy = if (sumW > 0) (sumY / sumW).toFloat() else maxY.toFloat()
            corners.add(
                NormalizedPoint(
                    x = (cx / (w - 1).coerceAtLeast(1)).coerceIn(0f, 1f),
                    y = (cy / (h - 1).coerceAtLeast(1)).coerceIn(0f, 1f)
                )
            )
        }

        // 稳健排序为 topLeft, topRight, bottomRight, bottomLeft
        val tl = corners.minBy { it.x + it.y }
        val br = corners.maxBy { it.x + it.y }
        val tr = corners.maxBy { it.x - it.y }
        val bl = corners.minBy { it.x - it.y }
        val quad = DocumentQuad(tl, tr, br, bl)

        if (!quad.isConvexAndValid()) return null
        val confidence = (peakSum / 4f).coerceIn(0f, 1f)
        return QuadDetectionResult(quad = quad, confidence = confidence, usedFallback = false)
    }

    fun close() {
        session?.close()
        session = null
    }
}
