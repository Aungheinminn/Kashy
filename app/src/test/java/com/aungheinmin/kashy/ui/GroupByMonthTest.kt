package com.aungheinmin.kashy.ui

import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.EntryType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class GroupByMonthTest {
    private val zone = ZoneId.of("Asia/Yangon")

    private fun entry(at: String, type: EntryType, amount: Long) = Entry(
        type = type,
        amount = amount,
        note = at,
        timestamp = LocalDateTime.parse(at).atZone(zone).toInstant().toEpochMilli(),
        walletId = 1,
    )

    @Test
    fun groupsNewestFirstByLocalDayAndMonth() {
        // Newest first, as the database returns them.
        val entries = listOf(
            entry("2026-12-02T09:00", EntryType.OUT, 300),
            entry("2026-12-02T08:00", EntryType.IN, 1000),
            entry("2026-12-01T00:10", EntryType.OUT, 200),
            entry("2026-11-30T23:50", EntryType.IN, 50),
        )

        val months = groupByMonth(entries, zone)

        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11)), months.map { it.month })
        assertEquals(listOf(listOf(2, 1), listOf(30)), months.map { m -> m.days.map { it.day.dayOfMonth } })
        assertEquals(listOf(2, 1), months[0].days.map { it.entries.size })
        assertEquals(listOf(500L, 50L), months.map { it.net })
    }
}
