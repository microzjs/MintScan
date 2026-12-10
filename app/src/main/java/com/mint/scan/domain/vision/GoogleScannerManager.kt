package com.mint.scan.domain.vision

import android.app.Activity
import android.content.Context
import android.content.IntentSender
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class GoogleModuleState {
    data object Checking : GoogleModuleState()
    data class Downloading(val percent: Int) : GoogleModuleState()
    data object Ready : GoogleModuleState()
    data class Unavailable(val reason: String) : GoogleModuleState()
}

/**
 * Google ML Kit Document Scanner（SCANNER_MODE_FULL）生命周期管理器：
 * - 首次启动通过 ModuleInstallClient 静默检查并触发 GMS 预下载端侧 AI 扫描模块
 * - 下载完成后永久本地离线运行（支持 AI 寻边、透视拉正、擦除手指/阴影/污渍）
 * - 支持开扫前选择「单页模式 (pageLimit=1)」或「连续多页模式 (pageLimit=50)」
 */
class GoogleScannerManager(private val context: Context) {

    private val _moduleState = MutableStateFlow<GoogleModuleState>(GoogleModuleState.Checking)
    val moduleState: StateFlow<GoogleModuleState> = _moduleState.asStateFlow()

    fun buildScanner(singlePage: Boolean): GmsDocumentScanner {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(if (singlePage) 1 else 50)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        return GmsDocumentScanning.getClient(options)
    }

    /**
     * 首次启动时检查模块是否已安装在手机 GMS 中；若未安装，自动触发预下载并实时汇报进度。
     */
    fun checkAndPreloadModule() {
        _moduleState.value = GoogleModuleState.Checking
        val moduleInstallClient = ModuleInstall.getClient(context)
        val probeApi = buildScanner(singlePage = true)

        moduleInstallClient.areModulesAvailable(probeApi)
            .addOnSuccessListener { response ->
                if (response.areModulesAvailable()) {
                    _moduleState.value = GoogleModuleState.Ready
                } else {
                    triggerModuleDownload(probeApi)
                }
            }
            .addOnFailureListener { e ->
                _moduleState.value = GoogleModuleState.Unavailable(
                    e.localizedMessage ?: "当前设备未启用 Google Play 服务，可使用内置变焦神经网络扫描"
                )
            }
    }

    private fun triggerModuleDownload(probeApi: GmsDocumentScanner) {
        _moduleState.value = GoogleModuleState.Downloading(0)
        val moduleInstallClient = ModuleInstall.getClient(context)
        val listener = object : InstallStatusListener {
            override fun onInstallStatusUpdated(update: ModuleInstallStatusUpdate) {
                update.progressInfo?.let { p ->
                    val pct = if (p.totalBytesToDownload > 0) {
                        ((p.bytesDownloaded * 100L) / p.totalBytesToDownload).toInt().coerceIn(0, 99)
                    } else 0
                    _moduleState.value = GoogleModuleState.Downloading(pct)
                }
                when (update.installState) {
                    ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED -> {
                        _moduleState.value = GoogleModuleState.Ready
                        moduleInstallClient.unregisterListener(this)
                    }
                    ModuleInstallStatusUpdate.InstallState.STATE_FAILED,
                    ModuleInstallStatusUpdate.InstallState.STATE_CANCELED -> {
                        _moduleState.value = GoogleModuleState.Unavailable(
                            "Google AI 扫描模块下载中断，请检查网络后重试，或直接使用内置变焦扫描"
                        )
                        moduleInstallClient.unregisterListener(this)
                    }
                }
            }
        }

        val request = ModuleInstallRequest.newBuilder()
            .addApi(probeApi)
            .setListener(listener)
            .build()

        moduleInstallClient.installModules(request)
            .addOnSuccessListener { resp ->
                if (resp.areModulesAlreadyInstalled()) {
                    _moduleState.value = GoogleModuleState.Ready
                    moduleInstallClient.unregisterListener(listener)
                }
            }
            .addOnFailureListener { e ->
                _moduleState.value = GoogleModuleState.Unavailable(
                    e.localizedMessage ?: "Google 模块下载失败，可切换内置变焦扫描"
                )
                moduleInstallClient.unregisterListener(listener)
            }
    }

    fun requestScanIntent(
        activity: Activity,
        singlePage: Boolean,
        onReady: (IntentSender) -> Unit,
        onError: (String) -> Unit
    ) {
        val scanner = buildScanner(singlePage)
        scanner.getStartScanIntent(activity)
            .addOnSuccessListener { sender ->
                _moduleState.value = GoogleModuleState.Ready
                onReady(sender)
            }
            .addOnFailureListener { e ->
                onError(e.localizedMessage ?: "无法启动 Google 扫描器，请先等待模块下载或使用变焦相机")
            }
    }
}
