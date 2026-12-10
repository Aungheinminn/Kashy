package com.aungheinmin.kashy.data

import org.junit.Assert.assertEquals
import org.junit.Test

class AmountVersionsTest {
    private val entry = Entry(id = 7, type = EntryType.OUT, amount = 15000_00, note = "", timestamp = 100, walletId = 1)

    @Test
    fun noChangesIsJustTheCurrentAmount() {
        assertEquals(listOf(AmountVersion(15000_00, 100)), amountVersions(entry, emptyList()))
    }

    @Test
    fun listsNewestFirstWithWhenEachAmountWasSet() {
        val changes = listOf(
            AmountChange(entryId = 7, amount = 12500_00, changedAt = 200),
            AmountChange(entryId = 7, amount = 12000_00, changedAt = 300),
        )
        assertEquals(
            listOf(
                AmountVersion(15000_00, 300),
                AmountVersion(12000_00, 200),
                AmountVersion(12500_00, 100),
            ),
            amountVersions(entry, changes),
        )
    }
}
