package com.example.pdf

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.example.data.PdfDocumentEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Thread-safe PDF page renderer with an in-memory LRU cache of rendered page bitmaps.
 * Android's PdfRenderer permits only a single open page at a time; all calls are serialized
 * via [renderMutex].
 */
class PdfSessionRenderer private constructor(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer
) {
    val pageCount: Int = renderer.pageCount

    private val renderMutex = Mutex()
    private val pageRatios = HashMap<Int, Float>()
    private val bitmapCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024L / 6L).toInt().coerceIn(16 * 1024, 64 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.byteCount / 1024
        }
    }

    @Volatile
    private var isClosed = false

    suspend fun getPageAspectRatio(pageIndex: Int): Float = withContext(Dispatchers.IO) {
        pageRatios[pageIndex]?.let { return@withContext it }
        renderMutex.withLock {
            if (isClosed || pageIndex !in 0 until pageCount) return@withLock 0.707f
            pageRatios[pageIndex]?.let { return@withLock it }
            try {
                renderer.openPage(pageIndex).use { page ->
                    val ratio = page.width.toFloat() / page.height.coerceAtLeast(1).toFloat()
                    pageRatios[pageIndex] = ratio
                    ratio
                }
            } catch (_: Exception) {
                0.707f
            }
        }
    }

    suspend fun renderPage(pageIndex: Int, targetWidthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        if (isClosed || pageIndex !in 0 until pageCount) return@withContext null
        val bucketWidth = ((targetWidthPx + 127) / 128) * 128
        val key = "${pageIndex}_$bucketWidth"
        bitmapCache.get(key)?.let { cached ->
            if (!cached.isRecycled) return@withContext cached
        }
        renderMutex.withLock {
            if (isClosed) return@withLock null
            bitmapCache.get(key)?.let { cached ->
                if (!cached.isRecycled) return@withLock cached
            }
            val bitmap = PdfEngine.renderPageBitmap(renderer, pageIndex, bucketWidth)
            if (bitmap != null) {
                bitmapCache.put(key, bitmap)
            }
            bitmap
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        renderMutex.withLock {
            if (isClosed) return@withLock
            isClosed = true
            bitmapCache.evictAll()
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    companion object {
        suspend fun open(context: Context, doc: PdfDocumentEntity): PdfSessionRenderer? =
            withContext(Dispatchers.IO) {
                val pfd = PdfEngine.openFileDescriptor(context, doc.uriString, doc.isLocalFile)
                    ?: return@withContext null
                try {
                    val renderer = PdfRenderer(pfd)
                    PdfSessionRenderer(pfd, renderer)
                } catch (_: Exception) {
                    runCatching { pfd.close() }
                    null
                }
            }
    }
}
