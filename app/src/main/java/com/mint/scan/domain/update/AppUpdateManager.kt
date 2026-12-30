package com.mint.scan.domain.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.mint.scan.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val title: String,
    val body: String,
    val isPreRelease: Boolean,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(val release: ReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

/**
 * 基于 GitHub Releases 的零第三方依赖轻量在线更新器：
 * - 仅在用户主动点击「检查更新」时发起单次只读 GET 请求（绝不后台静默联网，绝不上传任何用户数据）
 * - 自动识别测试版（Pre-release）与正式版，支持下载进度回调与直连/国内镜像兜底下载 APK 并唤起系统安装器
 */
object AppUpdateManager {

    val releasesPageUrl: String
        get() = "https://github.com/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases"

    private val releasesApiUrl: String
        get() = "https://api.github.com/repos/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases?per_page=5"

    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(releasesApiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "MintScan/${BuildConfig.VERSION_NAME}")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Error("检查更新失败（HTTP $code）")
            }
            val jsonStr = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()

            val arr = JSONArray(jsonStr)
            if (arr.length() == 0) {
                return@withContext UpdateCheckResult.UpToDate(BuildConfig.VERSION_NAME)
            }

            val latest = arr.getJSONObject(0)
            val tagName = latest.optString("tag_name", "").trim()
            val title = latest.optString("name", tagName).ifBlank { tagName }
            val body = latest.optString("body", "").trim()
            val isPre = latest.optBoolean("prerelease", false)
            val htmlUrl = latest.optString("html_url", releasesPageUrl)

            var apkUrl: String? = null
            var apkSize = 0L
            val assets = latest.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = asset.optString("browser_download_url", "").ifBlank { null }
                        apkSize = asset.optLong("size", 0L)
                        break
                    }
                }
            }

            if (isNewerVersion(tagName, BuildConfig.VERSION_NAME)) {
                UpdateCheckResult.UpdateAvailable(
                    ReleaseInfo(
                        tagName = tagName,
                        title = title,
                        body = body,
                        isPreRelease = isPre,
                        htmlUrl = htmlUrl,
                        apkDownloadUrl = apkUrl,
                        apkSizeBytes = apkSize
                    )
                )
            } else {
                UpdateCheckResult.UpToDate(BuildConfig.VERSION_NAME)
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Error("无法连接 GitHub：${t.localizedMessage ?: "请检查网络"}")
        }
    }

    private val trustedDownloadHosts = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "ghfast.top"
    )

    fun isTrustedDownloadUrl(urlStr: String): Boolean {
        return try {
            val url = URL(urlStr)
            url.protocol.equals("https", ignoreCase = true) &&
                trustedDownloadHosts.any { allowed ->
                    url.host.equals(allowed, ignoreCase = true) ||
                        url.host.endsWith(".$allowed", ignoreCase = true)
                }
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun downloadApk(
        context: Context,
        downloadUrl: String,
        versionTag: String,
        onProgress: (percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        if (!isTrustedDownloadUrl(downloadUrl)) {
            return@withContext Result.failure(SecurityException("拒绝下载非受信任来源的更新包"))
        }
        val safeTag = versionTag.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.', '_')
            .ifBlank { "update" }
        val destDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val targetFile = File(destDir, "MintScan_${safeTag}.apk")

        val candidateUrls = listOf(
            downloadUrl,
            "https://ghfast.top/$downloadUrl"
        ).filter { isTrustedDownloadUrl(it) }

        var lastError: Throwable? = null
        for (urlStr in candidateUrls) {
            try {
                downloadSingleUrl(urlStr, targetFile, onProgress)
                if (targetFile.exists() && targetFile.length() > 1_000_000L) {
                    return@withContext Result.success(targetFile)
                }
            } catch (t: Throwable) {
                lastError = t
                targetFile.delete()
            }
        }
        Result.failure(lastError ?: IllegalStateException("APK 下载失败"))
    }

    private fun downloadSingleUrl(
        urlStr: String,
        target: File,
        onProgress: (Int) -> Unit
    ) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "MintScan/${BuildConfig.VERSION_NAME}")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("HTTP $code")
            val total = conn.contentLengthLong
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var read: Int
                    var lastPct = -1
                    while (input.read(buf).also { read = it } != -1) {
                        output.write(buf, 0, read)
                        downloaded += read
                        if (total > 0) {
                            val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                        }
                    }
                    output.flush()
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun openReleasesInBrowser(context: Context, url: String = releasesPageUrl) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    /**
     * 比较 SemVer（支持 v0.1.0-beta.1 / v0.1.0-beta.2 / v0.2.0 等格式）
     */
    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val r = parseVersion(remoteTag)
        val c = parseVersion(currentVersion)
        for (i in 0..2) {
            if (r.core[i] != c.core[i]) return r.core[i] > c.core[i]
        }
        // 正式版 > 测试版（同主次修订号时，0.1.0 > 0.1.0-beta.2）
        if (r.preNum == null && c.preNum != null) return true
        if (r.preNum != null && c.preNum == null) return false
        if (r.preNum != null && c.preNum != null) return r.preNum > c.preNum
        return false
    }

    private data class ParsedVer(val core: IntArray, val preNum: Int?)

    private fun parseVersion(raw: String): ParsedVer {
        val clean = raw.trim().removePrefix("v").removePrefix("V")
        val mainAndPre = clean.split("-", limit = 2)
        val nums = mainAndPre[0].split(".").map { it.toIntOrNull() ?: 0 }
        val core = intArrayOf(
            nums.getOrElse(0) { 0 },
            nums.getOrElse(1) { 0 },
            nums.getOrElse(2) { 0 }
        )
        val prePart = mainAndPre.getOrNull(1)
        val preNum = prePart?.let { Regex("(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
        return ParsedVer(core, preNum)
    }
}
