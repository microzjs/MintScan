package com.mint.scan.ui.review

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.automirrored.filled.BrandingWatermark
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mint.scan.data.local.PageEntity
import com.mint.scan.domain.export.ShareDispatcher
import com.mint.scan.domain.model.A4LayoutMode
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.ScanFilter
import com.mint.scan.domain.model.WatermarkConfig
import com.mint.scan.domain.watermark.WatermarkRenderer
import com.mint.scan.ui.components.LocalFileImage
import com.mint.scan.ui.theme.MintColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewWorkspaceScreen(
    documentTitle: String,
    pages: List<PageEntity>,
    selectedPageId: String?,
    watermarkConfig: WatermarkConfig,
    showCornerEditor: Boolean,
    showWatermarkDialog: Boolean,
    showOcrSheet: Boolean,
    ocrRunning: Boolean,
    ocrElapsedMs: Long,
    ocrAllPagesText: String?,
    onBackHome: () -> Unit,
    onRenameDocument: (String) -> Unit,
    onAddMorePages: () -> Unit,
    onSelectPage: (String) -> Unit,
    onChangeFilter: (String, ScanFilter) -> Unit,
    onApplyFilterToAll: (ScanFilter) -> Unit,
    onChangeA4Mode: (String, A4LayoutMode) -> Unit,
    onToggleTrimBorders: (PageEntity) -> Unit,
    onRotatePage: (PageEntity) -> Unit,
    onToggleCornerEditor: (Boolean) -> Unit,
    onApplyCorners: (String, DocumentQuad) -> Unit,
    onMovePage: (String, Int) -> Unit,
    onDeletePage: (String) -> Unit,
    onQuickSharePage: (PageEntity) -> Unit,
    onOpenExportSheet: () -> Unit,
    onFinishDocument: () -> Unit,
    onToggleWatermarkDialog: (Boolean) -> Unit,
    onUpdateWatermark: (WatermarkConfig) -> Unit,
    onRunOcr: (String) -> Unit,
    onRunOcrAllPages: () -> Unit,
    onDismissOcrSheet: () -> Unit
) {
    val context = LocalContext.current
    val selectedIndex = pages.indexOfFirst { it.id == selectedPageId }.let { if (it >= 0) it else 0 }
    val currentPage = pages.getOrNull(selectedIndex)
    var showRenameDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MintColors.PaperBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // 顶栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBackHome) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回文档库", tint = MintColors.Ink)
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { showRenameDialog = true },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "${documentTitle.ifBlank { "扫描文档" }} ✎",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MintColors.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (pages.isNotEmpty()) {
                        val a4Label = currentPage?.let { A4LayoutMode.fromName(it.a4LayoutMode).displayName } ?: "智能竖版 A4"
                        "共 ${pages.size} 页 · 第 ${selectedIndex + 1} 页 · $a4Label"
                    } else "准备中",
                    fontSize = 11.sp,
                    color = MintColors.Muted
                )
            }
            IconButton(onClick = onAddMorePages) {
                Icon(Icons.Default.AddAPhoto, contentDescription = "续拍", tint = MintColors.MintPrimary)
            }
        }

        if (currentPage == null) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MintColors.MintPrimary)
            }
        } else {
            // 主预览区
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 6.dp,
                    color = Color.White,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        LocalFileImage(
                            path = currentPage.processedPath ?: currentPage.originalPath,
                            contentDescription = "第 ${selectedIndex + 1} 页预览",
                            maxLongEdge = 1600,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (watermarkConfig.enabled && watermarkConfig.text.isNotBlank()) {
                            Surface(
                                color = MintColors.WarmAccent.copy(alpha = 0.9f),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "导出将叠加防盗水印",
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 滤镜 + 竖版 A4 复原版式快速切换条
            val currentFilter = ScanFilter.fromName(currentPage.filterName)
            val currentA4Mode = A4LayoutMode.fromName(currentPage.a4LayoutMode)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 6.dp)
            ) {
                itemsIndexed(ScanFilter.entries) { _, filter ->
                    FilterChip(
                        selected = filter == currentFilter,
                        onClick = { onChangeFilter(currentPage.id, filter) },
                        label = { Text(filter.displayName, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MintColors.MintPrimary,
                            selectedLabelColor = Color.White
                        )
                    )
                }
                itemsIndexed(A4LayoutMode.entries) { _, mode ->
                    FilterChip(
                        selected = mode == currentA4Mode,
                        onClick = { onChangeA4Mode(currentPage.id, mode) },
                        label = { Text(mode.displayName, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MintColors.WarmAccent,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }

            // 编辑与离线 OCR 工具行
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    ToolActionItem(Icons.Default.Crop, "四角") { onToggleCornerEditor(true) }
                }
                item {
                    ToolActionItem(
                        Icons.Default.AutoFixHigh,
                        if (currentPage.trimBorders) "已去黑边" else "去黑边",
                        highlight = currentPage.trimBorders
                    ) { onToggleTrimBorders(currentPage) }
                }
                item {
                    ToolActionItem(Icons.AutoMirrored.Filled.RotateRight, "旋转") { onRotatePage(currentPage) }
                }
                if (pages.size > 1) {
                    item {
                        ToolActionItem(Icons.Default.DoneAll, "滤镜全页") {
                            onApplyFilterToAll(currentFilter)
                        }
                    }
                }
                item {
                    ToolActionItem(
                        Icons.AutoMirrored.Filled.BrandingWatermark,
                        if (watermarkConfig.enabled) "水印开" else "防盗水印",
                        highlight = watermarkConfig.enabled
                    ) { onToggleWatermarkDialog(true) }
                }
                item {
                    ToolActionItem(Icons.Default.DocumentScanner, "离线OCR", highlight = currentPage.ocrText.isNotBlank()) {
                        onRunOcr(currentPage.id)
                    }
                }
                item {
                    ToolActionItem(Icons.Default.Share, "直发本页") { onQuickSharePage(currentPage) }
                }
                item {
                    ToolActionItem(
                        Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        "前移",
                        enabled = selectedIndex > 0
                    ) { onMovePage(currentPage.id, -1) }
                }
                item {
                    ToolActionItem(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        "后移",
                        enabled = selectedIndex < pages.lastIndex
                    ) { onMovePage(currentPage.id, 1) }
                }
                item {
                    ToolActionItem(Icons.Default.DeleteOutline, "删除", danger = true) {
                        onDeletePage(currentPage.id)
                    }
                }
            }

            // 多页缩略图条
            if (pages.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(pages, key = { _, p -> p.id }) { idx, page ->
                        val isSel = page.id == currentPage.id
                        Box(
                            modifier = Modifier
                                .size(width = 56.dp, height = 74.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    width = if (isSel) 2.5.dp else 1.dp,
                                    color = if (isSel) MintColors.MintPrimary else MintColors.Border,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable { onSelectPage(page.id) }
                        ) {
                            LocalFileImage(
                                path = page.processedPath ?: page.originalPath,
                                contentDescription = "第 ${idx + 1} 页",
                                maxLongEdge = 240,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(3.dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(if (isSel) MintColors.MintPrimary else Color.Black.copy(alpha = 0.6f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("${idx + 1}", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // 底部核心操作栏：发送/导出（支持转PDF或不转PDF） + 完成归档
            Surface(
                color = Color.White,
                shadowElevation = 8.dp,
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenExportSheet,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.IosShare, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("发送 / 转PDF", fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = onFinishDocument,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("完成归档", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showRenameDialog) {
        var draftTitle by remember(documentTitle) { mutableStateOf(documentTitle) }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("重命名文档") },
            text = {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    label = { Text("文档名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRenameDocument(draftTitle)
                        showRenameDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("取消") }
            }
        )
    }

    if (showCornerEditor && currentPage != null) {
        CornerEditorDialog(
            page = currentPage,
            onDismiss = { onToggleCornerEditor(false) },
            onApply = { newQuad ->
                onToggleCornerEditor(false)
                onApplyCorners(currentPage.id, newQuad)
            }
        )
    }

    if (showWatermarkDialog) {
        WatermarkConfigDialog(
            initial = watermarkConfig,
            onDismiss = { onToggleWatermarkDialog(false) },
            onConfirm = { updated ->
                onUpdateWatermark(updated)
                onToggleWatermarkDialog(false)
            }
        )
    }

    if (showOcrSheet && currentPage != null) {
        val displayOcrText = ocrAllPagesText ?: currentPage.ocrText
        ModalBottomSheet(
            onDismissRequest = onDismissOcrSheet,
            containerColor = MintColors.CardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (ocrAllPagesText != null) "整份文档离线 OCR（${pages.size} 页）" else "离线中文 OCR 文字提取",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = MintColors.Ink
                        )
                        Text(
                            text = if (ocrRunning) "PP-OCRv4 本地引擎识别中（零联网）…"
                            else "100% 本地完成${if (ocrElapsedMs > 0) " · 耗时 ${ocrElapsedMs}ms" else ""}",
                            fontSize = 12.sp,
                            color = MintColors.MintPrimary
                        )
                    }
                    if (!ocrRunning) {
                        Row {
                            if (pages.size > 1) {
                                TextButton(onClick = onRunOcrAllPages) {
                                    Text("识别全页")
                                }
                            }
                            TextButton(onClick = { onRunOcr(currentPage.id) }) {
                                Text("重识本页")
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                if (ocrRunning) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = MintColors.MintPrimary)
                    }
                } else {
                    Surface(
                        color = MintColors.PaperBg,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(230.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                text = displayOcrText.ifBlank { "未识别到明显文字，可尝试切换为「高清黑白」或「智能增亮」滤镜后重识。" },
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                color = MintColors.Ink,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(14.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("MintScan OCR", displayOcrText))
                                Toast.makeText(context, "已复制全部识别文字", Toast.LENGTH_SHORT).show()
                            },
                            enabled = displayOcrText.isNotBlank(),
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("一键复制")
                        }
                        OutlinedButton(
                            onClick = {
                                ShareDispatcher.sharePlainText(
                                    context,
                                    title = "${documentTitle}_文字提取",
                                    text = displayOcrText
                                )
                            },
                            enabled = displayOcrText.isNotBlank(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("发送文字")
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun ToolActionItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    highlight: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val bg = when {
        danger -> MintColors.DangerSoft
        highlight -> MintColors.MintSoft
        else -> MintColors.CardSurface
    }
    val tint = when {
        !enabled -> MintColors.Muted.copy(alpha = 0.4f)
        danger -> MintColors.Danger
        highlight -> MintColors.MintPrimary
        else -> MintColors.Ink
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(bg)
                .border(1.dp, MintColors.Border, RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = tint, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun WatermarkConfigDialog(
    initial: WatermarkConfig,
    onDismiss: () -> Unit,
    onConfirm: (WatermarkConfig) -> Unit
) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var text by remember { mutableStateOf(initial.text) }
    var alpha by remember { mutableStateOf(initial.alpha) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义防盗水印", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("导出/发送时叠加全屏斜向水印", fontSize = 14.sp)
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("水印文字内容") },
                    singleLine = false,
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { text = WatermarkRenderer.withTodayDate(text) }) {
                        Text("+ 自动附今天日期", fontSize = 12.sp)
                    }
                }
                Text("常用防盗模板：", fontSize = 12.sp, color = MintColors.Muted)
                WatermarkRenderer.presets.forEach { preset ->
                    Surface(
                        color = MintColors.PaperBg,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                text = preset
                                enabled = true
                            }
                    ) {
                        Text(
                            text = preset,
                            fontSize = 12.sp,
                            color = MintColors.Ink,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }
                Text("水印透明度：${(alpha * 100).toInt()}%", fontSize = 12.sp, color = MintColors.Muted)
                Slider(value = alpha, onValueChange = { alpha = it }, valueRange = 0.10f..0.60f)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(initial.copy(enabled = enabled, text = text.trim(), alpha = alpha))
                },
                colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
            ) {
                Text("保存水印设置")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
