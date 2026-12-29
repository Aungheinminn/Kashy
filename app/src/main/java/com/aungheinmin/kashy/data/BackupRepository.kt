package com.aungheinmin.kashy.data

import androidx.room.withTransaction

class BackupRepository(private val database: KashyDatabase, private val settings: Settings) {
    private val entryDao = database.entryDao()
    private val walletDao = database.walletDao()

    suspend fun export(): Backup = database.withTransaction {
        val entries = entryDao.getAll()
        val index = entries.withIndex().associate { (i, e) -> e.id to i }
        val history = entryDao.getAllAmountChanges().groupBy { it.entryId }
            .mapNotNull { (id, changes) -> index[id]?.let { it to changes } }
            .toMap()
        Backup(walletDao.getAll(), entries, history)
    }

    /**
     * Adds [backup] to the current data, or replaces it when [replace] is set. Wallets with the same name and
     * currency are merged, and entries identical to one already saved are skipped, along with their amount history.
     * Returns how many entries were added.
     */
    suspend fun import(backup: Backup, replace: Boolean): Int = database.withTransaction {
        // Entries go with their wallets through the foreign key.
        if (replace) walletDao.deleteAll()
        val existing = walletDao.getAll()
        val walletIds = backup.wallets.associate { w ->
            val match = existing.firstOrNull { it.name == w.name && it.currency == w.currency }
            w.id to (match?.id ?: walletDao.insert(w.copy(id = 0)))
        }
        val seen = entryDao.getAll().mapTo(HashSet()) { it.content() }
        val fresh = backup.entries
            .mapIndexed { i, e -> i to e.copy(id = 0, walletId = walletIds.getValue(e.walletId)) }
            .filter { (_, e) -> seen.add(e.content()) }
        val newIds = entryDao.insertAll(fresh.map { it.second })
        val history = fresh.zip(newIds).flatMap { (indexed, id) ->
            backup.amountHistory[indexed.first].orEmpty().map { it.copy(id = 0, entryId = id) }
        }
        if (history.isNotEmpty()) entryDao.insertAmountChanges(history)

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

    /** What makes two entries the same for an import: everything but which device wrote it, and when. */
    private fun Entry.content() = copy(id = 0, uid = "", changedAt = 0)
}
