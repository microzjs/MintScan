package com.mint.scan.ui.review

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mint.scan.data.local.PageEntity
import com.mint.scan.domain.model.DocumentQuad
import com.mint.scan.domain.model.NormalizedPoint
import com.mint.scan.domain.vision.BitmapUtils
import com.mint.scan.domain.vision.DocumentVisionEngine
import com.mint.scan.ui.theme.MintColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 扫描全能王级交互式四角裁剪器：
 * - 拖动任意绿色角点时，顶部自动弹出 2.5 倍像素级局部放大镜 + 十字准星，手指绝不遮挡纸角
 * - 确认后立即透视拉直、增强画质并自动复原为标准 300DPI 竖版 A4
 */
@Composable
fun CornerEditorDialog(
    page: PageEntity,
    onDismiss: () -> Unit,
    onApply: (DocumentQuad) -> Unit
) {
    var quad by remember(page.id, page.quadSerialized) {
        mutableStateOf(DocumentQuad.deserialize(page.quadSerialized))
    }
    var draggingIndex by remember { mutableIntStateOf(-1) }
    var decodedBitmap by remember(page.originalPath) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(page.originalPath) {
        decodedBitmap = withContext(Dispatchers.IO) {
            BitmapUtils.decodeFileSampled(page.originalPath, maxLongEdge = 1600)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MintColors.CameraBg)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("确认绿框裁剪并复原 A4", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("拖动四个绿点微调，支持指尖放大镜精确定位", color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(
                        onClick = {
                            quad = DocumentVisionEngine.defaultPortraitA4Quad(
                                page.originalWidth,
                                page.originalHeight
                            )
                        },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text("A4框", color = MintColors.MintBright, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { quad = DocumentQuad.fullFrame() },
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Text("全图", color = Color.White, fontSize = 12.sp)
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(14.dp),
                contentAlignment = Alignment.Center
            ) {
                val density = LocalDensity.current
                val maxW = with(density) { maxWidth.toPx() }
                val maxH = with(density) { maxHeight.toPx() }
                val bmp = decodedBitmap
                val imgRatio = if (bmp != null && bmp.height > 0) {
                    bmp.width.toFloat() / bmp.height.toFloat()
                } else {
                    page.originalWidth.toFloat() / page.originalHeight.coerceAtLeast(1).toFloat()
                }
                val fitW = min(maxW, maxH * imgRatio)
                val fitH = fitW / imgRatio
                val offsetX = (maxW - fitW) / 2f
                val offsetY = (maxH - fitH) / 2f

                Box(modifier = Modifier.fillMaxSize()) {
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "待裁剪原图",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(fitW, fitH) {
                                detectDragGestures(
                                    onDragStart = { pos ->
                                        val pts = quad.points().map {
                                            Offset(offsetX + it.x * fitW, offsetY + it.y * fitH)
                                        }
                                        val nearest = pts.indices.minByOrNull { i ->
                                            hypot((pts[i].x - pos.x).toDouble(), (pts[i].y - pos.y).toDouble())
                                        }
                                        if (nearest != null) {
                                            val d = hypot(
                                                (pts[nearest].x - pos.x).toDouble(),
                                                (pts[nearest].y - pos.y).toDouble()
                                            )
                                            draggingIndex = if (d < 150.0) nearest else -1
                                        }
                                    },
                                    onDragEnd = { draggingIndex = -1 },
                                    onDragCancel = { draggingIndex = -1 },
                                    onDrag = { change, _ ->
                                        if (draggingIndex !in 0..3) return@detectDragGestures
                                        change.consume()
                                        val nx = ((change.position.x - offsetX) / fitW).coerceIn(0f, 1f)
                                        val ny = ((change.position.y - offsetY) / fitH).coerceIn(0f, 1f)
                                        val updated = NormalizedPoint(nx, ny)
                                        quad = when (draggingIndex) {
                                            0 -> quad.copy(topLeft = updated)
                                            1 -> quad.copy(topRight = updated)
                                            2 -> quad.copy(bottomRight = updated)
                                            else -> quad.copy(bottomLeft = updated)
                                        }
                                    }
                                )
                            }
                    ) {
                        val pts = quad.points().map {
                            Offset(offsetX + it.x * fitW, offsetY + it.y * fitH)
                        }
                        val path = Path().apply {
                            moveTo(pts[0].x, pts[0].y)
                            lineTo(pts[1].x, pts[1].y)
                            lineTo(pts[2].x, pts[2].y)
                            lineTo(pts[3].x, pts[3].y)
                            close()
                        }
                        drawPath(path, color = MintColors.MintBright.copy(alpha = 0.14f))
                        drawPath(path, color = MintColors.MintBright, style = Stroke(width = 6f))
                        pts.forEachIndexed { idx, pt ->
                            val active = idx == draggingIndex
                            drawCircle(
                                color = if (active) MintColors.WarmAccent else Color.White,
                                radius = if (active) 28f else 22f,
                                center = pt
                            )
                            drawCircle(
                                color = MintColors.MintPrimary,
                                radius = if (active) 18f else 14f,
                                center = pt
                            )
                        }
                    }

                    // 实时 2.5x 指尖放大镜（拖动左上角时自动停靠右上，反之停靠左上，绝不遮挡视线）
                    if (draggingIndex in 0..3 && bmp != null && !bmp.isRecycled) {
                        val activePt = quad.points()[draggingIndex]
                        val alignTopEnd = activePt.x < 0.5f
                        val loupeBitmap = remember(activePt, bmp) {
                            cropLoupePatch(bmp, activePt)
                        }
                        if (loupeBitmap != null) {
                            Box(
                                modifier = Modifier
                                    .align(if (alignTopEnd) Alignment.TopEnd else Alignment.TopStart)
                                    .padding(10.dp)
                                    .size(116.dp)
                                    .clip(CircleShape)
                                    .border(3.dp, MintColors.MintBright, CircleShape)
                                    .background(Color.Black),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    bitmap = loupeBitmap.asImageBitmap(),
                                    contentDescription = "角点放大镜",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val cx = size.width / 2f
                                    val cy = size.height / 2f
                                    drawLine(MintColors.MintBright, Offset(cx - 18f, cy), Offset(cx + 18f, cy), strokeWidth = 3f)
                                    drawLine(MintColors.MintBright, Offset(cx, cy - 18f), Offset(cx, cy + 18f), strokeWidth = 3f)
                                    drawCircle(MintColors.WarmAccent, radius = 4f, center = Offset(cx, cy))
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("取消", color = Color.White)
                }
                Button(
                    onClick = { onApply(quad) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MintColors.MintPrimary)
                ) {
                    Text("裁剪并复原竖版 A4", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun cropLoupePatch(source: Bitmap, point: NormalizedPoint): Bitmap? {
    return try {
        val patchRadius = (min(source.width, source.height) * 0.085f).roundToInt().coerceIn(48, 180)
        val cx = (point.x * (source.width - 1)).roundToInt()
        val cy = (point.y * (source.height - 1)).roundToInt()
        val left = (cx - patchRadius).coerceIn(0, (source.width - 1).coerceAtLeast(0))
        val top = (cy - patchRadius).coerceIn(0, (source.height - 1).coerceAtLeast(0))
        val right = (cx + patchRadius).coerceIn(left + 1, source.width)
        val bottom = (cy + patchRadius).coerceIn(top + 1, source.height)
        val rect = Rect(left, top, right, bottom)
        Bitmap.createBitmap(source, rect.left, rect.top, rect.width(), rect.height())
    } catch (_: Throwable) {
        null
    }
}
