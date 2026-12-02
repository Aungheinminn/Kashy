package com.aungheinmin.kashy.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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

        assertEquals(listOf(Wallet(id = 1, name = "Cash", emoji = "💵", currency = Currency.MMK)), wallets)
        assertEquals(
            listOf(
                Entry(id = 1, type = EntryType.IN, amount = 500000, note = "Salary", timestamp = 1000, walletId = 1),
                Entry(id = 2, type = EntryType.OUT, amount = 25000, note = "Lunch", timestamp = 2000, walletId = 1),
            ),
            entries,
        )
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
