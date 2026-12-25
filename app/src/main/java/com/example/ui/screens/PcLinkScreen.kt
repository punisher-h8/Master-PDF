package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.UiSoundType
import com.example.data.AppPreferencesRepository
import com.example.data.PcLink
import com.example.ui.PcLinkActivity
import com.example.ui.PcLinkMessage
import com.example.ui.PcLinkProgress
import com.example.ui.PcLinkUiState
import com.example.ui.PcLinkViewModel
import com.example.ui.components.rememberUiFeedbackAction
import com.example.ui.components.tactileClickable
import com.example.ui.i18n.AppStrings
import com.example.ui.i18n.ArabicStrings
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.flow.map
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale

@Composable
fun PcLinkScreen(viewModel: PcLinkViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(viewModel) {
        viewModel.refreshStatus()
        onPauseOrDispose {}
    }
    PcLinkContent(
        state = state,
        onBack = onBack,
        onScan = { context.findActivity()?.let(viewModel::scanAndPair) },
        onSyncNow = viewModel::syncNow,
        onSetEnabled = viewModel::setEnabled,
        onSendPrevious = viewModel::sendPrevious,
        onUnlink = viewModel::unlink,
        onConnect = viewModel::connect,
        modifier = modifier
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PcLinkContent(
    state: PcLinkUiState,
    onBack: () -> Unit,
    onScan: () -> Unit,
    onSyncNow: () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onSendPrevious: () -> Unit,
    onUnlink: () -> Unit,
    onConnect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val tap = rememberUiFeedbackAction()
    val toggle = rememberUiFeedbackAction(UiSoundType.TOGGLE)
    var confirmingUnlink by rememberSaveable { mutableStateOf(false) }
    var addressOpened by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    // Offered at once when the PC is away, and otherwise behind a small button.
    val offersAddress = state.linked && !state.revoked
    val showsAddress = offersAddress && (state.reachable == false || addressOpened)

    // Sets the colour of the text, which would otherwise be black in dark mode too.
    Surface(color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onBackground, modifier = modifier) {
        Column(modifier = Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(strings.pcLinkTitle, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = { tap(); onBack() }, modifier = Modifier.testTag("pc_link_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
            )
            if (state.loading) return@Column
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                val progress = state.progress
                if (progress != null) {
                    ProgressRow(progress, strings)
                } else {
                    // What concerns the address is said next to its field.
                    state.activity
                        ?.takeUnless { showsAddress && it == PcLinkActivity.CONNECTING }
                        ?.let { BusyRow(it, strings) }
                }
                state.message
                    ?.takeUnless { showsAddress && it.aboutAddress }
                    ?.let { MessageNotice(it, strings) }

                if (!state.linked) {
                    LinkCard {
                        Icon(
                            Icons.Default.Computer,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(strings.pcLinkIntro, style = MaterialTheme.typography.bodyLarge)
                        ScanButton(strings, enabled = !state.busy) { tap(); onScan() }
                    }
                } else {
                    StatusCard(state, strings)
                    if (state.revoked) {
                        Notice(strings.pcLinkRelink)
                        ScanButton(strings, enabled = !state.busy) { tap(); onScan() }
                    } else {
                        SyncCard(
                            state,
                            strings,
                            onSetEnabled = { toggle(); onSetEnabled(it) },
                            onSyncNow = { tap(); onSyncNow() },
                            onSendPrevious = { tap(); onSendPrevious() }
                        )
                        if (showsAddress) {
                            AddressCard(
                                state,
                                strings,
                                address = address,
                                onAddressChange = { address = it },
                                onConnect = { tap(); onConnect(address) }
                            )
                        } else {
                            TextButton(
                                onClick = { tap(); addressOpened = true },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .testTag("pc_link_enter_address")
                            ) {
                                Text(strings.pcLinkAddressEnter)
                            }
                        }
                        // A PC that was set up again cannot be reached over the old link.
                        if (state.reachable == false) {
                            ScanButton(strings, enabled = !state.busy) { tap(); onScan() }
                        }
                    }
                    TextButton(
                        onClick = { tap(); confirmingUnlink = true },
                        enabled = !state.busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pc_link_unlink")
                    ) {
                        Text(strings.pcLinkUnlink)
                    }
                }

                if (state.message != PcLinkMessage.WIFI_NEEDED) {
                    Text(
                        strings.pcLinkWifiOnly,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (confirmingUnlink && state.linked) {
        AlertDialog(
            onDismissRequest = { confirmingUnlink = false },
            text = { Text(strings.pcLinkUnlinkConfirm(state.pcName.orEmpty())) },
            confirmButton = {
                TextButton(
                    onClick = { tap(); confirmingUnlink = false; onUnlink() },
                    modifier = Modifier.testTag("pc_link_unlink_confirm")
                ) {
                    Text(strings.pcLinkUnlink, color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { tap(); confirmingUnlink = false }) { Text(strings.cancel) }
            }
        )
    }
}

@Composable
private fun LinkCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content
        )
    }
}

@Composable
private fun BusyRow(activity: PcLinkActivity, strings: AppStrings) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.testTag("pc_link_busy")
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp))
        when (activity) {
            PcLinkActivity.LINKING -> Text(strings.pcLinkLinking)
            PcLinkActivity.SYNCING -> Text(strings.pcLinkSyncing)
            PcLinkActivity.UNLINKING -> Unit
            PcLinkActivity.CONNECTING -> Text(strings.pcLinkConnecting)
        }
    }
}

@Composable
private fun ProgressRow(progress: PcLinkProgress, strings: AppStrings) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LinearProgressIndicator(
            progress = { progress.sent.toFloat() / progress.total.coerceAtLeast(1) },
            modifier = Modifier.fillMaxWidth().testTag("pc_link_progress")
        )
        Text(strings.pcLinkProgress(progress.sent, progress.total))
    }
}

@Composable
private fun AddressCard(
    state: PcLinkUiState,
    strings: AppStrings,
    address: String,
    onAddressChange: (String) -> Unit,
    onConnect: () -> Unit
) {
    val ready = !state.busy && address.isNotBlank()
    LinkCard {
        OutlinedTextField(
            value = address,
            onValueChange = onAddressChange,
            label = { Text(strings.pcLinkAddressLabel) },
            placeholder = { Text("192.168.100.3:53317") },
            supportingText = { Text(strings.pcLinkAddressHint) },
            singleLine = true,
            // An address reads from left to right in either language.
            textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (ready) onConnect() }),
            modifier = Modifier.fillMaxWidth().testTag("pc_link_address")
        )
        if (state.activity == PcLinkActivity.CONNECTING) BusyRow(PcLinkActivity.CONNECTING, strings)
        state.message?.takeIf { it.aboutAddress }?.let { MessageNotice(it, strings) }
        Button(
            onClick = onConnect,
            enabled = ready,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pc_link_connect")
        ) {
            Text(strings.pcLinkAddressConnect)
        }
    }
}

/** What the user is told: as a warning, unless it is good news. */
@Composable
private fun MessageNotice(message: PcLinkMessage, strings: AppStrings) {
    val good = message == PcLinkMessage.ADDRESS_SAVED
    val colors = MaterialTheme.colorScheme
    Notice(
        message.text(strings),
        color = if (good) colors.primaryContainer else colors.errorContainer,
        contentColor = if (good) colors.onPrimaryContainer else colors.onErrorContainer
    )
}

@Composable
private fun Notice(
    text: String,
    color: Color = MaterialTheme.colorScheme.errorContainer,
    contentColor: Color = MaterialTheme.colorScheme.onErrorContainer
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = color,
        contentColor = contentColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
    }
}

private fun PcLinkMessage.text(strings: AppStrings) = when (this) {
    PcLinkMessage.INVALID_CODE -> strings.pcLinkInvalidCode
    PcLinkMessage.CODE_EXPIRED -> strings.pcLinkCodeExpired
    PcLinkMessage.FAILED -> strings.pcLinkFailed
    PcLinkMessage.WIFI_NEEDED -> strings.pcLinkWifiOnly
    PcLinkMessage.SCANNER_UNAVAILABLE -> strings.pcLinkScannerUnavailable
    PcLinkMessage.ADDRESS_INVALID -> strings.pcLinkAddressInvalid
    PcLinkMessage.ADDRESS_OTHER_DEVICE -> strings.pcLinkAddressOtherDevice
    PcLinkMessage.ADDRESS_NO_ANSWER -> strings.pcLinkAddressNoAnswer
    PcLinkMessage.ADDRESS_SAVED -> strings.pcLinkAddressSaved
}

@Composable
private fun ScanButton(strings: AppStrings, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pc_link_scan")
    ) {
        ButtonContent(Icons.Default.QrCodeScanner, strings.pcLinkScan)
    }
}

@Composable
private fun ButtonContent(icon: ImageVector, label: String) {
    Icon(icon, contentDescription = null)
    Text(label, modifier = Modifier.padding(start = 8.dp))
}

@Composable
private fun StatusCard(state: PcLinkUiState, strings: AppStrings) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    LinkCard {
        Text(
            strings.pcLinkLinkedTo(state.pcName.orEmpty()),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        // A removed link has nothing to be connected to.
        if (state.reachable != null && !state.revoked) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    if (state.reachable) Icons.Default.CheckCircle else Icons.Default.WifiOff,
                    contentDescription = null,
                    tint = if (state.reachable) MaterialTheme.colorScheme.primary else muted
                )
                Text(if (state.reachable) strings.pcLinkReachable else strings.pcLinkUnreachable)
            }
        }
        Text(
            state.lastSyncAt?.let { strings.pcLinkLastSync(pcLinkDateTime(it, strings == ArabicStrings)) }
                ?: strings.pcLinkNeverSynced,
            color = muted
        )
        Text(strings.pcLinkPending(state.pending), color = muted)
        if (state.skipped > 0) {
            Text(strings.pcLinkSkipped(state.skipped), color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SyncCard(
    state: PcLinkUiState,
    strings: AppStrings,
    onSetEnabled: (Boolean) -> Unit,
    onSyncNow: () -> Unit,
    onSendPrevious: () -> Unit
) {
    LinkCard {
        // Stays usable during a pass, which switching off ends.
        val switchable = state.activity == null || state.activity == PcLinkActivity.SYNCING
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(state.enabled, enabled = switchable, role = Role.Switch, onValueChange = onSetEnabled)
                .testTag("pc_link_enabled")
        ) {
            Text(strings.pcLinkEnabled, modifier = Modifier.weight(1f))
            Switch(checked = state.enabled, onCheckedChange = null, enabled = switchable)
        }
        Button(
            onClick = onSyncNow,
            enabled = !state.busy,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pc_link_sync_now")
        ) {
            ButtonContent(Icons.Default.Sync, strings.pcLinkSyncNow)
        }
        OutlinedButton(
            onClick = onSendPrevious,
            enabled = !state.busy,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("pc_link_send_previous")
        ) {
            Text(strings.pcLinkSendPrevious)
        }
        Text(
            strings.pcLinkSendPreviousHint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The row in the settings that leads to the screen. */
@Composable
fun PcLinkSettingsRow(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    // Wrapped, so that "not read yet" is not shown as "not linked".
    val read by remember(context) {
        AppPreferencesRepository(context.applicationContext).pcLinkFlow.map { listOf(it) }
    }.collectAsStateWithLifecycle(initialValue = emptyList<PcLink?>())
    val stateLine = if (read.isEmpty()) "" else read.first().stateLine(strings)

    val shape = RoundedCornerShape(22.dp)
    Card(
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .tactileClickable(soundType = UiSoundType.NAV, onClick = onClick)
            .testTag("settings_pc_link")
    ) {
        Row(
            modifier = Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(Icons.Default.Computer, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    strings.pcLinkTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    stateLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun PcLink?.stateLine(strings: AppStrings) = when {
    this == null -> strings.pcLinkNotLinked
    revoked -> strings.pcLinkRelink
    else -> strings.pcLinkLinkedTo(pcName)
}

/** A time in the Gregorian calendar and with Western digits, in either language. */
internal fun pcLinkDateTime(millis: Long, arabic: Boolean): String {
    val locale = if (arabic) Locale.forLanguageTag("ar") else Locale.ENGLISH
    val format = SimpleDateFormat(if (arabic) "d MMMM yyyy، h:mm a" else "d MMM yyyy, h:mm a", locale)
    format.calendar = GregorianCalendar(locale)
    format.numberFormat = NumberFormat.getIntegerInstance(Locale.US).apply { isGroupingUsed = false }
    return format.format(Date(millis))
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
