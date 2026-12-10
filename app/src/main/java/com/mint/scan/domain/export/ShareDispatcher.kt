package com.mint.scan.domain.export

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * 全格式 × 全渠道安全外发调度器（零 QUERY_ALL_PACKAGES 权限）：
 * - 支持 PDF、单张图片、多图批量、纵向拼接长图、OCR 纯文本
 * - 完整兼容国内 App（微信/企微/QQ/钉钉/飞书/WPS/小米互传）、
 *   国外 App（Telegram/WhatsApp/Slack/LocalSend/Google Drive）、
 *   国内外邮箱客户端（QQ邮箱/网易邮箱/小米邮件/Gmail/Outlook）
 *   以及系统蓝牙传输（Bluetooth OPP）
 */
object ShareDispatcher {

    private fun authority(context: Context): String = "${context.packageName}.fileprovider"

    fun uriForStagingFile(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, authority(context), file)

    /**
     * 标准系统分享面板：发送单个 PDF 文件
     */
    fun sharePdf(context: Context, pdfFile: File, subject: String): Boolean {
        val uri = uriForStagingFile(context, pdfFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TITLE, pdfFile.name)
            clipData = ClipData.newRawUri(pdfFile.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return launchChooser(context, intent, "发送 PDF 到应用 / 邮箱 / 蓝牙")
    }

    /**
     * 标准系统分享面板：发送单张图片（单页高清图 或 拼接长图，100% 兼容微信好友直发）
     */
    fun shareSingleImage(context: Context, imageFile: File, subject: String): Boolean {
        val uri = uriForStagingFile(context, imageFile)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TITLE, imageFile.name)
            clipData = ClipData.newRawUri(imageFile.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return launchChooser(context, intent, "发送扫描图片")
    }

    /**
     * 标准系统分享面板：多图批量外发（适合 QQ/飞书/钉钉/Telegram/WhatsApp/邮箱多附件/蓝牙批量）
     * 关键：必须把每一张图的 Uri 都加入 ClipData，否则蓝牙和部分邮箱在 Android 12+ 上会无权读取！
     */
    fun shareMultipleImages(context: Context, imageFiles: List<File>, subject: String): Boolean {
        if (imageFiles.isEmpty()) return false
        if (imageFiles.size == 1) {
            return shareSingleImage(context, imageFiles.first(), subject)
        }
        val uris = ArrayList<Uri>(imageFiles.size)
        var clip: ClipData? = null
        imageFiles.forEach { file ->
            val uri = uriForStagingFile(context, file)
            uris.add(uri)
            if (clip == null) {
                clip = ClipData.newRawUri(file.name, uri)
            } else {
                clip?.addItem(ClipData.Item(uri))
            }
        }

        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "image/jpeg"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TITLE, "$subject (${imageFiles.size}张)")
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return launchChooser(context, intent, "批量发送 ${imageFiles.size} 张扫描图片")
    }

    /**
     * 邮箱直发通道：优先定向唤起手机已安装的国内外邮箱客户端（QQ邮箱/网易/Gmail/Outlook/系统邮件），
     * 自动附带 PDF 或全部多张扫描图片作为附件，并自动填入邮件主题与可选 OCR 摘要正文。
     */
    fun shareViaEmail(
        context: Context,
        files: List<File>,
        mimeType: String,
        subject: String,
        bodyText: String = ""
    ): Boolean {
        if (files.isEmpty()) return false
        val uris = ArrayList(files.map { uriForStagingFile(context, it) })
        var clip: ClipData? = null
        files.forEachIndexed { idx, file ->
            val uri = uris[idx]
            if (clip == null) {
                clip = ClipData.newRawUri(file.name, uri)
            } else {
                clip?.addItem(ClipData.Item(uri))
            }
        }

        val isMultiple = uris.size > 1
        val sendIntent = Intent(if (isMultiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
            type = mimeType
            if (isMultiple) {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            } else {
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
            putExtra(Intent.EXTRA_SUBJECT, subject)
            if (bodyText.isNotBlank()) {
                putExtra(Intent.EXTRA_TEXT, bodyText)
            }
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        // 先尝试通过 mailto selector 精准筛选邮箱应用（无需 QUERY_ALL_PACKAGES）
        val emailSelector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        val targetedEmailIntent = Intent(sendIntent).apply {
            selector = emailSelector
        }
        return try {
            val chooser = Intent.createChooser(targetedEmailIntent, "选择邮箱客户端发送").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        } catch (_: ActivityNotFoundException) {
            // 若设备无标准 mailto 客户端，优雅降级为系统通用分享面板
            launchChooser(context, sendIntent, "选择邮箱或应用发送附件")
        } catch (_: Throwable) {
            launchChooser(context, sendIntent, "选择邮箱或应用发送附件")
        }
    }

    /**
     * 蓝牙 / 近场互传 / 通用文件兼容通道：
     * 部分国产 ROM 对 application/pdf 折叠蓝牙入口，使用标准通配 MIME + 完整 ClipData 授权确保蓝牙 OPP 必现。
     */
    fun shareViaBluetoothOrUniversal(
        context: Context,
        files: List<File>,
        allImages: Boolean,
        subject: String
    ): Boolean {
        if (files.isEmpty()) return false
        val uris = ArrayList(files.map { uriForStagingFile(context, it) })
        var clip: ClipData? = null
        files.forEachIndexed { idx, file ->
            val uri = uris[idx]
            if (clip == null) {
                clip = ClipData.newRawUri(file.name, uri)
            } else {
                clip?.addItem(ClipData.Item(uri))
            }
        }

        val isMultiple = uris.size > 1
        val intent = Intent(if (isMultiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
            type = if (allImages) "image/*" else "*/*"
            if (isMultiple) {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            } else {
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TITLE, files.first().name)
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return launchChooser(context, intent, "通过蓝牙 / 互传 / 任意应用发送")
    }

    /**
     * 分享离线 OCR 提取出的纯文本 / Markdown
     */
    fun sharePlainText(context: Context, title: String, text: String): Boolean {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        return launchChooser(context, intent, "发送识别文字")
    }

    fun copyFileToSafUri(context: Context, sourceFile: File, targetUri: Uri): Boolean {
        return try {
            context.contentResolver.openOutputStream(targetUri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out)
                }
            } != null
        } catch (_: Throwable) {
            false
        }
    }

    private fun launchChooser(context: Context, target: Intent, title: String): Boolean {
        return try {
            val chooser = Intent.createChooser(target, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
