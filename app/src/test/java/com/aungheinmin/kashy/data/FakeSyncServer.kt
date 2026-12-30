package com.aungheinmin.kashy.data

import java.io.IOException

/** `POST /api/sync` in memory, following the rules of kashy-backend's pkg/cashsync/postgres.go for one user. */
class FakeSyncServer(private val pageSize: Int = 500) : SyncTransport {
    private class Row<T>(val item: T, val seq: Long)

    private var seq = 0L
    private val wallets = linkedMapOf<String, Row<SyncWallet>>()
    private val entries = linkedMapOf<String, Row<SyncEntry>>()
    private val deleted = linkedMapOf<Pair<String, String>, Row<SyncDeleted>>()
    private var settings: Row<SyncSettings>? = null

    val requests = mutableListOf<SyncRequest>()

    /** Runs before each request is handled, for what another phone does in between, or to fail. */
    var before: suspend (SyncRequest) -> Unit = {}

    /** Saves the request but loses the answer. */
    var loseNextAnswer = false

    /** False is a server from before notes, which drops those fields. */
    var knowsNotes = true

    val walletNames get() = wallets.values.map { it.item.name }
    val notes get() = entries.values.map { it.item.note }.sorted()
    fun entry(note: String) = entries.values.single { it.item.note == note }.item

    override suspend fun post(token: String, body: String): String {
        val request = SyncRequest.parse(body)
        before(request)
        requests += request
        request.deleted.forEach(::delete)
        request.wallets.forEach { w ->
            if (accepts(SyncKind.WALLET, w.uid, w.changedAt, wallets[w.uid]?.item?.changedAt)) wallets[w.uid] = Row(w, ++seq)
        }
        request.entries.forEach { e ->
            val stored = entries[e.uid]?.item
            if (accepts(SyncKind.ENTRY, e.uid, e.changedAt, stored?.changedAt)) {
                val saved = if (knowsNotes) {
                    e.copy(noteUid = e.noteUid ?: stored?.noteUid.orEmpty(), noteTitle = e.noteTitle ?: stored?.noteTitle.orEmpty())
                } else {
                    e.copy(noteUid = null, noteTitle = null)
                }
                entries[e.uid] = Row(saved, ++seq)
            }
        }
        request.settings?.let { if (it.changedAt > (settings?.item?.changedAt ?: -1)) settings = Row(it, ++seq) }
        if (loseNextAnswer) {
            loseNextAnswer = false
            throw IOException("connection lost")
        }
        return page(request.since).toJson()
    }

    private fun accepts(kind: String, uid: String, changedAt: Long, stored: Long?): Boolean {
        val tombstone = deleted[kind to uid]?.item?.deletedAt
        if (tombstone != null && tombstone >= changedAt) return false
        if (stored != null && stored >= changedAt) return false
        deleted.remove(kind to uid)
        return true
    }

    private fun bury(d: SyncDeleted) {
        val stored = deleted[d.kind to d.uid]?.item?.deletedAt
        if (stored == null || stored < d.deletedAt) deleted[d.kind to d.uid] = Row(d, ++seq)
    }

    private fun delete(d: SyncDeleted) {
        bury(d)
        if (d.kind == SyncKind.ENTRY) {
            if ((entries[d.uid]?.item?.changedAt ?: Long.MAX_VALUE) <= d.deletedAt) entries.remove(d.uid)
            return
        }
        if ((wallets[d.uid]?.item?.changedAt ?: Long.MAX_VALUE) <= d.deletedAt) wallets.remove(d.uid)
        if (d.uid in wallets) return
        entries.values.map { it.item }.filter { it.walletUid == d.uid }.forEach {
            entries.remove(it.uid)
            bury(SyncDeleted(SyncKind.ENTRY, it.uid, it.changedAt))
        }
    }

    private fun page(since: Long): SyncResponse {
        val rows: List<Row<*>> = (wallets.values + entries.values + deleted.values + listOfNotNull(settings)).filter { it.seq > since }.sortedBy { it.seq }
        val page = rows.take(pageSize)
        val items = page.map { it.item }
        return SyncResponse(
            cursor = page.lastOrNull()?.seq ?: since,
            more = rows.size > page.size,
            wallets = items.filterIsInstance<SyncWallet>(),
            entries = items.filterIsInstance<SyncEntry>(),
            deleted = items.filterIsInstance<SyncDeleted>(),
            settings = items.filterIsInstance<SyncSettings>().singleOrNull(),
        )
    }
}
