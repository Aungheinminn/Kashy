package com.aungheinmin.kashy.data

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/** The settings that follow the account rather than the phone. */
interface SyncedSettings {
    /** When one of [syncedValues] was last changed on this phone or taken from the server; 0 if never. */
    val syncedChangedAt: Flow<Long>

    fun syncedVersion(): Long

    fun syncedValues(): Map<String, Any>

    /** Takes the values it knows, keeps the rest to send back in [syncedValues], and stores [changedAt] as their version. */
    fun applySynced(values: Map<String, Any>, changedAt: Long)
}

data class SyncInfo(val lastSyncAt: Long?, val hasChanges: Boolean)

/**
 * Syncs wallets, entries and [settings] with kashy-backend through `POST /api/sync`. Each sync first pulls what
 * changed since the stored cursor, then pushes what changed here, and only then stores the new cursor. The latest
 * change to an item wins. [onWallets] gets the wallet ids there are after each change from the server; there is
 * always at least one.
 */
class ServerSync(
    private val database: KashyDatabase,
    private val transport: SyncTransport,
    private val settings: SyncedSettings,
    private val onWallets: (List<Long>) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxBatchBytes: Int = MAX_BATCH_BYTES,
) {
    private val dao = database.syncDao()
    private val walletDao = database.walletDao()
    private val entryDao = database.entryDao()

    fun info(): Flow<SyncInfo> = combine(dao.observeMeta(), dao.observeHasChanges(), settings.syncedChangedAt) { meta, changes, settingsAt ->
        SyncInfo(meta?.lastSyncAt?.takeIf { it > 0 }, changes || settingsAt > (meta?.settingsAt ?: 0))
    }

    /**
     * Makes the stored sync state [userId]'s. Kept when it already is, so whatever was deleted for good while signed
     * out still goes up as a tombstone; otherwise it is dropped and the next sync starts from the beginning. Wallets
     * and entries stay as they are either way.
     */
    suspend fun claim(userId: String): SyncMeta = database.withTransaction {
        val meta = dao.meta()
        if (meta?.userId == userId) return@withTransaction meta
        dao.clearSynced()
        SyncMeta(userId = userId).also { dao.putMeta(it) }
    }

    /** Drops all sync state, for an account deleted on the server. */
    suspend fun forget(): Unit = database.withTransaction {
        dao.clearSynced()
        dao.clearMeta()
    }

    // Building and parsing a few megabytes of JSON would hold up the main thread the triggers run on.
    suspend fun sync(token: String, userId: String) = withContext(Dispatchers.Default) {
        val startedAt = clock()
        val meta = claim(userId)
        val run = Run(token, meta.cursor, meta.settingsAt)
        run.exchange(SyncRequest(since = 0))
        // Applying an answer can leave something new to send, such as a wallet kept for entries added offline.
        for (round in 1..MAX_ROUNDS) {
            val batches = batches(pending(run.settingsAt), maxBatchBytes)
            if (batches.isEmpty()) break
            batches.forEach { run.exchange(it) }
        }
        dao.putMeta(SyncMeta(cursor = run.cursor, lastSyncAt = startedAt, settingsAt = run.settingsAt, userId = userId))
    }

    private inner class Run(val token: String, var cursor: Long, var settingsAt: Long) {
        val sentEntries = mutableSetOf<String>()

        /** Sends [batch] and merges everything the server has after the cursor, however many pages that takes. */
        suspend fun exchange(batch: SyncRequest) {
            var response = post(batch.copy(since = cursor))
            if (batch.itemCount > 0 || batch.settings != null) recordSent(batch)
            while (response.more) response = response.followedBy(post(SyncRequest(since = cursor)))
            onWallets(applyItems(response, sentEntries))
            val remote = response.settings ?: return
            if (remote.changedAt > settings.syncedVersion()) settings.applySynced(remote.values, remote.changedAt)
            settingsAt = maxOf(settingsAt, remote.changedAt)
        }

        private suspend fun post(request: SyncRequest): SyncResponse {
            val response = SyncResponse.parse(transport.post(token, request.toJson()))
            if (response.more && response.cursor <= request.since) throw SyncFormatException("Sync cursor didn't move")
            cursor = response.cursor
            return response
        }

        private suspend fun recordSent(batch: SyncRequest) = database.withTransaction {
            dao.putSynced(
                batch.wallets.map { SyncedItem(SyncKind.WALLET, it.uid, it.changedAt) } +
                    batch.entries.map { SyncedItem(SyncKind.ENTRY, it.uid, it.changedAt) },
            )
            sentEntries += batch.entries.map { it.uid }
            batch.deleted.forEach { dao.dropSynced(it.kind, it.uid) }
            batch.settings?.let { settingsAt = maxOf(settingsAt, it.changedAt) }
        }
    }

    private suspend fun synced(kind: String): Map<String, Long> =
        dao.synced().filter { it.kind == kind }.associate { it.uid to it.changedAt }

    /** Everything that differs from what the server last had, as one request to split with [batches]. */
    internal suspend fun pending(settingsAt: Long): SyncRequest = database.withTransaction {
        val sentWallets = synced(SyncKind.WALLET)
        val sentEntries = synced(SyncKind.ENTRY)
        val wallets = walletDao.getAll()
        val entries = dao.allEntries()
        val walletUids = wallets.associate { it.id to it.uid }
        val changed = entries.filter { sentEntries[it.uid] != it.changedAt }
        val history = if (changed.isEmpty()) emptyMap() else entryDao.getAllAmountChanges().groupBy { it.entryId }
        // Only the version the server had goes, so a later edit from another device wins.
        fun gone(kind: String, sent: Map<String, Long>, here: Set<String>) =
            sent.filterKeys { it !in here }.map { (uid, at) -> SyncDeleted(kind, uid, at) }
        SyncRequest(
            since = 0,
            wallets = wallets.filter { sentWallets[it.uid] != it.changedAt }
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
                )
            },
            deleted = gone(SyncKind.WALLET, sentWallets, wallets.mapTo(HashSet()) { it.uid }) +
                gone(SyncKind.ENTRY, sentEntries, entries.mapTo(HashSet()) { it.uid }),
            settings = settings.syncedVersion().takeIf { it > settingsAt }?.let { SyncSettings(settings.syncedValues(), it) },
        )
    }

    /**
     * Merges what the server sent and returns the ids of the wallets there are after. Items this phone deleted for
     * good are left out unless another device changed them since. [sentEntries] are the uids sent in this run.
     */
    internal suspend fun applyItems(response: SyncResponse, sentEntries: Set<String> = emptySet()): List<Long> = database.withTransaction {
        applyWallets(response.wallets)
        applyEntries(response.entries)
        if (response.deleted.isNotEmpty()) applyDeleted(response.deleted, sentEntries)
        if (walletDao.getAll().isEmpty()) walletDao.insert(Wallet(name = "Cash", emoji = "💵", currency = Currency.MMK))
        walletDao.getAll().map { it.id }
    }

    private suspend fun applyWallets(remote: List<SyncWallet>) {
        if (remote.isEmpty()) return
        val synced = synced(SyncKind.WALLET)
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
        dao.putSynced(taken.map { SyncedItem(SyncKind.WALLET, it.uid, it.changedAt) })

        // The empty wallet a new install starts with would only clutter an account that has its own.
        val starter = here[DEFAULT_WALLET_UID] ?: return
        if (taken.isNotEmpty() && starter.changedAt == UNTOUCHED && starter.uid !in synced && taken.none { it.uid == starter.uid } &&
            dao.allEntries().none { it.walletId == starter.id }
        ) walletDao.delete(starter.id)
    }

    private suspend fun applyEntries(remote: List<SyncEntry>) {
        if (remote.isEmpty()) return
        val synced = synced(SyncKind.ENTRY)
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
            )
            val id = if (mine == null) {
                entryDao.insertAll(listOf(entry)).single()
            } else {
                dao.updateEntry(entry)
                dao.clearAmountChanges(mine.id)
                mine.id
            }
            entryDao.insertAmountChanges(e.amountHistory.map { AmountChange(entryId = id, amount = it.amount, changedAt = it.changedAt) })
            true
        }
        dao.putSynced(taken.map { SyncedItem(SyncKind.ENTRY, it.uid, it.changedAt) })
    }

    private suspend fun applyDeleted(deleted: List<SyncDeleted>, sentEntries: Set<String>) {
        val entries = dao.allEntries().associateBy { it.uid }
        val (gone, others) = deleted.partition { it.kind == SyncKind.ENTRY }
        gone.forEach { d ->
            entries[d.uid]?.let { if (it.changedAt <= d.deletedAt) dao.deleteEntry(it.id) }
            dao.dropSynced(d.kind, d.uid)
        }

        val wallets = walletDao.getAll().associateBy { it.uid }
        val synced = synced(SyncKind.ENTRY)
        val left = dao.allEntries()
        others.filter { it.kind == SyncKind.WALLET }.forEach { d ->
            val wallet = wallets[d.uid]
            if (wallet != null && wallet.changedAt <= d.deletedAt) {
                // Whoever deleted the wallet never saw these, so they and their wallet stay, everywhere.
                val unseen = left.any { it.walletId == wallet.id && it.deletedAt == null && (synced[it.uid] != it.changedAt || it.uid in sentEntries) }
                if (unseen) dao.updateWallet(wallet.copy(changedAt = maxOf(clock(), d.deletedAt + 1))) else walletDao.delete(wallet.id)
            }
            dao.dropSynced(d.kind, d.uid)
        }
    }

    // The server rejects a request with a NUL character anywhere, which would stop every sync after it.
    private fun String.withoutNul(): String = if ('\u0000' in this) replace("\u0000", "") else this

    companion object {
        /** The server takes up to 4 MB a request; staying near half leaves room for slow connections. */
        const val MAX_BATCH_BYTES = 2_000_000
        const val MAX_BATCH_ITEMS = 1000
        private const val MAX_ROUNDS = 5

        /** Bigger than the server accepts in one request, even alone, so it is left on this phone. */
        private const val MAX_ITEM_BYTES = 3_900_000

        /** The years 1 to 9999, which is what the server can store. */
        private const val MIN_TIME = -62_135_596_800_000L
        private const val MAX_TIME = 253_402_300_799_999L

        /**
         * Splits [all] into requests of at most [maxBytes] of JSON and [MAX_BATCH_ITEMS] items: deletions and wallets
         * first, so an entry never arrives before its wallet. The settings go with the first.
         */
        fun batches(all: SyncRequest, maxBytes: Int = MAX_BATCH_BYTES): List<SyncRequest> {
            val empty = SyncRequest(since = 0)
            val out = mutableListOf<SyncRequest>()
            var current = empty.copy(settings = all.settings)
            var size = 0
            fun add(json: String, put: (SyncRequest) -> SyncRequest) {
                val bytes = json.toByteArray().size + 1
                if (bytes > MAX_ITEM_BYTES) return
                if (current.itemCount > 0 && (size + bytes > maxBytes || current.itemCount >= MAX_BATCH_ITEMS)) {
                    out += current
                    current = empty
                    size = 0
                }
                current = put(current)
                size += bytes
            }
            all.deleted.forEach { d -> add(d.toJson().toString()) { it.copy(deleted = it.deleted + d) } }
            all.wallets.forEach { w -> add(w.toJson().toString()) { it.copy(wallets = it.wallets + w) } }
            all.entries.forEach { e -> add(e.toJson().toString()) { it.copy(entries = it.entries + e) } }
            if (current.itemCount > 0 || current.settings != null) out += current
            return out
        }
    }
}
