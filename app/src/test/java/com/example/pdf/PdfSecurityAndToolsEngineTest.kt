package com.example.pdf

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSecurityAndToolsEngineTest {

    @Test
    fun `verifyPassword accepts the password that was just hashed`() {
        val hash = PdfSecurityAndToolsEngine.hashPassword("correct-horse-battery-staple")
        assertTrue(PdfSecurityAndToolsEngine.verifyPassword("correct-horse-battery-staple", hash))
    }

    @Test
    fun `verifyPassword rejects a wrong password`() {
        val hash = PdfSecurityAndToolsEngine.hashPassword("correct-horse-battery-staple")
        assertFalse(PdfSecurityAndToolsEngine.verifyPassword("wrong-password", hash))
    }

    @Test
    fun `verifyPassword treats a missing stored hash as unlocked`() {
        assertTrue(PdfSecurityAndToolsEngine.verifyPassword("anything", null))
        assertTrue(PdfSecurityAndToolsEngine.verifyPassword("anything", ""))
    }

    @Test
    fun `verifyPassword rejects a malformed stored hash`() {
        assertFalse(PdfSecurityAndToolsEngine.verifyPassword("anything", "not-a-valid-hash"))
    }

    @Test
    fun `hashPassword salts each call differently`() {
        val first = PdfSecurityAndToolsEngine.hashPassword("same-password")
        val second = PdfSecurityAndToolsEngine.hashPassword("same-password")
        assertNotEquals(first, second)
    }
}
