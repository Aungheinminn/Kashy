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
    private val items = SyncedItems(database, clock = clock)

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
        items.forget()
        SyncMeta(userId = userId).also { dao.putMeta(it) }
    }

    /** Drops all sync state, for an account deleted on the server. */
    suspend fun forget(): Unit = database.withTransaction {
        items.forget()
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
            onWallets(items.apply(response.wallets, response.entries, response.deleted, sentEntries).walletIds)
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

        private suspend fun recordSent(batch: SyncRequest) {
            items.recordSent(batch)
            sentEntries += batch.entries.map { it.uid }
            batch.settings?.let { settingsAt = maxOf(settingsAt, it.changedAt) }
        }
    }

    /** Everything that differs from what the server last had, as one request to split with [batches]. */
    internal suspend fun pending(settingsAt: Long): SyncRequest =
        items.changes().copy(settings = settings.syncedVersion().takeIf { it > settingsAt }?.let { SyncSettings(settings.syncedValues(), it) })

    companion object {
        /** The server takes up to 4 MB a request; staying near half leaves room for slow connections. */
        const val MAX_BATCH_BYTES = 2_000_000
        const val MAX_BATCH_ITEMS = 1000
        private const val MAX_ROUNDS = 5

        /** Bigger than the server accepts in one request, even alone, so it is left on this phone. */
        private const val MAX_ITEM_BYTES = 3_900_000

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
