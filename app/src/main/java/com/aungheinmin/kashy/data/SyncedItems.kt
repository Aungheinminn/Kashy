package com.aungheinmin.kashy.data

import androidx.room.withTransaction

/** [walletIds] are the wallets there are after. The counts are entries, not wallets. */
data class Applied(val walletIds: List<Long>, val added: Int, val updated: Int)

/**
 * The rules for keeping wallets and entries the same in two places: this phone, and the server or the backup in
 * Google Drive. What the other side last had is remembered under kinds starting with [prefix], so an item missing
 * here can be told from one that is new there. The latest change to an item wins.
 */
class SyncedItems(
    private val database: KashyDatabase,
    prefix: String = "",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val dao = database.syncDao()
    private val walletDao = database.walletDao()
    private val entryDao = database.entryDao()
    private val walletKind = prefix + SyncKind.WALLET
    private val entryKind = prefix + SyncKind.ENTRY

    /** Starts over, as if the other side had nothing yet. */
    suspend fun forget() {
        dao.dropSyncedKind(walletKind)
        dao.dropSyncedKind(entryKind)
    }

    suspend fun recordSent(sent: SyncRequest) = database.withTransaction {
        dao.putSynced(
            sent.wallets.map { SyncedItem(walletKind, it.uid, it.changedAt) } +
                sent.entries.map { SyncedItem(entryKind, it.uid, it.changedAt) },
        )
        sent.deleted.forEach { dao.dropSynced(if (it.kind == SyncKind.WALLET) walletKind else entryKind, it.uid) }
    }

    private suspend fun synced(kind: String): Map<String, Long> =
        dao.synced().filter { it.kind == kind }.associate { it.uid to it.changedAt }

    /** Everything that differs from what the other side last had. */
    suspend fun changes(): SyncRequest = collect { sent, uid, changedAt -> sent[uid] != changedAt }

    /** Everything there is, with a tombstone for each item deleted for good that the other side still has. */
    suspend fun everything(): SyncRequest = collect { _, _, _ -> true }

    private suspend fun collect(wanted: (sent: Map<String, Long>, uid: String, changedAt: Long) -> Boolean): SyncRequest = database.withTransaction {
        val sentWallets = synced(walletKind)
        val sentEntries = synced(entryKind)
        val wallets = walletDao.getAll()
        val entries = dao.allEntries()
        val walletUids = wallets.associate { it.id to it.uid }
        val changed = entries.filter { wanted(sentEntries, it.uid, it.changedAt) }
        val history = if (changed.isEmpty()) emptyMap() else entryDao.getAllAmountChanges().groupBy { it.entryId }
        // Only the version it had goes, so a later edit from another device wins.
        fun gone(kind: String, sent: Map<String, Long>, here: Set<String>) =
            sent.filterKeys { it !in here }.map { (uid, at) -> SyncDeleted(kind, uid, at) }
        SyncRequest(
            since = 0,
            wallets = wallets.filter { wanted(sentWallets, it.uid, it.changedAt) }
                .map { SyncWallet(it.uid, it.name.withoutNul(), it.emoji.withoutNul(), it.currency, it.changedAt) },
            entries = changed.map { e ->
                SyncEntry(
                    uid = e.uid,
                    walletUid = walletUids.getValue(e.walletId),
                    type = e.type,
                    amount = e.amount,
                    note = e.note.withoutNul(),
                    timestamp = e.timestamp.coerceIn(MIN_TIME, MAX_TIME),
                    amountHistory = history[e.id].orEmpty().map { SyncAmount(it.amount, it.changedAt.coerceIn(0, MAX_TIME)) },
                    changedAt = e.changedAt,
                    deletedAt = e.deletedAt,
                    noteUid = e.noteUid.cutTo(MAX_NOTE_UID),
                    noteTitle = e.noteTitle.cutTo(MAX_NOTE_TITLE),
                )
            },
            deleted = gone(SyncKind.WALLET, sentWallets, wallets.mapTo(HashSet()) { it.uid }) +
                gone(SyncKind.ENTRY, sentEntries, entries.mapTo(HashSet()) { it.uid }),
        )
    }

    /**
     * Merges what the other side has. Items deleted for good here are left out unless another device changed them
     * since. [sentEntries] are the uids sent just before this.
     */
    suspend fun apply(wallets: List<SyncWallet>, entries: List<SyncEntry>, deleted: List<SyncDeleted>, sentEntries: Set<String> = emptySet()): Applied =
        database.withTransaction {
            applyWallets(wallets)
            val (added, updated) = applyEntries(entries)
            if (deleted.isNotEmpty()) applyDeleted(deleted, sentEntries)
            Applied(keepAWallet(), added, updated)
        }

    /** There is always a wallet to add entries to. Returns the ids of those there are. */
    private suspend fun keepAWallet(): List<Long> {
        if (walletDao.getAll().isEmpty()) walletDao.insert(Wallet(name = "Cash", emoji = "💵", currency = Currency.MMK))
        return walletDao.getAll().map { it.id }
    }

    /**
     * Makes this phone hold exactly [wallets] and [entries]. They count as changed now, so they also replace what
     * other devices have once they sync.
     */
    suspend fun replaceWith(wallets: List<SyncWallet>, entries: List<SyncEntry>): Applied = database.withTransaction {
        val now = clock()
        val mine = dao.allEntries().associateBy { it.uid }
        val had = walletDao.getAll().associate { it.uid to it.changedAt } + mine.mapValues { it.value.changedAt }
        fun version(uid: String, stored: Long) = maxOf(now, stored + 1, (had[uid] ?: 0) + 1)
        walletDao.deleteAll()
        forget()
        applyWallets(wallets.map { it.copy(changedAt = version(it.uid, it.changedAt)) })
        val (added) = applyEntries(
            entries.map {
                it.copy(
                    changedAt = version(it.uid, it.changedAt),
                    noteUid = it.noteUid ?: mine[it.uid]?.noteUid,
                    noteTitle = it.noteTitle ?: mine[it.uid]?.noteTitle,
                )
            },
        )
        // What the other side has are the versions from before.
        dao.putSynced(wallets.map { SyncedItem(walletKind, it.uid, it.changedAt) } + entries.map { SyncedItem(entryKind, it.uid, it.changedAt) })
        Applied(keepAWallet(), added, 0)
    }

    private suspend fun applyWallets(remote: List<SyncWallet>) {
        if (remote.isEmpty()) return
        val synced = synced(walletKind)
        val here = walletDao.getAll().associateBy { it.uid }
        val taken = remote.filter { w ->
            val mine = here[w.uid]
            when {
                mine == null && synced[w.uid] == w.changedAt -> return@filter false
                mine == null -> walletDao.insert(Wallet(name = w.name, emoji = w.emoji, currency = w.currency, uid = w.uid, changedAt = w.changedAt))
                w.changedAt > mine.changedAt ->
                    dao.updateWallet(mine.copy(name = w.name, emoji = w.emoji, currency = w.currency, changedAt = w.changedAt))
            }
            true
        }
        dao.putSynced(taken.map { SyncedItem(walletKind, it.uid, it.changedAt) })

        // The empty wallet a new install starts with would only clutter an account that has its own.
        val starter = here[DEFAULT_WALLET_UID] ?: return
        if (taken.isNotEmpty() && starter.changedAt == UNTOUCHED && starter.uid !in synced && taken.none { it.uid == starter.uid } &&
            dao.allEntries().none { it.walletId == starter.id }
        ) walletDao.delete(starter.id)
    }

    /** Returns how many were new here, and how many replaced an older version. */
    private suspend fun applyEntries(remote: List<SyncEntry>): Pair<Int, Int> {
        if (remote.isEmpty()) return 0 to 0
        var added = 0
        var updated = 0
        val synced = synced(entryKind)
        val here = dao.allEntries().associateBy { it.uid }
        val walletIds = walletDao.getAll().associate { it.uid to it.id }
        val taken = remote.filter { e ->
            // Its wallet was deleted here, which removes it from the server too once that is sent.
            val walletId = walletIds[e.walletUid] ?: return@filter false
            val mine = here[e.uid]
            if (mine == null && synced[e.uid] == e.changedAt) return@filter false
            if (mine != null && e.changedAt <= mine.changedAt) return@filter true
            val entry = Entry(
                id = mine?.id ?: 0,
                type = e.type,
                amount = e.amount,
                note = e.note,
                timestamp = e.timestamp,
                walletId = walletId,
                deletedAt = e.deletedAt,
                uid = e.uid,
                changedAt = e.changedAt,
                noteUid = e.noteUid ?: mine?.noteUid.orEmpty(),
                noteTitle = e.noteTitle ?: mine?.noteTitle.orEmpty(),
            )
            val id = if (mine == null) {
                added++
                entryDao.insertAll(listOf(entry)).single()
            } else {
                updated++
                dao.updateEntry(entry)
                dao.clearAmountChanges(mine.id)
                mine.id
            }
            entryDao.insertAmountChanges(e.amountHistory.map { AmountChange(entryId = id, amount = it.amount, changedAt = it.changedAt) })
            true
        }
        dao.putSynced(taken.map { SyncedItem(entryKind, it.uid, it.changedAt) })
        return added to updated
    }

    private suspend fun applyDeleted(deleted: List<SyncDeleted>, sentEntries: Set<String>) {
        val entries = dao.allEntries().associateBy { it.uid }
        val (gone, others) = deleted.partition { it.kind == SyncKind.ENTRY }
        gone.forEach { d ->
            entries[d.uid]?.let { if (it.changedAt <= d.deletedAt) dao.deleteEntry(it.id) }
            dao.dropSynced(entryKind, d.uid)
        }

        val wallets = walletDao.getAll().associateBy { it.uid }
        val synced = synced(entryKind)
        val left = dao.allEntries()
        others.filter { it.kind == SyncKind.WALLET }.forEach { d ->
            val wallet = wallets[d.uid]
            if (wallet != null && wallet.changedAt <= d.deletedAt) {
                // Whoever deleted the wallet never saw these, so they and their wallet stay, everywhere.
                val unseen = left.any { it.walletId == wallet.id && it.deletedAt == null && (synced[it.uid] != it.changedAt || it.uid in sentEntries) }
                if (unseen) dao.updateWallet(wallet.copy(changedAt = maxOf(clock(), d.deletedAt + 1))) else walletDao.delete(wallet.id)
            }
            dao.dropSynced(walletKind, d.uid)
        }
    }

    private companion object {
        /** The years 1 to 9999, which is what the server can store. */
        const val MIN_TIME = -62_135_596_800_000L
        const val MAX_TIME = 253_402_300_799_999L
    }
}
