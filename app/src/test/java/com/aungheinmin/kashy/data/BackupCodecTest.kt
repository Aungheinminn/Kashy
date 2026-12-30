package com.aungheinmin.kashy.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.ByteArrayInputStream
import java.time.ZoneId

class BackupCodecTest {
    private val zone = ZoneId.of("Asia/Yangon")
    private val backup = Backup(
        wallets = listOf(
            Wallet(id = 1, name = "Cash", emoji = "💵", currency = Currency.MMK),
            Wallet(id = 7, name = "Savings, USD", emoji = "", currency = Currency.USD),
        ),
        entries = listOf(
            Entry(type = EntryType.OUT, amount = 1_200_000, note = "ထမင်း \"lunch\"", timestamp = 1_764_000_000_000, walletId = 1),
            Entry(type = EntryType.IN, amount = 125_050, note = "line one\nline two", timestamp = 1_764_100_000_000, walletId = 7),
        ),
    )

    @Test
    fun jsonRoundTrip() {
        val (decoded, format) = BackupCodec.decode(BackupCodec.encode(backup, BackupFormat.JSON, zone), zone)
        assertEquals(BackupFormat.JSON, format)
        assertEquals(backup.content(), decoded.content())
    }

    @Test
    fun jsonKeepsTheNoteAnEntryIsFrom() {
        val fromNote = backup.copy(entries = backup.entries.mapIndexed { i, e -> if (i == 0) e.copy(noteUid = "n", noteTitle = "ပုဂံခရီး") else e })
        val text = BackupCodec.encode(fromNote, BackupFormat.JSON, zone)
        assertEquals(listOf("n" to "ပုဂံခရီး", "" to ""), BackupCodec.decode(text, zone).first.entries.map { it.noteUid to it.noteTitle })
        assertFalse(BackupCodec.encode(backup, BackupFormat.JSON, zone).contains("noteUid"))
    }

    @Test
    fun csvRoundTripKeepsEntriesAndWallets() {
        val text = BackupCodec.encode(backup, BackupFormat.CSV, zone)
        val (decoded, format) = BackupCodec.decode(text, zone)
        assertEquals(BackupFormat.CSV, format)
        assertEquals(listOf("Cash" to Currency.MMK, "Savings, USD" to Currency.USD), decoded.wallets.map { it.name to it.currency })
        val byWallet = decoded.wallets.associate { it.id to it.name }
        assertEquals(
            backup.entries.map { listOf(it.type, it.amount, it.note, it.timestamp) },
            decoded.entries.map { listOf(it.type, it.amount, it.note, it.timestamp) },
        )
        assertEquals(listOf("Cash", "Savings, USD"), decoded.entries.map { byWallet.getValue(it.walletId) })
    }

    private val withHistory = backup.copy(
        amountHistory = mapOf(
            1 to listOf(
                AmountChange(entryId = 0, amount = 100_000, changedAt = 1_764_050_000_000),
                AmountChange(entryId = 0, amount = 110_025, changedAt = 1_764_060_000_000),
            ),
        ),
    )

    @Test
    fun jsonKeepsAmountHistory() {
        val (decoded, _) = BackupCodec.decode(BackupCodec.encode(withHistory, BackupFormat.JSON, zone), zone)
        assertEquals(withHistory.content(), decoded.content())
    }

    @Test
    fun csvKeepsAmountHistory() {
        val text = BackupCodec.encode(withHistory, BackupFormat.CSV, zone)
        val (decoded, _) = BackupCodec.decode(text, zone)
        assertEquals(
            mapOf(1 to listOf(100_000L to 1_764_050_000_000L, 110_025L to 1_764_060_000_000L)),
            decoded.amountHistory.mapValues { (_, c) -> c.map { it.amount to it.changedAt } },
        )
    }

    @Test
    fun csvAcceptsHandWrittenRows() {
        val text = "Type,Amount,Date,Note\nout,\"12,000\",2026-11-25 12:30,Taxi\nIN,5000,2026-11-24,\n"
        val (decoded, _) = BackupCodec.decode(text, zone)
        assertEquals(listOf("Imported"), decoded.wallets.map { it.name })
        assertEquals(listOf(1_200_000L, 500_000L), decoded.entries.map { it.amount })
        assertEquals(listOf(EntryType.OUT, EntryType.IN), decoded.entries.map { it.type })
    }

    @Test
    fun rejectsOtherFiles() {
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode("{\"hello\": 1}", zone) }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode("name,age\nbob,3\n", zone) }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.decode("type,amount,date\nout,12.5,2026-11-25\n", zone) }
    }

    @Test
    fun csvKeepsFormulasAsTextAndReadsThemBack() {
        val notes = listOf("=HYPERLINK(\"http://x\")", "+95 9 123", "-500 refund", "@home", "'quoted", "plain")
        val risky = Backup(
            wallets = listOf(Wallet(id = 1, name = "=SUM(A1)", emoji = "", currency = Currency.MMK)),
            entries = notes.mapIndexed { i, note ->
                Entry(type = EntryType.OUT, amount = 100, note = note, timestamp = 1_764_000_000_000 + i, walletId = 1)
            },
        )
        val text = BackupCodec.encode(risky, BackupFormat.CSV, zone)
        val cells = BackupCodec.parseCsv(text.removePrefix("\uFEFF")).drop(1).flatMap { listOf(it[1], it[5]) }
        assertFalse(cells.any { it.first() in "=+-@" })

        val (decoded, _) = BackupCodec.decode(text, zone)
        assertEquals(listOf("=SUM(A1)"), decoded.wallets.map { it.name })
        assertEquals(notes, decoded.entries.map { it.note })
    }

    @Test
    fun readTextStopsAtTheLimit() {
        assertEquals("hello", BackupCodec.readText(ByteArrayInputStream("hello".toByteArray()), limit = 5))
        assertThrows(IllegalArgumentException::class.java) {
            BackupCodec.readText(ByteArrayInputStream(ByteArray(6)), limit = 5)
        }
    }

    /** Without the sync IDs and versions, which a file doesn't carry. */
    private fun Backup.content() = copy(
        wallets = wallets.map { it.copy(uid = "", changedAt = 0) },
        entries = entries.map { it.copy(uid = "", changedAt = 0) },
        amountHistory = amountHistory,
    )
}
