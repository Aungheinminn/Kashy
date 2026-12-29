package com.aungheinmin.kashy.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
// SDK 35+ needs JDK 21 under Robolectric; CI runs JDK 17.
@Config(sdk = [34])
class RecentlyDeletedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var database: KashyDatabase
    private val entryDao get() = database.entryDao()

    @Before
    fun open() {
        context.deleteDatabase(NAME)
        database = KashyDatabase.create(context)
    }

    @After
    fun close() {
        database.close()
        context.deleteDatabase(NAME)
    }

    private val salary = Entry(type = EntryType.IN, amount = 100_000, note = "Salary", timestamp = 1_000, walletId = 1)
    private val lunch = Entry(type = EntryType.OUT, amount = 30_000, note = "Lunch", timestamp = 2_000, walletId = 1)

    @Test
    fun deletedEntriesAreLeftOutOfListsTotalsAndExports() = runBlocking {
        val (_, lunchId) = entryDao.insertAll(listOf(salary, lunch))
        entryDao.markDeleted(listOf(lunchId), at = 5_000)

        assertEquals(listOf("Salary"), entryDao.observeRange(1, Long.MIN_VALUE, Long.MAX_VALUE).first().map { it.note })
        val cash = database.walletDao().observeSummaries().first().single()
        assertEquals(100_000L, cash.balance)
        assertEquals(1, cash.entryCount)
        assertEquals(listOf("Salary"), BackupRepository(database, Settings(context)).export().entries.map { it.note })
        assertEquals(listOf("Lunch"), entryDao.observeDeleted().first().map { it.note })
        assertEquals(1, entryDao.observeDeletedCount().first())
    }

    @Test
    fun restoringBringsBackTheEntryAndItsAmountHistory() = runBlocking {
        val id = entryDao.insertAll(listOf(lunch)).single()
        entryDao.insertAmountChange(AmountChange(entryId = id, amount = 25_000, changedAt = 3_000))
        entryDao.markDeleted(listOf(id), at = 5_000)

        entryDao.restore(listOf(id))

        val restored = entryDao.getAll().single()
        assertEquals(lunch.copy(id = id, changedAt = restored.changedAt), restored)
        assertTrue(restored.changedAt > lunch.changedAt)
        assertEquals(listOf(25_000L), entryDao.observeAmountChanges(id).first().map { it.amount })
        assertEquals(emptyList<Entry>(), entryDao.observeDeleted().first())
    }

    @Test
    fun deleteForeverOnlyRemovesEntriesAlreadyDeleted() = runBlocking {
        val (salaryId, lunchId) = entryDao.insertAll(listOf(salary, lunch))
        entryDao.markDeleted(listOf(lunchId), at = 5_000)

        entryDao.deleteForever(listOf(salaryId, lunchId))

        assertEquals(listOf("Salary"), entryDao.getAll().map { it.note })
        assertEquals(emptyList<Entry>(), entryDao.observeDeleted().first())
    }

    @Test
    fun purgeRemovesOnlyEntriesPastTheirThirtyDays() = runBlocking {
        val now = TimeUnit.DAYS.toMillis(100)
        val (salaryId, lunchId) = entryDao.insertAll(listOf(salary, lunch))
        entryDao.markDeleted(listOf(salaryId), at = now - TimeUnit.DAYS.toMillis(31))
        entryDao.markDeleted(listOf(lunchId), at = now - TimeUnit.DAYS.toMillis(29))

        entryDao.purgeDeletedBefore(deletedCutoff(now))

        assertEquals(listOf("Lunch"), entryDao.observeDeleted().first().map { it.note })
    }

    @Test
    fun daysLeftCountsTheLastPartialDayAsOne() {
        val day = TimeUnit.DAYS.toMillis(1)
        assertEquals(30, daysUntilPurge(deletedAt = 0, now = 0))
        assertEquals(30, daysUntilPurge(deletedAt = 0, now = day / 2))
        assertEquals(29, daysUntilPurge(deletedAt = 0, now = day))
        assertEquals(1, daysUntilPurge(deletedAt = 0, now = 30 * day - 1))
    }

    private companion object {
        const val NAME = "kashy.db"
    }
}
