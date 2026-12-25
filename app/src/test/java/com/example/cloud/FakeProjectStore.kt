package com.example.cloud

import com.example.data.InkStroke
import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfDocumentEntity
import java.io.IOException

/** Firestore's projects, in memory. */
class FakeProjectStore : CloudProjectStore {
    /** What each user's projects were made as. */
    val projects = LinkedHashMap<Pair<String, String>, String>()
    val saved = mutableListOf<Pair<String, Long>>()
    val annotations = LinkedHashMap<String, Map<Int, List<InkStroke>>>()

    /** Thrown by everything while set. */
    var down: Exception? = null

    /** Titles that are refused. */
    val refused = mutableSetOf<String>()
    /** Projects and titles that cannot be reached, while everything else can. */
    val unreachable = mutableSetOf<String>()

    /** Projects that may not be read. */
    val unreadable = mutableSetOf<String>()
    var onSave: suspend () -> Unit = {}
    var onDelete: suspend () -> Unit = {}
    var questions = 0

    override suspend fun sourceTypeOf(uid: String, projectId: String): String? {
        questions++
        down?.let { throw it }
        if (projectId in unreachable) throw IOException("unreachable")
        if (projectId in unreadable) throw CloudRefusedException()
        return projects[uid to projectId]
    }

    override suspend fun save(
        uid: String, projectId: String, doc: PdfDocumentEntity,
        paperStyle: PaperStyle?, pageSize: PageSizePreset?, watermarkText: String?
    ) {
        down?.let { throw it }
        onSave()
        if (doc.title in unreachable) throw IOException("unreachable")
        if (doc.title in refused) throw CloudRefusedException()
        projects[uid to projectId] = doc.sourceType
        saved += projectId to doc.id
    }

    override suspend fun saveAnnotations(uid: String, projectId: String, strokes: Map<Int, List<InkStroke>>) {
        down?.let { throw it }
        annotations[projectId] = strokes
    }

    override suspend fun delete(uid: String, projectId: String) {
        onDelete()
        down?.let { throw it }
        projects.remove(uid to projectId)
    }
}
