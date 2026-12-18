package com.example.printing

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import com.example.data.PdfDocumentEntity
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** Hands [doc]'s existing PDF bytes to the system print dialog — no rendering needed. */
fun printPdfDocument(context: Context, doc: PdfDocumentEntity) {
    val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
    val jobName = "Master PDF - ${doc.title}"
    printManager.print(jobName, PdfPrintDocumentAdapter(context.applicationContext, doc), null)
}

private class PdfPrintDocumentAdapter(
    private val context: Context,
    private val doc: PdfDocumentEntity
) : PrintDocumentAdapter() {

    override fun onLayout(
        oldAttributes: PrintAttributes?,
        newAttributes: PrintAttributes,
        cancellationSignal: CancellationSignal?,
        callback: LayoutResultCallback,
        extras: Bundle?
    ) {
        if (cancellationSignal?.isCanceled == true) {
            callback.onLayoutCancelled()
            return
        }
        val info = PrintDocumentInfo.Builder("${doc.title}.pdf")
            .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
            .build()
        callback.onLayoutFinished(info, oldAttributes != newAttributes)
    }

    override fun onWrite(
        pages: Array<out PageRange>?,
        destination: ParcelFileDescriptor,
        cancellationSignal: CancellationSignal?,
        callback: WriteResultCallback
    ) {
        try {
            val input = if (doc.isLocalFile) {
                FileInputStream(File(doc.uriString))
            } else {
                context.contentResolver.openInputStream(Uri.parse(doc.uriString))
            }
            if (input == null) {
                callback.onWriteFailed("Could not open this PDF file.")
                return
            }
            input.use { source ->
                FileOutputStream(destination.fileDescriptor).use { out -> source.copyTo(out) }
            }
            callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: IOException) {
            callback.onWriteFailed(e.message)
        }
    }
}
