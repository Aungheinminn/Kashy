package com.aungheinmin.kashy.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * A wallet or entry as the server last had it: [changedAt] is the version this phone sent or received. A local row
 * whose changedAt differs has changes to send, and a row here with nothing left on the phone was deleted for good,
 * so its tombstone has to go up. The backup in Google Drive has rows of its own, under other kinds; see [SyncedItems].
 */
@Entity(tableName = "synced", primaryKeys = ["kind", "uid"])
data class SyncedItem(val kind: String, val uid: String, val changedAt: Long)

/**
 * The single row of sync state. [cursor] is where the next pull starts, [lastSyncAt] when the last complete sync
 * started, and [settingsAt] the version of the settings the server has. [userId] is the server account all of it,
 * and the [SyncedItem] rows, belong to; it survives signing out so the same account carries on after.
 */
@Entity(tableName = "sync_meta")
data class SyncMeta(
    @PrimaryKey val id: Int = 0,
    val cursor: Long = 0,
    val lastSyncAt: Long = 0,
    val settingsAt: Long = 0,
    val userId: String? = null,
)

@Dao
interface SyncDao {
    @Query("SELECT * FROM synced")
    suspend fun synced(): List<SyncedItem>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSynced(items: List<SyncedItem>)

    @Query("DELETE FROM synced WHERE kind = :kind AND uid = :uid")
    suspend fun dropSynced(kind: String, uid: String)

    @Query("DELETE FROM synced WHERE kind = :kind")
    suspend fun dropSyncedKind(kind: String)

    @Query("SELECT * FROM sync_meta WHERE id = 0")
    suspend fun meta(): SyncMeta?

    @Query("SELECT * FROM sync_meta WHERE id = 0")
    fun observeMeta(): Flow<SyncMeta?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(meta: SyncMeta)

    @Query("DELETE FROM sync_meta")
    suspend fun clearMeta()

    /** Whether anything here differs from what the server last had; the same test [ServerSync] uses to pick what to send. */
    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM wallets w
                        WHERE w.changedAt IS NOT (SELECT s.changedAt FROM synced s WHERE s.kind = 'wallet' AND s.uid = w.uid))
            OR EXISTS(SELECT 1 FROM entries e
                        WHERE e.changedAt IS NOT (SELECT s.changedAt FROM synced s WHERE s.kind = 'entry' AND s.uid = e.uid))
            OR EXISTS(SELECT 1 FROM synced s
                        WHERE (s.kind = 'wallet' AND s.uid NOT IN (SELECT uid FROM wallets))
                           OR (s.kind = 'entry' AND s.uid NOT IN (SELECT uid FROM entries)))
        """
    )
    fun observeHasChanges(): Flow<Boolean>

    /** Including entries in Recently deleted, unlike [EntryDao.getAll]. */
    @Query("SELECT * FROM entries")
    suspend fun allEntries(): List<Entry>

    @Update
    suspend fun updateWallet(wallet: Wallet)

    @Update
    suspend fun updateEntry(entry: Entry)

    @Query("DELETE FROM entries WHERE id = :id")
    suspend fun deleteEntry(id: Long)

    @Query("DELETE FROM amount_changes WHERE entryId = :entryId")
    suspend fun clearAmountChanges(entryId: Long)
}
