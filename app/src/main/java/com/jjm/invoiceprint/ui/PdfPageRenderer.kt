package com.jjm.invoiceprint.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Renders invoice PDF pages to bitmaps for thumbnails and the A4 preview. */
object PdfPageRenderer {
    private val cache = LruCache<String, ImageBitmap>(16)

    suspend fun render(filePath: String, pageIndex: Int, targetWidthPx: Int): ImageBitmap? =
        withContext(Dispatchers.IO) {
            val key = "$filePath#$pageIndex#$targetWidthPx"
            cache.get(key)?.let { return@withContext it }
            val rendered = runCatching {
                ParcelFileDescriptor.open(File(filePath), ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        if (pageIndex !in 0 until renderer.pageCount) return@use null
                        renderer.openPage(pageIndex).use { page ->
                            val width = targetWidthPx.coerceAtLeast(64)
                            val height = (width * page.height.toFloat() / page.width.toFloat())
                                .toInt()
                                .coerceAtLeast(1)
                            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(Color.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            bitmap.asImageBitmap()
                        }
                    }
                }
            }.getOrNull()
            if (rendered != null) cache.put(key, rendered)
            rendered
        }
}
