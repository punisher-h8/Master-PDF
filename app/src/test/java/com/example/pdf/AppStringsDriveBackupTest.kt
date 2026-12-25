package com.example.pdf

import com.example.ui.DriveMessage
import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.screens.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AppStringsDriveBackupTest {

    private fun texts(s: AppStrings) = listOf(
        s.driveBackupSwitch, s.driveBackupHint, s.driveNoBackupYet, s.driveBackingUp, s.driveBackUpNow,
        s.driveNeedsPermission, s.driveGrantPermission, s.driveFull, s.driveNoWifi, s.driveUnreachable,
        s.driveSomeFailed, s.driveRestoreAll, s.driveRestoring, s.driveBadge, s.cloudInfoSynced, s.cloudInfoOnlyHint,
        s.driveBackedUp(3, 8), s.driveLastBackup("today"), s.driveWaiting(3), s.driveTooLarge(3), s.driveRestored(3, 8),
        s.driveNotOnPhone(3), s.driveConflicts(3), s.driveGone(3), s.driveRestoreFromDrive,
        s.driveConflictHint, s.driveNotLinked(3), s.driveForeign(3)
    ) + DriveMessage.entries.map { it.text(s) }

    @Test
    fun `every backup string is non-blank and translated`() {
        for ((en, ar) in texts(EnglishStrings).zip(texts(ArabicStrings))) {
            assertTrue(en.isNotBlank() && ar.isNotBlank())
            assertNotEquals(en, ar)
        }
        assertEquals(DriveMessage.entries.size, DriveMessage.entries.map { it.text(ArabicStrings) }.toSet().size)
    }

    @Test
    fun `the agreed wording is used`() {
        assertEquals("Back up PDF files to Google Drive", EnglishStrings.driveBackupSwitch)
        assertEquals("نسخ ملفات PDF احتياطيًا إلى Google Drive", ArabicStrings.driveBackupSwitch)
        assertEquals("The PDF file of this document was never backed up.", EnglishStrings.driveNeverBackedUp)
        assertEquals("ملف PDF لهذا المستند لم يُحفظ في النسخة الاحتياطية.", ArabicStrings.driveNeverBackedUp)
        assertEquals("Restore all PDFs", EnglishStrings.driveRestoreAll)
        assertEquals("استعادة كل الملفات", ArabicStrings.driveRestoreAll)
        assertEquals("3 documents are not on this phone", EnglishStrings.driveNotOnPhone(3))
        assertEquals("3 من مستنداتك غير موجودة على هذا الهاتف", ArabicStrings.driveNotOnPhone(3))
        assertEquals("Restore from Google Drive", EnglishStrings.driveRestoreFromDrive)
        assertEquals("استعادة من Google Drive", ArabicStrings.driveRestoreFromDrive)
        assertTrue(ArabicStrings.driveConflicts(3).startsWith("توجد نسخة مختلفة في Drive"))
        assertEquals("Delete the copy on this phone to get the one from Drive", EnglishStrings.driveConflictHint)
        assertEquals("احذف النسخة الموجودة على هذا الهاتف لتستعيد نسخة Drive", ArabicStrings.driveConflictHint)
        assertEquals("Not linked to your account, not backed up: 3", EnglishStrings.driveNotLinked(3))
        assertEquals("غير مرتبطة بحسابك ولم تُحفظ: 3", ArabicStrings.driveNotLinked(3))
        assertEquals("Belongs to another account on this phone: 3", EnglishStrings.driveForeign(3))
        assertEquals("تخص حسابًا آخر على هذا الهاتف: 3", ArabicStrings.driveForeign(3))
        assertEquals("Restored 1 of 2", EnglishStrings.driveRestored(1, 2))
        assertEquals("استُعيد 1 من 2", ArabicStrings.driveRestored(1, 2))
    }

    @Test
    fun `formatted strings carry their values`() {
        for (s in listOf(EnglishStrings, ArabicStrings)) {
            for (text in listOf(s.driveBackedUp(3, 8), s.driveRestored(3, 8))) assertTrue("3" in text && "8" in text)
            for (text in listOf(s.driveWaiting(3), s.driveTooLarge(3))) assertTrue("3" in text)
            assertTrue("today" in s.driveLastBackup("today"))
        }
    }
}
