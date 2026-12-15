package com.aungheinmin.kashy.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [Entry::class, Wallet::class, AmountChange::class], version = 6, exportSchema = true)
abstract class KashyDatabase : RoomDatabase() {
    abstract fun entryDao(): EntryDao
    abstract fun walletDao(): WalletDao

    companion object {
        private const val INSERT_DEFAULT_WALLET =
            "INSERT INTO wallets (id, name, emoji, currency) VALUES (1, 'Cash', '💵', 'MMK')"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS wallets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "name TEXT NOT NULL, emoji TEXT NOT NULL, currency TEXT NOT NULL)"
                )
                db.execSQL(INSERT_DEFAULT_WALLET)
                db.execSQL("ALTER TABLE entries ADD COLUMN walletId INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE entries ADD COLUMN category TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_entries_walletId ON entries (walletId)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // SQLite before 3.35 (Android < 14) has no DROP COLUMN, so rebuild the table.
                db.execSQL(
                    "CREATE TABLE entries_new (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, " +
                        "amount INTEGER NOT NULL, note TEXT NOT NULL, timestamp INTEGER NOT NULL, " +
                        "walletId INTEGER NOT NULL DEFAULT 1)"
                )
                db.execSQL(
                    "INSERT INTO entries_new (id, type, amount, note, timestamp, walletId) " +
                        "SELECT id, type, amount, note, timestamp, walletId FROM entries"
                )
                db.execSQL("DROP TABLE entries")
                db.execSQL("ALTER TABLE entries_new RENAME TO entries")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_entries_walletId ON entries (walletId)")
            }
        }

        /** Ties entries to their wallet so deleting a wallet deletes its entries in the database itself. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE entries_new (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, type TEXT NOT NULL, " +
                        "amount INTEGER NOT NULL, note TEXT NOT NULL, timestamp INTEGER NOT NULL, " +
                        "walletId INTEGER NOT NULL DEFAULT 1, " +
                        "FOREIGN KEY(walletId) REFERENCES wallets(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                // Entries whose wallet is gone are never shown anywhere, and would fail the new constraint.
                db.execSQL(
                    "INSERT INTO entries_new (id, type, amount, note, timestamp, walletId) " +
                        "SELECT id, type, amount, note, timestamp, walletId FROM entries WHERE walletId IN (SELECT id FROM wallets)"
                )
                db.execSQL("DROP TABLE entries")
                db.execSQL("ALTER TABLE entries_new RENAME TO entries")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_entries_walletId ON entries (walletId)")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS amount_changes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "entryId INTEGER NOT NULL, amount INTEGER NOT NULL, changedAt INTEGER NOT NULL, " +
                        "FOREIGN KEY(entryId) REFERENCES entries(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_amount_changes_entryId ON amount_changes (entryId)")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN deletedAt INTEGER")
            }
        }

        private val seedOnCreate = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(INSERT_DEFAULT_WALLET)
            }
        }

        fun create(context: Context): KashyDatabase =
            Room.databaseBuilder(context, KashyDatabase::class.java, "kashy.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                .addCallback(seedOnCreate)
                .build()
    }
}
