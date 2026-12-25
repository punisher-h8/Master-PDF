package com.example.cloud

import com.example.data.PdfDocumentEntity
import com.example.data.PdfSourceType

/** What versions up to 1.1.0 wrote into the PDF they made up when a project was opened on another phone. */
private const val PLACEHOLDER_START = "Project restored from Master PDF Cloud"
private val PLACEHOLDER = Regex("$PLACEHOLDER_START\n\nTitle: .*\nSource: .*\nOriginal Pages: \\d+")

/** A file of a document that was changed this long after the document was added is not as it was made. */
private const val EDITED_AFTER_MS = 10_000L

/**
 * Whether this document is such a made-up PDF: it carries the id of a project whose real PDF is somewhere
 * else. It counts as not being on this phone, and its file must never reach Drive. [projectType] is what the
 * project was made as, if known. A document that this version [linked] itself is never one.
 */
fun PdfDocumentEntity.isFakeTextPdf(projectType: String?, linked: Boolean): Boolean {
    if (linked || cloudProjectId == null) return false
    if (editableBody.orEmpty().startsWith(PLACEHOLDER_START)) return true
    val created = PdfSourceType.CREATED.name
    return sourceType == created && projectType != null && projectType != created
}

/** Whether the user made a [isFakeTextPdf] into something worth keeping. */
internal fun PdfDocumentEntity.wasEditedSinceMadeUp(projectText: String?, fileModifiedAt: Long): Boolean {
    val body = editableBody.orEmpty()
    val asMade = PLACEHOLDER.matches(body) || body == projectText.orEmpty()
    return !asMade || fileModifiedAt > createdAt + EDITED_AFTER_MS
}

/** Whether [text] is the user's own, not made up by the app. */
internal fun isOwnText(text: String?) = !text.isNullOrBlank() && !text.startsWith(PLACEHOLDER_START)
