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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.cloud.CloudPdfProject
import com.example.data.AppLanguage
import com.example.data.AppearanceSettings
import com.example.drive.DriveProblem
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.EnglishStrings
import com.example.ui.screens.CloudProjectCard
import com.example.ui.screens.DriveBackupContent
import com.example.ui.screens.DriveMessageAnnouncer
import com.example.ui.screens.SyncStatusChip
import com.example.ui.screens.pcLinkDateTime
import com.example.ui.theme.MasterPdfTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    fun documentsOfAnotherAccount_areNamed_andPreventSynced() {
        show(on.copy(total = 2, skipped = 0, foreign = 3))
        text(s.driveForeign(3)).assertExists()
        text(s.cloudSynced).assertDoesNotExist()
        text(s.cloudInfoSynced).assertExists()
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
        show(on.copy(restorable = 3, notOnPhone = 3, activity = DriveActivity.RESTORING, progress = DriveRestoreProgress(1, 4)))
        text("Restored 1 of 4").assertExists()
        tag("drive_restore_all").assertIsNotEnabled()
    }

    @Test
    fun onANewPhone_missingDocumentsAreOffered_whileSwitchedOff() {
        show(DriveBackupUiState(notOnPhone = 3))
        text("3 documents are not on this phone").assertExists()
        text(s.driveRestoreFromDrive).assertExists()
        tag("drive_restore_all").performScrollTo().performClick()
        assertEquals(listOf("restore"), calls)
    }

    @Test
    fun missingDocumentsWithoutABackup_areNamed_butNotOffered() {
        show(DriveBackupUiState(notOnPhone = 3, backupsKnown = true))
        text(s.driveNotOnPhone(3)).assertExists()
        tag("drive_restore_all").assertDoesNotExist()
    }

    @Test
    fun conflictsAndDocumentsDeletedElsewhere_areNamed_andNotWaiting() {
        show(on.copy(total = 6, skipped = 0, conflicts = 2, conflictTitles = listOf("Book", "Notes"), gone = 1, notLinked = 1))
        text(s.driveConflicts(2)).assertExists()
        text(s.driveConflictHint).assertExists()
        compose.onNodeWithText("Book", substring = true).assertExists()
        text(s.driveNotLinked(1)).assertExists()
        text(s.driveGone(1)).assertExists()
        text(s.driveWaiting(0)).assertDoesNotExist()
        compose.onNodeWithText(s.driveWaiting(9).dropLast(1), substring = true).assertDoesNotExist()
        text(s.cloudInfoSynced).assertExists()
    }

    @Test
    fun aMissingAccount_isNamed() {
        show(on.copy(problem = DriveProblem.ACCOUNT_MISSING))
        text(s.driveAccountMissing).assertExists()
        tag("drive_grant_permission").assertDoesNotExist()
    }

    @Test
    fun aMessageCutShortByTheAppLock_isShownAgain_andOnlyThen() {
        var locked by mutableStateOf(false)
        var announced by mutableStateOf(false)
        val shown = mutableListOf<String>()
        val time = CompletableDeferred<Unit>()
        compose.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.EN)) {
                if (!locked) {
                    DriveMessageAnnouncer(DriveMessage.DECLINED, announced, { shown += it; time.await() }) { announced = true }
                }
            }
        }
        compose.waitForIdle()
        locked = true
        compose.waitForIdle()
        locked = false
        compose.waitForIdle()
        assertEquals(listOf(s.driveDeclined, s.driveDeclined), shown)
        time.complete(Unit)
        compose.waitForIdle()
        assertTrue(announced)
        locked = true
        compose.waitForIdle()
        locked = false
        compose.waitForIdle()
        assertEquals(2, shown.size)
    }

    @Test
    fun aCloudCard_showsThatItIsOpening_andCannotBeTappedMeanwhile() {
        var busy by mutableStateOf(true)
        var opening by mutableStateOf(true)
        compose.setContent {
            MasterPdfTheme(settings = AppearanceSettings(language = AppLanguage.EN)) {
                CloudProjectCard(CloudPdfProject(id = "p1", title = "T"), busy, opening, { calls += "open" }, null, { calls += "delete" })
            }
        }
        tag("cloud_project_open_p1").assertIsNotEnabled()
        tag("cloud_project_opening_p1").assertExists()
        tag("cloud_project_delete_p1").assertIsNotEnabled()
        opening = false
        compose.waitForIdle()
        tag("cloud_project_open_p1").assertIsNotEnabled()
        tag("cloud_project_opening_p1").assertDoesNotExist()
        busy = false
        compose.waitForIdle()
        tag("cloud_project_open_p1").performClick()
        assertEquals(listOf("open"), calls)
    }

    @Test
    fun restoreAll_canBeStarted_whileSwitchedOff() {
        show(DriveBackupUiState(restorable = 1, notOnPhone = 1, backupsKnown = true))
        text(s.driveRestoreAll).assertExists()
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
