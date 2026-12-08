package com.aungheinmin.kashy.ui

import android.text.InputType
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.BackupFormat
import com.aungheinmin.kashy.data.EXPORT_FOLDER
import com.aungheinmin.kashy.data.ExportFolder
import com.aungheinmin.kashy.data.RatePair
import java.math.BigDecimal

@Composable
internal fun RateDialog(pair: RatePair, onDismiss: () -> Unit, onSave: (BigDecimal) -> Unit) {
    var text by rememberSaveable { mutableStateOf(pair.value?.toPlainString().orEmpty()) }
    val value = text.replace(",", "").toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rate_unit, pair.from.name)) },
        text = {
            NativeTextField(
                value = text,
                onValueChange = { text = it },
                label = stringResource(R.string.exchange_rate),
                suffix = pair.to.name,
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL,
            )
        },
        confirmButton = { TextButton(onClick = { value?.let(onSave) }, enabled = value != null) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExportSheet(
    walletCount: Int,
    entryCount: Int,
    driveAccount: String?,
    onDismiss: () -> Unit,
    onExport: (BackupFormat) -> Unit,
    onUploadToDrive: (BackupFormat) -> Unit,
) {
    var format by rememberSaveable { mutableStateOf(BackupFormat.JSON) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.export_as), style = MaterialTheme.typography.titleMedium)
            OptionCard("📦", stringResource(R.string.export_json), stringResource(R.string.export_json_hint), format == BackupFormat.JSON) {
                format = BackupFormat.JSON
            }
            OptionCard("📊", stringResource(R.string.export_csv), stringResource(R.string.export_csv_hint), format == BackupFormat.CSV) {
                format = BackupFormat.CSV
            }
            Text(
                pluralStringResource(R.plurals.wallet_count, walletCount, walletCount) + " · " +
                    pluralStringResource(R.plurals.entry_count, entryCount, entryCount),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = { onExport(format) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(stringResource(R.string.save_to_phone))
            }
            Text(
                stringResource(R.string.phone_export_hint, ExportFolder.displayPath),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
            OutlinedButton(onClick = { onUploadToDrive(format) }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(stringResource(if (driveAccount != null) R.string.upload_to_drive else R.string.connect_and_upload))
            }
            Text(
                stringResource(if (format == BackupFormat.CSV) R.string.drive_sheet_hint else R.string.drive_file_hint, EXPORT_FOLDER),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ImportSheet(pending: PendingImport, onDismiss: () -> Unit, onImport: (replace: Boolean) -> Unit) {
    var replace by rememberSaveable { mutableStateOf(false) }
    val walletCount = pending.backup.wallets.size
    val entryCount = pending.backup.entries.size
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.import_data), style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OptionIcon("📄")
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(pending.fileName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        stringResource(if (pending.format == BackupFormat.JSON) R.string.kashy_backup else R.string.csv_file) + " · " +
                            pluralStringResource(R.plurals.wallet_count, walletCount, walletCount) + " · " +
                            pluralStringResource(R.plurals.entry_count, entryCount, entryCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                stringResource(R.string.how_to_import),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            OptionCard("＋", stringResource(R.string.import_add), stringResource(R.string.import_add_hint), !replace) { replace = false }
            OptionCard("↺", stringResource(R.string.import_replace), stringResource(R.string.import_replace_hint), replace) { replace = true }
            if (replace) {
                Text(
                    stringResource(R.string.import_replace_warning),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = { onImport(replace) },
                colors = if (replace) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            ) { Text(stringResource(if (replace) R.string.replace_and_import else R.string.import_action)) }
        }
    }
}

@Composable
private fun OptionCard(icon: String, title: String, hint: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant, RoundedCornerShape(12.dp))
            .background(if (selected) colors.surfaceContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OptionIcon(icon)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(hint, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        RadioButton(selected = selected, onClick = null)
    }
}

@Composable
private fun OptionIcon(icon: String) {
    Box(
        Modifier.size(36.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) { Text(icon, fontSize = 17.sp, color = MaterialTheme.colorScheme.onSecondaryContainer) }
}
