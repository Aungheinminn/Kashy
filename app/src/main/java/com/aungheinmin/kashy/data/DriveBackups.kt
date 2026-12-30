package com.aungheinmin.kashy.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.ZoneId
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

enum class RestoreMode { MERGE, REPLACE }

/** [paused] is automatic backup waiting for the person. */
data class DriveStatus(val busy: Boolean, val lastBackupAt: Long?, val paused: Boolean)

sealed interface DriveOutcome {
    /** [added] and [updated] entries came from what other devices had backed up. */
    data class BackedUp(val upToDate: Boolean, val added: Int, val updated: Int, val sheetFailed: Boolean) : DriveOutcome
    data class Restored(val added: Int, val updated: Int) : DriveOutcome
    data object Replaced : DriveOutcome
    data object NoBackup : DriveOutcome
    data object NoAccess : DriveOutcome
    data object Offline : DriveOutcome

    /** Damaged, or from a newer version. It is left as it is. */
    data object Unreadable : DriveOutcome
}

/** The backup file: everything there is, with tombstones for what was deleted for good. Gzipped JSON. */
object DriveBackupFile {
    const val NAME = "kashy-backup.json.gz"
    const val MIME_TYPE = "application/gzip"
    private const val APP = "kashy-drive"
    private const val VERSION = 1

    fun encode(items: SyncRequest, now: Long): ByteArray {
        val json = JSONObject(items.toJson()).put("app", APP).put("version", VERSION).put("exportedAt", now)
        return ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(json.toString().toByteArray()) } }.toByteArray()
    }

    /** Throws [SyncFormatException] when this version can't read it. */
    fun decode(bytes: ByteArray): SyncRequest {
        val text = try {
            GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.decodeToString()
        } catch (e: IOException) {
            throw SyncFormatException("The backup is damaged", e)
        }
        try {
            val root = JSONObject(text)
            if (root.optString("app") != APP || root.optInt("version") != VERSION) throw SyncFormatException("Not a backup this version reads")
        } catch (e: JSONException) {
            throw SyncFormatException("The backup is damaged", e)
        }
        return SyncRequest.parse(text)
    }
}

/**
 * Backs up wallets and entries to the app's hidden folder in the signed-in account's Drive, and restores them. A
 * backup first merges in what other devices backed up, by the same rules as syncing with the server, so it never
 * drops their entries. It also keeps a Google Sheet in My Drive up to date, for reading; nothing reads it back.
 */
class DriveBackups(
    context: Context,
    private val database: KashyDatabase,
    private val scope: CoroutineScope,
    /** The signed-in account's email. Nothing about Drive works without one. */
    private val email: () -> String?,
    private val export: suspend () -> Backup,
    private val onWallets: (List<Long>) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val items = SyncedItems(database, prefix = "drive-", clock = clock)

    /** Automatic and manual backups can overlap, and each reads Drive, merges, then writes it. */
    private val working = Mutex()
    private var job: Job? = null

    private val _status = MutableStateFlow(stored())
    val status: StateFlow<DriveStatus> = _status.asStateFlow()

    private fun stored() = DriveStatus(busy = false, lastBackupAt = prefs.getLong(KEY_LAST, 0).takeIf { it > 0 }, paused = prefs.getBoolean(KEY_PAUSED, false))

    /** Runs [work] outside the screen that asked for it, so leaving Settings doesn't cut it short. */
    fun start(work: suspend () -> DriveOutcome, onDone: (DriveOutcome) -> Unit) {
        if (job?.isActive == true) return
        _status.update { it.copy(busy = true) }
        job = scope.launch {
            try {
                onDone(outcomeOf(work))
            } finally {
                _status.value = stored()
            }
        }
    }

    private suspend fun outcomeOf(work: suspend () -> DriveOutcome): DriveOutcome = try {
        work()
    } catch (e: CancellationException) {
        throw e
    } catch (e: DriveException) {
        if (e.status == 401 || e.status == 403) DriveOutcome.NoAccess else DriveOutcome.Offline
    } catch (e: IOException) {
        DriveOutcome.Offline
    } catch (e: SyncFormatException) {
        DriveOutcome.Unreadable
    }

    /** For signing out. What Drive last had is kept, under its account, for when it signs in again. */
    fun stop() {
        job?.cancel()
        prefs.edit().remove(KEY_LAST).remove(KEY_PAUSED).apply()
        _status.value = stored()
    }

    fun pauseAuto() {
        prefs.edit().putBoolean(KEY_PAUSED, true).apply()
        _status.update { it.copy(paused = true) }
    }

    private suspend fun <T> withAccount(block: suspend () -> T): T = working.withLock {
        val owner = email() ?: throw CancellationException("Signed out")
        if (prefs.getString(KEY_OWNER, null) != owner) {
            items.forget()
            prefs.edit().putString(KEY_OWNER, owner).apply()
        }
        withContext(Dispatchers.Default) { block() }.also { if (email() != owner) throw CancellationException("Signed out") }
    }

    suspend fun backUp(drive: DriveClient): DriveOutcome.BackedUp = withAccount {
        val startedAt = clock()
        val remote = drive.read(DriveBackupFile.NAME)?.let(DriveBackupFile::decode)
        val merged = remote?.let { items.apply(it.wallets, it.entries, it.deleted) }
        merged?.let { onWallets(it.walletIds) }

        val now = withOldTombstones(items.everything(), remote)
        val upToDate = remote != null && remote.sameAs(now)
        if (upToDate) drive.deleteOlder(DriveBackupFile.NAME) else drive.replace(DriveBackupFile.NAME, DriveBackupFile.encode(now, startedAt), DriveBackupFile.MIME_TYPE)
        // Tombstones stay on record until a later backup finds them in Drive: another device may be writing it right now.
        items.recordSent(now.copy(deleted = emptyList()))
        prefs.edit().putLong(KEY_LAST, startedAt).remove(KEY_PAUSED).apply()
        _status.update { it.copy(lastBackupAt = startedAt, paused = false) }

        val sheetFailed = try {
            drive.writeSheet(EXPORT_FOLDER, SHEET_NAME, BackupCodec.encode(export(), BackupFormat.CSV, ZoneId.systemDefault()).removePrefix("﻿"), changed = !upToDate)
            false
        } catch (e: IOException) {
            true
        }
        DriveOutcome.BackedUp(upToDate, merged?.added ?: 0, merged?.updated ?: 0, sheetFailed)
    }

    suspend fun restore(drive: DriveClient, mode: RestoreMode): DriveOutcome = withAccount {
        val remote = drive.read(DriveBackupFile.NAME)?.let(DriveBackupFile::decode) ?: return@withAccount DriveOutcome.NoBackup
        val applied = when (mode) {
            RestoreMode.MERGE -> items.apply(remote.wallets, remote.entries, remote.deleted)
            RestoreMode.REPLACE -> items.replaceWith(remote.wallets, remote.entries)
        }
        onWallets(applied.walletIds)
        if (mode == RestoreMode.REPLACE) DriveOutcome.Replaced else DriveOutcome.Restored(applied.added, applied.updated)
    }

    /** What other devices deleted for good stays deleted for those that haven't seen it yet. */
    private fun withOldTombstones(now: SyncRequest, remote: SyncRequest?): SyncRequest {
        val here = now.wallets.mapTo(HashSet()) { SyncKind.WALLET to it.uid } + now.entries.map { SyncKind.ENTRY to it.uid }
        val deleted = (now.deleted + remote?.deleted.orEmpty()).filter { (it.kind to it.uid) !in here }
        return now.copy(deleted = deleted.sortedByDescending { it.deletedAt }.distinctBy { it.kind to it.uid })
    }

    /** An older app's backup doesn't say which entries are from notes. That is only worth a new upload when some are. */
    private fun SyncEntry.withNote() = copy(noteUid = noteUid.orEmpty(), noteTitle = noteTitle.orEmpty())

    private fun SyncRequest.sameAs(other: SyncRequest): Boolean =
        wallets.toSet() == other.wallets.toSet() && deleted.toSet() == other.deleted.toSet() &&
            entries.map { it.withNote() }.toSet() == other.entries.map { it.withNote() }.toSet()

    companion object {
        /** Not in res/xml, so it never moves to another phone: what it remembers is about this one. */
        const val PREFS = "drive"
        const val SHEET_NAME = "Kashy entries"
        private const val KEY_OWNER = "owner"
        private const val KEY_LAST = "last_backup_at"
        private const val KEY_PAUSED = "auto_paused"
    }
}
