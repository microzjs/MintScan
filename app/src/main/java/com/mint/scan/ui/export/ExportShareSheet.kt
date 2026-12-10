package com.mint.scan.ui.export

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mint.scan.domain.model.PdfPageSizeMode
import com.mint.scan.domain.model.PdfQualityPreset
import com.mint.scan.domain.model.WatermarkConfig
import com.mint.scan.ui.ExportFormatOption
import com.mint.scan.ui.OutboundChannel
import com.mint.scan.ui.theme.MintColors

/**
 * 统一导出与全渠道外发面板：
 * - 无论选择「转成 PDF」还是「不转 PDF（多图批量 / 拼接长图 / 当前单页）」，均可直接发送
 * - 完整覆盖：国内外常用 App（微信/QQ/钉钉/飞书/TG/WhatsApp/LocalSend）、邮箱直发、蓝牙传输与 SAF 存本地
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportShareSheet(
    defaultFilename: String,
    pageCount: Int,
    watermarkConfig: WatermarkConfig,
    onDismiss: () -> Unit,
    onUpdateWatermark: (WatermarkConfig) -> Unit,
    onExecute: (
        format: ExportFormatOption,
        channel: OutboundChannel,
        filename: String,
        pdfQuality: PdfQualityPreset,
        pdfPageSize: PdfPageSizeMode,
        pdfPassword: String,
        watermark: WatermarkConfig
    ) -> Unit
) {
    var selectedFormat by remember { mutableStateOf(ExportFormatOption.PDF) }
    var filename by remember(defaultFilename) { mutableStateOf(defaultFilename) }
    var pdfQuality by remember { mutableStateOf(PdfQualityPreset.BALANCED) }
    var pdfPageSize by remember { mutableStateOf(PdfPageSizeMode.A4_STANDARD) }
    var pdfPassword by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MintColors.CardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column {
                Text("导出与发送", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = MintColors.Ink)
                Text(
                    text = "共 $pageCount 页 · 本地合成，即点即发",
                    fontSize = 12.sp,
                    color = MintColors.Muted
                )
            }

            // 1. 格式选择（转 PDF vs 不转 PDF 三种图片模式）
            Text("第一步：选择输出格式", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MintColors.Ink)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val options = if (pageCount <= 1) {
                    listOf(ExportFormatOption.PDF, ExportFormatOption.IMAGE_SINGLE)
                } else {
                    listOf(
                        ExportFormatOption.PDF,
                        ExportFormatOption.IMAGES_MULTI,
                        ExportFormatOption.IMAGES_LONG,
                        ExportFormatOption.IMAGE_SINGLE
                    )
                }
                options.chunked(2).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowItems.forEach { option ->
                            val selected = selectedFormat == option
                            Surface(
                                color = if (selected) MintColors.MintSoft else MintColors.PaperBg,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) MintColors.MintPrimary else MintColors.Border,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { selectedFormat = option }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(
                                        text = option.title,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) MintColors.MintDark else MintColors.Ink
                                    )
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = option.subtitle,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                        color = MintColors.InkSoft
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. 文件名
            OutlinedTextField(
                value = filename,
                onValueChange = { filename = it },
                label = { Text("文件名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // 3. PDF 专属参数（版式、压缩档位、可选密码）
            if (selectedFormat == ExportFormatOption.PDF) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("PDF 清晰度与体积档位", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MintColors.Ink)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfQualityPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = pdfQuality == preset,
                                onClick = { pdfQuality = preset },
                                label = { Text(preset.displayName, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MintColors.MintPrimary,
                                    selectedLabelColor = Color.White
                                )
                            )
                        }
                    }
                    Text(pdfQuality.description, fontSize = 11.sp, color = MintColors.Muted)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PdfPageSizeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = pdfPageSize == mode,
                                onClick = { pdfPageSize = mode },
                                label = { Text(mode.displayName, fontSize = 12.sp) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = pdfPassword,
                        onValueChange = { pdfPassword = it },
                        label = { Text("PDF 打开密码（可选，留空不加密）") },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // 4. 防盗水印开关
            Surface(
                color = MintColors.PaperBg,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("叠加全屏防盗水印", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MintColors.Ink)
                        Text(
                            text = watermarkConfig.text.ifBlank { "未设置文字" },
                            fontSize = 11.sp,
                            color = MintColors.Muted,
                            maxLines = 1
                        )
                    }
                    Switch(
                        checked = watermarkConfig.enabled,
                        onCheckedChange = { onUpdateWatermark(watermarkConfig.copy(enabled = it)) }
                    )
                }
            }

            Text("发送或保存", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MintColors.Ink)

            Button(
                onClick = {
                    onExecute(
                        selectedFormat,
                        OutboundChannel.SYSTEM_APPS,
                        filename,
                        pdfQuality,
                        pdfPageSize,
                        pdfPassword,
                        watermarkConfig
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("立即发送 / 分享", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        onExecute(
                            selectedFormat,
                            OutboundChannel.EMAIL_DIRECT,
                            filename,
                            pdfQuality,
                            pdfPageSize,
                            pdfPassword,
                            watermarkConfig
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("发邮件", fontWeight = FontWeight.SemiBold)
                }

                OutlinedButton(
                    onClick = {
                        onExecute(
                            selectedFormat,
                            OutboundChannel.BLUETOOTH_UNIVERSAL,
                            filename,
                            pdfQuality,
                            pdfPageSize,
                            pdfPassword,
                            watermarkConfig
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("蓝牙 / 互传", fontWeight = FontWeight.SemiBold)
                }
            }

            if (selectedFormat != ExportFormatOption.IMAGES_MULTI) {
                OutlinedButton(
                    onClick = {
                        onExecute(
                            selectedFormat,
                            OutboundChannel.SAF_SAVE,
                            filename,
                            pdfQuality,
                            pdfPageSize,
                            pdfPassword,
                            watermarkConfig
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("保存到本地文件夹", fontSize = 13.sp)
                }
            }

            // 隐私提示条
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MintColors.MintSoft, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = MintColors.MintDark, modifier = Modifier.size(18.dp))
                Text(
                    text = "所有文件均在本地沙箱合成，仅在你点击发送时通过系统安全通道临时授权给目标应用。",
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = MintColors.MintDark
                )
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}
