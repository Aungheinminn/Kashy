package com.aungheinmin.kashy.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// SDK 35+ needs JDK 21 under Robolectric; CI runs JDK 17.
@Config(sdk = [34])
class BackupRepositoryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: KashyDatabase
    private lateinit var settings: Settings
    private lateinit var backups: BackupRepository

    @Before
    fun open() {
        context.deleteDatabase(NAME)
        database = KashyDatabase.create(context)
        settings = Settings(context)
        backups = BackupRepository(database, settings)
    }

    @After
    fun close() {
        database.close()
        context.deleteDatabase(NAME)
    }

    private val lunch = Entry(type = EntryType.OUT, amount = 500_000, note = "Lunch", timestamp = 1_000, walletId = 1)

    @Test
    fun addingMergesMatchingWalletsAndSkipsDuplicates() = runBlocking {
        database.entryDao().insertAll(listOf(lunch))
        val incoming = Backup(
            wallets = listOf(
                Wallet(id = 10, name = "Cash", emoji = "💵", currency = Currency.MMK),
                Wallet(id = 11, name = "Dollars", emoji = "💲", currency = Currency.USD),
            ),
            entries = listOf(
                lunch.copy(walletId = 10),
                Entry(type = EntryType.IN, amount = 100_000, note = "Salary", timestamp = 2_000, walletId = 10),
                Entry(type = EntryType.IN, amount = 5_000, note = "Gift", timestamp = 3_000, walletId = 11),
            ),
        )

        val added = backups.import(incoming, replace = false)

        assertEquals(2, added)
        val wallets = database.walletDao().getAll()
        assertEquals(listOf("Cash", "Dollars"), wallets.map { it.name })
        val walletName = wallets.associate { it.id to it.name }
        assertEquals(
            listOf("Lunch" to "Cash", "Salary" to "Cash", "Gift" to "Dollars"),
            database.entryDao().getAll().map { it.note to walletName.getValue(it.walletId) },
        )
    }

    @Test
    fun importingTheSameBackupTwiceAddsNothing() = runBlocking {
        val incoming = Backup(
            wallets = listOf(Wallet(id = 3, name = "Bank", emoji = "🏦", currency = Currency.MMK)),
            entries = listOf(lunch.copy(walletId = 3)),
        )
        assertEquals(1, backups.import(incoming, replace = false))
        assertEquals(0, backups.import(incoming, replace = false))
    }

    @Test
    fun replacingDropsEverythingAndSelectsAnImportedWallet() = runBlocking {
        database.entryDao().insertAll(listOf(lunch))
        val incoming = Backup(
            wallets = listOf(Wallet(id = 5, name = "Yen", emoji = "💴", currency = Currency.JPY)),
            entries = listOf(Entry(type = EntryType.IN, amount = 1_000_00, note = "Pay", timestamp = 4_000, walletId = 5)),
        )

        assertEquals(1, backups.import(incoming, replace = true))

        val wallets = database.walletDao().getAll()
        assertEquals(listOf("Yen"), wallets.map { it.name })
        assertEquals(listOf("Pay"), database.entryDao().getAll().map { it.note })
        assertEquals(wallets.single().id, settings.walletId.value)
    }

    @Test
    fun exportReadsBackWhatWasSaved() = runBlocking {
        database.entryDao().insertAll(listOf(lunch))
        val backup = backups.export()
        assertEquals(listOf("Cash"), backup.wallets.map { it.name })
        assertEquals(listOf("Lunch"), backup.entries.map { it.note })
    }

    @Test
    fun amountHistoryTravelsWithTheEntry() = runBlocking {
        val id = database.entryDao().insertAll(listOf(lunch)).single()
        database.entryDao().insertAmountChange(AmountChange(entryId = id, amount = 400_000, changedAt = 5_000))
        val backup = backups.export()
        assertEquals(mapOf(0 to listOf(400_000L to 5_000L)), backup.amountHistory.mapValues { (_, c) -> c.map { it.amount to it.changedAt } })

        backups.import(backup, replace = true)
        val restored = database.entryDao().getAll().single()
        assertEquals(
            listOf(400_000L to 5_000L),
            database.entryDao().observeAmountChanges(restored.id).first().map { it.amount to it.changedAt },
        )
    }

    @Test
    fun aBackupWithoutNotesKeepsTheOnesHere() = runBlocking {
        val fromNote = lunch.copy(noteUid = "n", noteTitle = "Bagan trip")
        database.entryDao().insertAll(listOf(fromNote))
        suspend fun note() = database.entryDao().getAll().single().let { it.noteUid to it.noteTitle }
        val old = Backup(listOf(Wallet(id = 9, name = "Cash", emoji = "💵", currency = Currency.MMK)), listOf(lunch.copy(walletId = 9)))

        assertEquals(0, backups.import(old, replace = false))
        assertEquals("n" to "Bagan trip", note())
        assertEquals(1, backups.import(old, replace = true))
        assertEquals("n" to "Bagan trip", note())

        val locked = old.copy(entries = listOf(fromNote.copy(walletId = 9, noteTitle = "")))
        assertEquals(1, backups.import(locked, replace = true))
        assertEquals("n" to "", note())
    }

    private companion object {
        const val NAME = "kashy.db"
    }
}
