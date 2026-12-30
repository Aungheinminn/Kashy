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
        // CSV files and backups from older apps don't say which note an entry came from.
        val notes = if (replace) entriesFromNotes() else emptyMap()
        // Entries go with their wallets through the foreign key.
        if (replace) walletDao.deleteAll()
        val existing = walletDao.getAll()
        val walletIds = backup.wallets.associate { w ->
            val match = existing.firstOrNull { it.name == w.name && it.currency == w.currency }
            w.id to (match?.id ?: walletDao.insert(w.copy(id = 0)))
        }
        val named = backup.wallets.associateBy { it.id }
        val seen = entryDao.getAll().mapTo(HashSet()) { it.content() }
        val fresh = backup.entries
            .mapIndexed { i, e -> i to e.copy(id = 0, walletId = walletIds.getValue(e.walletId)) }
            .filter { (_, e) -> seen.add(e.content()) }
            .map { (i, e) ->
                val mine = if (e.noteUid.isEmpty()) notes[e.key(named.getValue(backup.entries[i].walletId))] else null
                i to if (mine == null) e else e.copy(noteUid = mine.noteUid, noteTitle = mine.noteTitle)
            }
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

    private suspend fun entriesFromNotes(): Map<Triple<String, Currency, Entry>, Entry> {
        val wallets = walletDao.getAll().associateBy { it.id }
        return entryDao.getAll().filter { it.noteUid.isNotEmpty() }.associateBy { it.key(wallets.getValue(it.walletId)) }
    }

    /** What makes two entries the same for an import: everything but which device or note wrote it, and when. */
    private fun Entry.content() = copy(id = 0, uid = "", changedAt = 0, noteUid = "", noteTitle = "")

    /** [content] with its wallet known by what survives replacing it. */
    private fun Entry.key(wallet: Wallet) = Triple(wallet.name, wallet.currency, content().copy(walletId = 0))
}
