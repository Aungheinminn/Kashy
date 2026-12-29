package com.aungheinmin.kashy.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aungheinmin.kashy.KashyApp
import com.aungheinmin.kashy.R
import com.aungheinmin.kashy.data.AccountState
import com.aungheinmin.kashy.data.GoogleProfile
import com.aungheinmin.kashy.data.SyncAccess
import com.aungheinmin.kashy.data.SyncRequestResult
import com.aungheinmin.kashy.data.SyncStatus
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** Signing in with Google, and syncing with the account's other devices. [notify] shows a message, with Retry when it gets an action. */
@Composable
internal fun AccountSection(app: KashyApp, notify: (message: String, retry: (() -> Unit)?) -> Unit) {
    val account = app.account
    val state by account.state.collectAsStateWithLifecycle()
    val access by account.syncAccess.collectAsStateWithLifecycle()
    val syncOn by app.settings.syncOn.collectAsStateWithLifecycle()
    val status by app.sync.status.collectAsStateWithLifecycle()
    val info by remember { app.syncInfo }.collectAsStateWithLifecycle(null)
    val deleting = app.accountDeletion?.running?.collectAsStateWithLifecycle()?.value == true
    val context = LocalContext.current
    val res = context.resources
    val scope = rememberCoroutineScope()
    val credentials = remember { CredentialManager.create(context) }
    var picking by remember { mutableStateOf(false) }
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { account.refresh() }

    /** Shows Google's account sheet and hands over the account picked there. */
    fun pickAccount(failed: Int, onPicked: suspend (idToken: String, profile: GoogleProfile) -> Unit) {
        if (picking) return
        if (!isGoogleSignInConfigured) return notify(res.getString(R.string.sign_in_not_set_up), null)
        picking = true
        scope.launch {
            try {
                when (val result = requestGoogleSignIn(context, credentials)) {
                    is GoogleSignInResult.Success -> onPicked(result.idToken, result.profile)
                    GoogleSignInResult.Cancelled -> Unit
                    GoogleSignInResult.NoAccount -> notify(res.getString(R.string.sign_in_no_account), null)
                    GoogleSignInResult.Failed -> notify(res.getString(failed), null)
                }
            } finally {
                picking = false
            }
        }
    }

    fun signIn() = pickAccount(R.string.sign_in_google_failed) { idToken, profile ->
        if (!account.signIn(idToken, profile)) notify(res.getString(R.string.sign_in_failed), null)
    }

    fun requestSync() = pickAccount(R.string.sync_request_failed) { idToken, profile ->
        when (account.requestSync(idToken, profile)) {
            SyncRequestResult.SENT -> Unit
            SyncRequestResult.OTHER_ACCOUNT -> notify(res.getString(R.string.sync_request_other_account), null)
            SyncRequestResult.FAILED -> notify(res.getString(R.string.sync_request_failed), null)
        }
    }

    fun deleteAccount() {
        val deletion = app.accountDeletion ?: return
        scope.launch {
            when (deletion.delete()) {
                true -> notify(res.getString(R.string.account_deleted), null)
                false -> notify(res.getString(R.string.delete_account_failed), ::deleteAccount)
                null -> Unit
            }
        }
    }

    SectionHeader(stringResource(R.string.account))
    SettingsCard {
        val signedIn = state as? AccountState.SignedIn
        if (signedIn == null) {
            SettingsRow(
                title = stringResource(if (state == AccountState.SigningIn) R.string.signing_in else R.string.sign_in_with_google),
                subtitle = stringResource(if (account.hasServer) R.string.sign_in_hint_sync else R.string.sign_in_hint),
                onClick = { if (state == AccountState.SignedOut) signIn() },
            ) { if (picking || state == AccountState.SigningIn) Busy() else Chevron() }
            return@SettingsCard
        }
        SettingsRow(title = signedIn.name ?: signedIn.email.orEmpty(), subtitle = signedIn.email.takeIf { signedIn.name != null }) {
            TextButton(onClick = { confirmSignOut = true }, enabled = !deleting) { Text(stringResource(R.string.sign_out)) }
        }
        if (!account.hasServer) return@SettingsCard
        RowDivider()
        val title = stringResource(R.string.sync_section)
        when (access) {
            SyncAccess.NONE -> SettingsRow(title, stringResource(R.string.sync_request_hint)) {
                if (picking) Busy() else TextButton(onClick = ::requestSync, enabled = !deleting) { Text(stringResource(R.string.sync_request)) }
            }
            SyncAccess.REQUESTED -> SettingsRow(title, stringResource(R.string.sync_requested_hint)) {}
            SyncAccess.BLOCKED -> SettingsRow(title, stringResource(R.string.sync_blocked)) {}
            SyncAccess.APPROVED -> {
                SettingsRow(title, onClick = { app.settings.setSyncOn(!syncOn) }, enabled = !deleting) { Switch(checked = syncOn, onCheckedChange = null) }
                if (syncOn) {
                    RowDivider()
                    val format = rememberFormatter(R.string.pattern_entry_date)
                    val lastSync = info?.lastSyncAt
                    SettingsRow(
                        title = stringResource(R.string.sync_now),
                        subtitle = when {
                            status == SyncStatus.SYNCING -> stringResource(R.string.syncing)
                            status == SyncStatus.FAILED -> stringResource(R.string.sync_failed)
                            lastSync == null || info?.hasChanges == true -> stringResource(R.string.sync_changes_waiting)
                            else -> stringResource(R.string.sync_last, Instant.ofEpochMilli(lastSync).atZone(ZoneId.systemDefault()).format(format))
                        },
                        onClick = { app.sync.sync() },
                        enabled = !deleting,
                    ) { if (status == SyncStatus.SYNCING) Busy() }
                }
            }
        }
        if (app.accountDeletion != null && access != SyncAccess.NONE) {
            RowDivider()
            SettingsRow(stringResource(R.string.delete_account), stringResource(R.string.delete_account_hint), onClick = { confirmDelete = true }, enabled = !deleting) {
                if (deleting) Busy() else Chevron()
            }
        }
    }

    if (confirmSignOut) {
        Confirm(R.string.sign_out_title, R.string.sign_out_message, R.string.sign_out, onDismiss = { confirmSignOut = false }) { account.signOut() }
    }
    if (confirmDelete) {
        Confirm(R.string.delete_account_title, R.string.delete_account_message, R.string.delete, onDismiss = { confirmDelete = false }) { deleteAccount() }
    }
}

@Composable
private fun Busy() = CircularProgressIndicator(Modifier.padding(end = 4.dp).size(20.dp), strokeWidth = 2.dp)

@Composable
private fun Confirm(title: Int, message: Int, action: Int, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(message)) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(stringResource(action), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
