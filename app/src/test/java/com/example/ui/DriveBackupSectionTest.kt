package com.example.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.performScrollTo
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.drive.DriveProblem
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.screens.DriveBackupContent
import com.example.ui.screens.SyncStatusChip
import com.example.ui.screens.pcLinkDateTime
import com.example.ui.theme.MasterPdfTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DriveBackupSectionTest {

    @get:Rule
    val compose = createComposeRule()

    private val s = EnglishStrings
    private val calls = mutableListOf<String>()
    private val on = DriveBackupUiState(
        enabled = true, backedUpDocuments = setOf(1, 2), total = 5, skipped = 1, lastBackupAt = 1_700_000_000_000L
    )

    private fun show(state: DriveBackupUiState, language: AppLanguage = AppLanguage.EN) = compose.setContent {
        MasterPdfTheme(settings = AppearanceSettings(language = language)) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SyncStatusChip(state.everythingBackedUp)
                DriveBackupContent(
                    state,
                    onSetEnabled = { calls += "enabled $it" },
                    onGrantPermission = { calls += "grant" },
                    onBackUpNow = { calls += "now" },
                    onRestoreAll = { calls += "restore" }
                )
            }
        }
    }

    private fun text(value: String) = compose.onNodeWithText(value)
    private fun tag(value: String) = compose.onNodeWithTag(value)

    @Test
    fun switchedOff_itClaimsNothing() {
        show(DriveBackupUiState())
        tag("drive_backup_switch").assertIsOff().performClick()
        text(s.cloudInfoSynced).assertExists()
        text(s.cloudSynced).assertDoesNotExist()
        text(s.driveBackUpNow).assertDoesNotExist()
        text(s.driveRestoreAll).assertDoesNotExist()
        assertEquals(listOf("enabled true"), calls)
    }

    @Test
    fun switchedOn_itShowsWhereThingsStand() {
        show(on)
        tag("drive_backup_switch").assertIsOn()
        text("Backed up 2 of 5").assertExists()
        text(s.driveWaiting(2)).assertExists()
        text(s.driveTooLarge(1)).assertExists()
        text(s.driveLastBackup(pcLinkDateTime(1_700_000_000_000L, false))).assertExists()
        text(s.cloudInfoSynced).assertExists()
        tag("drive_backup_now").performScrollTo().performClick()
        assertEquals(listOf("now"), calls)
    }

    @Test
    fun onceEverythingIsBackedUp_itIsSynced() {
        show(on.copy(total = 2, skipped = 0, wifi = false, problem = DriveProblem.OFFLINE))
        text(s.cloudSynced).assertExists()
        text(s.driveNoWifi).assertDoesNotExist()
        text(s.driveUnreachable).assertDoesNotExist()
    }

    @Test
    fun aMissingPermission_comesWithAButton() {
        show(on.copy(problem = DriveProblem.NEEDS_PERMISSION))
        text(s.driveNeedsPermission).assertExists()
        tag("drive_grant_permission").performScrollTo().performClick()
        assertEquals(listOf("grant"), calls)
    }

    @Test
    fun aFullDrive_isNamed() {
        show(on.copy(problem = DriveProblem.DRIVE_FULL, wifi = false))
        text(s.driveFull).assertExists()
    }

    @Test
    fun withoutWifi_thatIsTheReason() {
        show(on.copy(wifi = false, problem = DriveProblem.OFFLINE))
        text(s.driveNoWifi).assertExists()
        text(s.driveUnreachable).assertDoesNotExist()
    }

    @Test
    fun aDeclinedPermission_isExplained() {
        show(DriveBackupUiState(message = DriveMessage.DECLINED))
        text(s.driveDeclined).assertExists()
        tag("drive_backup_switch").assertIsOff()
    }

    @Test
    fun restoreAll_showsItsProgress() {
        show(on.copy(restorable = 3, activity = DriveActivity.RESTORING, progress = DriveRestoreProgress(1, 4)))
        text("Restored 1 of 4").assertExists()
        tag("drive_restore_all").assertIsNotEnabled()
    }

    @Test
    fun restoreAll_canBeStarted_whileSwitchedOff() {
        show(DriveBackupUiState(restorable = 1))
        tag("drive_restore_all").performScrollTo().performClick()
        assertEquals(listOf("restore"), calls)
    }

    @Test
    fun inArabic_theDateIsGregorian() {
        show(on, AppLanguage.AR)
        text(ArabicStrings.driveBackedUp(2, 5)).assertExists()
        text(ArabicStrings.driveLastBackup(pcLinkDateTime(1_700_000_000_000L, true))).assertExists()
    }
}
