package com.example.sync

import android.content.ContentProvider
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import com.example.cloud.CloudFileStorage
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.storage.FirebaseStorage
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/** Never contacted. The real default needs a google-services.json. */
fun fakeCloudStorage(context: Context): CloudFileStorage {
    val firebase = FirebaseApp.getApps(context).firstOrNull() ?: FirebaseApp.initializeApp(
        context,
        FirebaseOptions.Builder().setApplicationId("1:1:android:1").setApiKey("k").setProjectId("p")
            .setStorageBucket("b").build()
    )
    return CloudFileStorage(FirebaseStorage.getInstance(firebase))
}

/** The PC, in memory. */
class FakePc : PcSyncApi {
    class Upload(val kind: String, val itemKey: String, val title: String, val sha256: String, val bytes: ByteArray)

    val uploads = mutableListOf<Upload>()
    val downloads = mutableListOf<String>()
    var unpaired = 0
    var status = PcStatus.OK
    var answer: suspend (Upload) -> UploadResult = { UploadResult.SAVED }
    /** Runs before the bytes of a download arrive. Returns whether they do. */
    var beforeDownload: suspend (String) -> Boolean = { true }
    private val files = LinkedHashMap<String, Pair<PcFile, ByteArray>>()

    fun put(fileId: String, name: String, text: String, size: Long? = null) {
        val bytes = text.toByteArray()
        files[fileId] = PcFile(fileId, name, sha256Hex(text), size ?: bytes.size.toLong()) to bytes
    }

    fun remove(fileId: String) = files.remove(fileId)

    override suspend fun checkStatus() = status

    override suspend fun upload(kind: String, itemKey: String, title: String, sha256: String, file: File): UploadResult {
        val upload = Upload(kind, itemKey, title, sha256, file.readBytes())
        uploads.add(upload)
        return answer(upload)
    }

    override suspend fun listPcFiles(): List<PcFile> = when (status) {
        PcStatus.OK -> files.values.map { it.first }
        PcStatus.UNAUTHORIZED -> throw PcUnauthorizedException()
        PcStatus.UNREACHABLE -> throw IOException("away")
    }

    override suspend fun download(fileId: String, target: File, expectedSha256: String?): Boolean {
        downloads.add(fileId)
        if (!beforeDownload(fileId) || status != PcStatus.OK) return false
        target.writeBytes(files.getValue(fileId).second)
        return true
    }

    override suspend fun unpair() {
        unpaired++
    }
}

/** Robolectric cannot read PDFs. Here "%PDF" and one digit is a PDF with that many pages. */
@Implements(PdfRenderer::class)
class ShadowPdfReader {
    private var pages = 0

    @Implementation
    protected fun __constructor__(input: ParcelFileDescriptor) {
        val text = FileInputStream(input.fileDescriptor).readBytes().decodeToString()
        if (text.startsWith("locked")) throw SecurityException("password required")
        if (!text.startsWith("%PDF")) throw IOException("not a PDF")
        pages = text[4].digitToInt()
    }

    @Implementation
    protected fun getPageCount() = pages

    @Implementation
    protected fun openPage(index: Int): PdfRenderer.Page = Shadow.newInstanceOf(PdfRenderer.Page::class.java)

    @Implementation
    protected fun close() = Unit

    @Implementation
    protected fun finalize() = Unit

    /** An empty page. */
    @Implements(PdfRenderer.Page::class)
    class ShadowPage {
        @Implementation
        protected fun getWidth() = 200

        @Implementation
        protected fun getHeight() = 200

        @Implementation
        protected fun render(target: Bitmap, clip: Rect?, transform: Matrix?, mode: Int) = Unit

        @Implementation
        protected fun close() = Unit

        @Implementation
        protected fun finalize() = Unit
    }
}

/** The gallery: images by id, stored in [folder]. */
class FakeGallery : ContentProvider() {
    lateinit var folder: File
    var onInsert: () -> Unit = {}
    private val names = LinkedHashMap<Long, String>()

    fun add(name: String, text: String): Uri {
        val id = names.size + 1L
        names[id] = name
        File(folder, "$id").writeText(text)
        return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
    }

    fun delete(uri: Uri) = names.remove(ContentUris.parseId(uri))

    override fun onCreate() = true

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        onInsert()
        return add(values!!.getAsString(MediaStore.Images.Media.DISPLAY_NAME), "")
    }

    override fun query(uri: Uri, columns: Array<String>?, where: String?, args: Array<String>?, order: String?): Cursor {
        val id = uri.lastPathSegment!!.toLongOrNull()
        if (id == null) check("Pictures/Master PDF/" in args!!) { "The whole gallery was asked for" }
        val cursor = MatrixCursor(columns!!)
        for ((key, name) in names) {
            if (id != null && id != key) continue
            cursor.addRow(columns.map {
                when (it) {
                    MediaStore.Images.Media._ID -> key
                    MediaStore.Images.Media.DISPLAY_NAME -> name
                    MediaStore.Images.Media.SIZE -> File(folder, "$key").length().coerceAtLeast(1)
                    else -> null
                }
            })
        }
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(
        File(folder, uri.lastPathSegment!!), ParcelFileDescriptor.parseMode(mode)
    )

    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 1
    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0
    override fun getType(uri: Uri) = "image/jpeg"
}
