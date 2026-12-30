package com.aungheinmin.kashy

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Process
import com.aungheinmin.kashy.data.NotePayment
import com.aungheinmin.kashy.data.NotePayments
import kotlinx.coroutines.runBlocking
import java.security.MessageDigest

/**
 * Lets Notenest save what a note's budget is spent on as entries here, without showing Kashy. Its `KashyClient` is the
 * other side, so a change here has to be made there too.
 *
 * Android creates this before [KashyApp.onCreate] runs, and a call can arrive while that is still running, so nothing
 * here may count on it having finished.
 */
class ExpensesProvider : ContentProvider() {
    private val appContext: Context get() = checkNotNull(context).applicationContext
    private val app: KashyApp get() = appContext as KashyApp
    private val payments: NotePayments by lazy { NotePayments(app.database) }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = null

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        checkCaller()
        return when (uri.pathSegments.singleOrNull()) {
            WALLETS -> wallets(projection)
            ENTRIES -> entries(requireNotNull(uri.getQueryParameter("noteUid")) { "noteUid is missing" }, projection)
            else -> throw unknown(uri)
        }
    }

    private fun wallets(projection: Array<out String>?): Cursor {
        val wallets = runBlocking { app.database.walletDao().getAll() }
        val selected = wallets.firstOrNull { it.id == app.settings.walletId.value } ?: wallets.firstOrNull()
        return cursor(projection, listOf("uid", "name", "emoji", "currency", "selected"), wallets.map {
            listOf(it.uid, it.name, it.emoji, it.currency.name, if (it === selected) 1 else 0)
        })
    }

    private fun entries(noteUid: String, projection: Array<out String>?): Cursor {
        val found = runBlocking { payments.of(noteUid) }
        return cursor(projection, listOf("uid", "name", "amount", "walletUid", "timestamp"), found.map {
            listOf(it.uid, it.name, it.amount, it.walletUid, it.timestamp)
        })
    }

    private fun cursor(projection: Array<out String>?, columns: List<String>, rows: List<List<Any>>): Cursor {
        val wanted = projection?.toList() ?: columns
        val at = wanted.map { name -> columns.indexOf(name).also { require(it >= 0) { "No column $name" } } }
        val cursor = MatrixCursor(wanted.toTypedArray(), rows.size)
        rows.forEach { row -> cursor.addRow(at.map { row[it] }) }
        cursor.setNotificationUri(appContext.contentResolver, ENTRIES_URI)
        return cursor
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        checkCaller()
        if (uri.pathSegments.singleOrNull() != ENTRIES) throw unknown(uri)
        requireNotNull(values) { "No values" }
        val payment = NotePayment(
            uid = values.text("uid"),
            name = values.getAsString("name").orEmpty(),
            amount = values.number("amount"),
            walletUid = values.text("walletUid"),
            timestamp = values.number("timestamp"),
        )
        val changed = runBlocking { payments.save(payment, values.text("noteUid"), values.getAsString("noteTitle").orEmpty()) }
        if (changed) app.syncSoon()
        return ENTRIES_URI.buildUpon().appendPath(payment.uid).build()
    }

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
        checkCaller()
        val (kind, uid) = target(uri)
        requireNotNull(values) { "No values" }
        return when (kind) {
            ENTRIES -> {
                val changed = runBlocking {
                    payments.edit(
                        uid = uid,
                        amount = if (values.containsKey("amount")) values.number("amount") else null,
                        name = if (values.containsKey("name")) values.text("name") else null,
                        walletUid = if (values.containsKey("walletUid")) values.text("walletUid") else null,
                    )
                }
                if (changed == true) app.syncSoon()
                if (changed == null) 0 else 1
            }
            NOTES -> {
                require(values.containsKey("noteTitle")) { "noteTitle is missing" }
                val changed = runBlocking { payments.rename(uid, values.getAsString("noteTitle").orEmpty()) }
                if (changed > 0) app.syncSoon()
                changed
            }
            else -> throw unknown(uri)
        }
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        checkCaller()
        val (kind, uid) = target(uri)
        if (kind != ENTRIES) throw unknown(uri)
        if (!runBlocking { payments.delete(uid) }) return 0
        app.syncSoon()
        return 1
    }

    private fun target(uri: Uri): List<String> = uri.pathSegments.takeIf { it.size == 2 } ?: throw unknown(uri)

    private fun unknown(uri: Uri) = IllegalArgumentException("Unknown address $uri")

    private fun ContentValues.text(name: String): String = requireNotNull(getAsString(name)) { "$name is missing" }

    private fun ContentValues.number(name: String): Long = requireNotNull(getAsLong(name)) { "$name is missing or not a number" }

    private fun checkCaller() {
        if (Binder.getCallingUid() == Process.myUid()) return
        val known = callingPackage == NOTENEST &&
            notenestCertificates(BuildConfig.DEBUG).any { appContext.packageManager.isSignedWith(NOTENEST, it) }
        if (!known) throw SecurityException("Only Notenest can use this")
    }

    companion object {
        private const val NOTENEST = "com.aungheinmin.notes"
        private const val WALLETS = "wallets"
        private const val ENTRIES = "entries"
        private const val NOTES = "notes"
        const val AUTHORITY = "com.aungheinmin.kashy.expenses"
        val ENTRIES_URI: Uri = Uri.parse("content://$AUTHORITY/$ENTRIES")
    }
}

internal const val NOTENEST_RELEASE_CERTIFICATE = "2d3cecc709540d8ed525491bc091cc532e7d7d79e5e45bc341b62180b7b1c93d"
internal const val DEBUG_CERTIFICATE = "5211274cebf9391b2954272db6c1885dcaac1034e30d81d1e57245defd07c2e1"

/** The SHA-256 of the certificates Notenest may carry. Anyone can sign with the debug key, which is public. */
internal fun notenestCertificates(debug: Boolean): List<String> =
    if (debug) listOf(NOTENEST_RELEASE_CERTIFICATE, DEBUG_CERTIFICATE) else listOf(NOTENEST_RELEASE_CERTIFICATE)

private fun PackageManager.isSignedWith(packageName: String, certificate: String): Boolean = try {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val bytes = certificate.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        hasSigningCertificate(packageName, bytes, PackageManager.CERT_INPUT_SHA256)
    } else {
        @Suppress("DEPRECATION", "PackageManagerGetSignatures")
        val signatures = getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
        signatures?.singleOrNull()?.let { sha256(it.toByteArray()) } == certificate
    }
} catch (e: PackageManager.NameNotFoundException) {
    false
}

private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
