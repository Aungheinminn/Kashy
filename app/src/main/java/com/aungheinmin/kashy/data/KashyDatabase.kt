package com.aungheinmin.kashy.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [Entry::class, Wallet::class, AmountChange::class, SyncedItem::class, SyncMeta::class], version = 8, exportSchema = true)
abstract class KashyDatabase : RoomDatabase() {
    abstract fun entryDao(): EntryDao
    abstract fun walletDao(): WalletDao
    abstract fun syncDao(): SyncDao

    companion object {
        private const val INSERT_DEFAULT_WALLET =
            "INSERT INTO wallets (id, name, emoji, currency, uid, changedAt) " +
                "VALUES (1, 'Cash', '💵', 'MMK', '$DEFAULT_WALLET_UID', $UNTOUCHED)"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS wallets (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "name TEXT NOT NULL, emoji TEXT NOT NULL, currency TEXT NOT NULL)"
                )
                db.execSQL("INSERT INTO wallets (id, name, emoji, currency) VALUES (1, 'Cash', '💵', 'MMK')")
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

        /** Gives every wallet and entry an ID that is the same on every device, and a version to sync by. */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val now = System.currentTimeMillis()
                listOf("wallets", "entries").forEach { table ->
                    db.execSQL("ALTER TABLE $table ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE $table ADD COLUMN changedAt INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("UPDATE $table SET uid = lower(hex(randomblob(16))), changedAt = $now")
                    db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_${table}_uid ON $table (uid)")
                }
                // Only while it is still what a new install has: a renamed one is a different wallet from another
                // device's Cash, and must not be merged with it.
                db.execSQL(
                    "UPDATE wallets SET uid = '$DEFAULT_WALLET_UID', changedAt = $UNTOUCHED " +
                        "WHERE id = 1 AND name = 'Cash' AND emoji = '💵' AND currency = 'MMK'"
                )
                db.execSQL("CREATE TABLE IF NOT EXISTS synced (kind TEXT NOT NULL, uid TEXT NOT NULL, changedAt INTEGER NOT NULL, PRIMARY KEY(kind, uid))")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS sync_meta (id INTEGER NOT NULL, cursor INTEGER NOT NULL, lastSyncAt INTEGER NOT NULL, " +
                        "settingsAt INTEGER NOT NULL, userId TEXT, PRIMARY KEY(id))"
                )
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN noteUid TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE entries ADD COLUMN noteTitle TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_entries_noteUid ON entries (noteUid)")
            }
        }

        private val seedOnCreate = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(INSERT_DEFAULT_WALLET)
            }
        }

        fun create(context: Context, name: String = "kashy.db"): KashyDatabase =
            Room.databaseBuilder(context, KashyDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                .addCallback(seedOnCreate)
                .build()
    }
}
