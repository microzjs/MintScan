package com.mint.scan.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mint.scan.data.local.DocumentEntity
import com.mint.scan.domain.model.DocumentCategory
import com.mint.scan.domain.vision.GoogleModuleState
import com.mint.scan.ui.ScanBatchMode
import com.mint.scan.ui.components.LocalFileImage
import com.mint.scan.ui.theme.MintColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    documents: List<DocumentEntity>,
    searchQuery: String,
    selectedCategory: DocumentCategory,
    scanBatchMode: ScanBatchMode,
    googleModuleState: GoogleModuleState,
    onRetryGooglePreload: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onCategorySelected: (DocumentCategory) -> Unit,
    onSelectBatchMode: (ScanBatchMode) -> Unit,
    onStartGoogleAiScan: (ScanBatchMode) -> Unit,
    onStartZoomCameraScan: (ScanBatchMode) -> Unit,
    onLaunchSystemLeicaCamera: () -> Unit,
    onStartIdCardScan: () -> Unit,
    onImportPhotos: (List<android.net.Uri>) -> Unit,
    onOpenDocument: (DocumentEntity) -> Unit,
    onDeleteDocument: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    var pendingDeleteDoc by remember { mutableStateOf<DocumentEntity?>(null) }

    val pickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        if (uris.isNotEmpty()) onImportPhotos(uris)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MintColors.PaperBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 顶部品牌栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("薄荷扫描", fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, color = MintColors.Ink)
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = MintColors.MintSoft,
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Icon(
                                    Icons.Default.VerifiedUser,
                                    contentDescription = null,
                                    tint = MintColors.MintDark,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "v${com.mint.scan.BuildConfig.VERSION_NAME}",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MintColors.MintDark
                                )
                            }
                        }
                    }
                    Text("自动竖版 A4 复原 · 端侧 AI 裁边与增强", fontSize = 12.sp, color = MintColors.Muted)
                }

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .border(1.dp, MintColors.Border, CircleShape)
                ) {
                    Icon(Icons.Default.Settings, contentDescription = "隐私与设置", tint = MintColors.Ink)
                }
            }

            // Google AI 扫描模块状态横幅（首次下载时展示实时进度）
            GoogleEngineBanner(
                state = googleModuleState,
                onRetry = onRetryGooglePreload
            )

            // 离线全文搜索框
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text("搜索文档标题或离线 OCR 文字…", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = MintColors.Muted) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = Color.White,
                    unfocusedContainerColor = Color.White,
                    focusedBorderColor = MintColors.MintPrimary,
                    unfocusedBorderColor = MintColors.Border
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            )

            // 扫描全能王风格 4 大快捷工具宫格
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ToolSquareCard(
                    icon = Icons.Default.AutoAwesome,
                    title = "Google AI",
                    subtitle = "擦手指·去阴影",
                    tint = MintColors.MintDark,
                    bg = MintColors.MintSoft,
                    modifier = Modifier.weight(1f),
                    onClick = { onStartGoogleAiScan(scanBatchMode) }
                )
                ToolSquareCard(
                    icon = Icons.Default.Camera,
                    title = "原生相机",
                    subtitle = "徕卡变焦精拍",
                    tint = MintColors.WarmAccent,
                    bg = MintColors.WarmSoft,
                    modifier = Modifier.weight(1f),
                    onClick = onLaunchSystemLeicaCamera
                )
                ToolSquareCard(
                    icon = Icons.Default.Badge,
                    title = "证件 1:1",
                    subtitle = "双面排 A4",
                    tint = Color(0xFF3E63A8),
                    bg = Color(0xFFE6EEFA),
                    modifier = Modifier.weight(1f),
                    onClick = onStartIdCardScan
                )
                ToolSquareCard(
                    icon = Icons.Default.PhotoLibrary,
                    title = "相册导入",
                    subtitle = "批量导图",
                    tint = Color(0xFF735399),
                    bg = Color(0xFFF0E8F8),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        pickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
            }

            // 分类筛选标签
            LazyRow(
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(DocumentCategory.entries) { cat ->
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { onCategorySelected(cat) },
                        label = { Text(cat.label, fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MintColors.MintPrimary,
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }

            // 本机文档库
            if (documents.isEmpty()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.Description, contentDescription = null, tint = MintColors.Border, modifier = Modifier.size(60.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("本机文档库暂无文件", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MintColors.InkSoft)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "点击下方「AI 智能扫描」（Google 端侧引擎），或使用「变焦相机 / 原生相机」开始扫描。",
                        fontSize = 12.sp,
                        color = MintColors.Muted
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(documents, key = { it.id }) { doc ->
                        DocumentListCard(
                            doc = doc,
                            onClick = { onOpenDocument(doc) },
                            onDeleteClick = { pendingDeleteDoc = doc }
                        )
                    }
                }
            }
        }

        // 底部主力扫描悬浮坞：开扫前选「单页（默认）/ 连续」+ 启动 Google AI 旗舰扫描
        Surface(
            color = Color.White,
            shadowElevation = 10.dp,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 16.dp, start = 18.dp, end = 18.dp)
                .border(1.dp, MintColors.Border, RoundedCornerShape(999.dp))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 8.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ScanBatchMode.entries.forEach { mode ->
                    val selected = scanBatchMode == mode
                    Surface(
                        color = if (selected) MintColors.MintSoft else Color.Transparent,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.clickable { onSelectBatchMode(mode) }
                    ) {
                        Text(
                            text = mode.label,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) MintColors.MintDark else MintColors.Muted,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
                Button(
                    onClick = { onStartZoomCameraScan(scanBatchMode) },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary),
                    modifier = Modifier.height(46.dp)
                ) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (scanBatchMode == ScanBatchMode.SINGLE) "单页扫描" else "连续扫描",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    pendingDeleteDoc?.let { doc ->
        AlertDialog(
            onDismissRequest = { pendingDeleteDoc = null },
            title = { Text("彻底删除这份文档？") },
            text = { Text("《${doc.title}》的 ${doc.pageCount} 页原图与扫描结果将从本机永久删除。") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteDocument(doc.id)
                        pendingDeleteDoc = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MintColors.Danger)
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDoc = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun GoogleEngineBanner(
    state: GoogleModuleState,
    onRetry: () -> Unit
) {
    when (state) {
        GoogleModuleState.Ready -> Unit
        GoogleModuleState.Checking -> {
            Surface(
                color = MintColors.MintSoft,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = MintColors.MintDark)
                    Text("正在检查 Google 端侧 AI 扫描模块…", fontSize = 11.sp, color = MintColors.MintDark)
                }
            }
        }
        is GoogleModuleState.Downloading -> {
            Surface(
                color = MintColors.MintSoft,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, tint = MintColors.MintDark, modifier = Modifier.size(16.dp))
                    Text(
                        text = "首次下载 Google AI 扫描模块中（${state.percent}%），完成后可离线使用…",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MintColors.MintDark
                    )
                }
            }
        }
        is GoogleModuleState.Unavailable -> {
            Surface(
                color = MintColors.WarmSoft,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .clickable(onClick = onRetry)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Google 模块未就绪（点此重试），当前可直接使用「变焦相机 / 原生相机」",
                        fontSize = 11.sp,
                        color = MintColors.Ink,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolSquareCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    tint: Color,
    bg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .border(1.dp, MintColors.Border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(bg),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MintColors.Ink, maxLines = 1)
            Text(subtitle, fontSize = 9.sp, color = MintColors.Muted, maxLines = 1)
        }
    }
}

@Composable
private fun DocumentListCard(
    doc: DocumentEntity,
    onClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    val timeText = remember(doc.updatedAt) {
        SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(doc.updatedAt))
    }
    Surface(
        color = Color.White,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MintColors.Border, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(width = 54.dp, height = 76.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.dp, MintColors.Border, RoundedCornerShape(6.dp))
            ) {
                LocalFileImage(
                    path = doc.coverPath,
                    contentDescription = doc.title,
                    maxLongEdge = 280,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = doc.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MintColors.Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${doc.pageCount} 页 · 竖版 A4 · $timeText",
                    fontSize = 12.sp,
                    color = MintColors.Muted
                )
                if (doc.ocrSummary.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = doc.ocrSummary.replace("\n", " "),
                        fontSize = 11.sp,
                        color = MintColors.MintDark,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            IconButton(onClick = onDeleteClick) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "删除", tint = MintColors.Muted)
            }
        }
    }
}
