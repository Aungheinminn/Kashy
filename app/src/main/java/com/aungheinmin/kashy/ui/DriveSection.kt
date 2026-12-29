package com.aungheinmin.kashy.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aungheinmin.kashy.KashyApp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.AutoBackupInterval
import com.aungheinmin.kashy.data.DriveClient
import com.aungheinmin.kashy.data.DriveOutcome
import com.aungheinmin.kashy.data.HttpDrive
import com.aungheinmin.kashy.data.RestoreMode
import com.aungheinmin.kashy.data.driveEmail

/** Backing up to Google Drive and restoring, which only work while signed in. [withDrive] gets access for the account. */
@Composable
internal fun DriveSection(app: KashyApp, notify: (String) -> Unit, withDrive: (email: String, action: suspend (token: String) -> Unit) -> Unit) {
    val account by app.account.state.collectAsStateWithLifecycle()
    val email = account.driveEmail
    val status by app.driveBackups.status.collectAsStateWithLifecycle()
    val interval by app.settings.autoBackup.collectAsStateWithLifecycle()
    val res = LocalContext.current.resources
    var restoring by rememberSaveable { mutableStateOf(false) }

    fun message(outcome: DriveOutcome): String = when (outcome) {
        is DriveOutcome.BackedUp -> when {
            outcome.sheetFailed -> res.getString(R.string.drive_sheet_failed)
            outcome.added + outcome.updated > 0 -> res.getString(R.string.drive_backed_up_merged, outcome.added, outcome.updated)
            outcome.upToDate -> res.getString(R.string.drive_up_to_date)
            else -> res.getString(R.string.drive_backed_up)
        }
        is DriveOutcome.Restored -> res.getString(R.string.drive_restored, outcome.added, outcome.updated)
        DriveOutcome.Replaced -> res.getString(R.string.drive_replaced)
        DriveOutcome.NoBackup -> res.getString(R.string.drive_no_backup)
        DriveOutcome.NoAccess -> res.getString(R.string.drive_connect_failed)
        DriveOutcome.Offline -> res.getString(R.string.drive_offline)
        DriveOutcome.Unreadable -> res.getString(R.string.drive_unreadable)
    }

    fun run(work: suspend (DriveClient) -> DriveOutcome) {
        if (email == null) return
        withDrive(email) { token -> app.driveBackups.start({ work(HttpDrive(token)) }) { notify(message(it)) } }
    }

    val ready = email != null && !status.busy
    SectionHeader(stringResource(R.string.google_drive))
    SettingsCard {
        SettingsRow(
            title = stringResource(R.string.drive_back_up),
            subtitle = when {
                email == null -> stringResource(R.string.drive_signed_out)
                status.busy -> stringResource(R.string.drive_working)
                else -> status.lastBackupAt?.let { stringResource(R.string.drive_last_backup, timeAgo(it)) } ?: stringResource(R.string.drive_uploads_to, email)
            },
            enabled = ready,
            onClick = { run { app.driveBackups.backUp(it) } },
        ) { if (status.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Chevron() }
        RowDivider()
        SettingsRow(stringResource(R.string.drive_restore), enabled = ready, onClick = { restoring = true }) { Chevron() }
        if (email != null) {
            RowDivider()
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(stringResource(R.string.auto_backup), style = MaterialTheme.typography.bodyMedium)
                val labels = mapOf(
                    AutoBackupInterval.OFF to stringResource(R.string.auto_backup_off),
                    AutoBackupInterval.DAILY to stringResource(R.string.auto_backup_daily),
                    AutoBackupInterval.EVERY_3_DAYS to stringResource(R.string.auto_backup_every_3_days),
                    AutoBackupInterval.WEEKLY to stringResource(R.string.auto_backup_weekly),
                )
                SegmentedChoice(
                    options = AutoBackupInterval.entries,
                    selected = interval,
                    label = { labels.getValue(it) },
                    onSelect = app.settings::setAutoBackup,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
                val paused = status.paused && interval != AutoBackupInterval.OFF
                Text(
                    stringResource(if (paused) R.string.auto_backup_paused else R.string.auto_backup_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (paused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (restoring) RestoreSheet(onDismiss = { restoring = false }) { mode -> run { app.driveBackups.restore(it, mode) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoreSheet(onDismiss: () -> Unit, onRestore: (RestoreMode) -> Unit) {
    var replacing by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.drive_restore), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(if (replacing) R.string.restore_replace_warning else R.string.restore_message),
                style = MaterialTheme.typography.bodyMedium,
                color = if (replacing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!replacing) {
                Button(
                    onClick = {
                        onDismiss()
                        onRestore(RestoreMode.MERGE)
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.restore_merge)) }
            }
            // Replacing takes a second tap, after the warning.
            OutlinedButton(
                onClick = {
                    if (!replacing) {
                        replacing = true
                    } else {
                        onDismiss()
                        onRestore(RestoreMode.REPLACE)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.restore_replace), color = MaterialTheme.colorScheme.error) }
        }
    }
}
