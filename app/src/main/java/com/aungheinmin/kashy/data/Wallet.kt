package com.aungheinmin.kashy.data

import androidx.annotation.StringRes
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.aungheinmin.kashy.R
import java.util.UUID

enum class Currency(@StringRes val label: Int, val decimals: Int) {
    MMK(R.string.currency_mmk, 0),
    USD(R.string.currency_usd, 2),
    JPY(R.string.currency_jpy, 0),
}

/** The wallet every install starts with, so a new device's empty one becomes the account's instead of a second. */
const val DEFAULT_WALLET_UID = "default"

/** The version of a [DEFAULT_WALLET_UID] wallet nobody has touched: older than any change. */
const val UNTOUCHED = 0L

@Entity(tableName = "wallets", indices = [Index("uid", unique = true)])
data class Wallet(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val emoji: String,
    val currency: Currency,
    /** The same on every device, unlike [id]. */
    @ColumnInfo(defaultValue = "") val uid: String = UUID.randomUUID().toString(),
    /** When the name or icon last changed. Syncing goes by it. */
    @ColumnInfo(defaultValue = "0") val changedAt: Long = System.currentTimeMillis(),
)

data class WalletSummary(
    val id: Long,
    val name: String,
    val emoji: String,
    val currency: Currency,
    val balance: Long,
    val entryCount: Int,
)
