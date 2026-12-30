package com.aungheinmin.kashy.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface EntryDao {
    @Query(
        """
        SELECT * FROM entries
        WHERE walletId = :walletId AND timestamp >= :from AND timestamp < :until AND deletedAt IS NULL
        ORDER BY timestamp DESC
        """
    )
    fun observeRange(walletId: Long, from: Long, until: Long): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE deletedAt IS NULL ORDER BY timestamp")
    suspend fun getAll(): List<Entry>

    @Query("SELECT * FROM entries WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC, id DESC")
    fun observeDeleted(): Flow<List<Entry>>

    @Query("SELECT COUNT(*) FROM entries WHERE deletedAt IS NOT NULL")
    fun observeDeletedCount(): Flow<Int>

    @Query("UPDATE entries SET deletedAt = :at, changedAt = MAX(:at, changedAt + 1) WHERE id IN (:ids)")
    suspend fun markDeleted(ids: List<Long>, at: Long)

    @Query("UPDATE entries SET deletedAt = NULL, changedAt = MAX(:at, changedAt + 1) WHERE id IN (:ids)")
    suspend fun restore(ids: List<Long>, at: Long = System.currentTimeMillis())

    /** Only touches entries already in Recently deleted, so a stale id can never remove a live entry. */
    @Query("DELETE FROM entries WHERE id IN (:ids) AND deletedAt IS NOT NULL")
    suspend fun deleteForever(ids: List<Long>)

    @Query("DELETE FROM entries WHERE deletedAt IS NOT NULL")
    suspend fun emptyDeleted()

    @Query("DELETE FROM entries WHERE deletedAt < :cutoff")
    suspend fun purgeDeletedBefore(cutoff: Long)

    @Insert
    suspend fun insertAll(entries: List<Entry>): List<Long>

    @Query("DELETE FROM entries")
    suspend fun deleteAll()

    @Upsert
    suspend fun upsert(entry: Entry)

    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun get(id: Long): Entry?

    @Query("SELECT * FROM entries WHERE uid = :uid")
    suspend fun getByUid(uid: String): Entry?

    /** What was spent from a note, oldest first: only live cash out in kyat, which is all a note's budget counts. */
    @Query(
        """
        SELECT e.uid, e.note AS name, e.amount, w.uid AS walletUid, e.timestamp
        FROM entries e JOIN wallets w ON w.id = e.walletId
        WHERE e.noteUid = :noteUid AND e.deletedAt IS NULL AND e.type = 'OUT' AND w.currency = 'MMK'
        ORDER BY e.timestamp, e.id
        """
    )
    suspend fun notePayments(noteUid: String): List<NotePayment>

    /** Including entries in Recently deleted. Returns how many had another title. */
    @Query("UPDATE entries SET noteTitle = :title, changedAt = MAX(:at, changedAt + 1) WHERE noteUid = :noteUid AND noteTitle != :title")
    suspend fun setNoteTitle(noteUid: String, title: String, at: Long = System.currentTimeMillis()): Int

    @Query("SELECT * FROM amount_changes WHERE entryId = :entryId ORDER BY changedAt, id")
    fun observeAmountChanges(entryId: Long): Flow<List<AmountChange>>

    @Query("SELECT * FROM amount_changes ORDER BY changedAt, id")
    suspend fun getAllAmountChanges(): List<AmountChange>

    @Insert
    suspend fun insertAmountChange(change: AmountChange)

    @Insert
    suspend fun insertAmountChanges(changes: List<AmountChange>)
}
