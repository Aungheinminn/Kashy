package com.aungheinmin.kashy.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
// SDK 35+ needs JDK 21 under Robolectric; CI runs JDK 17.
@Config(sdk = [34])
class ServerSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val phones = mutableListOf<Phone>()
    private var server = FakeSyncServer()
    private var now = 1_000_000L

    private class FakeSettings : SyncedSettings {
        var values: Map<String, Any> = mapOf("theme" to "SYSTEM")
        override val syncedChangedAt = MutableStateFlow(0L)
        override fun syncedVersion() = syncedChangedAt.value
        override fun syncedValues() = values
        override fun applySynced(values: Map<String, Any>, changedAt: Long) {
            this.values = values
            syncedChangedAt.value = changedAt
        }
    }

    private inner class Phone(val name: String) {
        val db = KashyDatabase.create(context, name)
        val settings = FakeSettings()
        var walletIds = emptyList<Long>()
        val sync = ServerSync(db, { t, b -> server.post(t, b) }, settings, { walletIds = it }, { now })

        init {
            phones += this
        }

        suspend fun sync(user: String = "me") {
            now += 1_000
            sync.sync("token", user)
        }

        suspend fun wallet(name: String) = db.walletDao().getAll().single { it.name == name }
        suspend fun walletNames() = db.walletDao().getAll().map { it.name }.sorted()
        suspend fun notes() = db.entryDao().getAll().map { it.note }.sorted()
        suspend fun entry(note: String) = db.syncDao().allEntries().single { it.note == note }

        suspend fun addWallet(name: String) = db.walletDao().insert(Wallet(name = name, emoji = "🏦", currency = Currency.MMK, changedAt = ++now))

        suspend fun add(note: String, wallet: String = "Cash", amount: Long = 100) =
            db.entryDao().insertAll(
                listOf(Entry(type = EntryType.OUT, amount = amount, note = note, timestamp = 1, walletId = wallet(wallet).id, changedAt = ++now)),
            ).single()

        suspend fun edit(note: String, amount: Long) {
            val e = entry(note)
            db.entryDao().insertAmountChange(AmountChange(entryId = e.id, amount = e.amount, changedAt = ++now))
            db.entryDao().upsert(e.copy(amount = amount, changedAt = now))
        }

        suspend fun setNote(note: String, uid: String, title: String) =
            db.entryDao().upsert(entry(note).copy(noteUid = uid, noteTitle = title, changedAt = ++now))

        suspend fun from(note: String) = entry(note).let { it.noteUid to it.noteTitle }

        suspend fun trash(note: String) = db.entryDao().markDeleted(listOf(entry(note).id), ++now)
        suspend fun history(note: String) = db.entryDao().observeAmountChanges(entry(note).id).first().map { it.amount }
        suspend fun hasChanges() = sync.info().first().hasChanges
    }

    @After
    fun close() = phones.forEach {
        it.db.close()
        context.deleteDatabase(it.name)
    }

    @Test
    fun anEntryReachesTheOtherPhoneWithItsAmountHistory() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.add("Tea", amount = 100)
        a.edit("Tea", 250)
        assertTrue(a.hasChanges())
        a.sync()
        assertFalse(a.hasChanges())
        b.sync()

        assertEquals(listOf("Cash"), b.walletNames())
        assertEquals(250L, b.entry("Tea").amount)
        assertEquals(listOf(100L), b.history("Tea"))
        assertFalse(b.hasChanges())
    }

    @Test
    fun theNoteAnEntryIsFromFollowsIt() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.add("Food")
        a.setNote("Food", "n", "Bagan\u0000 trip")
        a.sync()
        b.sync()
        assertEquals("n" to "Bagan trip", b.from("Food"))

        a.db.entryDao().setNoteTitle("n", "", ++now)
        a.sync()
        b.sync()
        assertEquals("n" to "", b.from("Food"))
    }

    @Test
    fun anOversizedNoteNameIsCutBetweenCharacters() = runBlocking {
        val a = Phone("a")
        a.add("Food")
        a.setNote("Food", "n", "🍜".repeat(201))
        a.sync()
        assertEquals("🍜".repeat(200), server.entry("Food").noteTitle)
    }

    @Test
    fun aServerThatDoesNotKnowNotesLosesNothingHere() = runBlocking {
        server.knowsNotes = false
        val a = Phone("a")
        val b = Phone("b")
        a.add("Food")
        a.setNote("Food", "n", "Bagan trip")
        a.sync()
        b.sync()
        assertEquals("" to "", b.from("Food"))
        b.edit("Food", 900)
        b.sync()
        a.sync()
        assertEquals(900L, a.entry("Food").amount)
        assertEquals("n" to "Bagan trip", a.from("Food"))
    }

    @Test
    fun theLatestEditWinsOnBothPhones() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.add("Tea")
        a.sync()
        b.sync()
        a.edit("Tea", 200)
        b.edit("Tea", 300)
        b.sync()
        a.sync()
        b.sync()

        listOf(a, b).forEach {
            assertEquals(300L, it.entry("Tea").amount)
            assertEquals(listOf(100L), it.history("Tea"))
            assertFalse(it.hasChanges())
        }
    }

    @Test
    fun recentlyDeletedAndDeletedForeverFollow() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.add("Tea")
        a.add("Rice")
        a.sync()
        b.sync()

        a.trash("Tea")
        a.sync()
        b.sync()
        assertEquals(listOf("Rice"), b.notes())
        assertEquals(listOf("Tea"), b.db.entryDao().observeDeleted().first().map { it.note })

        a.db.entryDao().emptyDeleted()
        a.sync()
        b.sync()
        assertEquals(emptyList<Entry>(), b.db.entryDao().observeDeleted().first())
        assertEquals(listOf("Rice"), server.notes)
        a.sync()
        assertEquals(listOf("Rice"), a.notes())
    }

    @Test
    fun anEditBeatsADeletionMadeBeforeIt() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.add("Tea")
        a.sync()
        b.sync()
        a.trash("Tea")
        a.db.entryDao().emptyDeleted()
        b.edit("Tea", 900)
        a.sync()
        b.sync()
        a.sync()

        assertEquals(900L, a.entry("Tea").amount)
        assertEquals(900L, b.entry("Tea").amount)
    }

    @Test
    fun deletingAWalletRemovesItEverywhere() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.addWallet("Bank")
        a.add("Rent", "Bank")
        a.sync()
        b.sync()
        assertEquals(listOf("Bank", "Cash"), b.walletNames())

        a.db.walletDao().delete(a.wallet("Bank").id)
        a.sync()
        b.sync()
        assertEquals(listOf("Cash"), b.walletNames())
        assertEquals(emptyList<String>(), b.notes())
        assertEquals(b.db.walletDao().getAll().map { it.id }, b.walletIds)
        assertEquals(emptyList<String>(), server.notes)
    }

    @Test
    fun aDeletedWalletStaysForEntriesAddedOffline() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.addWallet("Bank")
        a.add("Rent", "Bank")
        a.sync()
        b.sync()

        b.add("Added offline", "Bank")
        a.db.walletDao().delete(a.wallet("Bank").id)
        a.sync()
        b.sync()
        a.sync()

        listOf(a, b).forEach {
            assertEquals(listOf("Bank", "Cash"), it.walletNames())
            assertEquals(listOf("Added offline"), it.notes())
            assertFalse(it.hasChanges())
        }
    }

    @Test
    fun aWalletDeletedWhileAnEntryIsBeingSentStaysToo() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.addWallet("Bank")
        a.sync()
        b.sync()
        a.db.walletDao().delete(a.wallet("Bank").id)
        b.add("Just now", "Bank")
        // The deletion lands between the pull and the push of b's sync.
        server.before = { request ->
            if (request.entries.isNotEmpty()) {
                server.before = {}
                a.sync()
            }
        }
        b.sync()
        a.sync()

        listOf(a, b).forEach { assertEquals(listOf("Just now"), it.notes()) }
    }

    @Test
    fun aNewPhoneDropsItsEmptyStarterWallet() = runBlocking {
        val a = Phone("a")
        a.db.walletDao().insert(Wallet(name = "Bank", emoji = "🏦", currency = Currency.MMK, changedAt = ++now))
        a.db.walletDao().delete(a.wallet("Cash").id)
        a.add("Rent", "Bank")
        a.sync()

        val b = Phone("b")
        b.sync()
        assertEquals(listOf("Bank"), b.walletNames())
        assertEquals(listOf("Bank"), server.walletNames)
    }

    @Test
    fun aNewPhoneKeepsItsStarterWalletOnceItHasEntries() = runBlocking {
        val a = Phone("a")
        a.addWallet("Bank")
        a.db.walletDao().delete(a.wallet("Cash").id)
        a.sync()
        val b = Phone("b")
        b.add("Tea")
        b.sync()
        a.sync()
        assertEquals(listOf("Bank", "Cash"), a.walletNames())
        assertEquals(listOf("Tea"), a.notes())
    }

    @Test
    fun theStarterWalletTakesTheNameItHasOnTheAccount() = runBlocking {
        val a = Phone("a")
        a.db.walletDao().updateDetails(a.wallet("Cash").id, "Pocket", "👛", ++now)
        a.sync()
        val b = Phone("b")
        b.add("Tea")
        b.sync()
        a.sync()
        assertEquals(listOf("Pocket"), b.walletNames())
        assertEquals(listOf("Pocket"), a.walletNames())
        assertEquals(listOf("Tea"), a.notes())
    }

    @Test
    fun aLostAnswerDuplicatesNothing() = runBlocking {
        val a = Phone("a")
        a.add("Tea")
        server.before = { if (it.entries.isNotEmpty()) server.loseNextAnswer = true }
        val failed = runCatching { a.sync() }.exceptionOrNull()
        assertTrue(failed is IOException)
        server.before = {}
        a.sync()
        assertEquals(listOf("Tea"), a.notes())
        assertEquals(listOf("Tea"), server.notes)
        assertFalse(a.hasChanges())
    }

    @Test
    fun manyEntriesGoInBatchesAndComeBackInPages() = runBlocking {
        server = FakeSyncServer(pageSize = 7)
        val a = Phone("a")
        val walletId = a.wallet("Cash").id
        a.db.entryDao().insertAll(List(1_100) { Entry(type = EntryType.IN, amount = 1L + it, note = "n$it", timestamp = 1, walletId = walletId, changedAt = ++now) })
        a.sync()
        assertTrue(server.requests.all { it.itemCount <= ServerSync.MAX_BATCH_ITEMS })
        val b = Phone("b")
        b.sync()
        assertEquals(a.notes(), b.notes())
        assertEquals(1_100, b.notes().size)
    }

    @Test
    fun deletionsMadeWhileSignedOutStillGoUpButNotToAnotherAccount() = runBlocking {
        val a = Phone("a")
        a.add("Tea")
        a.add("Rice")
        a.sync()
        a.trash("Tea")
        a.db.entryDao().emptyDeleted()
        a.sync()
        assertEquals(listOf("Rice"), server.notes)

        a.trash("Rice")
        a.db.entryDao().emptyDeleted()
        a.add("Bread")
        server = FakeSyncServer()
        a.sync(user = "someone else")
        assertEquals(listOf("Bread"), server.notes)
        assertTrue(server.requests.all { it.deleted.isEmpty() })
    }

    @Test
    fun settingsFollowTheLatestChange() = runBlocking {
        val a = Phone("a")
        val b = Phone("b")
        a.settings.applySynced(mapOf("theme" to "DARK"), 50)
        a.sync()
        b.sync()
        assertEquals("DARK", b.settings.values["theme"])
        b.settings.applySynced(mapOf("theme" to "LIGHT"), 60)
        b.sync()
        a.sync()
        assertEquals("LIGHT", a.settings.values["theme"])
        assertFalse(a.hasChanges())
    }
}
