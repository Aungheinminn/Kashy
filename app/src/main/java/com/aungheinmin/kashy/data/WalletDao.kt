package com.aungheinmin.kashy.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface WalletDao {
    @Query(
        """
        SELECT w.id, w.name, w.emoji, w.currency,
            COALESCE(SUM(CASE WHEN e.type = 'IN' THEN e.amount WHEN e.type = 'OUT' THEN -e.amount ELSE 0 END), 0) AS balance,
            COUNT(e.id) AS entryCount
        FROM wallets w LEFT JOIN entries e ON e.walletId = w.id AND e.deletedAt IS NULL
        GROUP BY w.id
        ORDER BY w.id
        """
    )
    fun observeSummaries(): Flow<List<WalletSummary>>

    @Query("SELECT * FROM wallets ORDER BY id")
    suspend fun getAll(): List<Wallet>

    @Query("SELECT * FROM wallets WHERE id = :id")
    suspend fun get(id: Long): Wallet?

    @Insert
    suspend fun insert(wallet: Wallet): Long

    @Query("UPDATE wallets SET name = :name, emoji = :emoji, changedAt = MAX(:at, changedAt + 1) WHERE id = :id")
    suspend fun updateDetails(id: Long, name: String, emoji: String, at: Long = System.currentTimeMillis())

    @Query("DELETE FROM wallets WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM wallets")
    suspend fun deleteAll()
}
