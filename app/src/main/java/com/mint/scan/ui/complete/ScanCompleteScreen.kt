package com.mint.scan.ui.complete

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mint.scan.data.local.PageEntity
import com.mint.scan.ui.components.LocalFileImage
import com.mint.scan.ui.theme.MintColors

/**
 * 借鉴「拾序」的独立完成态界面：
 * 明确将当前这份文档与下一份扫描隔离开，防止多份文件混页，并支持一键转 PDF / 直接发图。
 */
@Composable
fun ScanCompleteScreen(
    documentTitle: String,
    pages: List<PageEntity>,
    onExportOrShare: () -> Unit,
    onContinueEdit: () -> Unit,
    onStartNewScan: () -> Unit,
    onOpenVaultHome: () -> Unit
) {
    val cover = pages.firstOrNull()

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
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("薄荷扫描", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MintColors.MintPrimary)
                Text("扫描已完成", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = MintColors.Ink)
            }
            IconButton(
                onClick = onOpenVaultHome,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.White)
                    .border(1.dp, MintColors.Border, CircleShape)
            ) {
                Icon(Icons.Default.Folder, contentDescription = "文档库", tint = MintColors.Ink)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MintColors.MintPrimary),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
            }

            Spacer(Modifier.height(16.dp))
            Text("这份文档已安全收好", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = MintColors.Ink)
            Spacer(Modifier.height(6.dp))
            Text(
                text = "《$documentTitle》共 ${pages.size} 页已保存在本机私有库。\n现在可直接转 PDF 或以图片外发，也可以开始下一份。",
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = MintColors.Muted,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(24.dp))

            // 纸张堆叠卡片视觉
            if (cover != null) {
                Box(
                    modifier = Modifier.size(width = 190.dp, height = 250.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (pages.size > 1) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MintColors.MintSoft,
                            modifier = Modifier
                                .size(width = 172.dp, height = 232.dp)
                                .rotate(4.5f)
                                .border(1.dp, MintColors.Border, RoundedCornerShape(10.dp))
                        ) {}
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        shadowElevation = 8.dp,
                        color = Color.White,
                        modifier = Modifier
                            .size(width = 172.dp, height = 232.dp)
                            .border(1.dp, MintColors.Border, RoundedCornerShape(10.dp))
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            LocalFileImage(
                                path = cover.processedPath ?: cover.originalPath,
                                contentDescription = "封面",
                                maxLongEdge = 800,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Surface(
                                color = MintColors.Ink.copy(alpha = 0.78f),
                                shape = RoundedCornerShape(999.dp),
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "${pages.size} 页",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 底部三大动作
        Surface(
            color = Color.White,
            shadowElevation = 10.dp,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onExportOrShare,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
                ) {
                    Icon(Icons.Default.IosShare, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("立即发送 / 导出", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onStartNewScan,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("再拍一份", fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = onContinueEdit,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("继续调整", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
