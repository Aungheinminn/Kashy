package com.aungheinmin.kashy.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** One edit of an entry's amount: [amount] is the value it had before the edit, in hundredths like [Entry.amount]. */
@Entity(
    tableName = "amount_changes",
    indices = [Index("entryId")],
    foreignKeys = [ForeignKey(entity = Entry::class, parentColumns = ["id"], childColumns = ["entryId"], onDelete = ForeignKey.CASCADE)],
)
data class AmountChange(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val entryId: Long,
    val amount: Long,
    val changedAt: Long,
)

/** An amount an entry has had, with when it was set. */
data class AmountVersion(val amount: Long, val setAt: Long)

/**
 * Every amount [entry] has had, newest first: its current amount, then the earlier ones. [changes] are oldest first.
 * An amount was set when the edit before it happened; the first amount has no recorded edit, so it uses the entry's
 * own date.
 */
fun amountVersions(entry: Entry, changes: List<AmountChange>): List<AmountVersion> {
    val older = changes.mapIndexed { i, change ->
        AmountVersion(change.amount, if (i == 0) entry.timestamp else changes[i - 1].changedAt)
    }
    val current = AmountVersion(entry.amount, changes.lastOrNull()?.changedAt ?: entry.timestamp)
    return listOf(current) + older.asReversed()
}

/** Saves [edited] over [stored], the row as it is now, keeping an amount it replaces. Call it in a transaction. */
suspend fun EntryDao.saveEdit(stored: Entry, edited: Entry, now: Long = System.currentTimeMillis()) {
    // Saved first: a sync may have removed the row, and its history can't be kept without it.
    upsert(edited.copy(changedAt = maxOf(now, stored.changedAt + 1)))
    if (stored.amount != edited.amount) {
        insertAmountChange(AmountChange(entryId = stored.id, amount = stored.amount, changedAt = now))
    }
}
