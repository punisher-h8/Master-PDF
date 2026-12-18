package com.example.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfModelsTest {

    @Test
    fun `zero or negative bytes format as 0 B`() {
        assertEquals("0 B", formatFileSize(0L))
        assertEquals("0 B", formatFileSize(-100L))
    }

    @Test
    fun `sub-megabyte sizes format as whole kilobytes`() {
        assertEquals("1 KB", formatFileSize(500L))
        assertEquals("500 KB", formatFileSize(500L * 1024))
    }

    @Test
    fun `megabyte-and-above sizes format with one decimal`() {
        assertEquals("1.0 MB", formatFileSize(1024L * 1024))
        assertEquals("2.5 MB", formatFileSize((2.5 * 1024 * 1024).toLong()))
    }
}
