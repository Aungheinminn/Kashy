package com.aungheinmin.kashy.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Wallets and entries read from or written to a file. Each entry's walletId points at a wallet id inside the same
 * backup. [amountHistory] maps an index into [entries] to that entry's earlier amounts, oldest first; their entryId
 * is meaningless here and is filled in when the entry is saved.
 */
data class Backup(
    val wallets: List<Wallet>,
    val entries: List<Entry>,
    val amountHistory: Map<Int, List<AmountChange>> = emptyMap(),
)

enum class BackupFormat(val extension: String, val mimeType: String) {
    JSON("json", "application/json"),
    CSV("csv", "text/csv"),
}

object BackupCodec {
    private const val APP = "kashy"
    private const val VERSION = 1
    private val CSV_HEADER = listOf("date", "wallet", "currency", "type", "amount", "note", "earlier_amounts")

    /** Far above any real backup; stops a wrong file (a video, say) from being read whole into memory. */
    const val MAX_IMPORT_BYTES = 32L * 1024 * 1024

    /** Characters that make Excel and Google Sheets read a cell as a formula. */
    private const val HISTORY_UNTIL = " until "

    private val FORMULA_START = charArrayOf('=', '+', '-', '@', '\t', '\r')

    /** Reads [input] as UTF-8, or throws [IllegalArgumentException] past [MAX_IMPORT_BYTES]. */
    fun readText(input: InputStream, limit: Long = MAX_IMPORT_BYTES): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            require(total <= limit) { "File too large" }
            out.write(buffer, 0, n)
        }
        return out.toByteArray().decodeToString()
    }

    fun encode(backup: Backup, format: BackupFormat, zone: ZoneId, now: Long = System.currentTimeMillis()): String =
        when (format) {
            BackupFormat.JSON -> toJson(backup, now)
            BackupFormat.CSV -> toCsv(backup, zone)
        }

    /** Reads either format. Throws [IllegalArgumentException] when the text is neither. */
    fun decode(text: String, zone: ZoneId): Pair<Backup, BackupFormat> {
        val clean = text.removePrefix("﻿").trim()
        require(clean.isNotEmpty()) { "Empty file" }
        return if (clean.startsWith("{")) {
            runCatching { fromJson(clean) }.getOrElse { throw IllegalArgumentException("Not a Kashy backup", it) } to BackupFormat.JSON
        } else {
            fromCsv(clean, zone) to BackupFormat.CSV
        }
    }

    private fun toJson(backup: Backup, now: Long): String {
        val wallets = backup.wallets.map {
            JSONObject()
                .put("id", it.id)
                .put("name", it.name)
                .put("emoji", it.emoji)
                .put("currency", it.currency.name)
        }
        val entries = backup.entries.mapIndexed { i, it ->
            JSONObject()
                .put("wallet", it.walletId)
                .put("type", it.type.name)
                .put("amount", it.amount)
                .put("note", it.note)
                .put("timestamp", it.timestamp)
                .apply {
                    val history = backup.amountHistory[i].orEmpty()
                    if (history.isNotEmpty()) {
                        put("amountHistory", JSONArray(history.map { c -> JSONObject().put("amount", c.amount).put("changedAt", c.changedAt) }))
                    }
                    if (it.noteUid.isNotEmpty()) put("noteUid", it.noteUid)
                    if (it.noteTitle.isNotEmpty()) put("noteTitle", it.noteTitle)
                }
        }
        return JSONObject()
            .put("app", APP)
            .put("version", VERSION)
            .put("exportedAt", now)
            .put("wallets", JSONArray(wallets))
            .put("entries", JSONArray(entries))
            .toString(2)
    }

    private fun fromJson(text: String): Backup {
        val root = JSONObject(text)
        require(root.optString("app") == APP) { "Not a Kashy backup" }
        val wallets = root.getJSONArray("wallets").objects().map {
            Wallet(
                id = it.getLong("id"),
                name = it.getString("name"),
                emoji = it.optString("emoji", ""),
                currency = Currency.valueOf(it.getString("currency")),
            )
        }
        val ids = wallets.map { it.id }.toSet()
        val history = mutableMapOf<Int, List<AmountChange>>()
        val entries = root.getJSONArray("entries").objects().mapIndexed { i, it ->
            val walletId = it.getLong("wallet")
            val amount = it.getLong("amount")
            require(walletId in ids) { "Entry points at a missing wallet" }
            require(amount > 0) { "Amount must be positive" }
            it.optJSONArray("amountHistory")?.objects()?.map { c ->
                val old = c.getLong("amount")
                require(old > 0) { "Amount must be positive" }
                AmountChange(entryId = 0, amount = old, changedAt = c.getLong("changedAt"))
            }?.takeIf { list -> list.isNotEmpty() }?.let { list -> history[i] = list }
            Entry(
                type = EntryType.valueOf(it.getString("type")),
                amount = amount,
                note = it.optString("note", ""),
                timestamp = it.getLong("timestamp"),
                walletId = walletId,
                noteUid = it.optString("noteUid", "").cutTo(MAX_NOTE_UID),
                noteTitle = it.optString("noteTitle", "").cutTo(MAX_NOTE_TITLE),
            )
        }
        return Backup(wallets, entries, history)
    }

    private fun JSONArray.objects(): List<JSONObject> = List(length()) { getJSONObject(it) }

    private fun toCsv(backup: Backup, zone: ZoneId): String {
        val wallets = backup.wallets.associateBy { it.id }
        val dateFormat = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        val rows = backup.entries.indices.sortedBy { backup.entries[it].timestamp }.map { i ->
            val e = backup.entries[i]
            val wallet = wallets.getValue(e.walletId)
            fun plain(minor: Long) = BigDecimal.valueOf(minor, 2).setScale(wallet.currency.decimals, RoundingMode.HALF_UP).toPlainString()
            listOf(
                Instant.ofEpochMilli(e.timestamp).atZone(zone).truncatedTo(ChronoUnit.SECONDS).format(dateFormat),
                neutralize(wallet.name),
                wallet.currency.name,
                e.type.name.lowercase(),
                plain(e.amount),
                neutralize(e.note),
                // Oldest first, each with the moment it was replaced, e.g. "12500 until 2026-11-22T13:15:00+06:30".
                backup.amountHistory[i].orEmpty().joinToString("; ") { c ->
                    plain(c.amount) + HISTORY_UNTIL + Instant.ofEpochMilli(c.changedAt).atZone(zone).truncatedTo(ChronoUnit.SECONDS).format(dateFormat)
                },
            )
        }
        // The BOM makes Excel read the file as UTF-8, so Burmese and Japanese notes show correctly.
        return "﻿" + (listOf(CSV_HEADER) + rows).joinToString("\r\n") { row -> row.joinToString(",") { csvField(it) } } + "\r\n"
    }

    /**
     * A note like "=HYPERLINK(...)" would run as a formula once the CSV is opened in a spreadsheet, or uploaded to
     * Drive, which turns it into a Google Sheet. A leading apostrophe makes it plain text; [restore] drops it on import.
     */
    private fun neutralize(text: String): String =
        if (text.isNotEmpty() && (text[0] in FORMULA_START || text[0] == '\'')) "'$text" else text

    private fun restore(text: String): String = if (text.startsWith("'")) text.substring(1) else text

    private fun csvField(value: String): String =
        if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value

    private fun fromCsv(text: String, zone: ZoneId): Backup {
        val rows = parseCsv(text)
        require(rows.isNotEmpty()) { "Empty file" }
        val header = rows.first().map { it.trim().lowercase() }
        fun column(name: String) = header.indexOf(name)
        val date = column("date")
        val type = column("type")
        val amount = column("amount")
        require(date >= 0 && type >= 0 && amount >= 0) { "Missing date, type or amount column" }
        val walletName = column("wallet")
        val currency = column("currency")
        val note = column("note")
        val earlier = column("earlier_amounts")
        val history = mutableMapOf<Int, List<AmountChange>>()

        val wallets = linkedMapOf<Pair<String, Currency>, Wallet>()
        val entries = rows.drop(1).mapIndexed { index, row ->
            val line = index + 2
            fun cell(i: Int) = if (i >= 0) row.getOrElse(i) { "" }.trim() else ""
            val cur = cell(currency).ifEmpty { Currency.MMK.name }.let { c ->
                Currency.entries.firstOrNull { it.name.equals(c, ignoreCase = true) }
                    ?: throw IllegalArgumentException("Row $line: unknown currency $c")
            }
            val name = restore(cell(walletName)).ifEmpty { "Imported" }
            val wallet = wallets.getOrPut(name to cur) { Wallet(id = wallets.size + 1L, name = name, emoji = "", currency = cur) }
            val changes = cell(earlier).split(";").map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
                val (old, at) = part.split(HISTORY_UNTIL.trim(), limit = 2).map { it.trim() }
                    .takeIf { it.size == 2 } ?: throw IllegalArgumentException("Row $line: bad earlier amount")
                AmountChange(
                    entryId = 0,
                    amount = parseMinor(old, cur) ?: throw IllegalArgumentException("Row $line: bad earlier amount"),
                    changedAt = parseTime(at, zone) ?: throw IllegalArgumentException("Row $line: bad earlier amount date"),
                )
            }
            if (changes.isNotEmpty()) history[index] = changes
            Entry(
                type = parseType(cell(type)) ?: throw IllegalArgumentException("Row $line: type must be in or out"),
                amount = parseMinor(cell(amount), cur) ?: throw IllegalArgumentException("Row $line: bad amount"),
                note = restore(cell(note)),
                timestamp = parseTime(cell(date), zone) ?: throw IllegalArgumentException("Row $line: bad date"),
                walletId = wallet.id,
            )
        }
        require(entries.isNotEmpty()) { "No entries" }
        return Backup(wallets.values.toList(), entries, history)
    }

    private fun parseType(text: String): EntryType? = when (text.lowercase()) {
        "in", "cash in" -> EntryType.IN
        "out", "cash out" -> EntryType.OUT
        else -> null
    }

    private fun parseMinor(text: String, currency: Currency): Long? {
        val value = text.replace(",", "").toBigDecimalOrNull() ?: return null
        if (value.signum() <= 0 || value.stripTrailingZeros().scale() > currency.decimals) return null
        return runCatching { value.movePointRight(2).longValueExact() }.getOrNull()
    }

    private fun parseTime(text: String, zone: ZoneId): Long? {
        val t = text.replace(' ', 'T')
        return runCatching { OffsetDateTime.parse(t).toInstant().toEpochMilli() }
            .recoverCatching { LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli() }
            .recoverCatching { LocalDate.parse(t).atStartOfDay(zone).toInstant().toEpochMilli() }
            .getOrNull()
    }

    internal fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        quoted = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> quoted = true
                    ',' -> { row.add(field.toString()); field.clear() }
                    '\r' -> Unit
                    '\n' -> { row.add(field.toString()); field.clear(); rows.add(row); row = mutableListOf() }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            rows.add(row)
        }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }
}
