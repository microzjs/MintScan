package com.mint.scan.ui.settings

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mint.scan.BuildConfig
import com.mint.scan.data.local.PrivacyAuditChecker
import com.mint.scan.data.local.PrivacySettings
import com.mint.scan.domain.update.AppUpdateManager
import com.mint.scan.domain.update.ReleaseInfo
import com.mint.scan.domain.update.UpdateCheckResult
import com.mint.scan.ui.theme.MintColors
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    settings: PrivacySettings,
    vaultSizeBytes: Long,
    cacheSizeBytes: Long,
    onToggleFlagSecure: (Boolean) -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onToggleAutoShutter: (Boolean) -> Unit,
    onSaveDefaultWatermark: (Boolean, String) -> Unit,
    onClearCaches: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val audit = remember { PrivacyAuditChecker.inspect(context) }
    var wmText by remember(settings.defaultWatermarkText) { mutableStateOf(settings.defaultWatermarkText) }
    var wmEnabled by remember(settings.defaultWatermarkEnabled) { mutableStateOf(settings.defaultWatermarkEnabled) }

    var checkingUpdate by remember { mutableStateOf(false) }
    var updateStatusText by remember { mutableStateOf<String?>(null) }
    var availableRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var downloadPercent by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MintColors.PaperBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = MintColors.Ink)
            }
            Text("隐私、版本与在线更新", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = MintColors.Ink)
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 版本信息与 GitHub 在线更新卡片
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MintColors.Border, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("当前版本", fontSize = 12.sp, color = MintColors.Muted)
                            Text(
                                text = "薄荷扫描 v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MintColors.Ink
                            )
                        }
                        Icon(
                            Icons.Default.SystemUpdate,
                            contentDescription = null,
                            tint = MintColors.MintPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    Text(
                        text = "GitHub 开源仓库：${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}",
                        fontSize = 12.sp,
                        color = MintColors.Muted
                    )

                    updateStatusText?.let { status ->
                        Text(
                            text = status,
                            fontSize = 12.sp,
                            color = MintColors.MintDark,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    availableRelease?.let { rel ->
                        Surface(
                            color = MintColors.MintSoft,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "发现新版本：${rel.tagName}${if (rel.isPreRelease) "（测试版）" else ""}",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MintColors.MintDark
                                )
                                if (rel.body.isNotBlank()) {
                                    Text(
                                        text = rel.body.take(260),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        color = MintColors.InkSoft
                                    )
                                }
                                if (downloadingUpdate) {
                                    LinearProgressIndicator(
                                        progress = { downloadPercent / 100f },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = MintColors.MintPrimary
                                    )
                                    Text("正在下载安装包：$downloadPercent%", fontSize = 11.sp, color = MintColors.MintDark)
                                } else if (!rel.apkDownloadUrl.isNullOrBlank()) {
                                    Button(
                                        onClick = {
                                            downloadingUpdate = true
                                            downloadPercent = 0
                                            scope.launch {
                                                val result = AppUpdateManager.downloadApk(
                                                    context = context,
                                                    downloadUrl = rel.apkDownloadUrl,
                                                    versionTag = rel.tagName,
                                                    onProgress = { pct -> downloadPercent = pct }
                                                )
                                                downloadingUpdate = false
                                                result.onSuccess { apk ->
                                                    val launched = AppUpdateManager.installApk(context, apk)
                                                    if (!launched) {
                                                        Toast.makeText(context, "无法拉起安装器，请前往浏览器下载", Toast.LENGTH_SHORT).show()
                                                    }
                                                }.onFailure { err ->
                                                    updateStatusText = "下载失败：${err.message}"
                                                }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = "立即下载并安装（${formatBytes(rel.apkSizeBytes)}）",
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                checkingUpdate = true
                                updateStatusText = "正在连接 GitHub Releases 检查新版本…"
                                availableRelease = null
                                scope.launch {
                                    val res = AppUpdateManager.checkForUpdate()
                                    checkingUpdate = false
                                    when (res) {
                                        is UpdateCheckResult.UpdateAvailable -> {
                                            availableRelease = res.release
                                            updateStatusText = null
                                        }
                                        is UpdateCheckResult.UpToDate -> {
                                            updateStatusText = "当前已是最新版本（v${res.currentVersion}）"
                                        }
                                        is UpdateCheckResult.Error -> {
                                            updateStatusText = res.message
                                        }
                                    }
                                }
                            },
                            enabled = !checkingUpdate && !downloadingUpdate,
                            colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (checkingUpdate) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text("检查在线更新", fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = { AppUpdateManager.openReleasesInBrowser(context) },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("GitHub 发布页")
                        }
                    }
                }
            }

            // 实时隐私自检透明看板
            Surface(
                color = if (audit.passedAllChecks) MintColors.MintSoft else MintColors.DangerSoft,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = MintColors.MintDark,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = if (audit.passedAllChecks) "隐私自检通过 · 扫描数据 100% 本地" else "检测到异常敏感权限",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MintColors.MintDark
                        )
                    }
                    Text(
                        text = "• 全局相册/存储权限：${if (audit.hasStorageReadPermission) "存在" else "已物理剥离 (0)"}\n" +
                            "• 应用列表探测权限：${if (audit.hasPackageQueryPermission) "存在" else "已物理剥离 (0)"}\n" +
                            "• 文档扫描、裁边、OCR 与 PDF 合成：100% 本地离线完成，绝无云端上传\n" +
                            "• 网络权限用途：仅在你手动点击「检查在线更新」时直连 GitHub Releases",
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                        color = MintColors.MintDark
                    )
                }
            }

            // 安全防护开关组
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MintColors.Border, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    SettingSwitchRow(
                        title = "禁止截屏与后台缩略图窥屏",
                        subtitle = "开启系统 FLAG_SECURE，保护身份证、合同等敏感画面",
                        checked = settings.flagSecureEnabled,
                        onCheckedChange = onToggleFlagSecure
                    )
                    SettingSwitchRow(
                        title = "指纹 / 面容生物识别保险箱",
                        subtitle = "启动应用时通过系统 BiometricPrompt 校验身份",
                        checked = settings.biometricLockEnabled,
                        onCheckedChange = onToggleBiometric
                    )
                    SettingSwitchRow(
                        title = "稳定锁边后自动快拍（默认关闭）",
                        subtitle = "关闭时完全由你按下快门决定拍摄时机",
                        checked = settings.autoShutterEnabled,
                        onCheckedChange = onToggleAutoShutter
                    )
                }
            }

            // 默认防盗水印配置
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MintColors.Border, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SettingSwitchRow(
                        title = "默认启用防盗水印",
                        subtitle = "新建文档导出时默认勾选全屏斜向水印",
                        checked = wmEnabled,
                        onCheckedChange = {
                            wmEnabled = it
                            onSaveDefaultWatermark(it, wmText)
                        }
                    )
                    OutlinedTextField(
                        value = wmText,
                        onValueChange = { wmText = it },
                        label = { Text("默认水印文案") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { onSaveDefaultWatermark(wmEnabled, wmText.trim()) },
                        colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
                    ) {
                        Text("保存默认水印")
                    }
                }
            }

            // 本地存储与一键焚毁临时缓存
            Surface(
                color = Color.White,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, MintColors.Border, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("本地沙箱存储空间", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MintColors.Ink)
                    Text(
                        text = "私有文档库占用：${formatBytes(vaultSizeBytes)}  ·  临时外发缓存：${formatBytes(cacheSizeBytes)}",
                        fontSize = 12.sp,
                        color = MintColors.Muted
                    )
                    Button(
                        onClick = onClearCaches,
                        colors = ButtonDefaults.buttonColors(containerColor = MintColors.WarmAccent),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("一键清空全部外发临时缓存")
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MintColors.Ink)
            Text(subtitle, fontSize = 11.sp, color = MintColors.Muted, lineHeight = 16.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> "${"%.1f".format(bytes / 1024f)} KB"
        else -> "${"%.2f".format(bytes / (1024f * 1024f))} MB"
    }
}
