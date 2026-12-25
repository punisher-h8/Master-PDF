package com.example.ui.screens

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.data.PageSizePreset
import com.example.data.ScanOutputFormat
import com.example.ui.i18n.LocalAppStrings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScanFinishSheet(
    pageCount: Int,
    initialTitle: String,
    initialPageSize: PageSizePreset,
    isBusy: Boolean,
    statusMessage: String? = null,
    onSaveToLibrary: (title: String, pageSize: PageSizePreset) -> Unit,
    onSaveToGallery: (title: String) -> Unit,
    onShare: (title: String, format: ScanOutputFormat, pageSize: PageSizePreset) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    var formatName by rememberSaveable { mutableStateOf(ScanOutputFormat.PDF.name) }
    var pageSizeName by rememberSaveable { mutableStateOf(initialPageSize.name) }
    val format = ScanOutputFormat.valueOf(formatName)
    val pageSize = PageSizePreset.valueOf(pageSizeName)
    val actionsEnabled = !isBusy && title.isNotBlank()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // On a short (landscape) screen the buttons would be cut off otherwise.
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = strings.scanFinishTitle(),
                style = MaterialTheme.typography.headlineSmall
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(strings.newPdfTitle) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("scan_finish_title_input")
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = format == ScanOutputFormat.PDF,
                    onClick = { formatName = ScanOutputFormat.PDF.name },
                    label = { Text(strings.scanFormatPdf()) },
                    modifier = Modifier.testTag("scan_finish_format_pdf")
                )
                FilterChip(
                    selected = format == ScanOutputFormat.IMAGES,
                    onClick = { formatName = ScanOutputFormat.IMAGES.name },
                    label = { Text(strings.scanFormatImages()) },
                    modifier = Modifier.testTag("scan_finish_format_images")
                )
            }

            if (format == ScanOutputFormat.PDF) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PageSizePreset.entries.forEach { preset ->
                        FilterChip(
                            selected = pageSize == preset,
                            onClick = { pageSizeName = preset.name },
                            label = { Text(preset.label) }
                        )
                    }
                }
            }

            if (statusMessage != null) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .testTag("scan_finish_status")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (format == ScanOutputFormat.PDF) {
                    FinishActionButton(
                        text = strings.scanSaveToLibrary(),
                        icon = Icons.Filled.Save,
                        isBusy = isBusy,
                        enabled = actionsEnabled,
                        primary = true,
                        onClick = { onSaveToLibrary(title, pageSize) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scan_finish_save_library")
                    )
                } else {
                    FinishActionButton(
                        text = strings.scanSaveToGallery(),
                        icon = Icons.Filled.Image,
                        isBusy = isBusy,
                        enabled = actionsEnabled,
                        primary = true,
                        onClick = { onSaveToGallery(title) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("scan_finish_save_gallery")
                    )
                }
                FinishActionButton(
                    text = strings.scanShareBtn(),
                    icon = Icons.Filled.Share,
                    isBusy = isBusy,
                    enabled = actionsEnabled,
                    primary = false,
                    onClick = { onShare(title, format, pageSize) },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("scan_finish_share")
                )
            }
        }
    }
}

@Composable
private fun FinishActionButton(
    text: String,
    icon: ImageVector,
    isBusy: Boolean,
    enabled: Boolean,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val content: @Composable () -> Unit = {
        if (isBusy) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        } else {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Text(text = text, modifier = Modifier.padding(start = 8.dp))
    }
    if (primary) {
        Button(onClick = onClick, enabled = enabled, modifier = modifier) { content() }
    } else {
        OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { content() }
    }
}
