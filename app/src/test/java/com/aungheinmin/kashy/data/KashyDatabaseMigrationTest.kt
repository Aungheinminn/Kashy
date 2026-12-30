package com.aungheinmin.kashy.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Builds a database the way version 1 of the app left it, then opens it with the current code. Room checks the
 * migrated tables against the current entities on open, so a migration that drifts from them fails here.
 */
@RunWith(RobolectricTestRunner::class)
// SDK 35+ needs JDK 21 under Robolectric; CI runs JDK 17.
@Config(sdk = [34])
class KashyDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var database: KashyDatabase? = null

    @Before
    fun clean() {
        context.deleteDatabase(NAME)
    }

    @After
    fun close() {
        database?.close()
        context.deleteDatabase(NAME)
    }

    @Test
    fun migratesFromVersion1AndKeepsEntries() {
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(NAME).apply { parentFile?.mkdirs() }, null).use { db ->
            db.execSQL(
                "CREATE TABLE entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, " +
                    "amount INTEGER NOT NULL, note TEXT NOT NULL, timestamp INTEGER NOT NULL)"
            )
            db.execSQL("INSERT INTO entries (type, amount, note, timestamp) VALUES ('IN', 500000, 'Salary', 1000)")
            db.execSQL("INSERT INTO entries (type, amount, note, timestamp) VALUES ('OUT', 25000, 'Lunch', 2000)")
            db.version = 1
        }

        val migrated = KashyDatabase.create(context).also { database = it }
        val (wallets, entries) = runBlocking { migrated.walletDao().getAll() to migrated.entryDao().getAll() }

        assertEquals(
            listOf(Wallet(id = 1, name = "Cash", emoji = "💵", currency = Currency.MMK, uid = DEFAULT_WALLET_UID, changedAt = UNTOUCHED)),
            wallets,
        )
        assertEquals(2, entries.map { it.uid }.filter { it.length == 32 }.distinct().size)
        assertTrue(entries.all { it.changedAt > 0 })
        assertEquals(
            listOf(
                Entry(id = 1, type = EntryType.IN, amount = 500000, note = "Salary", timestamp = 1000, walletId = 1, uid = "", changedAt = 0),
                Entry(id = 2, type = EntryType.OUT, amount = 25000, note = "Lunch", timestamp = 2000, walletId = 1, uid = "", changedAt = 0),
            ),
            entries.map { it.copy(uid = "", changedAt = 0) },
        )
    }

    @Test
    fun migratingFromVersion3DropsEntriesWithoutAWallet() {
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(NAME).apply { parentFile?.mkdirs() }, null).use { db ->
            db.execSQL(
                "CREATE TABLE wallets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "name TEXT NOT NULL, emoji TEXT NOT NULL, currency TEXT NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, " +
                    "amount INTEGER NOT NULL, note TEXT NOT NULL, timestamp INTEGER NOT NULL, walletId INTEGER NOT NULL DEFAULT 1)"
            )
            db.execSQL("CREATE INDEX index_entries_walletId ON entries (walletId)")
            db.execSQL("INSERT INTO wallets (id, name, emoji, currency) VALUES (1, 'Cash', '💵', 'MMK')")
            db.execSQL("INSERT INTO entries (type, amount, note, timestamp, walletId) VALUES ('IN', 100, 'Kept', 1000, 1)")
            db.execSQL("INSERT INTO entries (type, amount, note, timestamp, walletId) VALUES ('OUT', 100, 'Orphan', 2000, 99)")
            db.version = 3
        }

        val migrated = KashyDatabase.create(context).also { database = it }
        val notes = runBlocking { migrated.entryDao().getAll().map { it.note } }
        assertEquals(listOf("Kept"), notes)
    }

    @Test
    fun aRenamedFirstWalletIsNotTheStarterWallet() {
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(NAME).apply { parentFile?.mkdirs() }, null).use { db ->
            db.execSQL(
                "CREATE TABLE wallets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "name TEXT NOT NULL, emoji TEXT NOT NULL, currency TEXT NOT NULL)"
            )
            db.execSQL(
                "CREATE TABLE entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, " +
                    "amount INTEGER NOT NULL, note TEXT NOT NULL, timestamp INTEGER NOT NULL, walletId INTEGER NOT NULL DEFAULT 1)"
            )
            db.execSQL("CREATE INDEX index_entries_walletId ON entries (walletId)")
            db.execSQL("INSERT INTO wallets (id, name, emoji, currency) VALUES (1, 'KBZPay', '💵', 'MMK')")
            db.version = 3
        }

        val wallet = runBlocking { KashyDatabase.create(context).also { database = it }.walletDao().getAll().single() }
        assertNotEquals(DEFAULT_WALLET_UID, wallet.uid)
        assertTrue(wallet.changedAt > UNTOUCHED)
    }

    @Test
    fun entriesFromVersion7AreNotFromANote() {
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(NAME).apply { parentFile?.mkdirs() }, null).use { db ->
            db.execSQL(
                "CREATE TABLE wallets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, emoji TEXT NOT NULL, " +
                    "currency TEXT NOT NULL, uid TEXT NOT NULL DEFAULT '', changedAt INTEGER NOT NULL DEFAULT 0)"
            )
            db.execSQL("CREATE UNIQUE INDEX index_wallets_uid ON wallets (uid)")
            db.execSQL(
                "CREATE TABLE entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, amount INTEGER NOT NULL, " +
                    "note TEXT NOT NULL, timestamp INTEGER NOT NULL, walletId INTEGER NOT NULL DEFAULT 1, deletedAt INTEGER, " +
                    "uid TEXT NOT NULL DEFAULT '', changedAt INTEGER NOT NULL DEFAULT 0, " +
                    "FOREIGN KEY(walletId) REFERENCES wallets(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL("CREATE INDEX index_entries_walletId ON entries (walletId)")
            db.execSQL("CREATE UNIQUE INDEX index_entries_uid ON entries (uid)")
            db.execSQL(
                "CREATE TABLE amount_changes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, entryId INTEGER NOT NULL, " +
                    "amount INTEGER NOT NULL, changedAt INTEGER NOT NULL, " +
                    "FOREIGN KEY(entryId) REFERENCES entries(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            db.execSQL("CREATE INDEX index_amount_changes_entryId ON amount_changes (entryId)")
            db.execSQL("CREATE TABLE synced (kind TEXT NOT NULL, uid TEXT NOT NULL, changedAt INTEGER NOT NULL, PRIMARY KEY(kind, uid))")
            db.execSQL(
                "CREATE TABLE sync_meta (id INTEGER NOT NULL, cursor INTEGER NOT NULL, lastSyncAt INTEGER NOT NULL, " +
                    "settingsAt INTEGER NOT NULL, userId TEXT, PRIMARY KEY(id))"
            )
            db.execSQL("INSERT INTO wallets (id, name, emoji, currency, uid) VALUES (1, 'Cash', '💵', 'MMK', 'default')")
            db.execSQL("INSERT INTO entries (type, amount, note, timestamp, walletId, uid, changedAt) VALUES ('OUT', 100, 'Lunch', 1000, 1, 'e', 5)")
            db.version = 7
        }

        val entry = runBlocking { KashyDatabase.create(context).also { database = it }.entryDao().getAll().single() }
        assertEquals(Entry(id = 1, type = EntryType.OUT, amount = 100, note = "Lunch", timestamp = 1000, walletId = 1, uid = "e", changedAt = 5), entry)
        assertEquals("" to "", entry.noteUid to entry.noteTitle)
    }

    @Test
    fun deletingAWalletDeletesItsEntries() {
        val db = KashyDatabase.create(context).also { database = it }
        runBlocking {
            val savings = db.walletDao().insert(Wallet(name = "Savings", emoji = "🏦", currency = Currency.MMK))
            db.entryDao().insertAll(
                listOf(
                    Entry(type = EntryType.IN, amount = 100, note = "Cash entry", timestamp = 1000, walletId = 1, uid = "", changedAt = 0),
                    Entry(type = EntryType.IN, amount = 100, note = "Savings entry", timestamp = 2000, walletId = savings),
                )
            )
            db.walletDao().delete(savings)
            assertEquals(listOf("Cash entry"), db.entryDao().getAll().map { it.note })
        }
    }

    @Test
    fun freshInstallStartsWithOneWallet() {
        val created = KashyDatabase.create(context).also { database = it }
        val wallets = runBlocking { created.walletDao().getAll() }
        assertEquals(listOf("Cash"), wallets.map { it.name })
    }

    private companion object {
        const val NAME = "kashy.db"
    }
}
