package com.example.cloud

import com.example.data.PageSizePreset
import com.example.data.PaperStyle
import com.example.data.PdfSourceType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** A value the rules do not know makes Firestore refuse the document, and then it is never backed up. */
class FirestoreRulesTest {
    private val rules = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "firestore.rules") }.first { it.isFile }.readText()

    private fun allowed(function: String): Set<String> =
        Regex("function $function\\(\\w+\\) \\{\\s*return \\w+ in \\[([^]]*)]").find(rules)!!.groupValues[1]
            .split(',').map { it.trim().trim('\'') }.toSet()

    @Test
    fun theRules_knowEveryValueTheAppSends() {
        assertEquals(PdfSourceType.entries.map { it.name }.toSet(), allowed("isValidSourceType"))
        assertEquals(PaperStyle.entries.map { it.name }.toSet(), allowed("isValidPaperStyle"))
        assertEquals(PageSizePreset.entries.map { it.name }.toSet(), allowed("isValidPageSize"))
    }
}
