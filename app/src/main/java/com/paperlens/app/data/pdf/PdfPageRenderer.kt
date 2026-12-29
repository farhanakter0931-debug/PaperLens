package com.paperlens.app.data.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File

/**
 * Thread-safe wrapper around Android's native [PdfRenderer] with an in-memory LRU
 * bitmap cache so scrolling and pinching across research paper pages stays crisp.
 */
class PdfPageRenderer(private val pdfFile: File) : Closeable {

    private val mutex = Mutex()
    private var fileDescriptor: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null

    private val cacheSizeBytes = (Runtime.getRuntime().maxMemory() / 6L)
        .coerceIn(16L * 1024 * 1024, 64L * 1024 * 1024)
        .toInt()

    private val bitmapCache = object : LruCache<Int, Bitmap>(cacheSizeBytes) {
        override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
    }

    val pageCount: Int
        get() = try {
            ensureOpen().pageCount
        } catch (_: Exception) {
            0
        }

    private fun ensureOpen(): PdfRenderer {
        val existing = renderer
        if (existing != null) return existing
        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        val created = PdfRenderer(pfd)
        fileDescriptor = pfd
        renderer = created
        return created
    }

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int = 1440): Bitmap? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                bitmapCache.get(pageIndex)?.takeUnless { it.isRecycled }?.let { return@withLock it }

                val pdfRenderer = try {
                    ensureOpen()
                } catch (_: Exception) {
                    return@withLock null
                }
                if (pageIndex < 0 || pageIndex >= pdfRenderer.pageCount) return@withLock null

                pdfRenderer.openPage(pageIndex).use { page ->
                    val scale = (targetWidthPx.toFloat() / page.width.coerceAtLeast(1)).coerceIn(1.0f, 3.0f)
                    val bmpWidth = (page.width * scale).toInt().coerceAtLeast(1)
                    val bmpHeight = (page.height * scale).toInt().coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(bmpWidth, bmpHeight, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmapCache.put(pageIndex, bitmap)
                    bitmap
                }
            }
        }

    override fun close() {
        bitmapCache.evictAll()
        try {
            renderer?.close()
        } catch (_: Exception) {
        }
        renderer = null
        try {
            fileDescriptor?.close()
        } catch (_: Exception) {
        }
        fileDescriptor = null
    }
}
