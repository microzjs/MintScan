package com.mint.scan.domain.vision

import android.graphics.Bitmap
import com.mint.scan.domain.model.ScanFilter
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.max

/**
 * 扫描全能王级本地图像增强还原引擎：
 * - 智能增亮（COLOR_ENHANCED）：Lab 局部背景除法消除阴影 + 纸底自动漂白 + 红章/蓝字色度还原 + 文字锐化
 * - 高清黑白（BLACK_WHITE）：光照平整化 + 高斯自适应二值化 + 背景去噪，打印级白底黑字
 * - 清晰灰度（GRAYSCALE）：去阴影 + 高对比度灰度字迹
 * - 原图（ORIGINAL）：保留原始画面
 */
object ImageEnhancer {

    fun enhance(source: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL || !DocumentVisionEngine.ensureInitialized()) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }

        val src = Mat()
        val dst = Mat()
        try {
            Utils.bitmapToMat(source, src)
            when (filter) {
                ScanFilter.COLOR_ENHANCED -> enhanceMagicColor(src, dst)
                ScanFilter.GRAYSCALE -> enhanceGrayscale(src, dst)
                ScanFilter.BLACK_WHITE -> enhanceBlackAndWhite(src, dst)
                ScanFilter.ORIGINAL -> src.copyTo(dst)
            }
            val out = Bitmap.createBitmap(dst.cols(), dst.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(dst, out)
            return out
        } catch (_: Throwable) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        } finally {
            src.release()
            dst.release()
        }
    }

    /**
     * 扫描全能王「智能增亮 / 魔法色彩」还原算法：
     * 1. Lab 亮度通道估算平滑纸面光照并做除法归平（彻底消除手机阴影/折痕灰暗）
     * 2. 自动拉升纸底白点 + 压深墨迹黑点（让发黄纸张变纯白、印刷字体变深黑）
     * 3. 保留并轻度增强 a/b 色彩通道（红公章、蓝批注更鲜明，同时去除纸底黄偏色）
     */
    private fun enhanceMagicColor(srcRgba: Mat, dstRgba: Mat) {
        val rgb = Mat()
        val lab = Mat()
        val channels = ArrayList<Mat>(3)
        val bg = Mat()
        val divided = Mat()
        val contrasted = Mat()
        val blurred = Mat()
        val sharpened = Mat()
        val paperMask = Mat()
        val kernelSize = computeBackgroundKernelSize(srcRgba.cols(), srcRgba.rows())
        val morphKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(17.0, 17.0))
        try {
            Imgproc.cvtColor(srcRgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            Core.split(lab, channels)

            val lCh = channels[0]
            val aCh = channels[1]
            val bCh = channels[2]

            // 1. 局部光照背景估计 + 除法拉平
            Imgproc.dilate(lCh, bg, morphKernel)
            Imgproc.GaussianBlur(bg, bg, Size(kernelSize.toDouble(), kernelSize.toDouble()), 0.0)
            Core.max(bg, Scalar(38.0), bg)
            Core.divide(lCh, bg, divided, 255.0)

            // 2. 扫描级 S 型/线性高对比度拉伸：浅灰纸底直接漂白到 255，深色字迹进一步加深
            // out = clamp((divided - 30) * 1.24, 0, 255)
            divided.convertTo(contrasted, CvType.CV_8UC1, 1.24, -34.0)

            // 3. 文字笔画锐化（Unsharp Mask）
            Imgproc.GaussianBlur(contrasted, blurred, Size(0.0, 0.0), 1.5)
            Core.addWeighted(contrasted, 1.42, blurred, -0.42, 0.0, sharpened)

            // 4. 去除纸面发黄偏色：亮度极高的纯纸底区域把 a/b 拉向中性白(128)，保留彩色印章与批注
            Imgproc.threshold(sharpened, paperMask, 232.0, 255.0, Imgproc.THRESH_BINARY)
            aCh.setTo(Scalar(128.0), paperMask)
            bCh.setTo(Scalar(128.0), paperMask)

            channels[0] = sharpened
            Core.merge(channels, lab)
            Imgproc.cvtColor(lab, rgb, Imgproc.COLOR_Lab2RGB)
            Imgproc.cvtColor(rgb, dstRgba, Imgproc.COLOR_RGB2RGBA)
        } finally {
            rgb.release()
            lab.release()
            channels.forEach { it.release() }
            bg.release()
            divided.release()
            contrasted.release()
            blurred.release()
            sharpened.release()
            paperMask.release()
            morphKernel.release()
        }
    }

    private fun enhanceGrayscale(srcRgba: Mat, dstRgba: Mat) {
        val gray = Mat()
        val bg = Mat()
        val norm = Mat()
        val contrasted = Mat()
        val sharpened = Mat()
        val blurred = Mat()
        val kernelSize = computeBackgroundKernelSize(srcRgba.cols(), srcRgba.rows())
        val morphKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(17.0, 17.0))
        try {
            Imgproc.cvtColor(srcRgba, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.dilate(gray, bg, morphKernel)
            Imgproc.GaussianBlur(bg, bg, Size(kernelSize.toDouble(), kernelSize.toDouble()), 0.0)
            Core.max(bg, Scalar(38.0), bg)
            Core.divide(gray, bg, norm, 255.0)
            norm.convertTo(contrasted, CvType.CV_8UC1, 1.26, -38.0)

            Imgproc.GaussianBlur(contrasted, blurred, Size(0.0, 0.0), 1.4)
            Core.addWeighted(contrasted, 1.40, blurred, -0.40, 0.0, sharpened)
            Imgproc.cvtColor(sharpened, dstRgba, Imgproc.COLOR_GRAY2RGBA)
        } finally {
            gray.release()
            bg.release()
            norm.release()
            contrasted.release()
            sharpened.release()
            blurred.release()
            morphKernel.release()
        }
    }

    private fun enhanceBlackAndWhite(srcRgba: Mat, dstRgba: Mat) {
        val gray = Mat()
        val bg = Mat()
        val norm = Mat()
        val adaptive = Mat()
        val globalClean = Mat()
        val combined = Mat()
        val kernelSize = computeBackgroundKernelSize(srcRgba.cols(), srcRgba.rows())
        val morphKernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(17.0, 17.0))
        try {
            Imgproc.cvtColor(srcRgba, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.dilate(gray, bg, morphKernel)
            Imgproc.GaussianBlur(bg, bg, Size(kernelSize.toDouble(), kernelSize.toDouble()), 0.0)
            Core.max(bg, Scalar(36.0), bg)
            Core.divide(gray, bg, norm, 255.0)

            Imgproc.GaussianBlur(norm, norm, Size(3.0, 3.0), 0.0)
            val blockSize = (max(srcRgba.cols(), srcRgba.rows()) / 42).coerceIn(21, 51).let {
                if (it % 2 == 0) it + 1 else it
            }
            Imgproc.adaptiveThreshold(
                norm,
                adaptive,
                255.0,
                Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                Imgproc.THRESH_BINARY,
                blockSize,
                15.0
            )
            Imgproc.threshold(norm, globalClean, 198.0, 255.0, Imgproc.THRESH_BINARY)
            Core.bitwise_or(adaptive, globalClean, combined)
            Imgproc.cvtColor(combined, dstRgba, Imgproc.COLOR_GRAY2RGBA)
        } finally {
            gray.release()
            bg.release()
            norm.release()
            adaptive.release()
            globalClean.release()
            combined.release()
            morphKernel.release()
        }
    }

    private fun computeBackgroundKernelSize(width: Int, height: Int): Int {
        val raw = (max(width, height) / 14).coerceIn(31, 101)
        return if (raw % 2 == 0) raw + 1 else raw
    }
}
