package com.aungheinmin.kashy.data

import androidx.room.withTransaction

/** An entry as Notenest sees it. */
data class NotePayment(val uid: String, val name: String, val amount: Long, val walletUid: String, val timestamp: Long)

/** What Notenest may do with the entries added from its notes. Bad values throw [IllegalArgumentException]. */
class NotePayments(private val database: KashyDatabase, private val clock: () -> Long = System::currentTimeMillis) {
    private val entryDao = database.entryDao()
    private val walletDao = database.walletDao()

    suspend fun of(noteUid: String): List<NotePayment> {
        requireUid(noteUid)
        return entryDao.notePayments(noteUid)
    }

    /**
     * Adds [payment], or updates it when its uid is already here, so a save whose answer was lost can be repeated. One in
     * Recently deleted stays there. Returns whether anything changed.
     */
    suspend fun save(payment: NotePayment, noteUid: String, noteTitle: String): Boolean = database.withTransaction {
        requireUid(payment.uid)
        requireUid(noteUid)
        requireAmount(payment.amount)
        require(payment.timestamp > 0) { "Bad timestamp" }
        val walletId = kyatWallet(payment.walletUid)
        val note = payment.name.withoutNul().trim()
        val stored = entryDao.getByUid(payment.uid)
        if (stored != null) {
            require(stored.noteUid.isNotEmpty()) { "Not an entry from a note" }
            return@withTransaction change(stored, stored.copy(amount = payment.amount, note = note, walletId = walletId))
        }
        val entry = Entry(
            type = EntryType.OUT,
            amount = payment.amount,
            note = note,
            timestamp = payment.timestamp,
            walletId = walletId,
            uid = payment.uid,
            changedAt = clock(),
            noteUid = noteUid,
            noteTitle = noteTitle.cutTo(MAX_NOTE_TITLE),
        )
        entryDao.insertAll(listOf(entry))
        true
    }

    /** Null leaves a value as it is. Returns whether anything changed, or null when the entry is gone. */
    suspend fun edit(uid: String, amount: Long?, name: String?, walletUid: String?): Boolean? = database.withTransaction {
        amount?.let(::requireAmount)
        val walletId = walletUid?.let { kyatWallet(it) }
        val stored = live(uid) ?: return@withTransaction null
        val edited = stored.copy(
            amount = amount ?: stored.amount,
            note = name?.withoutNul()?.trim() ?: stored.note,
            walletId = walletId ?: stored.walletId,
        )
        change(stored, edited)
    }

    /** Moves the entry to Recently deleted. False when it is gone. */
    suspend fun delete(uid: String): Boolean = database.withTransaction {
        val stored = live(uid) ?: return@withTransaction false
        entryDao.markDeleted(listOf(stored.id), clock())
        true
    }

    /** Returns how many entries had another title. */
    suspend fun rename(noteUid: String, title: String): Int {
        requireUid(noteUid)
        return entryDao.setNoteTitle(noteUid, title.cutTo(MAX_NOTE_TITLE), clock())
    }

    private suspend fun live(uid: String): Entry? =
        entryDao.getByUid(uid)?.takeIf { it.deletedAt == null && it.noteUid.isNotEmpty() }

    private suspend fun change(stored: Entry, edited: Entry): Boolean {
        if (edited == stored) return false
        entryDao.saveEdit(stored, edited, clock())
        return true
    }

    /** Notes only have budgets in kyat. */
    private suspend fun kyatWallet(uid: String): Long {
        val wallet = walletDao.getAll().firstOrNull { it.uid == uid && it.currency == Currency.MMK }
        return requireNotNull(wallet) { "No such kyat wallet" }.id
    }

    private fun requireAmount(amount: Long) = require(amount > 0) { "Amount must be positive" }

    private fun requireUid(uid: String) = require(uid.isNotEmpty() && uid == uid.cutTo(MAX_NOTE_UID)) { "Bad uid" }
}
