package com.aungheinmin.kashy.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
// SDK 35+ needs JDK 21 under Robolectric; CI runs JDK 17.
@Config(sdk = [34])
class DriveBackupsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val phones = mutableListOf<Phone>()
    private var now = 1_000_000L

    private class FakeDrive : DriveClient {
        var file: ByteArray? = null
        var sheet: String? = null
        var uploads = 0
        var sheetFails = false
        var beforeUpload: suspend () -> Unit = {}

        override suspend fun read(name: String) = file
        override suspend fun replace(name: String, bytes: ByteArray, mimeType: String) {
            beforeUpload()
            file = bytes
            uploads++
        }
        override suspend fun deleteOlder(name: String) = Unit
        override suspend fun writeSheet(folder: String, name: String, csv: String, changed: Boolean) {
            if (sheetFails) throw IOException("offline")
            if (changed || sheet == null) sheet = csv
        }
    }

    private inner class Phone(val name: String) {
        val db = KashyDatabase.create(context, name)
        var email: String? = "me@example.com"
        // Each phone has preferences of its own.
        private val own = object : android.content.ContextWrapper(context) {
            override fun getSharedPreferences(prefs: String, mode: Int) = super.getSharedPreferences("$prefs-$name", mode)
        }
        val backups = DriveBackups(own, db, CoroutineScope(Dispatchers.Unconfined), { email }, BackupRepository(db, Settings(own))::export, clock = { ++now })

        init {
            phones += this
        }

        suspend fun add(note: String) {
            val wallet = db.walletDao().getAll().first().id
            db.entryDao().insertAll(listOf(Entry(type = EntryType.OUT, amount = 100, note = note, timestamp = 1, walletId = wallet, changedAt = ++now)))
        }
        suspend fun entry(note: String) = db.syncDao().allEntries().single { it.note == note }
        suspend fun erase(note: String) {
            db.entryDao().markDeleted(listOf(entry(note).id), ++now)
            db.entryDao().emptyDeleted()
        }
        suspend fun notes() = db.entryDao().getAll().map { it.note }.sorted()
    }

    @After
    fun close() = phones.forEach {
        it.db.close()
        context.deleteDatabase(it.name)
    }

    @Test
    fun eachPhonesBackupKeepsTheOthersEntries() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        val b = Phone("b")
        a.add("Tea")
        a.backups.backUp(drive)
        b.add("Rice")
        val second = b.backups.backUp(drive)
        assertEquals(1, second.added)
        a.backups.backUp(drive)
        assertEquals(listOf("Rice", "Tea"), a.notes())
        assertEquals(listOf("Rice", "Tea"), b.notes())
        assertTrue(drive.sheet!!.contains("Rice"))
    }

    @Test
    fun nothingIsUploadedWhenNothingChanged() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        a.add("Tea")
        assertFalse(a.backups.backUp(drive).upToDate)
        assertTrue(a.backups.backUp(drive).upToDate)
        assertEquals(1, drive.uploads)
        assertTrue(a.backups.status.value.lastBackupAt!! > 0)
    }

    @Test
    fun anOlderAppsBackupKeepsTheNotesHere() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        a.add("Food")
        a.db.entryDao().upsert(a.entry("Food").copy(noteUid = "n", noteTitle = "Bagan trip", changedAt = ++now))
        a.backups.backUp(drive)
        val saved = DriveBackupFile.decode(drive.file!!)
        assertEquals("Bagan trip", saved.entries.single().noteTitle)

        drive.file = DriveBackupFile.encode(saved.copy(entries = saved.entries.map { it.copy(noteUid = null, noteTitle = null) }), now)
        a.backups.restore(drive, RestoreMode.REPLACE)
        assertEquals("n" to "Bagan trip", a.entry("Food").let { it.noteUid to it.noteTitle })
    }

    @Test
    fun anOlderBackupIsNotUploadedAgainWithoutANoteToAdd() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        a.add("Food")
        a.backups.backUp(drive)
        val saved = DriveBackupFile.decode(drive.file!!)
        drive.file = DriveBackupFile.encode(saved.copy(entries = saved.entries.map { it.copy(noteUid = null, noteTitle = null) }), now)
        assertTrue(a.backups.backUp(drive).upToDate)
    }

    @Test
    fun whatWasDeletedForGoodStaysDeleted() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        val b = Phone("b")
        a.add("Tea")
        a.add("Rice")
        a.backups.backUp(drive)
        b.backups.backUp(drive)
        a.erase("Tea")
        a.backups.backUp(drive)
        assertEquals(listOf("Rice"), a.notes())
        b.backups.backUp(drive)
        assertEquals(listOf("Rice"), b.notes())
        assertEquals(DriveOutcome.Restored(0, 0), a.backups.restore(drive, RestoreMode.MERGE))
        assertEquals(listOf("Rice"), a.notes())
    }

    @Test
    fun aDeletionSurvivesAnotherPhonesOverlappingBackup() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        val b = Phone("b")
        a.add("Tea")
        a.backups.backUp(drive)
        b.backups.backUp(drive)
        a.erase("Tea")
        b.add("Rice")
        // a's whole backup happens between b reading Drive and b writing it.
        drive.beforeUpload = {
            drive.beforeUpload = {}
            a.backups.backUp(drive)
        }
        b.backups.backUp(drive)
        a.backups.backUp(drive)
        b.backups.backUp(drive)
        assertEquals(listOf("Rice"), a.notes())
        assertEquals(listOf("Rice"), b.notes())
    }

    @Test
    fun replacingMatchesTheBackupAndCountsAsAChange() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        a.add("Tea")
        a.backups.backUp(drive)
        val before = a.entry("Tea").changedAt
        a.add("Later")
        assertEquals(DriveOutcome.Replaced, a.backups.restore(drive, RestoreMode.REPLACE))
        assertEquals(listOf("Tea"), a.notes())
        assertTrue(a.entry("Tea").changedAt > before)
        assertEquals(1, a.db.walletDao().getAll().size)
        a.backups.backUp(drive)
        assertEquals(listOf("Tea"), a.notes())
    }

    @Test
    fun aNewPhoneRestoresRecentlyDeletedToo() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        a.add("Tea")
        a.add("Rice")
        a.db.entryDao().markDeleted(listOf(a.entry("Tea").id), ++now)
        a.backups.backUp(drive)
        val b = Phone("b")
        assertEquals(DriveOutcome.Restored(2, 0), b.backups.restore(drive, RestoreMode.MERGE))
        assertEquals(listOf("Rice"), b.notes())
        assertEquals(listOf("Tea"), b.db.entryDao().observeDeleted().first().map { it.note })
        assertEquals(1, b.db.walletDao().getAll().size)
    }

    @Test
    fun driveAndServerRememberSeparately() = runBlocking {
        val drive = FakeDrive()
        val server = FakeSyncServer()
        val a = Phone("a")
        val settings = object : SyncedSettings {
            override val syncedChangedAt = kotlinx.coroutines.flow.flowOf(0L)
            override fun syncedVersion() = 0L
            override fun syncedValues() = emptyMap<String, Any>()
            override fun applySynced(values: Map<String, Any>, changedAt: Long) = Unit
        }
        val sync = ServerSync(a.db, server, settings, clock = { ++now })
        a.add("Tea")
        a.backups.backUp(drive)
        assertTrue(sync.info().first().hasChanges)
        sync.sync("token", "me")
        assertFalse(sync.info().first().hasChanges)
        sync.claim("someone else")
        assertTrue(a.backups.backUp(drive).upToDate)
    }

    @Test
    fun aDamagedBackupIsLeftAlone() = runBlocking {
        val drive = FakeDrive().apply { file = "not a backup".toByteArray() }
        val a = Phone("a")
        assertTrue(runCatching { a.backups.backUp(drive) }.exceptionOrNull() is SyncFormatException)
        assertEquals(0, drive.uploads)
        drive.file = null
        assertEquals(DriveOutcome.NoBackup, a.backups.restore(drive, RestoreMode.MERGE))
    }

    @Test
    fun theSheetFailingDoesNotFailTheBackup() = runBlocking {
        val drive = FakeDrive().apply { sheetFails = true }
        val a = Phone("a")
        assertTrue(a.backups.backUp(drive).sheetFailed)
        assertEquals(1, drive.uploads)
    }

    @Test
    fun signedOutDoesNothing() = runBlocking {
        val drive = FakeDrive()
        val a = Phone("a")
        a.backups.pauseAuto()
        a.email = null
        assertTrue(runCatching { a.backups.backUp(drive) }.exceptionOrNull() is CancellationException)
        assertEquals(0, drive.uploads)
        a.backups.stop()
        assertEquals(DriveStatus(busy = false, lastBackupAt = null, paused = false), a.backups.status.value)
        assertNull(drive.file)
    }
}
