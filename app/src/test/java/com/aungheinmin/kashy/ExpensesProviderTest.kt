package com.aungheinmin.kashy

import android.content.ContentValues
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.database.Cursor
import android.net.Uri
import android.os.Process
import androidx.test.core.app.ApplicationProvider
import com.aungheinmin.kashy.data.Currency
import com.aungheinmin.kashy.data.DEFAULT_WALLET_UID
import com.aungheinmin.kashy.data.Entry
import com.aungheinmin.kashy.data.EntryType
import com.aungheinmin.kashy.data.Wallet
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
// SDK 35+ needs JDK 21 under Robolectric; CI runs JDK 17.
@Config(sdk = [34])
class ExpensesProviderTest {
    private val app: KashyApp = ApplicationProvider.getApplicationContext()
    private val entryDao get() = app.database.entryDao()
    private lateinit var provider: ExpensesProvider

    @Before
    fun open() {
        provider = Robolectric.setupContentProvider(ExpensesProvider::class.java, ExpensesProvider.AUTHORITY)
    }

    @After
    fun close() = app.database.close()

    private fun address(path: String): Uri = Uri.parse("content://${ExpensesProvider.AUTHORITY}/$path")

    private fun values(vararg pairs: Pair<String, Any>) = ContentValues().apply {
        pairs.forEach { (name, value) -> if (value is Long) put(name, value) else put(name, value.toString()) }
    }

    private fun payment(uid: String = "e1", name: String = "Bus", amount: Long = 4_000_000, wallet: String = DEFAULT_WALLET_UID, at: Long = 1_000) =
        values(
            "uid" to uid, "name" to name, "amount" to amount, "walletUid" to wallet, "timestamp" to at,
            "noteUid" to "n", "noteTitle" to "Bagan trip",
        )

    private fun save(values: ContentValues = payment()) = provider.insert(address("entries"), values)

    private fun names(noteUid: String = "n"): List<String> =
        provider.query(address("entries?noteUid=$noteUid"), null, null, null, null).texts("name")

    private fun Cursor.texts(column: String): List<String> = use { c ->
        List(c.count) {
            c.moveToPosition(it)
            c.getString(c.getColumnIndexOrThrow(column))
        }
    }

    private fun stored(uid: String = "e1"): Entry? = runBlocking { entryDao.getByUid(uid) }

    private fun history(): List<Long> = runBlocking { entryDao.getAllAmountChanges().map { it.amount } }

    @Test
    fun aPaymentIsSavedOnce() {
        assertEquals(address("entries/e1"), save())
        val first = stored()!!
        save()
        assertEquals(first, stored())
        assertEquals(EntryType.OUT, first.type)
        assertEquals(listOf("Bus", "n", "Bagan trip"), listOf(first.note, first.noteUid, first.noteTitle))

        save(payment(name = "Night bus", amount = 5_000_000))
        assertEquals(listOf("Night bus"), names())
        assertEquals(listOf(4_000_000L), history())
    }

    @Test
    fun onlyWhatANoteSpentIsListedOldestFirst() = runBlocking {
        val dollars = app.database.walletDao().insert(Wallet(name = "Dollars", emoji = "", currency = Currency.USD))
        save(payment(uid = "late", name = "Food", at = 3_000))
        save(payment(uid = "early", name = "Hotel", at = 2_000))
        val other = Entry(type = EntryType.OUT, amount = 100, note = "Other", timestamp = 1, walletId = 1)
        entryDao.insertAll(
            listOf(
                other,
                other.copy(uid = "in", type = EntryType.IN, noteUid = "n"),
                other.copy(uid = "usd", walletId = dollars, noteUid = "n"),
                other.copy(uid = "deleted", deletedAt = 5, noteUid = "n"),
            ),
        )
        assertEquals(listOf("Hotel", "Food"), names())
        assertEquals(emptyList<String>(), names("another"))
    }

    @Test
    fun editingKeepsTheOldAmountAndWhatIsNotGiven() {
        save()
        assertEquals(1, provider.update(address("entries/e1"), values("amount" to 100L), null, null))
        val edited = stored()!!
        assertEquals(100L to "Bus", edited.amount to edited.note)
        assertEquals("n" to "Bagan trip", edited.noteUid to edited.noteTitle)
        assertEquals(listOf(4_000_000L), history())

        assertEquals(1, provider.update(address("entries/e1"), values("amount" to 100L), null, null))
        assertEquals(edited, stored())
        assertEquals(0, provider.update(address("entries/gone"), values("amount" to 100L), null, null))
    }

    @Test
    fun aDeletedPaymentGoesToRecentlyDeletedAndStaysThere() = runBlocking {
        save()
        assertEquals(1, provider.delete(address("entries/e1"), null, null))
        assertEquals(0, provider.delete(address("entries/e1"), null, null))
        assertEquals(0, provider.update(address("entries/e1"), values("name" to "Taxi"), null, null))
        assertEquals(listOf("Bus"), entryDao.observeDeleted().first().map { it.note })

        save(payment(name = "Taxi"))
        assertEquals("Taxi", stored()!!.note)
        assertNotNull(stored()!!.deletedAt)
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun entriesAddedInKashyCannotBeTouched() {
        runBlocking { entryDao.insertAll(listOf(Entry(type = EntryType.OUT, amount = 100, note = "Rent", timestamp = 1, walletId = 1, uid = "mine"))) }
        assertEquals(0, provider.update(address("entries/mine"), values("amount" to 5L), null, null))
        assertEquals(0, provider.delete(address("entries/mine"), null, null))
        assertThrows(IllegalArgumentException::class.java) { save(payment(uid = "mine")) }
        assertEquals("Rent" to 100L, stored("mine")!!.let { it.note to it.amount })
    }

    @Test
    fun aNoteIsRenamedOnAllItsEntries() {
        save()
        save(payment(uid = "e2", name = "Food"))
        provider.delete(address("entries/e2"), null, null)
        val clear = values("noteTitle" to "")
        assertEquals(2, provider.update(address("notes/n"), clear, null, null))
        assertEquals(0, provider.update(address("notes/n"), clear, null, null))
        assertEquals(listOf("n" to "", "n" to ""), listOf(stored()!!, stored("e2")!!).map { it.noteUid to it.noteTitle })
    }

    @Test
    fun badValuesAreRefused() {
        runBlocking { app.database.walletDao().insert(Wallet(name = "Dollars", emoji = "", currency = Currency.USD, uid = "usd")) }
        val bad = listOf(
            payment(amount = 0),
            payment(wallet = "unknown"),
            payment(wallet = "usd"),
            payment(uid = ""),
            payment(at = 0),
            payment().apply { put("amount", "lots") },
            payment().apply { put("noteUid", "n".repeat(65)) },
            payment().apply { remove("noteUid") },
        )
        bad.forEach { assertThrows(IllegalArgumentException::class.java) { save(it) } }
        assertThrows(IllegalArgumentException::class.java) { names("") }
        assertNull(stored())
    }

    @Test
    fun walletsSayWhichOneIsSelected() {
        val id = runBlocking { app.database.walletDao().insert(Wallet(name = "KBZPay", emoji = "📱", currency = Currency.MMK, uid = "kbz")) }
        app.settings.setWalletId(id)
        fun column(name: String) = provider.query(address("wallets"), null, null, null, null).texts(name)
        assertEquals(listOf(DEFAULT_WALLET_UID, "kbz"), column("uid"))
        assertEquals(listOf("MMK", "MMK"), column("currency"))
        assertEquals(listOf("0", "1"), column("selected"))
    }

    private fun assertRefused(caller: String) {
        ShadowBinder.setCallingUid(Process.myUid() + 1)
        shadowOf(provider).setCallingPackage(caller)
        assertThrows(SecurityException::class.java) { provider.query(address("wallets"), null, null, null, null) }
        assertThrows(SecurityException::class.java) { save() }
        assertThrows(SecurityException::class.java) { provider.update(address("notes/n"), values("noteTitle" to ""), null, null) }
        assertThrows(SecurityException::class.java) { provider.delete(address("entries/e1"), null, null) }
    }

    @Test
    fun otherAppsAreRefused() = assertRefused("com.example.other")

    @Test
    // Robolectric doesn't support hasSigningCertificate, which is used from SDK 28.
    @Config(sdk = [27])
    fun notenestsNameWithoutItsCertificateIsRefused() {
        shadowOf(app.packageManager).installPackage(
            PackageInfo().apply {
                packageName = "com.aungheinmin.notes"
                @Suppress("DEPRECATION")
                signatures = arrayOf(Signature(byteArrayOf(1, 2, 3)))
            },
        )
        assertRefused("com.aungheinmin.notes")
    }

    @Test
    fun onlyDebugBuildsAcceptThePublicDebugKey() {
        assertEquals(listOf(NOTENEST_RELEASE_CERTIFICATE), notenestCertificates(debug = false))
        assertEquals(listOf(NOTENEST_RELEASE_CERTIFICATE, DEBUG_CERTIFICATE), notenestCertificates(debug = true))
    }
}
