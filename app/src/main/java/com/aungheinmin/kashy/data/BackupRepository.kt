package com.aungheinmin.kashy.data

import androidx.room.withTransaction

class BackupRepository(private val database: KashyDatabase, private val settings: Settings) {
    private val entryDao = database.entryDao()
    private val walletDao = database.walletDao()

    suspend fun export(): Backup = database.withTransaction { Backup(walletDao.getAll(), entryDao.getAll()) }

    /**
     * Adds [backup] to the current data, or replaces it when [replace] is set. Wallets with the same name and
     * currency are merged, and entries identical to one already saved are skipped. Returns how many entries were added.
     */
    suspend fun import(backup: Backup, replace: Boolean): Int = database.withTransaction {
        // Entries go with their wallets through the foreign key.
        if (replace) walletDao.deleteAll()
        val existing = walletDao.getAll()
        val walletIds = backup.wallets.associate { w ->
            val match = existing.firstOrNull { it.name == w.name && it.currency == w.currency }
            w.id to (match?.id ?: walletDao.insert(w.copy(id = 0)))
        }
        val seen = entryDao.getAll().mapTo(HashSet()) { it.copy(id = 0) }
        val fresh = backup.entries
            .map { it.copy(id = 0, walletId = walletIds.getValue(it.walletId)) }
            .filter { seen.add(it) }
        entryDao.insertAll(fresh)

        var wallets = walletDao.getAll()
        if (wallets.isEmpty()) {
            walletDao.insert(Wallet(name = "Cash", emoji = "💵", currency = Currency.MMK))
            wallets = walletDao.getAll()
        }
        if (replace || wallets.none { it.id == settings.walletId.value }) {
            settings.setWalletId(walletIds.values.firstOrNull() ?: wallets.first().id)
        }
        fresh.size
    }
}
