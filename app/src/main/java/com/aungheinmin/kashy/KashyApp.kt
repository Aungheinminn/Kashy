package com.aungheinmin.kashy

import android.app.Application
import com.aungheinmin.kashy.data.AccountDeletion
import com.aungheinmin.kashy.data.AccountRepository
import com.aungheinmin.kashy.data.AccountState
import com.aungheinmin.kashy.data.AuthApiException
import com.aungheinmin.kashy.data.AutoBackup
import com.aungheinmin.kashy.data.AutoBackupInterval
import com.aungheinmin.kashy.data.BackupRepository
import com.aungheinmin.kashy.data.DriveBackups
import com.aungheinmin.kashy.data.GoogleDrive
import com.aungheinmin.kashy.data.HttpAuthApi
import com.aungheinmin.kashy.data.HttpSyncTransport
import com.aungheinmin.kashy.data.KashyDatabase
import com.aungheinmin.kashy.data.ServerSync
import com.aungheinmin.kashy.data.Settings
import com.aungheinmin.kashy.data.SyncAccess
import com.aungheinmin.kashy.data.SyncController
import com.aungheinmin.kashy.data.SyncInfo
import com.aungheinmin.kashy.data.Updater
import com.aungheinmin.kashy.data.driveEmail
import com.aungheinmin.kashy.ui.isGoogleSignInConfigured
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

class KashyApp : Application() {
    private val scope = MainScope()
    val database: KashyDatabase by lazy { KashyDatabase.create(this).also(::tellNotenest) }
    val settings: Settings by lazy { Settings(this) }
    val backups: BackupRepository by lazy { BackupRepository(database, settings) }

    private val apiBaseUrl: String? get() = BuildConfig.API_BASE_URL.takeIf { isGoogleSignInConfigured && it.isNotBlank() }
    val account: AccountRepository by lazy {
        AccountRepository(this, apiBaseUrl?.let(::HttpAuthApi), enabled = isGoogleSignInConfigured)
    }
    private val serverSync: ServerSync? by lazy {
        apiBaseUrl?.let { ServerSync(database, HttpSyncTransport(it), settings, ::keepWalletSelected) }
    }
    val driveBackups: DriveBackups by lazy {
        DriveBackups(this, database, scope, { account.state.value.driveEmail }, backups::export, ::keepWalletSelected)
    }
    val autoBackup: AutoBackup by lazy { AutoBackup(driveBackups, account.state, { GoogleDrive.quietToken(this, it) }) }
    val sync: SyncController by lazy {
        SyncController(scope, { account.sessionToken()?.takeIf { syncAllowed } }, account::onUnauthorized) { token ->
            try {
                account.sessionUserId()?.let { serverSync?.sync(token, it) }
            } catch (e: AuthApiException) {
                if (e.status == 403) account.refresh()
                throw e
            }
        }
    }
    private val syncAllowed: Boolean get() = account.syncAccess.value == SyncAccess.APPROVED && settings.syncOn.value

    /** Whether this phone syncs: signed in, approved on the server, and not switched off here. */
    val canSync: Flow<Boolean> by lazy {
        combine(account.state, account.syncAccess, settings.syncOn) { state, access, on ->
            state is AccountState.SignedIn && access == SyncAccess.APPROVED && on
        }.distinctUntilChanged()
    }

    /** Null in a build without the API URL, where there is no server account to delete. */
    val accountDeletion: AccountDeletion? by lazy {
        serverSync?.let { AccountDeletion(scope, account, sync::stop, it::forget) }
    }
    val syncInfo: Flow<SyncInfo?> get() = serverSync?.info() ?: flowOf(null)

    /** Null in debug builds: they have their own key, so Android would refuse to put a release over one. */
    val updater: Updater? by lazy { if (BuildConfig.DEBUG) null else Updater(this, scope, BuildConfig.VERSION_CODE) }

    /** Looks for an update, then syncs, or finds out whether an account that can't yet has been approved; if so, [canSync] starts a sync. */
    fun onOpened() {
        updater?.checkQuietly()
        if (account.syncAccess.value == SyncAccess.APPROVED) sync.sync() else scope.launch { account.refresh() }
    }

    /** Sends what was changed from outside the app, a few seconds later. */
    fun syncSoon() {
        if (sync.canSync) SyncWorker.schedule(this)
    }

    /** Lets a note that shows its payments read them again, whoever changed them. */
    private fun tellNotenest(database: KashyDatabase) {
        scope.launch {
            database.invalidationTracker.createFlow("entries", "wallets").collect {
                contentResolver.notifyChange(ExpensesProvider.ENTRIES_URI, null)
            }
        }
    }

    /** Set while the activity is only being recreated, so coming back from it isn't counted as opening the app. */
    var recreating = false

    private fun keepWalletSelected(ids: List<Long>) {
        if (settings.walletId.value !in ids) settings.setWalletId(ids.first())
    }

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            var first = true
            combine(account.state, settings.autoBackup) { state, interval ->
                if (state.driveEmail == null) AutoBackupInterval.OFF else interval
            }.distinctUntilChanged().collect {
                // Nothing to cancel at startup; a leftover run cancels itself. This keeps WorkManager unloaded then.
                if (!first || it != AutoBackupInterval.OFF) AutoBackupWorker.schedule(this@KashyApp, it)
                first = false
            }
        }
        scope.launch {
            account.state.collect { if (it == AccountState.SignedOut) driveBackups.stop() }
        }
        scope.launch {
            var first = true
            canSync.collect { can ->
                if (!can) {
                    sync.stop()
                } else {
                    account.sessionUserId()?.let { serverSync?.claim(it) }
                    // At startup, opening the app syncs.
                    if (!first) sync.sync()
                }
                first = false
            }
        }
    }
}
