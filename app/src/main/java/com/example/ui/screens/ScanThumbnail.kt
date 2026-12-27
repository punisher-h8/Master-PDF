package com.example.ui.screens

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.data.ScannedPageItem
import com.example.ui.i18n.LocalAppStrings
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val THUMBNAIL_MAX_SIDE = 320
private const val THUMBNAIL_CACHE_BYTES = 12 * 1024 * 1024

/** A bitmap that falls out is not recycled: a cell may still be drawing it. */
private val thumbnails = object : LruCache<PreviewKey, ImageBitmap>(THUMBNAIL_CACHE_BYTES) {
    override fun sizeOf(key: PreviewKey, value: ImageBitmap) = value.asAndroidBitmap().byteCount
}

/** One thumbnail at a time, but never in the queue of the editor preview ([previewRenderLock]). */
@Volatile
private var thumbnailLock = Mutex()

/** Gives the pictures back when memory is short. Holds no context; the application holds it. */
private object ThumbnailTrimmer : ComponentCallbacks2 {
    private val registered = AtomicBoolean(false)

    fun registerOnce(context: Context) {
        if (registered.compareAndSet(false, true)) context.applicationContext.registerComponentCallbacks(this)
    }

    fun forgetForTests() = registered.set(false)

    @Suppress("DEPRECATION") // the RUNNING levels still arrive on older Android versions
    override fun onTrimMemory(level: Int) {
        // Being hidden, e.g. behind the camera, is not a lack of memory.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW &&
            level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
        ) thumbnails.evictAll()
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() = thumbnails.evictAll()

    override fun onConfigurationChanged(newConfig: Configuration) = Unit
}

internal fun resetThumbnailsForTests() {
    thumbnailLock = Mutex()
    thumbnails.evictAll()
    ThumbnailTrimmer.forgetForTests() // every test has its own application
}

internal fun cachedThumbnail(key: PreviewKey): ImageBitmap? = thumbnails.get(key)

/** The small picture of [item], from memory or rendered off the main thread; null if unreadable. */
internal suspend fun loadThumbnail(context: Context, item: ScannedPageItem): ImageBitmap? {
    ThumbnailTrimmer.registerOnce(context)
    val key = item.previewKey()
    return cachedThumbnail(key) ?: withContext(Dispatchers.Default) {
        thumbnailLock.withLock {
            // The strip and the grid may have waited for the same picture.
            cachedThumbnail(key) ?: renderOrNull(context, item, THUMBNAIL_MAX_SIDE)?.asImageBitmap()
                ?.also { thumbnails.put(key, it) }
        }
    }
}

/**
 * A page as it will be saved (crop, rotation and filter), small. It is rendered only while it is
 * in the composition, i.e. for the visible cells of a lazy list. Until it is there a neutral area
 * is shown; only while a slider or filter of the SAME page changes does its last picture stay.
 */
@Composable
fun ScanThumbnail(item: ScannedPageItem, contentDescription: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val key = item.previewKey()
    var shown by remember { mutableStateOf<Pair<PreviewKey, ImageBitmap>?>(null) }
    var failed by remember { mutableStateOf<PreviewKey?>(null) }

    LaunchedEffect(key) {
        if (shown?.first == key) return@LaunchedEffect
        if (cachedThumbnail(key) == null && shouldDebouncePreview(shown?.first, key)) delay(PREVIEW_DEBOUNCE_MS)
        val image = loadThumbnail(context, item)
        // Already the main thread in the app; for tests, see rememberPhotoImporter.
        withContext(Dispatchers.Main.immediate) {
            shown = image?.let { key to it }
            failed = if (image == null) key else null
        }
    }

    val image = shown?.takeIf { canShowProcessed(it.first, key) }?.second ?: cachedThumbnail(key)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics { if (contentDescription != null) this.contentDescription = contentDescription }
    ) {
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().testTag("scan_thumb_image")
            )
        } else if (failed == key) {
            Icon(
                imageVector = Icons.Default.BrokenImage,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

/** [ScanThumbnail] with the page's [number] and its "check the crop" mark. */
@Composable
internal fun NumberedThumbnail(item: ScannedPageItem, number: Int, modifier: Modifier = Modifier) {
    Box(modifier) {
        ScanThumbnail(item, "${LocalAppStrings.current.onPageLabel} $number", Modifier.fillMaxSize())
        if (item.cropNeedsReview) CropReviewBadge(Modifier.align(Alignment.TopEnd))
        Surface(
            color = MaterialTheme.colorScheme.inverseSurface,
            shape = RoundedCornerShape(topEnd = 8.dp),
            modifier = Modifier.align(Alignment.BottomStart)
        ) {
            Text(
                text = "$number",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}
