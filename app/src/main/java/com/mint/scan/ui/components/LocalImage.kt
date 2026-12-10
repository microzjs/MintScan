package com.mint.scan.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.mint.scan.domain.vision.BitmapUtils
import com.mint.scan.ui.theme.MintColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 纯本地离线图片渲染组件（不依赖 OkHttp/网络库，自带 LruCache 缩略图缓存）。
 */
@Composable
fun LocalFileImage(
    path: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    maxLongEdge: Int = 1080,
    contentScale: ContentScale = ContentScale.Fit
) {
    val cacheKey = remember(path, maxLongEdge) {
        if (path.isNullOrBlank()) null else "${path}@${maxLongEdge}"
    }
    var bitmap by remember(cacheKey) {
        mutableStateOf<Bitmap?>(cacheKey?.let { BitmapUtils.getCachedThumbnail(it) })
    }

    LaunchedEffect(cacheKey) {
        if (cacheKey == null || path == null) {
            bitmap = null
            return@LaunchedEffect
        }
        val cached = BitmapUtils.getCachedThumbnail(cacheKey)
        if (cached != null && !cached.isRecycled) {
            bitmap = cached
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            BitmapUtils.decodeFileSampled(path, maxLongEdge)
        }
        if (loaded != null) {
            BitmapUtils.putCachedThumbnail(cacheKey, loaded)
        }
        bitmap = loaded
    }

    Box(
        modifier = modifier.background(MintColors.SurfaceMuted),
        contentAlignment = Alignment.Center
    ) {
        val current = bitmap
        if (current != null && !current.isRecycled) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize()
            )
        } else if (path != null) {
            CircularProgressIndicator(
                modifier = Modifier.size(22.dp),
                strokeWidth = 2.dp,
                color = MintColors.MintPrimary
            )
        }
    }
}
