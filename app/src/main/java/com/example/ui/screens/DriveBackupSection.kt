package com.example.ui.screens

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.UiSoundType
import com.example.drive.DriveProblem
import com.example.ui.DriveActivity
import com.example.ui.DriveBackupUiState
import com.example.ui.DriveBackupViewModel
import com.example.ui.DriveBackupWork
import com.example.ui.DriveMessage
import com.example.ui.components.rememberUiFeedbackAction
import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.LocalAppStrings

private const val MAX_TITLES = 5

/** Opens Google's consent screen when it is needed. Stays composed behind the app lock, or the answer is lost. */
@Composable
fun DriveConsentHost(work: DriveBackupWork) {
    val status by work.status.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        work.consentAnswered(it.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(status.consent) {
        work.takeConsent()?.let { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
    }
}

/** Puts [message] on screen with [show], which returns when it has been there for its time. */
@Composable
fun DriveMessageAnnouncer(message: DriveMessage?, announced: Boolean, show: suspend (String) -> Unit, onAnnounced: () -> Unit) {
    val strings = LocalAppStrings.current
    LaunchedEffect(message, announced) {
        if (message == null || announced) return@LaunchedEffect
        show(message.text(strings))
        // Not reached if the app lock closed meanwhile: then it is shown again.
        onAnnounced()
    }
}

/** The PDF backup in the settings. */
@Composable
fun DriveBackupSection(viewModel: DriveBackupViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.refresh() }
    DriveBackupContent(
        state = state,
        onSetEnabled = viewModel::setEnabled,
        onGrantPermission = viewModel::enable,
        onBackUpNow = viewModel::backUpNow,
        onRestoreAll = viewModel::restoreAll,
        modifier = modifier
    )
}

@Composable
fun DriveBackupContent(
    state: DriveBackupUiState,
    onSetEnabled: (Boolean) -> Unit,
    onGrantPermission: () -> Unit,
    onBackUpNow: () -> Unit,
    onRestoreAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.loading) return
    val strings = LocalAppStrings.current
    val tap = rememberUiFeedbackAction()
    val toggle = rememberUiFeedbackAction(UiSoundType.TOGGLE)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(state.enabled, enabled = !state.busy, role = Role.Switch) { toggle(); onSetEnabled(it) }
                    .testTag("drive_backup_switch")
            ) {
                Icon(Icons.Default.CloudUpload, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    strings.driveBackupSwitch,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = state.enabled, onCheckedChange = null, enabled = !state.busy)
            }
            Text(strings.driveBackupHint, style = MaterialTheme.typography.bodySmall, color = muted)
            state.message?.let { Notice(it.text(strings)) }

            if (state.enabled) {
                Text(strings.driveBackedUp(state.backedUp, state.total))
                Text(
                    state.lastBackupAt?.let { strings.driveLastBackup(pcLinkDateTime(it, strings == ArabicStrings)) }
                        ?: strings.driveNoBackupYet,
                    color = muted
                )
                if (state.waiting > 0) Text(strings.driveWaiting(state.waiting), color = muted)
                if (state.skipped > 0) Text(strings.driveTooLarge(state.skipped), color = MaterialTheme.colorScheme.error)
                if (state.conflicts > 0) {
                    Text(strings.driveConflicts(state.conflicts), color = MaterialTheme.colorScheme.error)
                    // Which ones, as the way out is up to the user.
                    state.conflictTitles.take(MAX_TITLES).forEach { Text("• $it", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Text(strings.driveConflictHint, style = MaterialTheme.typography.bodySmall, color = muted)
                }
                if (state.notLinked > 0) Text(strings.driveNotLinked(state.notLinked), color = muted)
                if (state.foreign > 0) Text(strings.driveForeign(state.foreign), color = muted)
                if (state.gone > 0) Text(strings.driveGone(state.gone), color = muted)
                if (state.running) Busy(strings.driveBackingUp)
                Problem(state, strings) { tap(); onGrantPermission() }
                Button(
                    onClick = { tap(); onBackUpNow() },
                    enabled = !state.busy && !state.running,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("drive_backup_now")
                ) { Text(strings.driveBackUpNow) }
            }

            val progress = state.progress
            when {
                progress != null -> {
                    LinearProgressIndicator(
                        progress = { progress.restored.toFloat() / progress.total.coerceAtLeast(1) },
                        modifier = Modifier.fillMaxWidth().testTag("drive_restore_progress")
                    )
                    Text(strings.driveRestored(progress.restored, progress.total))
                }
                state.activity == DriveActivity.OPENING || state.activity == DriveActivity.RESTORING ->
                    Busy(strings.driveRestoring)
            }
            if (state.notOnPhone > 0) Text(strings.driveNotOnPhone(state.notOnPhone))
            // Until Drive could be asked, there may be a backup of any of them.
            if (state.restorable > 0 || state.notOnPhone > 0 && !state.backupsKnown) {
                OutlinedButton(
                    onClick = { tap(); onRestoreAll() },
                    enabled = !state.busy,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("drive_restore_all")
                ) { Text(if (state.backupsKnown) strings.driveRestoreAll else strings.driveRestoreFromDrive) }
            }
        }
    }
}

/** What stands in the way of the backup, in plain words. The one the user can do something about first. */
@Composable
private fun Problem(state: DriveBackupUiState, strings: AppStrings, onGrantPermission: () -> Unit) {
    when (state.problem) {
        DriveProblem.NEEDS_PERMISSION -> {
            Notice(strings.driveNeedsPermission)
            OutlinedButton(
                onClick = onGrantPermission,
                enabled = !state.busy,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("drive_grant_permission")
            ) { Text(strings.driveGrantPermission) }
        }
        DriveProblem.ACCOUNT_MISSING -> Notice(strings.driveAccountMissing)
        DriveProblem.DRIVE_FULL -> Notice(strings.driveFull)
        else -> when {
            state.waiting == 0 -> Unit
            !state.wifi -> Notice(strings.driveNoWifi)
            state.running -> Unit
            state.problem == DriveProblem.OFFLINE -> Notice(strings.driveUnreachable)
            state.problem == DriveProblem.FAILED -> Notice(strings.driveSomeFailed)
        }
    }
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp))
        Text(text)
    }
}

@Composable
private fun Notice(text: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
    }
}

internal fun DriveMessage.text(strings: AppStrings) = when (this) {
    DriveMessage.DECLINED -> strings.driveDeclined
    DriveMessage.RESTORE_NEEDS_PERMISSION -> strings.driveRestoreNeedsPermission
    DriveMessage.NEVER_BACKED_UP -> strings.driveNeverBackedUp
    DriveMessage.NOTHING_TO_RESTORE -> strings.driveNothingToRestore
    DriveMessage.ACCOUNT_MISSING -> strings.driveAccountMissing
    DriveMessage.RESTORE_ACCOUNT_MISSING -> strings.driveRestoreAccountMissing
    DriveMessage.OFFLINE -> strings.driveConnectionNeeded
    DriveMessage.WIFI_NEEDED -> strings.driveRestoreNeedsWifi
    DriveMessage.NO_SPACE -> strings.driveNoSpace
    DriveMessage.DAMAGED -> strings.driveDamaged
    DriveMessage.SOME_NOT_RESTORED -> strings.driveSomeNotRestored
    DriveMessage.FAILED -> strings.driveFailed
}

/** The badge of the profile card. "Synced" alone is only true once the PDF files are backed up as well. */
@Composable
fun SyncStatusChip(filesBackedUp: Boolean, modifier: Modifier = Modifier) {
    val strings = LocalAppStrings.current
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                if (filesBackedUp) Icons.Default.CloudDone else Icons.Default.CloudQueue,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Text(
                if (filesBackedUp) strings.cloudSynced else strings.cloudInfoSynced,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}
