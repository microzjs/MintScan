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
 * - 智能增亮（COLOR_ENHANCED）：Lab 局部背景除法去阴影 + 温和纸底漂白 + 保留红章/蓝字 + 锐化
 * - 证件原彩还原（enhanceIdCard）：专为人像/国徽/底纹防伪卡片设计，绝不过曝丢细节！
 * - 高清黑白（BLACK_WHITE）：光照平整化 + 高斯自适应二值化 + 背景去噪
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
     * 证件专用高保真自然还原（解决身份证/银行卡过曝、人像发白、国徽与淡蓝底纹丢失问题）：
     * - 绝不做纸张强力漂白与高光截断
     * - 仅在 Lab 亮度通道做轻度局部 CLAHE 暗部微提亮（25% 混合）+ 温和文字锐化，
     *   完整保留人像肤色、国徽细节、防伪网纹与清晰字迹。
     */
    fun enhanceIdCard(source: Bitmap): Bitmap {
        if (!DocumentVisionEngine.ensureInitialized()) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        }
        val src = Mat()
        val rgb = Mat()
        val lab = Mat()
        val channels = ArrayList<Mat>(3)
        val claheL = Mat()
        val blendedL = Mat()
        val blurredL = Mat()
        val sharpL = Mat()
        val dst = Mat()
        try {
            Utils.bitmapToMat(source, src)
            Imgproc.cvtColor(src, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            Core.split(lab, channels)

            val lCh = channels[0]
            // 轻度 CLAHE（clipLimit=1.4）只温和改善阴影与局部层次，绝不拉爆高光
            val clahe = Imgproc.createCLAHE(1.4, Size(8.0, 8.0))
            clahe.apply(lCh, claheL)
            Core.addWeighted(lCh, 0.74, claheL, 0.26, 0.0, blendedL)

            // 轻微锐化让身份证姓名、号码、签发机关更锐利，同时避免人像颗粒噪点
            Imgproc.GaussianBlur(blendedL, blurredL, Size(0.0, 0.0), 1.2)
            Core.addWeighted(blendedL, 1.18, blurredL, -0.18, 0.0, sharpL)

            channels[0] = sharpL
            Core.merge(channels, lab)
            Imgproc.cvtColor(lab, rgb, Imgproc.COLOR_Lab2RGB)
            Imgproc.cvtColor(rgb, dst, Imgproc.COLOR_RGB2RGBA)

            val out = Bitmap.createBitmap(dst.cols(), dst.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(dst, out)
            return out
        } catch (_: Throwable) {
            return source.copy(Bitmap.Config.ARGB_8888, false)
        } finally {
            src.release()
            rgb.release()
            lab.release()
            channels.forEach { it.release() }
            claheL.release()
            blendedL.release()
            blurredL.release()
            sharpL.release()
            dst.release()
        }
    }

    /**
     * 扫描全能王「智能增亮 / 魔法色彩」还原算法（适用于白纸文档/合同/教材）：
     * 调优为更温和的对比度曲线，去阴影漂白的同时保留彩色插图与红章中间调细节。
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

            Imgproc.dilate(lCh, bg, morphKernel)
            Imgproc.GaussianBlur(bg, bg, Size(kernelSize.toDouble(), kernelSize.toDouble()), 0.0)
            Core.max(bg, Scalar(40.0), bg)
            Core.divide(lCh, bg, divided, 250.0)

            // 温和增强对比度，保留中间调与浅色线条细节，避免过曝发白
            divided.convertTo(contrasted, CvType.CV_8UC1, 1.15, -20.0)

            Imgproc.GaussianBlur(contrasted, blurred, Size(0.0, 0.0), 1.4)
            Core.addWeighted(contrasted, 1.32, blurred, -0.32, 0.0, sharpened)

            // 仅对极高亮度纯纸底去黄偏色，保护印章与浅色图纹
            Imgproc.threshold(sharpened, paperMask, 238.0, 255.0, Imgproc.THRESH_BINARY)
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
            Core.max(bg, Scalar(40.0), bg)
            Core.divide(gray, bg, norm, 252.0)
            norm.convertTo(contrasted, CvType.CV_8UC1, 1.18, -24.0)

            Imgproc.GaussianBlur(contrasted, blurred, Size(0.0, 0.0), 1.3)
            Core.addWeighted(contrasted, 1.32, blurred, -0.32, 0.0, sharpened)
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
            Core.max(bg, Scalar(38.0), bg)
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
                14.0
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
