package com.aungheinmin.kashy.data

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class KashyDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var database: KashyDatabase? = null

    @After
    fun close() {
        database?.close()
        context.deleteDatabase("kashy.db")
    }

    /** Builds kashy.db the way 0.2.0 left it, then opens it with the current app, which runs every migration. */
    private fun upgrade(createV2: SQLiteDatabase.() -> Unit): KashyDatabase {
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("kashy.db").apply { parentFile?.mkdirs() }, null).use { db ->
            db.createV2()
            db.execSQL("INSERT INTO wallets (id, name, emoji, currency) VALUES (2, 'Bank', '🏦', 'USD')")
            db.execSQL(
                "INSERT INTO entries (type, amount, note, timestamp, walletId, category) VALUES " +
                    "('OUT', 1200000, 'ထမင်း', 1764000000000, 1, 'FOOD'), " +
                    "('IN', 50000000, 'လစာ', 1764000100000, 1, 'SALARY'), " +
                    "('OUT', 300, '', 1764000200000, 2, NULL), " +
                    "('OUT', 999, 'taxi', 1764000300000, 2, 'TRANSPORT')"
            )
            db.version = 2
        }
        return KashyDatabase.create(context).also { database = it }
    }

    private fun SQLiteDatabase.createWallets() {
        execSQL("CREATE TABLE wallets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, emoji TEXT NOT NULL, currency TEXT NOT NULL)")
        execSQL("INSERT INTO wallets (id, name, emoji, currency) VALUES (1, 'Cash', '💵', 'MMK')")
    }

    private val expected = listOf(
        Entry(id = 1, type = EntryType.OUT, amount = 1200000, note = "ထမင်း", timestamp = 1764000000000, walletId = 1),
        Entry(id = 2, type = EntryType.IN, amount = 50000000, note = "လစာ", timestamp = 1764000100000, walletId = 1),
        Entry(id = 3, type = EntryType.OUT, amount = 300, note = "", timestamp = 1764000200000, walletId = 2),
        Entry(id = 4, type = EntryType.OUT, amount = 999, note = "taxi", timestamp = 1764000300000, walletId = 2),
    )

    private fun KashyDatabase.assertMigrated() = runBlocking {
        assertEquals(expected, entryDao().getAll())
        assertEquals(listOf("Cash", "Bank"), walletDao().getAll().map { it.name })
        val columns = openHelper.readableDatabase.query("PRAGMA table_info(entries)").use { c ->
            generateSequence { if (c.moveToNext()) c.getString(c.getColumnIndexOrThrow("name")) else null }.toList()
        }
        assertFalse("category" in columns)

        entryDao().upsert(Entry(type = EntryType.OUT, amount = 100, note = "after update", timestamp = 1764000400000, walletId = 1))
        assertEquals(5, entryDao().getAll().size)
    }

    @Test
    fun entriesWithCategoriesSurviveUpgradeFromFreshV2Install() {
        upgrade {
            createWallets()
            execSQL(
                "CREATE TABLE entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, amount INTEGER NOT NULL, " +
                    "note TEXT NOT NULL, timestamp INTEGER NOT NULL, walletId INTEGER NOT NULL DEFAULT 1, category TEXT)"
            )
            execSQL("CREATE INDEX index_entries_walletId ON entries (walletId)")
        }.assertMigrated()
    }

    @Test
    fun entriesWithCategoriesSurviveUpgradeFromV1ThenV2() {
        upgrade {
            execSQL(
                "CREATE TABLE entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, amount INTEGER NOT NULL, " +
                    "note TEXT NOT NULL, timestamp INTEGER NOT NULL)"
            )
            createWallets()
            execSQL("ALTER TABLE entries ADD COLUMN walletId INTEGER NOT NULL DEFAULT 1")
            execSQL("ALTER TABLE entries ADD COLUMN category TEXT")
            execSQL("CREATE INDEX index_entries_walletId ON entries (walletId)")
        }.assertMigrated()
    }
}
