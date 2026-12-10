package com.mint.scan.data.local

import android.content.Context
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 所有原图、增强结果与外发暂存文件严格保存在应用私有沙箱目录内：
 * - filesDir/docs/{docId}/ : 持久化文档原图与处理结果（不进系统相册、不泄露）
 * - cacheDir/shared_staging/ : 仅用于 FileProvider 外发给微信/邮箱/蓝牙，阅后即焚
 */
class PrivateStorageManager(private val context: Context) {

    private val docsRoot: File
        get() = File(context.filesDir, "docs").apply { mkdirs() }

    val shareStagingDir: File
        get() = File(context.cacheDir, "shared_staging").apply { mkdirs() }

    val exportsDir: File
        get() = File(context.cacheDir, "exports").apply { mkdirs() }

    fun documentDir(docId: String): File = File(docsRoot, docId).apply { mkdirs() }

    fun createOriginalFile(docId: String, pageId: String): File =
        File(documentDir(docId), "${pageId}_orig.jpg")

    fun createProcessedFile(docId: String, pageId: String, revision: Long = System.currentTimeMillis()): File =
        File(documentDir(docId), "${pageId}_proc_${revision}.jpg")

    fun createStagingFile(baseName: String, extension: String): File {
        val safeName = sanitizeFilename(baseName)
        val ext = extension.trimStart('.')
        return File(shareStagingDir, "${safeName}.${ext}")
    }

    fun copyUriToFile(uri: Uri, target: File): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            } != null
        } catch (_: Throwable) {
            false
        }
    }

    fun deleteDocumentFiles(docId: String) {
        File(docsRoot, docId).deleteRecursively()
    }

    fun deleteFileQuietly(path: String?) {
        if (path.isNullOrBlank()) return
        try {
            File(path).delete()
        } catch (_: Throwable) {
        }
    }

    fun clearShareStagingCache(): Long {
        var reclaimed = 0L
        listOf(shareStagingDir, exportsDir).forEach { dir ->
            dir.listFiles()?.forEach { file ->
                reclaimed += file.length()
                file.deleteRecursively()
            }
        }
        return reclaimed
    }

    fun calculateCacheSizeBytes(): Long {
        fun dirSize(dir: File): Long =
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return dirSize(shareStagingDir) + dirSize(exportsDir)
    }

    fun calculateVaultSizeBytes(): Long {
        return docsRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(16)

        fun defaultDocumentTitle(prefix: String = "扫描文档"): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.CHINA)
            return "${prefix}_${fmt.format(Date())}"
        }

        fun sanitizeFilename(raw: String): String {
            val cleaned = raw
                .trim()
                .replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_")
                .replace(Regex("\\s+"), "_")
                .trim('_', '.')
            return if (cleaned.isEmpty()) defaultDocumentTitle() else cleaned.take(64)
        }
    }
}
