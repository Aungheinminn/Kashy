package com.aungheinmin.kashy.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID
import java.util.concurrent.TimeUnit

enum class EntryType { IN, OUT }

@Entity(
    tableName = "entries",
    indices = [Index("walletId"), Index("uid", unique = true)],
    foreignKeys = [ForeignKey(entity = Wallet::class, parentColumns = ["id"], childColumns = ["walletId"], onDelete = ForeignKey.CASCADE)],
)
data class Entry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: EntryType,
    /** Stored in hundredths for every currency, so a wallet's currency never changes how rows are read. */
    val amount: Long,
    val note: String,
    val timestamp: Long,
    @ColumnInfo(defaultValue = "1") val walletId: Long,
    /** When the entry was moved to Recently deleted; null while it is live. Deleted entries are left out of every total. */
    val deletedAt: Long? = null,
    /** The same on every device, unlike [id]. */
    @ColumnInfo(defaultValue = "") val uid: String = UUID.randomUUID().toString(),
    /** When anything about the entry last changed, including its amount history and deletion. Syncing goes by it. */
    @ColumnInfo(defaultValue = "0") val changedAt: Long = System.currentTimeMillis(),
)

/** How long an entry stays in Recently deleted before it is removed for good. */
const val DELETED_RETENTION_DAYS = 30L

private val DAY_MILLIS = TimeUnit.DAYS.toMillis(1)

/** Entries deleted before this moment have used up their time in Recently deleted. */
fun deletedCutoff(now: Long = System.currentTimeMillis()): Long = now - DELETED_RETENTION_DAYS * DAY_MILLIS

/** Whole days left before an entry deleted at [deletedAt] is removed, rounded up so the last day still counts as one. */
fun daysUntilPurge(deletedAt: Long, now: Long = System.currentTimeMillis()): Int {
    val remaining = deletedAt + DELETED_RETENTION_DAYS * DAY_MILLIS - now
    return ((remaining + DAY_MILLIS - 1) / DAY_MILLIS).toInt().coerceIn(1, DELETED_RETENTION_DAYS.toInt())
}
