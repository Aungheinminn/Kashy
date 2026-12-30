package com.aungheinmin.kashy.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object SyncKind {
    const val WALLET = "wallet"
    const val ENTRY = "entry"
}

data class SyncWallet(val uid: String, val name: String, val emoji: String, val currency: Currency, val changedAt: Long)

data class SyncAmount(val amount: Long, val changedAt: Long)

/**
 * [amountHistory] is the entry's earlier amounts, oldest first. A non-null [deletedAt] is Recently deleted. [noteUid]
 * and [noteTitle] are null only when read from something that doesn't know them, such as an older app's backup.
 */
data class SyncEntry(
    val uid: String,
    val walletUid: String,
    val type: EntryType,
    val amount: Long,
    val note: String,
    val timestamp: Long,
    val amountHistory: List<SyncAmount>,
    val changedAt: Long,
    val deletedAt: Long?,
    val noteUid: String? = null,
    val noteTitle: String? = null,
)

data class SyncDeleted(val kind: String, val uid: String, val deletedAt: Long)

/** [values] holds only strings and booleans. */
data class SyncSettings(val values: Map<String, Any>, val changedAt: Long)

/** The body of `POST /api/sync`. */
data class SyncRequest(
    val since: Long,
    val wallets: List<SyncWallet> = emptyList(),
    val entries: List<SyncEntry> = emptyList(),
    val deleted: List<SyncDeleted> = emptyList(),
    val settings: SyncSettings? = null,
) {
    val itemCount: Int get() = wallets.size + entries.size + deleted.size

    fun toJson(): String = JSONObject()
        .put("since", since)
        .putItems(wallets, entries, deleted, settings)
        .toString()

    companion object {
        fun parse(json: String): SyncRequest = parsing {
            val o = JSONObject(json)
            SyncRequest(o.optLong("since", 0), o.wallets(), o.entries(), o.deleted(), o.settings())
        }
    }
}

data class SyncResponse(
    val cursor: Long,
    val more: Boolean,
    val wallets: List<SyncWallet> = emptyList(),
    val entries: List<SyncEntry> = emptyList(),
    val deleted: List<SyncDeleted> = emptyList(),
    val settings: SyncSettings? = null,
) {
    fun toJson(): String = JSONObject()
        .put("cursor", cursor)
        .put("more", more)
        .putItems(wallets, entries, deleted, settings)
        .toString()

    /** These pages read one after another, as one. An item in more than one keeps its latest copy. */
    fun followedBy(next: SyncResponse): SyncResponse {
        fun <T> join(a: List<T>, b: List<T>, key: (T) -> String) = (b + a).distinctBy(key)
        return SyncResponse(
            cursor = next.cursor,
            more = next.more,
            wallets = join(wallets, next.wallets) { it.uid },
            entries = join(entries, next.entries) { it.uid },
            deleted = join(deleted, next.deleted) { it.kind + ":" + it.uid },
            settings = next.settings ?: settings,
        )
    }

    companion object {
        fun parse(json: String): SyncResponse = parsing {
            val o = JSONObject(json)
            SyncResponse(o.getLong("cursor"), o.getBoolean("more"), o.wallets(), o.entries(), o.deleted(), o.settings())
        }
    }
}

/**
 * The server's reply wasn't the agreed shape, or holds something only a newer version of the app knows, such as
 * another currency. Not worth retrying.
 */
class SyncFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

private inline fun <T> parsing(block: () -> T): T = try {
    block()
} catch (e: JSONException) {
    throw SyncFormatException("Unexpected sync data: ${e.message}", e)
} catch (e: IllegalArgumentException) {
    throw SyncFormatException("Unexpected sync data: ${e.message}", e)
}

private fun JSONObject.objects(name: String): List<JSONObject> {
    val a = optJSONArray(name) ?: return emptyList()
    return List(a.length()) { a.getJSONObject(it) }
}

private fun JSONObject.wallets() = objects("wallets").map {
    SyncWallet(it.getString("uid"), it.getString("name"), it.getString("emoji"), Currency.valueOf(it.getString("currency")), it.getLong("changedAt"))
}

private fun JSONObject.entries() = objects("entries").map { o ->
    SyncEntry(
        uid = o.getString("uid"),
        walletUid = o.getString("walletUid"),
        type = EntryType.valueOf(o.getString("type")),
        amount = o.getLong("amount"),
        note = o.getString("note"),
        timestamp = o.getLong("timestamp"),
        amountHistory = o.objects("amountHistory").map { SyncAmount(it.getLong("amount"), it.getLong("changedAt")) },
        changedAt = o.getLong("changedAt"),
        deletedAt = if (o.isNull("deletedAt")) null else o.getLong("deletedAt"),
        noteUid = if (o.isNull("noteUid")) null else o.getString("noteUid"),
        noteTitle = if (o.isNull("noteTitle")) null else o.getString("noteTitle"),
    )
}

private fun JSONObject.deleted() = objects("deleted").map { SyncDeleted(it.getString("kind"), it.getString("uid"), it.getLong("deletedAt")) }

private fun JSONObject.settings() = optJSONObject("settings")?.let { s ->
    val values = s.getJSONObject("values")
    SyncSettings(
        values.keys().asSequence().mapNotNull { k -> values.get(k).takeIf { it is String || it is Boolean }?.let { k to it } }.toMap(),
        s.getLong("changedAt"),
    )
}

internal fun SyncWallet.toJson(): JSONObject = JSONObject()
    .put("uid", uid).put("name", name).put("emoji", emoji).put("currency", currency.name).put("changedAt", changedAt)

internal fun SyncEntry.toJson(): JSONObject = JSONObject()
    .put("uid", uid)
    .put("walletUid", walletUid)
    .put("type", type.name)
    .put("amount", amount)
    .put("note", note)
    .put("timestamp", timestamp)
    .put("amountHistory", JSONArray(amountHistory.map { JSONObject().put("amount", it.amount).put("changedAt", it.changedAt) }))
    .put("changedAt", changedAt)
    .put("deletedAt", deletedAt ?: JSONObject.NULL)
    .put("noteUid", noteUid)
    .put("noteTitle", noteTitle)

internal fun SyncDeleted.toJson(): JSONObject = JSONObject().put("kind", kind).put("uid", uid).put("deletedAt", deletedAt)

internal fun SyncSettings.toJson(): JSONObject = JSONObject().put("values", JSONObject(values)).put("changedAt", changedAt)

private fun JSONObject.putItems(
    wallets: List<SyncWallet>,
    entries: List<SyncEntry>,
    deleted: List<SyncDeleted>,
    settings: SyncSettings?,
): JSONObject = this
    .put("wallets", JSONArray(wallets.map { it.toJson() }))
    .put("entries", JSONArray(entries.map { it.toJson() }))
    .put("deleted", JSONArray(deleted.map { it.toJson() }))
    .put("settings", settings?.toJson() ?: JSONObject.NULL)

/** One `POST /api/sync`. Throws [AuthApiException] for an error status and [java.io.IOException] for network failures. */
fun interface SyncTransport {
    suspend fun post(token: String, body: String): String
}

class HttpSyncTransport(baseUrl: String, private val timeoutMs: Long = TIMEOUT_MS) : SyncTransport {
    private val url = baseUrl.trimEnd('/') + "/api/sync"

    override suspend fun post(token: String, body: String): String = coroutineScope {
        val connection = URL(url).openConnection() as HttpURLConnection
        // HttpURLConnection has no limit on the whole exchange, and a blocked read ignores cancellation, so
        // disconnecting is what ends it: on time running out, or when the caller stops waiting.
        val watchdog = launch {
            try {
                delay(timeoutMs)
            } finally {
                connection.disconnect()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                connection.requestMethod = "POST"
                connection.connectTimeout = timeoutMs.toInt()
                connection.readTimeout = timeoutMs.toInt()
                connection.setRequestProperty("Accept", "application/json")
                connection.setRequestProperty("Authorization", "Bearer $token")
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (status !in 200..299) throw AuthApiException(status, parseErrorCode(text))
                text
            }
        } finally {
            watchdog.cancel()
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
    }
}
